package com.sonder.fate_core.nearby;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.util.concurrent.CompletableFuture;
import org.junit.Test;

public class SecureChannelTest {
    private final PipedInputStream toHost = new PipedInputStream(200000), toCaller = new PipedInputStream(200000);
    private SecureChannel caller, host;

    private void open(InputStream hostIn) throws Exception {
        PipedOutputStream callerOut = new PipedOutputStream(toHost), hostOut = new PipedOutputStream(toCaller);
        CompletableFuture<SecureChannel> other = CompletableFuture.supplyAsync(() -> {
            try { return new SecureChannel(hostIn, hostOut, false); } catch (IOException e) { throw new RuntimeException(e); }
        });
        caller = new SecureChannel(toCaller, callerOut, true);
        host = other.get();
    }

    @Test public void bothSidesSeeTheSameCodeAndMessages() throws Exception {
        open(toHost);
        assertTrue(caller.code.matches("\\d{4}"));
        assertEquals(caller.code, host.code);
        for (int i = 0; i < 3; i++) {
            caller.send((byte) 2, ("Привет " + i).getBytes("UTF-8"));
            assertEquals("Привет " + i, new String(host.receive(), "UTF-8").substring(1));
        }
        host.send((byte) 1, new byte[0]);
        assertArrayEquals(new byte[] { 1 }, caller.receive());
    }

    @Test public void changedMessageIsRefused() throws Exception {
        boolean[] spoil = { false };
        open(new FilterInputStream(toHost) {
            @Override public int read(byte[] b, int off, int len) throws IOException {
                int n = super.read(b, off, len);
                if (spoil[0] && len > 8) b[off] ^= 1;
                return n;
            }
        });
        spoil[0] = true;
        caller.send((byte) 2, new byte[100]);
        assertThrows(IOException.class, host::receive);
    }

    @Test public void keyThatBreaksThePromiseIsRefused() throws Exception {
        ByteArrayOutputStream fake = new ByteArrayOutputStream();
        DataOutputStream data = new DataOutputStream(fake);
        data.writeInt(32); data.write(new byte[32]);
        data.writeInt(91); data.write(new byte[91]);
        assertThrows(IOException.class, () -> new SecureChannel(new ByteArrayInputStream(fake.toByteArray()), new ByteArrayOutputStream(), false));
    }

    @Test public void hugeFrameIsRefused() throws Exception {
        ByteArrayOutputStream fake = new ByteArrayOutputStream();
        new DataOutputStream(fake).writeInt(Integer.MAX_VALUE);
        assertThrows(IOException.class, () -> new SecureChannel(new ByteArrayInputStream(fake.toByteArray()), new ByteArrayOutputStream(), false));
    }
}
