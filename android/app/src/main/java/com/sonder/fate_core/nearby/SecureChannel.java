package com.sonder.fate_core.nearby;

import java.io.Closeable;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Locale;
import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * An encrypted connection over a plain stream. Fresh P-256 keys per connection, AES-256-GCM with a counter per direction.
 * The caller first commits to its key, so a third phone in the middle cannot search for keys that give both people the same
 * four digits: comparing the code on both screens is what proves there is nobody in between.
 */
final class SecureChannel implements Closeable {
    static final int MAX_FRAME = 64 * 1024;
    private static final byte[] LABEL = "fate-table-1".getBytes(StandardCharsets.UTF_8);

    final String code;
    private final DataInputStream in;
    private final DataOutputStream out;
    private final SecretKeySpec sendKey, receiveKey;
    private long sent, received;

    SecureChannel(InputStream rawIn, OutputStream rawOut, boolean caller) throws IOException {
        in = new DataInputStream(rawIn);
        out = new DataOutputStream(rawOut);
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
            generator.initialize(new ECGenParameterSpec("secp256r1"));
            KeyPair own = generator.generateKeyPair();
            byte[] mine = own.getPublic().getEncoded(), theirs;
            if (caller) {
                write(hash(LABEL, mine));
                theirs = read(256);
                write(mine);
            } else {
                byte[] promise = read(32);
                write(mine);
                theirs = read(256);
                if (!MessageDigest.isEqual(promise, hash(LABEL, theirs))) throw new IOException("The other phone changed its key");
            }
            PublicKey peer = KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(theirs));
            KeyAgreement agreement = KeyAgreement.getInstance("ECDH");
            agreement.init(own.getPrivate());
            agreement.doPhase(peer, true);
            byte[] secret = mac(caller ? hash(LABEL, mine, theirs) : hash(LABEL, theirs, mine), agreement.generateSecret());
            SecretKeySpec fromCaller = new SecretKeySpec(mac(secret, "caller".getBytes(StandardCharsets.UTF_8)), "AES");
            SecretKeySpec fromHost = new SecretKeySpec(mac(secret, "host".getBytes(StandardCharsets.UTF_8)), "AES");
            sendKey = caller ? fromCaller : fromHost;
            receiveKey = caller ? fromHost : fromCaller;
            int digits = ByteBuffer.wrap(mac(secret, "code".getBytes(StandardCharsets.UTF_8))).getInt() & 0x7fffffff;
            code = String.format(Locale.ROOT, "%04d", digits % 10000);
        } catch (GeneralSecurityException | RuntimeException e) {
            throw new IOException("Handshake failed", e);
        }
    }

    synchronized void send(byte type, byte[] data) throws IOException {
        byte[] plain = new byte[data.length + 1];
        plain[0] = type;
        System.arraycopy(data, 0, plain, 1, data.length);
        try {
            write(crypt(Cipher.ENCRYPT_MODE, sendKey, sent++, plain));
        } catch (GeneralSecurityException e) {
            throw new IOException(e);
        }
    }

    /** The next message: its type in byte 0, then the data. Only one thread reads. */
    byte[] receive() throws IOException {
        try {
            byte[] plain = crypt(Cipher.DECRYPT_MODE, receiveKey, received++, read(MAX_FRAME));
            if (plain.length == 0) throw new IOException("Empty message");
            return plain;
        } catch (GeneralSecurityException e) {
            throw new IOException("Damaged or foreign message", e);
        }
    }

    @Override
    public void close() throws IOException {
        in.close();
        out.close();
    }

    private void write(byte[] frame) throws IOException {
        if (frame.length > MAX_FRAME) throw new IOException("Message too long");
        out.writeInt(frame.length);
        out.write(frame);
        out.flush();
    }

    private byte[] read(int limit) throws IOException {
        int length = in.readInt();
        if (length <= 0 || length > limit) throw new IOException("Bad message length");
        byte[] frame = new byte[length];
        in.readFully(frame);
        return frame;
    }

    private static byte[] crypt(int mode, SecretKeySpec key, long number, byte[] data) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, key, new GCMParameterSpec(128, ByteBuffer.allocate(12).putInt(0).putLong(number).array()));
        return cipher.doFinal(data);
    }

    private static byte[] mac(byte[] key, byte[] data) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(data);
    }

    private static byte[] hash(byte[]... parts) throws GeneralSecurityException {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        for (byte[] part : parts) digest.update(part);
        return digest.digest();
    }
}
