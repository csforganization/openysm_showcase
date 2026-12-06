package org.openysm.showcase.publication;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/** Bounds the input to the observer's streaming audio reader before it assembles packets. */
final class LookPackageOgg {
    private static final int PAGE_HEADER_BYTES = 27;
    private static final int MAX_PACKET_BYTES = 256 * 1024;
    private static final int MAX_PACKET_PAGES = 32;
    private static final int MAX_PAGES = 16_384;
    private static final int MAX_SECONDS = 30 * 60;
    private static final int[] CRC_TABLE = crcTable();
    private static final byte[] OPUS_HEAD = "OpusHead".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] VORBIS_HEAD = "\1vorbis".getBytes(StandardCharsets.US_ASCII);

    private LookPackageOgg() {}

    static void check(byte[] data) throws IOException {
        ByteBuffer bytes = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        int cursor = 0;
        int serial = 0;
        int nextSequence = 0;
        int pages = 0;
        int packetBytes = 0;
        int packetPages = 0;
        long maxGranule = 0;
        boolean active = false;
        while (cursor < data.length) {
            if (++pages > MAX_PAGES || data.length - cursor < PAGE_HEADER_BYTES || bytes.getInt(cursor) != 0x5367674f) {
                throw invalid();
            }
            int flags = bytes.get(cursor + 5) & 0xff;
            if (bytes.get(cursor + 4) != 0 || (flags & ~7) != 0 || ((flags & 1) != 0) != (packetPages != 0)) throw invalid();
            int pageSerial = bytes.getInt(cursor + 14);
            int sequence = bytes.getInt(cursor + 18);
            if ((flags & 2) != 0) {
                if (active) throw invalid(); // chained audio is allowed, multiplexed streams are not
                active = true;
                serial = pageSerial;
                nextSequence = sequence;
            }
            if (!active || pageSerial != serial || sequence != nextSequence++) throw invalid();
            int laces = bytes.get(cursor + 26) & 0xff;
            int lacingStart = cursor + PAGE_HEADER_BYTES;
            if (laces == 0 || laces > data.length - lacingStart) throw invalid();
            int body = lacingStart + laces;
            int pageEnd = body;
            for (int i = 0; i < laces; i++) pageEnd += bytes.get(lacingStart + i) & 0xff;
            if (pageEnd > data.length || bytes.getInt(cursor + 22) != checksum(data, cursor, pageEnd)) throw invalid();
            if ((flags & 2) != 0) {
                // Vorbis and Opus identification packets each finish on the starting page.
                int idBytes = bytes.get(lacingStart) & 0xff;
                if (idBytes == 255) throw invalid();
                maxGranule = (long) sampleRate(bytes, body, idBytes) * MAX_SECONDS;
            }
            long granule = bytes.getLong(cursor + 6);
            if (granule < -1 || granule > maxGranule) throw invalid();
            if (++packetPages > MAX_PACKET_PAGES) throw invalid();
            for (int i = 0; i < laces; i++) {
                int lace = bytes.get(lacingStart + i) & 0xff;
                packetBytes += lace;
                if (packetBytes > MAX_PACKET_BYTES) throw invalid();
                if (lace < 255) {
                    packetBytes = 0;
                    packetPages = i + 1 < laces ? 1 : 0;
                }
            }
            if ((flags & 4) != 0) {
                if (packetPages != 0) throw invalid();
                active = false;
            }
            cursor = pageEnd;
        }
        if (pages == 0 || active || packetPages != 0) throw invalid();
    }

    private static int sampleRate(ByteBuffer bytes, int position, int length) throws IOException {
        if (length >= 19 && matches(bytes, position, OPUS_HEAD)) {
            int channels = bytes.get(position + 9) & 0xff;
            long sourceRate = Integer.toUnsignedLong(bytes.getInt(position + 12));
            if ((bytes.get(position + 8) & 0xf0) != 0 || channels < 1 || channels > 2 || sourceRate > 384_000
                    || (bytes.get(position + 18) != 0 && length < 21 + channels)) throw invalid();
            // Opus permits zero for an unspecified encoder rate and always uses 48 kHz granules.
            return 48_000;
        }
        if (length >= 30 && matches(bytes, position, VORBIS_HEAD)) {
            int channels = bytes.get(position + 11) & 0xff;
            int rate = bytes.getInt(position + 12);
            int blocks = bytes.get(position + 28) & 0xff;
            int shortBlock = blocks & 0xf;
            int longBlock = blocks >>> 4;
            if (bytes.getInt(position + 7) != 0 || channels < 1 || channels > 2 || rate < 1 || rate > 384_000
                    || shortBlock < 6 || longBlock < shortBlock || longBlock > 13 || (bytes.get(position + 29) & 1) == 0) {
                throw invalid();
            }
            return rate;
        }
        throw invalid();
    }

    private static boolean matches(ByteBuffer bytes, int position, byte[] magic) {
        for (int i = 0; i < magic.length; i++) {
            if (bytes.get(position + i) != magic[i]) return false;
        }
        return true;
    }

    private static int checksum(byte[] data, int start, int end) {
        int value = 0;
        for (int i = start; i < end; i++) {
            int octet = i >= start + 22 && i < start + 26 ? 0 : data[i] & 0xff;
            value = value << 8 ^ CRC_TABLE[(value >>> 24) ^ octet];
        }
        return value;
    }

    private static int[] crcTable() {
        int[] values = new int[256];
        for (int i = 0; i < values.length; i++) {
            int value = i << 24;
            for (int bit = 0; bit < 8; bit++) {
                value = (value << 1) ^ (value < 0 ? 0x04c11db7 : 0);
            }
            values[i] = value;
        }
        return values;
    }

    private static IOException invalid() {
        return LookPackage.rejected(LookPackage.Problem.AUDIO, "invalid or out-of-bounds Ogg stream");
    }
}
