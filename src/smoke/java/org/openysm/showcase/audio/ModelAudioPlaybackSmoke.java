package org.openysm.showcase.audio;

import org.openysm.showcase.resource.YSMClientMapper;
import org.openysm.showcase.resource.pojo.RawYsmModel;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import javax.sound.sampled.UnsupportedAudioFileException;

public final class ModelAudioPlaybackSmoke {
    private ModelAudioPlaybackSmoke() {}

    public static void checkOpusRates(RawYsmModel source, boolean published) throws Exception {
        var sound = source.soundFiles.get("fixture_pop");
        byte[] original = sound.data;
        try {
            for (int encoderRate : new int[]{24_000, 0, 48_000}) {
                sound.data = withOpusRateHint(original, encoderRate);
                ModelOggTrack.validateOpus(sound.data, 9_600);
                var bundle = published ? YSMClientMapper.buildPublishedBundle(source)
                        : YSMClientMapper.buildParsedBundle(source, "opus-rate-fixture");
                var track = bundle.getExtraResources().getAudioTracks().get("fixture_pop");
                require(track != null && track.getCodec() == AudioCodec.OPUS, "imported Opus track");
                var provider = new AudioStreamCache.CachedAudioStreamProvider();
                byte[] cold;
                try (var stream = provider.createAudioStream(track)) {
                    require(stream instanceof OggOpusAudioStream && stream.getFormat().getSampleRate() == 48_000,
                            "Opus streaming rate, hint=" + encoderRate);
                    cold = readPcm(stream);
                }
                try (var stream = provider.createAudioStream(track)) {
                    require(stream instanceof SeekableAudioStream && stream.getFormat().getSampleRate() == 48_000,
                            "Opus cached rate, hint=" + encoderRate);
                    require(cold.length == 19_200 && Arrays.equals(cold, readPcm(stream)), "same trimmed PCM cached");
                }
                if (encoderRate == 48_000 && !published) checkLifetimes(track, cold);
            }
        } finally {
            sound.data = original;
        }
        System.out.println("Opus first play and cached replay at 48 kHz (" + (published ? "LOOK observer" : "local") + ").");
    }

