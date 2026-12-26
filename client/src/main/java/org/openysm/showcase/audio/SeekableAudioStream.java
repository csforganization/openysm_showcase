package org.openysm.showcase.audio;

import org.jetbrains.annotations.NotNull;

import javax.sound.sampled.AudioFormat;
import java.nio.ByteBuffer;

/** Each replay has a private cursor over the shared mono PCM bytes. */
public final class SeekableAudioStream implements IAudioStreamSupport {
    private static final ByteBuffer EMPTY_BUFFER = ByteBuffer.allocateDirect(0);
    private final ByteBuffer data;
    private final AudioFormat format;
    private volatile boolean closed;

    SeekableAudioStream(ByteBuffer data, AudioFormat format) {
        this.data = data;
        this.format = format;
    }

    @Override
    public @NotNull AudioFormat getFormat() {
        return format;
    }

    @Override
    public @NotNull ByteBuffer read(int requestedBytes) {
        if (closed || requestedBytes < 2 || !data.hasRemaining()) return EMPTY_BUFFER;
        int count = Math.min(requestedBytes & ~1, data.remaining());
        ByteBuffer chunk = data.slice(data.position(), count);
        data.position(data.position() + count);
        return chunk;
    }

    @Override
    public void close() {
        closed = true;
    }

    @Override
    public boolean isClosed() {
        return closed;
    }
}
