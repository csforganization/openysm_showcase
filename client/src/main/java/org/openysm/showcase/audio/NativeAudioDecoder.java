package org.openysm.showcase.audio;

import io.netty.buffer.ByteBufInputStream;
import io.netty.buffer.Unpooled;
import org.openysm.showcase.shaded.concentus.OpusDecoder;
import org.openysm.showcase.shaded.gagravarr.ogg.OggFile;
import org.openysm.showcase.shaded.gagravarr.ogg.OggPacket;
import org.openysm.showcase.shaded.gagravarr.ogg.OggPacketReader;
import org.openysm.showcase.shaded.gagravarr.opus.OpusAudioData;
import org.openysm.showcase.shaded.gagravarr.opus.OpusFile;
import org.openysm.showcase.shaded.gagravarr.opus.OpusPacketFactory;

import javax.sound.sampled.UnsupportedAudioFileException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;
import java.util.ArrayDeque;

public class NativeAudioDecoder {
    private static final int MAX_PACKET_FRAMES = 5_760;
    private static final int MAX_PAGE_PACKETS = 255;

    private final ArrayDeque<OggPacket> pagePackets = new ArrayDeque<>();
    private boolean inputSet = false;
    private int channels;
    private int streamId;
    private int preSkip;
    private long decodedFrames;
    private long lastGranule;
    private long granuleOrigin;
    private long frameLimit;
    private boolean endOfStream;
    private OggFile oggFile;
    private OggPacketReader packetReader;
    private OggPacket nextPacket;
    private OpusDecoder opusDecoder;
    private ByteBuffer opusPcmBuffer;
    private ShortBuffer opusPcmShortBuffer;
    private short[] decodePcmArray;

    public boolean openStream(ByteBuffer input) {
        if (!input.isDirect()) {
            throw new IllegalArgumentException("input is not direct buffer");
        }

        reset();
        try {
            this.oggFile = new OggFile(new ByteBufInputStream(Unpooled.wrappedBuffer(input.slice())));
            this.packetReader = oggFile.getPacketReader();
            var opusFile = new OpusFile(packetReader);
            var info = opusFile.getInfo();
            this.streamId = opusFile.getSid();
            this.channels = info.getNumChannels();
            if (this.channels != 1 && this.channels != 2) {
                throw new UnsupportedAudioFileException("Unsupported Opus channels: " + this.channels);
            }

            this.preSkip = info.getPreSkip();
            this.decodedFrames = 0;
            this.lastGranule = 0;
            this.granuleOrigin = -1;
            this.frameLimit = Long.MAX_VALUE;
            this.endOfStream = false;
            this.opusDecoder = new OpusDecoder(OggOpusAudioStream.SAMPLE_RATE, this.channels);
            this.opusDecoder.setGain((short) info.getOutputGain());
            this.decodePcmArray = new short[MAX_PACKET_FRAMES * this.channels];

            if (this.opusPcmBuffer == null || this.opusPcmBuffer.capacity() < this.decodePcmArray.length * 2) {
                this.opusPcmBuffer = ByteBuffer.allocateDirect(this.decodePcmArray.length * 2).order(ByteOrder.nativeOrder());
                this.opusPcmShortBuffer = this.opusPcmBuffer.asShortBuffer();
            }
            this.opusPcmBuffer.position(0);
            this.opusPcmBuffer.limit(0);

            this.inputSet = true;
            return true;

        } catch (Exception e) {
            destroyEngines();
            e.printStackTrace();
            return false;
        }
    }