    private static void checkLifetimes(AudioTrackData track, byte[] pcm) throws Exception {
        var provider = new AudioStreamCache.CachedAudioStreamProvider();
        var opened = new ArrayList<IAudioStreamSupport>();
        try (var loop = new AudioStreamWrapper(() -> {
            var stream = provider.createAudioStream(track);
            opened.add(stream);
            return stream;
        })) {
            require(!loop.read(0).hasRemaining() && opened.size() == 1, "empty read must not restart the loop");
            for (int i = 0; i < 4; i++) {
                require(loop.read(32_768).remaining() == pcm.length, "one loop of the short clip");
                require(opened.size() == i + 1 && (i == 0 || opened.get(i - 1).isClosed()),
                        "loop closes previous stream before restarting");
            }
        }
        require(opened.stream().allMatch(IAudioStreamSupport::isClosed), "all loop sources closed");
        var output = OggOpusAudioStream.class.getDeclaredField("outputBuffer");
        output.setAccessible(true);
        require(((io.netty.buffer.ByteBuf) output.get(opened.getFirst())).refCnt() == 0, "Opus output released");
        try (var cached = provider.createAudioStream(track)) {
            require(cached instanceof SeekableAudioStream && cached.read(16).remaining() == 16,
                    "cached read follows the new request size");
            require(Arrays.equals(Arrays.copyOfRange(pcm, 16, pcm.length), readPcm(cached)), "cached seek remainder");
        }
        var shared = new AudioStreamCache.CachedAudioStreamProvider();
        try (var owner = shared.createAudioStream(track)) {
            require(owner.read(256).remaining() == 256, "partial read");
            try (var other = shared.createAudioStream(track)) {
                require(Arrays.equals(pcm, readPcm(other)), "overlapping stream plays in full");
            }
            try (var third = shared.createAudioStream(track)) {
                require(third instanceof OggOpusAudioStream, "only the original reader may commit a cache entry");
            }
        }
        try (var retry = shared.createAudioStream(track)) {
            require(retry instanceof OggOpusAudioStream && Arrays.equals(pcm, readPcm(retry)), "retry interrupted stream");
        }
        try (var replay = shared.createAudioStream(track)) {
            require(replay instanceof SeekableAudioStream && Arrays.equals(pcm, readPcm(replay)), "retry populated cache");
        }
        for (long duration : new long[]{0, 2, Long.MAX_VALUE}) {
            var shortEstimate = new AudioTrackData(track.getData(), 2, 48_000, duration);
            for (int i = 0; i < 2; i++) {
                try (var stream = shared.createAudioStream(shortEstimate)) {
                    require(Arrays.equals(pcm, readPcm(stream)), "wrong duration must not truncate cached replay");
                }
            }
        }
        var invalid = new AudioTrackData(track.getData(), 2, 0, 100);
        try (var ignored = shared.createAudioStream(invalid)) {
            throw new AssertionError("accepted a zero sample rate");
        } catch (UnsupportedAudioFileException expected) {
            // A bad sound must not fail the sound worker with an arithmetic error.
        }
        var bounded = new AudioStreamCache.CachedAudioStreamProvider();
        // Two declared clips would reserve 6 MiB. Neither the budget nor a cancelled reservation
        // should change the decoded bytes, and the next complete play should be cacheable again.
        var large = new AudioTrackData(track.getData(), 2, 384_000, 1_572_864);
        var next = new AudioTrackData(track.getData(), 2, 384_000, 1_572_864);
        try (var first = bounded.createAudioStream(large)) {
            require(first.read(128).remaining() == 128, "partial large clip");
            for (int i = 0; i < 2; i++) {
                try (var extra = bounded.createAudioStream(next)) {
                    require(extra instanceof OggOpusAudioStream && Arrays.equals(pcm, readPcm(extra)),
                            "over-budget sounds stream in full without entering cache");
                }
            }
        }
        try (var retry = bounded.createAudioStream(next)) {
            require(Arrays.equals(pcm, readPcm(retry)), "readmit after releasing the reservation");
        }
        try (var replay = bounded.createAudioStream(next)) {
            require(replay instanceof SeekableAudioStream && Arrays.equals(pcm, readPcm(replay)), "bounded cache retry");
        }
        System.out.println("Audio cache budget passed: excess streamed in full, reservation and pooled output released");
        System.out.println("Audio lifecycle passed: loop, partial close, concurrent playback, cache retry and bad durations");
    }

    private static byte[] withOpusRateHint(byte[] original, int rate) {
        byte[] fixture = original.clone();
        var page = ByteBuffer.wrap(fixture).order(ByteOrder.LITTLE_ENDIAN);
        require(page.get(26) == 1 && page.get(27) == 19, "identification packet on its own page");
        page.putInt(40, rate).putInt(22, 0);
        int crc = 0;
        for (int i = 0; i < 47; i++) {
            crc ^= (fixture[i] & 0xff) << 24;
            for (int bit = 0; bit < 8; bit++) crc = (crc << 1) ^ (crc < 0 ? 0x04c11db7 : 0);
        }
        page.putInt(22, crc);
        return fixture;
    }

    private static byte[] readPcm(IAudioStreamSupport stream) throws Exception {
        var out = new ByteArrayOutputStream();
        while (out.size() <= 19_200) {
            ByteBuffer pcm = stream.read(4096);
            if (!pcm.hasRemaining()) return out.toByteArray();
            byte[] chunk = new byte[pcm.remaining()];
            pcm.get(chunk);
            out.write(chunk);
        }
        throw new AssertionError("Opus emitted more than the declared PCM");
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
