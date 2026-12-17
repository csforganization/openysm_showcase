package org.openysm.showcase.resource.mxc;

import org.openysm.showcase.audio.ModelAudioPlaybackSmoke;
import org.openysm.showcase.audio.NativeAudioDecoder;
import org.openysm.showcase.geckolib3.core.molang.util.StringPool;
import org.openysm.showcase.publication.LookPackage;
import org.openysm.showcase.resource.YSMClientMapper;
import org.openysm.showcase.resource.MxcAuthorAvatarSmoke;
import org.openysm.showcase.resource.YSMBinaryDeserializer;
import org.openysm.showcase.resource.YSMBinarySerializer;
import org.openysm.showcase.resource.pojo.RawYsmModel;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Objects;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** The CC0 fixture was produced by the official 3.0 snapshot's writer from a synthetic model. */
public final class MxcImportSmoke {
    private static final int PACKED_LIMIT = 8 << 20;
    private static final int UNPACKED_LIMIT = 32 << 20;
    private static final String FIXTURE_TEXTURE = "§aSurface";

    private MxcImportSmoke() {}

    private static void checkFrames() throws IOException {
        // Independent raw single-segment frames around a skippable frame, with a nonzero source offset.
        byte[] data = java.util.HexFormat.of().parseHex("ff28b52ffd200109000041502a4d18010000000028b52ffd200109000042");
        check(Arrays.equals(MxcContainer.decodeZstd(data, 1, data.length - 1, 2), new byte[]{65, 66}), "multi-frame MXC");
        rejectFrame(data, 1, data.length - 2, 2);
        rejectFrame(data, 1, data.length - 1, 1);
        rejectFrame(data, 1, data.length - 1, 3);
        rejectFrame(data, 11, 9, 0);
        data[24] |= 1;
        rejectFrame(data, 1, data.length - 1, 2);
    }

    private static void rejectFrame(byte[] data, int offset, int length, int expected) {
        try {
            MxcContainer.decodeZstd(data, offset, length, expected);
            throw new AssertionError("Invalid MXC frame accepted");
        } catch (IOException rejected) {
            // Reject truncated data, bad output bounds and dictionary metadata on later frames.
        }
    }

    public static void main(String[] args) throws Exception {
        checkFrames();
        MxcPortableProgramSmoke.main(args);
        var mixed = MxcProto.parse(java.util.HexFormat.of().parseHex("0d0000803f0a04000000400d000040401003120204051006"));
        check(Arrays.equals(mixed.floats(1, 3), new float[]{1, 2, 3}), "mixed protobuf float encodings");
        check(Arrays.equals(mixed.integers(2, 4), new int[]{3, 4, 5, 6}), "mixed protobuf integer encodings");
        Path directory = Files.createTempDirectory("openysm-mxc-smoke-");
        Path source = directory.resolve("fixture.mxc");
        Path zip = directory.resolve("group.zip");
        Path look = directory.resolve("appearance.pack");
        try {
            byte[] fixture;
            try (var stream = Objects.requireNonNull(MxcImportSmoke.class.getResourceAsStream("/mxc/showcase-actions.mxc"))) {
                fixture = stream.readAllBytes();
            }
            Files.write(source, fixture);
            RawYsmModel imported = MxcModelImporter.read(source);
            checkImported(imported);
            check(MxcContainer.open(source).modelId().equals("fixture/interop@1.0.0"), "manifest identity");
            check(imported.properties.defaultTexture.equals(FIXTURE_TEXTURE), "authored default texture");
            check(imported.properties.backgroundImages.size() == 1, "GUI image");
            checkOpus(imported);
            ModelAudioPlaybackSmoke.checkOpusRates(imported, false);

            try (var binary = YSMBinarySerializer.serialize(imported, 32, true);
                 var reader = new YSMBinaryDeserializer(binary.toArray(), 32)) {
                RawYsmModel cached = reader.deserializeKeepOpen();
                checkImported(cached);
                MxcAuthorAvatarSmoke.checkFixture(imported, cached);
                var descriptor = LookPackage.pack(cached, look, PACKED_LIMIT, UNPACKED_LIMIT);
                check(descriptor.equals(LookPackage.validate(look, PACKED_LIMIT, UNPACKED_LIMIT)), "validated publication");
                try (var bytes = Files.newInputStream(look)) {
                    RawYsmModel observer = LookPackage.readExact(bytes, descriptor.packedBytes(), descriptor.unpackedBytes());
                    checkImported(observer);
                    checkOpus(observer);
                    observer.properties.sha256 = descriptor.sha256(); // Assigned by the transfer receiver before assembly.
                    ModelAudioPlaybackSmoke.checkOpusRates(observer, true);
                }
            }

            try (var output = new ZipOutputStream(Files.newOutputStream(zip))) {
                output.putNextEntry(new ZipEntry("group/fixture.MxC"));
                output.write(fixture);
            }
            try (var archive = java.nio.file.FileSystems.newFileSystem(zip)) {
                RawYsmModel archived = MxcModelImporter.read(archive.getPath("/group/fixture.MxC"));
                check(archived.properties.sha256.equals(imported.properties.sha256), "archive and direct model identity agree");
            }

            unnamedRoot(imported, look);
            Files.write(source, Arrays.copyOf(fixture, fixture.length - 1));
            assertRejected(source);
            fixture[fixture.length - 1] ^= 1;
            Files.write(source, fixture);
            assertRejected(source);
        } finally {
            Files.deleteIfExists(look);
            Files.deleteIfExists(zip);
            Files.deleteIfExists(source);
            Files.deleteIfExists(directory);
        }
        System.out.println("Official MXC fixture, local body, validated publication and archive checks passed.");
    }

