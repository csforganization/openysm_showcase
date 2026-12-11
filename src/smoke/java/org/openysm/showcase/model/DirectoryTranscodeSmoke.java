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
            var payload = YsmCrypt.readInPlace(client, clientKey);
            require(payload.formatVersion() == 32 && Arrays.equals(payload.data(), clear), "Transcoded cache did not decode exactly");
        }
        System.out.println("Directory transcode passed: same-key byte parity and different-key round trips through 5 MiB");
    }

    private static void require(boolean condition, String detail) {
        if (!condition) throw new AssertionError(detail);
    }
}
