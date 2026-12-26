package org.openysm.showcase.audio;

import java.nio.ByteBuffer;

/** Collects one complete short clip. A stopped or underestimated stream must never cache a prefix. */
public final class AudioCacheBuilder {
    private final AudioStreamCache.CachedAudioStreamProvider provider;
    private final AudioTrackData track;
    private ByteBuffer pcm;

    AudioCacheBuilder(AudioStreamCache.CachedAudioStreamProvider provider, AudioTrackData track, int capacity) {
        this.provider = provider;
        this.track = track;
        this.pcm = ByteBuffer.allocateDirect(capacity);
    }

    void appendAudio(ByteBuffer samples) {
        if (pcm == null) return;
        if (samples.remaining() > pcm.remaining()) {
            cancel();
        } else {
            pcm.put(samples.duplicate());
        }
    }

    void flushToCache() {
        finish(true);
    }

    void cancel() {
        finish(false);
    }

    private void finish(boolean complete) {
        if (pcm != null) {
            provider.finish(track, pcm, complete);
            pcm = null;
        }
    }
}