    private static void unnamedRoot(RawYsmModel imported, Path look) throws Exception {
        var geometry = imported.mainEntity.mainModel;
        String parent = geometry.bones.getFirst().name;
        var unnamed = new RawYsmModel.RawBone();
        unnamed.name = ""; // Valid MXC name; optional parent is a distinct notion.
        geometry.bones.add(unnamed);
        var right = new RawYsmModel.RawBone();
        right.name = "RightHandLocator";
        geometry.bones.add(right);
        var left = new RawYsmModel.RawBone();
        left.name = "LeftHandLocator";
        left.parentName = parent;
        geometry.bones.add(left);
        checkLocatorPaths(imported, parent);
        try (var binary = YSMBinarySerializer.serialize(imported, 32, true);
             var reader = new YSMBinaryDeserializer(binary.toArray(), 32)) {
            var cached = reader.deserializeKeepOpen();
            cached.properties.sha256 = imported.properties.sha256;
            check(cached.mainEntity.mainModel.bones.get(1).name.isEmpty()
                          && cached.mainEntity.mainModel.bones.get(2).parentName.isEmpty(),
                    "format 32 retains the empty bone and uses an empty parent for an independent root");
            checkLocatorPaths(cached, parent);
            var descriptor = LookPackage.pack(cached, look, PACKED_LIMIT, UNPACKED_LIMIT);
            check(descriptor.equals(LookPackage.validate(look, PACKED_LIMIT, UNPACKED_LIMIT)), "unnamed bone validates");
            try (var input = Files.newInputStream(look)) {
                var received = LookPackage.readExact(input, descriptor.packedBytes(), descriptor.unpackedBytes());
                check(received.mainEntity.mainModel.bones.get(1).name.isEmpty(), "unnamed bone has not been renamed");
                received.properties.sha256 = descriptor.sha256();
                checkLocatorPaths(received, parent);
            }
        }
        System.out.println("MXC unnamed root: local, format-32 and public locators agree.");
    }

    private static void checkLocatorPaths(RawYsmModel model, String parent) {
        var mesh = YSMClientMapper.buildParsedBundle(model, "unnamed-root-fixture").getMainModelData().getModels().getFirst();
        check(Arrays.equals(mesh.rightHandIds.toIntArray(), new int[]{StringPool.getName("RightHandLocator")}),
                "an independent right locator must not descend from the unnamed bone");
        check(Arrays.equals(mesh.leftHandIds.toIntArray(), new int[]{StringPool.getName(parent), StringPool.getName("LeftHandLocator")}),
                "a named parent remains in the left locator path");
    }

    private static void checkImported(RawYsmModel model) {
        check(model.mainEntity.mainModel.bones.size() == 1 && model.mainEntity.armModel.bones.size() == 1, "main and arm");
        var texture = model.mainEntity.textures.get(FIXTURE_TEXTURE);
        check(texture != null && texture.subTextures.size() == 2 && texture.width == 64 && texture.height == 64, "surface and material layers");
        check(model.mainEntity.animationFiles.get("extra").animations.containsKey("parity_loop"), "authored animation slot");
        check(model.mainEntity.animationControllerFiles.size() == 1, "animation controller");
        check(model.vehicles.size() == 1 && model.projectiles.size() == 1, "vehicle and projectile");
        check(model.soundFiles.containsKey("fixture_pop") && model.functionFiles.size() == 3, "audio and functions");
        check(model.properties.extraAnimationButtons.getFirst().forms.size() == 3, "authored forms");
        check("自制兼容夹具".equals(model.languageFiles.get("zh_cn").data.get("metadata.name")), "localized name");
    }

    private static void checkOpus(RawYsmModel model) {
        byte[] track = model.soundFiles.get("fixture_pop").data;
        var input = ByteBuffer.allocateDirect(track.length).put(track).flip();
        var output = ByteBuffer.allocateDirect(4096);
        var decoder = new NativeAudioDecoder();
        try {
            check(decoder.openStream(input), "open Opus clip");
            int bytes = 0;
            while (bytes <= 19_200) {
                int read = decoder.decodeFrame(output.clear());
                check(read >= 0, "decode Opus clip");
                if (read == 0) break;
                bytes += read;
            }
            check(bytes == 19_200, "Opus pre-skip and end-trim yield 9,600 mono frames");
        } finally {
            decoder.destroy();
        }
    }

    private static void assertRejected(Path source) throws IOException {
        try {
            MxcModelImporter.read(source);
        } catch (IOException expected) {
            return;
        }
        throw new AssertionError("MXC source admitted with incomplete or corrupt content");
    }

    private static void check(boolean condition, String name) {
        if (!condition) throw new AssertionError("MXC import: " + name);
    }
}
