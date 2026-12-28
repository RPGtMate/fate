package com.sonder.fate_core.ai;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/** Against a server that breaks off, as a phone on the move sees it. */
public class ResumableTest {

    private final byte[] data = new byte[3_000_000];
    private final List<String> asked = new ArrayList<>(), states = new ArrayList<>();
    /** How many bytes an answer brings before it breaks off, and what the server says instead of the file. */
    private volatile int most = Integer.MAX_VALUE, refuse;
    private volatile boolean ranges = true, wanted = true;
    private volatile String obstacle;
    private ServerSocket server;
    private File part;
    private String url, hash;

    @Before
    public void start() throws Exception {
        new Random(1).nextBytes(data);
        StringBuilder hex = new StringBuilder();
        for (byte one : MessageDigest.getInstance("SHA-256").digest(data)) hex.append(String.format("%02x", one));
        hash = hex.toString();
        part = File.createTempFile("model", ".part");
        server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        url = "http://" + server.getInetAddress().getHostAddress() + ":" + server.getLocalPort() + "/model";
        Thread thread = new Thread(() -> {
            while (!server.isClosed()) try (Socket one = server.accept()) { answer(one); } catch (Exception ignored) { /* the other side has gone */ }
        });
        thread.setDaemon(true);
        thread.start();
    }

    @After
    public void stop() throws Exception {
        server.close();
        part.delete();
    }

    private void answer(Socket one) throws Exception {
        InputStream in = one.getInputStream();
        StringBuilder head = new StringBuilder();
        for (int c; head.indexOf("\r\n\r\n") < 0 && (c = in.read()) >= 0; ) head.append((char) c);
        String range = "";
        for (String line : head.toString().split("\r\n")) if (line.toLowerCase().startsWith("range:")) range = line.substring(6).trim();
        asked.add(range);
        OutputStream out = one.getOutputStream();
        int from = ranges && !range.isEmpty() ? Integer.parseInt(range.replaceAll("\\D", "")) : 0;
        String say = refuse > 0 ? refuse + " No\r\nContent-Length: 0" : from >= data.length ? "416 No\r\nContent-Range: bytes */" + data.length + "\r\nContent-Length: 0"
            : (from > 0 ? "206 Part\r\nContent-Range: bytes " + from + "-" + (data.length - 1) + "/" + data.length : "200 OK") + "\r\nContent-Length: " + (data.length - from);
        out.write(("HTTP/1.1 " + say + "\r\nConnection: close\r\n\r\n").getBytes());
        if (refuse == 0 && from < data.length) out.write(data, from, Math.min(most, data.length - from));
        out.flush();
    }

    private Resumable.End get() throws Exception {
        return Resumable.get(url, part, hash, new Resumable.Outside() {
            @Override public boolean wanted() { return wanted; }
            @Override public String obstacle() { return obstacle; }
            @Override public void now(String state) { states.add(state); }
            @Override public void pause(long ms) { obstacle = null; }
        });
    }

    @Test
    public void goesOnWhereItBroke() throws Exception {
        most = 700_000;
        assertEquals(Resumable.End.DONE, get());
        assertArrayEquals(data, Files.readAllBytes(part.toPath()));
        assertEquals(5, asked.size());
        assertEquals("", asked.get(0));
        assertEquals("bytes=2800000-", asked.get(4));
        assertTrue(states.contains("retry"));
    }

    @Test
    public void goesOnAfterTheAppWasClosed() throws Exception {
        Files.write(part.toPath(), java.util.Arrays.copyOf(data, 1_000_000));
        assertEquals(Resumable.End.DONE, get());
        assertEquals("[bytes=1000000-]", asked.toString());
        // Closed again while it was checking: nothing is left to get.
        assertEquals(Resumable.End.DONE, get());
        assertArrayEquals(data, Files.readAllBytes(part.toPath()));
    }

    @Test
    public void aServerThatOnlyBeginsAnew() throws Exception {
        Files.write(part.toPath(), new byte[500]);
        ranges = false;
        assertEquals(Resumable.End.DONE, get());
        assertArrayEquals(data, Files.readAllBytes(part.toPath()));
    }

    @Test
    public void aWrongFileIsThrownAway() throws Exception {
        Files.write(part.toPath(), new byte[1000]);
        assertEquals(Resumable.End.WRONG, get());
        assertFalse(part.exists());
    }

    @Test
    public void waitsAndGivesUp() throws Exception {
        obstacle = "wifi";
        assertEquals(Resumable.End.DONE, get());
        assertEquals("wifi", states.get(0));
        Files.write(part.toPath(), new byte[0]);
        refuse = 404;
        assertEquals(Resumable.End.GONE, get());
        asked.clear();
        refuse = 503;
        assertEquals(Resumable.End.GONE, get());
        assertEquals(Resumable.MOST_FAILURES, asked.size());
        wanted = false;
        assertEquals(Resumable.End.STOPPED, get());
    }
}
