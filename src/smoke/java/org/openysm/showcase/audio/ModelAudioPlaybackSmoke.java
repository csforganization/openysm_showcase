package org.openysm.showcase.audio;

import org.openysm.showcase.resource.YSMClientMapper;
import org.openysm.showcase.resource.pojo.RawYsmModel;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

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
            }
        } finally {
            sound.data = original;
        }
        System.out.println("Opus first play and cached replay at 48 kHz (" + (published ? "LOOK observer" : "local") + ").");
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
