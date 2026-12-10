import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import org.openysm.showcase.publication.LookProtocol;
import org.openysm.showcase.publication.LookProtocol.*;

/** Actual shipped LOOK body codecs, without Minecraft framing, a socket, or body packing. */
public class SplitTransportProbe {
    public static void main(String[] args) throws Exception {
        var sample = Files.readAllBytes(Path.of(args[0]));
        var input = MessageDigest.getInstance("SHA-256");
        var up = MessageDigest.getInstance("SHA-256");
        var down = MessageDigest.getInstance("SHA-256");
        int upBytes = 0, downBytes = 0, parts = 0;
        long id = 1;
        for (int offset = 0; offset < sample.length; offset += LookProtocol.CHUNK_BYTES) {
            var part = Arrays.copyOfRange(sample, offset, Math.min(sample.length, offset + LookProtocol.CHUNK_BYTES));
            var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
            try {
                ToServer.CODEC.encode(buffer, new ToServer(new UploadPart(id, offset, part)));
                upBytes += buffer.readableBytes();
                up.update(ByteBufUtil.getBytes(buffer));
                var upload = (UploadPart) ToServer.CODEC.decode(buffer).message();
                if (buffer.isReadable() || upload.intent() != id || upload.offset() != offset || !Arrays.equals(upload.bytes(), part)) {
                    throw new AssertionError("UploadPart round-trip mismatch");
                }
                buffer.clear();
                ToClient.CODEC.encode(buffer, new ToClient(new PullPart(id, offset, part)));
                downBytes += buffer.readableBytes();
                down.update(ByteBufUtil.getBytes(buffer));
                var pull = (PullPart) ToClient.CODEC.decode(buffer).message();
                if (buffer.isReadable() || pull.id() != id || pull.offset() != offset || !Arrays.equals(pull.bytes(), part)) {
                    throw new AssertionError("PullPart round-trip mismatch");
                }
            } finally {
                buffer.release();
            }
            parts++;
        }
        var hex = HexFormat.of();
        System.out.printf("{\"look_version\":%d,\"chunk_limit\":%d,\"content_bytes\":%d,\"parts\":%d,"
                + "\"upload_codec_bytes\":%d,\"pull_codec_bytes\":%d,\"content_sha256\":\"%s\","
                + "\"upload_sha256\":\"%s\",\"pull_sha256\":\"%s\",\"upload_channel\":\"%s\",\"pull_channel\":\"%s\"}%n",
                LookProtocol.VERSION, LookProtocol.CHUNK_BYTES, sample.length, parts, upBytes, downBytes,
                hex.formatHex(input.digest(sample)), hex.formatHex(up.digest()), hex.formatHex(down.digest()),
                ToServer.TYPE.id(), ToClient.TYPE.id());
    }
}
