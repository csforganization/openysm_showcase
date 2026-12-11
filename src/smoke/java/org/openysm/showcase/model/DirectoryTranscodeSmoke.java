package org.openysm.showcase.model;

import org.openysm.showcase.internal.security.YsmCrypt;

import java.util.Arrays;
import java.util.Random;

public final class DirectoryTranscodeSmoke {
    public static void main(String[] args) throws Exception {
        var random = new Random(20261211L);
        byte[] serverKey = new byte[56];
        byte[] clientKey = new byte[56];
        random.nextBytes(serverKey);
        random.nextBytes(clientKey);
        long[] hashes = YsmCrypt.calculateModelHashes("directory-transcode-fixture", serverKey);
        for (int size : new int[] {1, 4097, 5_309_881}) {
            byte[] clear = new byte[size];
            random.nextBytes(clear);
            byte[] server = YsmCrypt.encryptServerCache(clear, serverKey, hashes[0], hashes[1]);
            byte[] original = server.clone();
            var same = YsmCrypt.transcodeServerDataToClientCache(server, serverKey, serverKey, hashes[0], hashes[1]);
            require(Arrays.equals(original, same), "Same-key transcode changed header, payload or checksum");
            var client = YsmCrypt.transcodeServerDataToClientCache(server, serverKey, clientKey, hashes[0], hashes[1]);
            require(Arrays.equals(server, original), "Transcoding changed the caller's encrypted buffer");
            require(client.length == server.length && YsmCrypt.verifyServerCache(client, hashes[0], hashes[1]),
                    "Transcoded cache changed length or failed verification");
            if (size > 1) requireOutputLimit(() -> YsmCrypt.readInPlace(client.clone(), clientKey, size - 1));
            var payload = YsmCrypt.readInPlace(client, clientKey, size);
            require(payload.formatVersion() == 32 && Arrays.equals(payload.data(), clear), "Transcoded cache did not decode exactly");
        }
        checkStreamingLimit();
        System.out.println("Directory transcode passed: byte parity, key changes and known/streaming output limits");
    }

    private static void checkStreamingLimit() throws Exception {
        byte[] clear = new byte[160_013];
        new Random(13).nextBytes(clear);
        var bytes = new java.io.ByteArrayOutputStream();
        try (var stream = new com.github.luben.zstd.ZstdOutputStreamNoFinalizer(bytes)) {
            stream.write(clear);
        }
        byte[] frame = bytes.toByteArray();
        var decoder = new org.openysm.showcase.internal.zstd.ZstdDecompressor();
        require(decoder.getDecompressedSize(frame, 0, frame.length) < 0, "Fixture must exercise the streaming path");
        requireOutputLimit(() -> org.openysm.showcase.internal.zstd.ZstdUtil.decompress(frame, 0, frame.length, clear.length - 1));
        require(Arrays.equals(clear, org.openysm.showcase.internal.zstd.ZstdUtil.decompress(frame, 0, frame.length, clear.length)),
                "Streaming output at the exact limit must decode completely");
    }

    @FunctionalInterface
    private interface Decode { void run() throws Exception; }

    private static void requireOutputLimit(Decode decode) throws Exception {
        try {
            decode.run();
        } catch (org.openysm.showcase.internal.zstd.MalformedInputException rejected) {
            require(rejected.getMessage().contains("Zstd output exceeds limit"), "Valid fixture failed for an unrelated reason");
            return;
        }
        throw new AssertionError("Decode exceeded its configured output limit");
    }

    private static void require(boolean condition, String detail) {
        if (!condition) throw new AssertionError(detail);
    }
}