    public int decodeFrame(ByteBuffer output) {
        if (!output.isDirect()) throw new IllegalArgumentException("output is not direct buffer");
        if (!inputSet || opusDecoder == null) return -1;

        try {
            output.order(ByteOrder.LITTLE_ENDIAN);
            int requestedMonoSamples = output.remaining() / 2;
            if (requestedMonoSamples <= 0) return 0;

            int monoSamplesGenerated = 0;

            while (output.remaining() >= 2) {
                if (opusPcmBuffer.hasRemaining()) {
                    if (this.channels == 2) {
                        while (opusPcmBuffer.remaining() >= 4 && output.remaining() >= 2) {
                            short left = opusPcmBuffer.getShort();
                            short right = opusPcmBuffer.getShort();
                            short mixed = (short) ((left + right) / 2);
                            output.putShort(mixed);
                            monoSamplesGenerated++;
                        }
                    } else {
                        while (opusPcmBuffer.hasRemaining() && output.remaining() >= 2) {
                            output.putShort(opusPcmBuffer.getShort());
                            monoSamplesGenerated++;
                        }
                    }
                    if (output.remaining() < 2) break;
                }

                if (pagePackets.isEmpty() && !readPage()) break;
                OggPacket packet = pagePackets.removeFirst();
                byte[] data = packet.getData();
                if (data.length == 0 || !(OpusPacketFactory.create(packet) instanceof OpusAudioData)) continue;

                try {
                    int packetFrames = opusDecoder.decode(data, 0, data.length, decodePcmArray, 0, MAX_PACKET_FRAMES, false);
                    if (packetFrames <= 0) continue;

                    int skip = (int) Math.clamp(preSkip - decodedFrames, 0, packetFrames);
                    int end = (int) Math.clamp(frameLimit - decodedFrames, 0, packetFrames);
                    decodedFrames += packetFrames;
                    if (end <= skip) continue;

                    int totalShorts = (end - skip) * channels;
                    opusPcmBuffer.clear();
                    opusPcmShortBuffer.clear();
                    opusPcmShortBuffer.put(decodePcmArray, skip * channels, totalShorts);
                    opusPcmBuffer.limit(totalShorts * 2);
                } catch (Exception ex) {
                    System.err.println("Opus decode error on valid payload: " + ex.getMessage());
                }
            }

            return monoSamplesGenerated * 2;

        } catch (Exception e) {
            e.printStackTrace();
            return -100;
        }
    }

    private boolean readPage() throws IOException {
        if (endOfStream) return false;

        // The first completed audio page can establish a nonzero granule origin.
        if (granuleOrigin < 0 && lastGranule > 0 && decodedFrames > 0) {
            granuleOrigin = Math.max(0, lastGranule - decodedFrames);
        }

        OggPacket packet = nextPacket != null ? nextPacket : packetReader.getNextPacketWithSid(streamId);
        if (packet == null) return false;
        nextPacket = null;
        int sequence = packet.getSequenceNumber();
        long granule = packet.getGranulePosition();

        // The reader exposes EOS on the last packet only, but cropping can span the page.
        while (true) {
            pagePackets.addLast(packet);
            if (packet.isEndOfStream()) {
                endOfStream = true;
                if (granule > 0 && granule >= lastGranule && granule >= preSkip) {
                    frameLimit = granule - Math.max(0, granuleOrigin);
                }
                break;
            }
            if (pagePackets.size() == MAX_PAGE_PACKETS) break;
            packet = packetReader.getNextPacketWithSid(streamId);
            if (packet == null) break;
            if (packet.getSequenceNumber() != sequence || packet.getGranulePosition() != granule) {
                nextPacket = packet;
                break;
            }
        }
        lastGranule = Math.max(lastGranule, granule);
        return true;
    }

    public void reset() {
        this.inputSet = false;
        destroyEngines();
    }

    public void destroy() {
        this.inputSet = false;
        destroyEngines();
    }

    private void destroyEngines() {
        try {
            if (this.oggFile != null) this.oggFile.close();
        } catch (IOException ex) {
            ex.printStackTrace();
        }
        this.opusDecoder = null;
        this.oggFile = null;
        this.packetReader = null;
        this.nextPacket = null;
        this.pagePackets.clear();

        if (this.opusPcmBuffer != null) {
            this.opusPcmBuffer.clear();
        }
    }
}