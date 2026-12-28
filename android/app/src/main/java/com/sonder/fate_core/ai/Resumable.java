package com.sonder.fate_core.ai;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;

/**
 * Gets one big file and goes on where it stopped, however often the connection breaks. What has arrived is kept in `part`, also when the app
 * dies; only a wrong checksum throws it away. No Android here, so that it can be tested without a phone.
 */
final class Resumable {

    /** What it needs to know from outside. */
    interface Outside {
        /** False as soon as the user has cancelled it or the system wants it to stop. */
        boolean wanted();

        /** Nothing when it may download now, otherwise what it waits for: "wifi" or "network". */
        String obstacle();

        /** What it does now: "loading", "checking", or what it waits for. */
        void now(String state);

        void pause(long ms) throws InterruptedException;
    }

    enum End { DONE, STOPPED, GONE, WRONG, SPACE }

    /** So many breaks in a row without a single new byte, and it is no longer called a bad connection. */
    static final int MOST_FAILURES = 40;

    static End get(String url, File part, String sha256, Outside outside) throws InterruptedException {
        for (int failures = 0; outside.wanted(); ) {
            String obstacle = outside.obstacle();
            if (obstacle != null) {
                outside.now(obstacle);
                outside.pause(3000);
                continue;
            }
            long before = part.length();
            try {
                outside.now("loading");
                switch (once(url, part, outside)) {
                    case 0:
                        if (!outside.wanted()) return End.STOPPED;
                        outside.now("checking");
                        if (hash(part, outside).equals(sha256)) return End.DONE;
                        if (!outside.wanted()) return End.STOPPED;
                        part.delete();
                        return End.WRONG;
                    case 404: case 410: case 401:
                        return End.GONE;
                    default:
                }
            } catch (IOException e) {
                if (part.getParentFile().getUsableSpace() < 20_000_000) return End.SPACE;
            }
            if (!outside.wanted()) break;
            failures = part.length() > before ? 0 : failures + 1;
            if (failures >= MOST_FAILURES) return End.GONE;
            outside.now("retry");
            outside.pause(Math.min(30_000, 1000L << Math.min(failures, 5)));
        }
        return End.STOPPED;
    }

    /** 0 when the whole file is here, -1 when there is more to come, otherwise the refusal of the server. */
    private static int once(String url, File part, Outside outside) throws IOException {
        long have = part.length();
        // Each time from the first address: the one it leads to is only good for an hour.
        HttpURLConnection net = (HttpURLConnection) new URL(url).openConnection();
        try {
            net.setConnectTimeout(20_000);
            net.setReadTimeout(30_000);
            net.setUseCaches(false);
            net.setRequestProperty("Accept-Encoding", "identity");
            if (have > 0) net.setRequestProperty("Range", "bytes=" + have + "-");
            int code = net.getResponseCode();
            String range = net.getHeaderField("Content-Range");
            long total;
            if (code == 416 && range != null && range.endsWith("/" + have)) return 0;
            if (code == 416) {
                part.delete();
                return -1;
            }
            if (code == 206 && range != null && range.startsWith("bytes " + have + "-")) total = Long.parseLong(range.substring(range.indexOf('/') + 1).trim());
            else if (code == 200) {
                // It sends the file from the beginning.
                have = 0;
                String length = net.getHeaderField("Content-Length");
                total = length == null ? -1 : Long.parseLong(length);
            } else return code == 206 ? -1 : code;
            try (InputStream in = net.getInputStream(); OutputStream out = new FileOutputStream(part, have > 0)) {
                byte[] some = new byte[1 << 17];
                for (int n; (n = in.read(some)) > 0; have += n) {
                    if (!outside.wanted()) return -1;
                    if (outside.obstacle() != null) return -1;
                    out.write(some, 0, n);
                }
            }
            return total < 0 || have == total ? 0 : -1;
        } catch (NumberFormatException e) {
            throw new IOException(e);
        } finally {
            net.disconnect();
        }
    }

    private static String hash(File file, Outside outside) throws IOException {
        try (InputStream in = new FileInputStream(file)) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] some = new byte[1 << 20];
            for (int n; (n = in.read(some)) > 0 && outside.wanted(); ) digest.update(some, 0, n);
            StringBuilder hex = new StringBuilder();
            for (byte one : digest.digest()) hex.append(String.format("%02x", one));
            return hex.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }

    private Resumable() {}
}
