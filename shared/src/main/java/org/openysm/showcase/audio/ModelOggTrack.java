package org.openysm.showcase.audio;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/** Bounds the input to the observer's streaming audio reader before it assembles packets. */
public final class ModelOggTrack {
    private static final int PAGE_HEADER_BYTES = 27;
    private static final int MAX_PACKET_BYTES = 256 * 1024;
    private static final int MAX_PACKET_PAGES = 32;
    private static final int MAX_PAGES = 16_384;
    private static final int MAX_SECONDS = 30 * 60;
    private static final int OPUS_RATE = 48_000;
    private static final int[] CRC_TABLE = crcTable();
    private static final byte[] OPUS_HEAD = "OpusHead".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] OPUS_TAGS = "OpusTags".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] VORBIS_HEAD = "\1vorbis".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] THEORA_HEAD = "\u0080theora".getBytes(StandardCharsets.ISO_8859_1);

    private ModelOggTrack() {}

    public static void check(byte[] data) throws IOException {
        check(data, 0, true);
    }

    /**
     * Some source sounds contain one Theora stream interleaved with the audio. Keep only the
     * audio pages, including their original sequence numbers, granules and checksums. This is
     * a source conversion, never a relaxation of the LOOK reader or the MXC Opus contract.
     */
    public static byte[] audioOnly(byte[] data) throws IOException {
        // Both identification packets must occupy their own start page. Ordinary sounds
        // return the original array without parsing packets or allocating a second buffer.
        if (data.length < 28 || data[5] != 2 || data[26] != 1) return data;
        int second = 28 + (data[27] & 0xff);
        if (data.length - second < 28 || data[second + 5] != 2 || data[second + 26] != 1) return data;
        ByteBuffer bytes = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        boolean firstVideo = theora(bytes, 0);
        if (firstVideo == theora(bytes, second)) return data;
        int video = bytes.getInt((firstVideo ? 0 : second) + 14);
        int audio = bytes.getInt((firstVideo ? second : 0) + 14);
        if (video == audio) throw invalid();

        int pages = 0, videoSequence = 0, audioBytes = 0;
        boolean continued = false, ended = false;
        for (int start = 0, end; start < data.length; start = end) {
            if (++pages > MAX_PAGES) throw invalid();
            end = pageEnd(bytes, start);
            int serial = bytes.getInt(start + 14);
            int flags = bytes.get(start + 5) & 0xff;
            if ((flags & 2) != 0 && start > second) throw invalid();
            if (serial == audio) {
                audioBytes += end - start;
            } else {
                if (serial != video || ended || bytes.getInt(start + 18) != videoSequence++
                        || ((flags & 1) != 0) != continued
                        || bytes.getInt(start + 22) != checksum(data, start, end)) throw invalid();
                continued = bytes.get(start + 26 + (bytes.get(start + 26) & 0xff)) == (byte) 255;
                ended = (flags & 4) != 0;
            }
        }
        if (!ended || continued) throw invalid();
        byte[] result = new byte[audioBytes];
        int offset = 0;
        for (int start = 0, end; start < data.length; start = end) {
            end = pageEnd(bytes, start);
            if (bytes.getInt(start + 14) == audio) {
                System.arraycopy(data, start, result, offset, end - start);
                offset += end - start;
            }
        }
        check(result);
        return result;
    }

    private static boolean theora(ByteBuffer bytes, int start) {
        return bytes.get(start + 27) == 42 && bytes.limit() - start >= 70 && matches(bytes, start + 28, THEORA_HEAD);
    }

    private static int pageEnd(ByteBuffer bytes, int start) throws IOException {
        if (bytes.limit() - start < PAGE_HEADER_BYTES || bytes.getInt(start) != 0x5367674f
                || bytes.get(start + 4) != 0 || (bytes.get(start + 5) & ~7) != 0) throw invalid();
        int laces = bytes.get(start + 26) & 0xff;
        int table = start + PAGE_HEADER_BYTES;
        if (laces == 0 || laces > bytes.limit() - table) throw invalid();
        int body = table + laces;
        int size = 0;
        for (int i = table; i < body; i++) size += bytes.get(i) & 0xff;
        if (size > bytes.limit() - body) throw invalid();
        return body + size;
    }

    /** Checks an MXC Opus track against its declared per-channel PCM frames at 48 kHz. */
    public static void validateOpus(byte[] data, long pcmFrames) throws IOException {
        if (pcmFrames <= 0 || pcmFrames > (long) OPUS_RATE * MAX_SECONDS) throw invalid();
        check(data, pcmFrames, false);
    }

    private static void check(byte[] data, long pcmFrames, boolean extendedVorbis) throws IOException {
        boolean mxcOpus = pcmFrames > 0;
        ByteBuffer bytes = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        int cursor = 0;
        int serial = 0;
        int nextSequence = 0;
        int pages = 0;
        int packetBytes = 0;
        int packetPages = 0;
        int headerPackets = 0;
        int preSkip = 0;
        long maxGranule = 0;
        long lastGranule = 0;
        boolean active = false;
        while (cursor < data.length) {
            if (++pages > MAX_PAGES) throw invalid();
            int pageEnd = pageEnd(bytes, cursor);
            int flags = bytes.get(cursor + 5) & 0xff;
            if (((flags & 1) != 0) != (packetPages != 0)) throw invalid();
            int pageSerial = bytes.getInt(cursor + 14);
            int sequence = bytes.getInt(cursor + 18);
            if ((flags & 2) != 0) {
                if (active || (mxcOpus && (pages != 1 || sequence != 0))) throw invalid();
                active = true;
                serial = pageSerial;
                nextSequence = sequence;
            }
            if (!active || pageSerial != serial || sequence != nextSequence++) throw invalid();
            int laces = bytes.get(cursor + 26) & 0xff;
            int lacingStart = cursor + PAGE_HEADER_BYTES;
            int body = lacingStart + laces;
            if (bytes.getInt(cursor + 22) != checksum(data, cursor, pageEnd)) throw invalid();
            long granule = bytes.getLong(cursor + 6);
            if ((flags & 2) != 0) {
                // Vorbis and Opus identification packets each finish on the starting page.
                int idBytes = bytes.get(lacingStart) & 0xff;
                if (idBytes == 255) throw invalid();
                int rate = sampleRate(bytes, body, idBytes);
                maxGranule = (long) rate * MAX_SECONDS;
                // A low-rate Vorbis track can run longer without exceeding the decoded sample
                // count of a 30-minute 16 kHz track. Keep a hard one-hour ceiling even at 8 kHz.
                if (extendedVorbis && rate < 16_000) {
                    maxGranule = Math.min(16_000L * MAX_SECONDS, (long) rate * 3600);
                }
                if (mxcOpus) {
                    if (idBytes != 19 || !matches(bytes, body, OPUS_HEAD) || bytes.get(body + 18) != 0
                            || laces != 1 || flags != 2 || granule != 0) throw invalid();
                    preSkip = Short.toUnsignedInt(bytes.getShort(body + 10));
                    maxGranule += preSkip;
                }
            }
            if (granule < -1 || granule > maxGranule) throw invalid();
            if (mxcOpus && granule >= 0) {
                if (granule < lastGranule) throw invalid();
                lastGranule = granule;
            }
            if (++packetPages > MAX_PACKET_PAGES) throw invalid();
            for (int i = 0; i < laces; i++) {
                int lace = bytes.get(lacingStart + i) & 0xff;
                if (mxcOpus && headerPackets == 1 && packetBytes == 0
                        && (lace < OPUS_TAGS.length || !matches(bytes, body, OPUS_TAGS))) throw invalid();
                packetBytes += lace;
                body += lace;
                if (packetBytes > MAX_PACKET_BYTES) throw invalid();
                if (lace < 255) {
                    if (mxcOpus) {
                        if (headerPackets >= 2 && packetBytes == 0) throw invalid();
                        if (headerPackets < 3) headerPackets++;
                    }
                    packetBytes = 0;
                    packetPages = i + 1 < laces ? 1 : 0;
                }
            }
            if ((flags & 4) != 0) {
                if (packetPages != 0) throw invalid();
                if (mxcOpus && (headerPackets < 3 || granule - preSkip != pcmFrames)) {
                    throw new IOException("MXC Opus terminal granule does not match the declared PCM frames");
                }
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
        return new IOException("Invalid or out-of-bounds model Ogg stream");
    }
}
