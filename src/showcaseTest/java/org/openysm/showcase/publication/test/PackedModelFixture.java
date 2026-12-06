package org.openysm.showcase.publication.test;

import io.netty.buffer.Unpooled;
import java.nio.file.Files;
import java.nio.file.Path;
import org.openysm.showcase.internal.security.YSMByteBuf;
import org.openysm.showcase.internal.security.YsmCrypt;
import org.openysm.showcase.resource.YSMBinarySerializer;
import org.openysm.showcase.resource.YSMFolderDeserializer;

/** Builds a synthetic modern .ysm suitable for copying into custom without a mod-owned world. */
public final class PackedModelFixture {
    public static void main(String[] args) throws Exception {
        Path output = Path.of(args[1]);
        try (var source = new YSMFolderDeserializer(Path.of(args[0]));
             var binary = YSMBinarySerializer.serialize(source.deserialize(), 32, false);
             var export = new YSMByteBuf(Unpooled.buffer())) {
            export.writeDword(32);
            export.getRawBuf().writeBytes(binary.getRawBuf());
            export.writeVarInt(32);
            export.writeVarInt(1);
            export.writeString("0011223344556677");
            export.writeVarLong(1L);
            export.writeString("Synthetic standalone import fixture");
            export.writeVarInt(0);
            byte[] data = new byte[export.getRawBuf().readableBytes()];
            export.getRawBuf().readBytes(data);
            Files.write(output, YsmCrypt.encryptYsmFile(data));
        }
    }
}
