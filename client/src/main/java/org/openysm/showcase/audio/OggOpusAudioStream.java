package org.openysm.showcase.audio;

import org.openysm.showcase.OpenYsmShowcase;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.PooledByteBufAllocator;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.BufferUtils;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.UnsupportedAudioFileException;
import java.io.IOException;
import java.nio.ByteBuffer;

public class OggOpusAudioStream implements IAudioStreamSupport {

    private static final ByteBuffer EMPTY_BUFFER = BufferUtils.createByteBuffer(0);

    public static final int SAMPLE_RATE = 48_000;
    private static final AudioFormat AUDIO_FORMAT = new AudioFormat(SAMPLE_RATE, 16, 1, true, false);

    @Nullable
    private final AudioCacheBuilder cacheBuilder;

    private volatile boolean closed;

    private boolean endOfStream;

    private final NativeAudioDecoder decoder;

    private final ByteBuf outputBuffer;

    public OggOpusAudioStream(ByteBuffer data, @Nullable AudioCacheBuilder cacheBuilder) throws UnsupportedAudioFileException {
        this.cacheBuilder = cacheBuilder;
        this.decoder = ObjectPool.acquire();
        boolean opened = false;
        try {
            if (!decoder.openStream(data)) throw new UnsupportedAudioFileException("Could not open model Opus track");
            this.outputBuffer = PooledByteBufAllocator.DEFAULT.directBuffer(0);
            opened = true;
        } finally {
            if (!opened) ObjectPool.release(decoder);
        }
    }

    @NotNull
    public synchronized ByteBuffer read(int requestedBytes) throws IOException {
        if (requestedBytes < 2 || endOfStream || closed) return EMPTY_BUFFER;
        if (outputBuffer.capacity() < requestedBytes) outputBuffer.capacity(requestedBytes);
        ByteBuffer output = outputBuffer.nioBuffer(0, requestedBytes);
        int decoded = decoder.decodeFrame(output);
        if (decoded <= 0) {
            if (cacheBuilder != null) {
                if (decoded == 0) cacheBuilder.flushToCache();
                else cacheBuilder.cancel();
            }
            if (decoded < 0) OpenYsmShowcase.LOGGER.error("Decoder error: {}", decoded);
            endOfStream = true;
            return EMPTY_BUFFER;
        }
        output.flip();
        if (cacheBuilder != null) cacheBuilder.appendAudio(output);
        return output;
    }

    @NotNull
    public AudioFormat getFormat() {
        return AUDIO_FORMAT;
    }

    public synchronized void close() throws IOException {
        if (!this.closed) {
            this.closed = true;
            if (this.cacheBuilder != null) this.cacheBuilder.cancel();
            this.outputBuffer.release();
            ObjectPool.release(this.decoder);
        }
    }

    @Override
    public boolean isClosed() {
        return this.closed;
    }
}
