package org.openysm.showcase.audio;

import org.openysm.showcase.client.model.ModelAssembly;
import com.mojang.blaze3d.systems.RenderSystem;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.UnsupportedAudioFileException;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;
import java.util.IdentityHashMap;
import java.util.WeakHashMap;

public final class AudioStreamCache {
    // Accessed only by the render thread. No asynchronous cleanup of a replaced provider.
    private static final WeakHashMap<ModelAssembly, WeakReference<CachedAudioStreamProvider>> providers = new WeakHashMap<>();

    private AudioStreamCache() {}

    public static IAudioStreamProvider getOrCreateProvider(ModelAssembly model) {
        RenderSystem.assertOnRenderThread();
        var ref = providers.get(model);
        var provider = ref == null ? null : ref.get();
        if (provider == null) {
            provider = new CachedAudioStreamProvider();
            providers.put(model, new WeakReference<>(provider));
        }
        return provider;
    }

    public static final class CachedAudioStreamProvider implements IAudioStreamProvider {
        // Includes clips that are still playing for the first time. Larger sets simply stream.
        static final int MAX_PCM_BYTES = 4 << 20;
        private final IdentityHashMap<AudioTrackData, CachedAudioEntry> entries = new IdentityHashMap<>();
        private int reservedBytes;

        CachedAudioStreamProvider() {}

        synchronized void finish(AudioTrackData track, ByteBuffer pcm, boolean complete) {
            if (complete && pcm.position() > 0) {
                entries.put(track, new CachedAudioEntry(pcm.flip(), new AudioFormat(track.getSampleRate(), 16, 1, true, false)));
            } else {
                entries.remove(track);
                reservedBytes -= pcm.capacity();
            }
        }

        @Override
        public IAudioStreamSupport createAudioStream(AudioTrackData track) throws UnsupportedAudioFileException, IOException {
            var data = track.getData();
            int rate = track.getSampleRate();
            if (data == null || rate <= 0) throw new UnsupportedAudioFileException("Missing audio or invalid sample rate");
            AudioCacheBuilder builder = null;
            synchronized (this) {
                var entry = entries.get(track);
                if (entry != null) return new SeekableAudioStream(entry.pcm.duplicate(), entry.format);

                long frames = track.getDuration();
                if (frames > 0 && frames < 5L * rate && frames <= (MAX_PCM_BYTES - reservedBytes) / 2
                        && !entries.containsKey(track)) {
                    int capacity = (int) frames * 2;
                    builder = new AudioCacheBuilder(this, track, capacity);
                    reservedBytes += capacity;
                    entries.put(track, null); // Only the first reader can populate this entry.
                }
            }
            boolean opened = false;
            try {
                IAudioStreamSupport stream = switch (track.getCodec()) {
                    case VORBIS -> new OggVorbisAudioStream(data.duplicate(), builder);
                    case OPUS -> new OggOpusAudioStream(data.duplicate(), builder);
                    default -> throw new UnsupportedAudioFileException();
                };
                opened = true;
                return stream;
            } finally {
                if (!opened && builder != null) builder.cancel();
            }
        }

        private record CachedAudioEntry(ByteBuffer pcm, AudioFormat format) {}
    }
}
