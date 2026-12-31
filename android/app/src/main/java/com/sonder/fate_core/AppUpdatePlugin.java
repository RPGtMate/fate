package com.sonder.fate_core;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInstaller;
import android.os.Build;
import androidx.core.content.ContextCompat;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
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
 * Installs a newer version of this app after the user asked for it. The file must have the size and the
 * checksum of the release; Android asks once more and accepts only the same signature.
 */
@CapacitorPlugin(name = "AppUpdate")
public class AppUpdatePlugin extends Plugin {

    private PluginCall waiting;
    private final BroadcastReceiver answer = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
            if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                Intent ask = intent.getParcelableExtra(Intent.EXTRA_INTENT);
                if (ask != null) getActivity().startActivity(ask);
                return;
            }
            if (waiting == null) return;
            if (status == PackageInstaller.STATUS_SUCCESS || status == PackageInstaller.STATUS_FAILURE_ABORTED) waiting.resolve();
            else waiting.reject("Android refused the update: " + status);
            waiting = null;
        }
    };

    private String action() {
        return getContext().getPackageName() + ".INSTALL";
    }

    @Override
    public void load() {
        ContextCompat.registerReceiver(getContext(), answer, new IntentFilter(action()), ContextCompat.RECEIVER_NOT_EXPORTED);
    }

    @Override
    protected void handleOnDestroy() {
        getContext().unregisterReceiver(answer);
    }

    @PluginMethod
    public void install(PluginCall call) {
        String url = call.getString("url", "");
        String sha256 = call.getString("sha256", "");
        Double size = call.getDouble("size");
        if (!url.startsWith("https://") || sha256.length() != 64 || size == null) {
            call.reject("An https address, a size and a checksum are needed");
            return;
        }
        execute(() -> {
            File file = new File(getContext().getCacheDir(), "update.apk");
            try {
                fetch(url, file, size.longValue(), sha256);
                waiting = call;
                hand(file);
            } catch (Exception e) {
                waiting = null;
                call.reject(e.getMessage(), e);
            } finally {
                file.delete();
            }
        });
    }

    private void fetch(String url, File file, long size, String sha256) throws Exception {
        HttpURLConnection from = (HttpURLConnection) new URL(url).openConnection();
        from.setConnectTimeout(15000);
        from.setReadTimeout(30000);
        if (from.getResponseCode() != 200) throw new IOException("HTTP " + from.getResponseCode());
        MessageDigest sum = MessageDigest.getInstance("SHA-256");
        long done = 0;
        long told = -1;
        try (InputStream in = from.getInputStream(); OutputStream out = new FileOutputStream(file)) {
            byte[] part = new byte[65536];
            for (int n; (n = in.read(part)) > 0; ) {
                done += n;
                if (done > size) break;
                out.write(part, 0, n);
                sum.update(part, 0, n);
                long percent = (done * 100) / size;
                if (percent != told) {
                    told = percent;
                    notifyListeners("progress", new JSObject().put("percent", percent));
                }
            }
        }
        StringBuilder hex = new StringBuilder();
        for (byte b : sum.digest()) hex.append(String.format("%02x", b));
        if (done != size || !hex.toString().equalsIgnoreCase(sha256)) throw new IOException("This is not the file of the release");
    }

    private void hand(File file) throws IOException {
        PackageInstaller all = getContext().getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams about = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        about.setAppPackageName(getContext().getPackageName());
        about.setSize(file.length());
        int id = all.createSession(about);
        try (PackageInstaller.Session session = all.openSession(id)) {
            try (InputStream in = new FileInputStream(file); OutputStream out = session.openWrite("app", 0, file.length())) {
                byte[] part = new byte[65536];
                for (int n; (n = in.read(part)) > 0; ) out.write(part, 0, n);
                session.fsync(out);
            }
            int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
            Intent back = new Intent(action()).setPackage(getContext().getPackageName());
            session.commit(PendingIntent.getBroadcast(getContext(), id, back, flags).getIntentSender());
        }
    }
}
