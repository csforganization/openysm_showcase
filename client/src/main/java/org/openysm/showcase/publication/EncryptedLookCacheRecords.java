package org.openysm.showcase.publication;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/** Versioned disk format for EncryptedLookCache. */
final class EncryptedLookCacheRecords {
    static final int RECORD_BYTES = 64 * 1024;
    static final int KEY_BYTES = 32;
    private static final int MAGIC = 0x454c4301; // ELC, storage version 1
    private static final int TAG_BYTES = 16;
    private static final int HEADER_BYTES = Integer.BYTES * 2 + Long.BYTES + KEY_BYTES;

    private final byte[] header;
    private final byte[] identity;
    private final SecretKeySpec fileKey;
    private final Cipher cipher;
    final int size;
    final long createdAt;

    private EncryptedLookCacheRecords(SecretKeySpec localKey, byte[] identity, byte[] header)
            throws IOException {
        this.header = header;
        this.identity = identity;
        ByteBuffer fields = ByteBuffer.wrap(header);
        if (fields.getInt() != MAGIC || (size = fields.getInt()) < 0) {
            throw new CorruptEntry("Invalid cache header");
        }
        createdAt = fields.getLong();
        try {
            // A random 256-bit salt gives each file an independent AES key. Its record counter
            // can then serve as the nonce, with record zero reserved for the authenticated header.
            Mac deriveKey = Mac.getInstance("HmacSHA256");
            deriveKey.init(localKey);
            deriveKey.update(header);
            fileKey = new SecretKeySpec(deriveKey.doFinal(), "AES");
            cipher = Cipher.getInstance("AES/GCM/NoPadding");
        } catch (GeneralSecurityException e) {
            throw new IOException("Cannot initialize cache encryption", e);
        }
    }

    static long diskSize(int size) {
        return (long) HEADER_BYTES + TAG_BYTES + size + ((size + RECORD_BYTES - 1L) / RECORD_BYTES) * TAG_BYTES;
    }

    static EncryptedLookCacheRecords create(FileChannel output, SecretKeySpec key, byte[] identity,
                                             int size, long now, byte[] salt) throws IOException {
        byte[] header = ByteBuffer.allocate(HEADER_BYTES)
                .putInt(MAGIC).putInt(size).putLong(now).put(salt).array();
        EncryptedLookCacheRecords records = new EncryptedLookCacheRecords(key, identity, header);
        writeFully(output, header);
        records.write(output, 0, new byte[0], 0);
        return records;
    }

    static EncryptedLookCacheRecords open(DataInputStream input, SecretKeySpec key, byte[] identity,
                                          long diskSize) throws IOException {
        byte[] header = new byte[HEADER_BYTES];
        readFully(input, header);
        EncryptedLookCacheRecords records = new EncryptedLookCacheRecords(key, identity, header);
        if (diskSize != diskSize(records.size)) {
            throw new CorruptEntry("Invalid cache file length");
        }
        records.read(input, 0, 0);
        return records;
    }

    void write(FileChannel output, int index, byte[] data, int length) throws IOException {
        writeFully(output, crypt(Cipher.ENCRYPT_MODE, index, data, length));
    }

    byte[] read(DataInputStream input, int index, int length) throws IOException {
        byte[] encrypted = new byte[length + TAG_BYTES];
        readFully(input, encrypted);
        return crypt(Cipher.DECRYPT_MODE, index, encrypted, encrypted.length);
    }

    private byte[] crypt(int mode, int index, byte[] data, int length) throws IOException {
        try {
            byte[] nonce = ByteBuffer.allocate(12).putLong(0).putInt(index).array();
            cipher.init(mode, fileKey, new GCMParameterSpec(TAG_BYTES * Byte.SIZE, nonce));
            cipher.updateAAD(header);
            cipher.updateAAD(identity);
            return cipher.doFinal(data, 0, length);
        } catch (javax.crypto.AEADBadTagException e) {
            throw new CorruptEntry("Cache record authentication failed", e);
        } catch (GeneralSecurityException e) {
            throw new IOException("Cache encryption failed", e);
        }
    }

    private static void readFully(DataInputStream input, byte[] data) throws IOException {
        try {
            input.readFully(data);
        } catch (EOFException e) {
            throw new CorruptEntry("Truncated cache record", e);
        }
    }

    static void writeFully(FileChannel output, byte[] bytes) throws IOException {
        ByteBuffer buffer = ByteBuffer.wrap(bytes);
        while (buffer.hasRemaining()) {
            output.write(buffer);
        }
    }

    static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    static final class CorruptEntry extends IOException {
        private static final long serialVersionUID = 1L;

        CorruptEntry(String message) {
            super(message);
        }

        CorruptEntry(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
