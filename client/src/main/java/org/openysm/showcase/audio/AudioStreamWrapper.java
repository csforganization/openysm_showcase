package org.openysm.showcase.audio;

import net.minecraft.client.sounds.AudioStream;
import org.jetbrains.annotations.NotNull;
import org.lwjgl.BufferUtils;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.UnsupportedAudioFileException;
import java.io.IOException;
import java.nio.ByteBuffer;

public class AudioStreamWrapper implements IAudioStreamSupport {

    private static final ByteBuffer EMPTY_BUFFER = BufferUtils.createByteBuffer(0);

    private final IAudioStreamFactory streamFactory;

    private final AudioFormat audioFormat;

    private AudioStream currentStream;

    private volatile boolean closed;

    public AudioStreamWrapper(IAudioStreamFactory streamFactory) throws UnsupportedAudioFileException, IOException {
        this.streamFactory = streamFactory;
        this.currentStream = streamFactory.openStream();
        this.audioFormat = this.currentStream.getFormat();
    }

    @NotNull
    public AudioFormat getFormat() {
        return this.audioFormat;
    }

    @NotNull
    public synchronized ByteBuffer read(int requestedBytes) throws IOException {
        if (closed || currentStream == null || requestedBytes < 2) return EMPTY_BUFFER;
        ByteBuffer chunk = currentStream.read(requestedBytes);
        if (chunk.hasRemaining()) return chunk;
        reset();
        try {
            currentStream = streamFactory.openStream();
            chunk = currentStream.read(requestedBytes);
            if (!chunk.hasRemaining()) reset();
            return chunk;
        } catch (UnsupportedAudioFileException | IOException e) {
            reset();
            return EMPTY_BUFFER;
        }
    }

    public synchronized void close() throws IOException {
        this.closed = true;
        reset();
    }

    @Override
    public boolean isClosed() {
        return this.closed;
    }

    private void reset() throws IOException {
        AudioStream previous = currentStream;
        currentStream = null;
        if (previous != null) previous.close();
    }
}
