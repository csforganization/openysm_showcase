package org.openysm.showcase.resource;

import org.openysm.showcase.internal.legacy.AESUtil;
import org.openysm.showcase.internal.legacy.DeflateUtil;
import org.openysm.showcase.internal.legacy.YesModelUtils;
import org.openysm.showcase.resource.pojo.RawYsmModel;
import org.openysm.showcase.util.DigestUtil;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.crypto.spec.IvParameterSpec;
import javax.imageio.ImageIO;

/** Imports owned synthetic folder, ZIP, and in-memory models without Minecraft bootstrap. */
public final class ModelImportSmoke {
    private static final String GEOMETRY = """
            {"format_version":"1.12.0","minecraft:geometry":[
              {"description":{"identifier":"geometry.CaseModel","texture_width":2,"texture_height":2},
               "bones":[{"name":"CaseBone","cubes":[{"origin":[0,0,0],"size":[1,1,1],"uv":[0,0]}]}]}
            ]}
            """;
    private static final String ANIMATION = """
            {"format_version":"1.8.0","animations":{"idle":{"loop":true,"animation_length":1}}}
            """;
    private static final String CONTROLLER = """
            {"format_version":"1.10.0","animation_controllers":{"controller.animation.Case":{
              "initial_state":"default","states":{"default":{"animations":["idle"]}}
            }}}
            """;
    private static final byte[] SILENCE = Base64.getDecoder().decode(
            "T2dnUwACAAAAAAAAAABAcqAtAAAAAGnB3mIBE09wdXNIZWFkAQE4AYC7AAAAAABPZ2dTAAAAAAAAAAAAAEByoC0BAAAAGjrv2QE+"
                    + "T3B1c1RhZ3MNAAAATGF2ZjYzLjE2LjEwMAEAAAAdAAAAZW5jb2Rlcj1MYXZjNjMuMjQuMTAwIGxpYm9wdXNPZ2dTAAT4BAAAAAAA"
                    + "AEByoC0CAAAAbxwISQIDA/j//vj//g==");

    public static void main(String[] args) throws Exception {
        Path work = Files.createTempDirectory("openysm-model-import-smoke-").toRealPath();
        try {
            verifyLegacy(work);
            verifyModernForms();
            verifyLegacyEnvelopes();
            System.out.println("Legacy root, modern descriptor and .ysm v1/v2 containers passed");
            if (List.of(args).contains("baseline")) return;
            verifyPortableReferences(work);
            verifyLegacyDescriptorArrow();
            verifyDeclaredGlobalResources(work);
            verifyIncompleteAttachments();
            System.out.println("Portable references, authored global paths, and legacy descriptor arrow passed");
        } finally {
            try (var paths = Files.walk(work)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                    check(path.toAbsolutePath().normalize().startsWith(work), "fixture cleanup stays inside its directory");
                    Files.delete(path);
                }
            }
        }
    }

    private static void verifyLegacy(Path work) throws IOException {
        Map<String, byte[]> resources = new LinkedHashMap<>();
        resources.put("main.json", utf8(GEOMETRY));
        resources.put("arm.json", utf8(GEOMETRY));
        resources.put("arrow.json", utf8(GEOMETRY));
        resources.put("info.json", utf8("{\"name\":\"Legacy Test\",\"authors\":[\"CaseAuthor\"]}"));
        resources.put("skin.png", texture());
        resources.put("arrow.png", texture());
        resources.put("arrow.animation.json", utf8(ANIMATION));
        Path legacy = work.resolve("Legacy");
        writeDirectory(legacy, resources);
        RawYsmModel model = read(legacy);
        checkPlayer(model, "skin");
        check(model.metadata.name.equals("Legacy Test"), "legacy info.json");
        check(model.metadata.authors.getFirst().name.equals("CaseAuthor"), "legacy author");
        checkArrow(model, "legacy root arrow");
    }

    private static void verifyLegacyEnvelopes() throws Exception {
        Map<String, byte[]> original = descriptor("");
        RawYsmModel expected = read(original);
        for (int version = 1; version <= 2; version++) {
            var records = new ByteArrayOutputStream();
            var fixtureRandom = new Random(3589);
            try (var out = new DataOutputStream(records)) {
                for (var member : original.entrySet()) {
                    byte[] name = utf8(member.getKey());
                    if (version == 2) name = Base64.getEncoder().encode(name);
                    byte[] fileKey = new byte[16];
                    byte[] iv = new byte[16];
                    fixtureRandom.nextBytes(fileKey);
                    fixtureRandom.nextBytes(iv);
                    var parameter = new IvParameterSpec(iv);
                    byte[] packed = DeflateUtil.compressBytes(member.getValue());
                    byte[] contents = AESUtil.encrypt(AESUtil.getKey(fileKey), parameter, packed).toByteArray();
                    out.writeInt(name.length);
                    out.write(name);
                    out.writeInt(contents.length);
                    if (version == 2) {
                        byte[] envelopeKey = new byte[16];
                        new Random(ByteBuffer.wrap(DigestUtil.md5(contents)).getLong(8)).nextBytes(envelopeKey);
                        byte[] wrapped = AESUtil.encrypt(AESUtil.getKey(envelopeKey), parameter, fileKey).toByteArray();
                        out.writeInt(wrapped.length);
                        out.write(wrapped);
                    } else {
                        out.write(fileKey);
                    }
                    out.write(iv);
                    out.write(contents);
                }
            }
            byte[] members = records.toByteArray();
            byte[] archive = ByteBuffer.allocate(24 + members.length).putInt(YesModelUtils.HEAD).putInt(version)
                    .put(DigestUtil.md5(members)).put(members).array();
            check(YesModelUtils.getYsmCryptoVersion(archive) == version, "legacy container classified correctly");
            RawYsmModel recovered = read(YesModelUtils.input(archive));
            checkPlayer(recovered, "Case Skin");
            check(recovered.properties.sha256.equals(expected.properties.sha256), "legacy container preserves source resources");
        }
    }

    private static void verifyModernForms() throws IOException {
        Map<String, byte[]> resources = descriptor("""
                "projectiles": {"minecraft:arrow":{"model":"Models/Main.json","texture":"Textures/Case Skin.png"}},
                "vehicles": [{"match":["minecraft:boat","#minecraft:boats"],"model":"Models/Main.json",
                             "texture":{"uv":"Textures/Case Skin.png","specular":"Textures/Specular.png"}}]
                """);
        resources.put("lang/en_us.json", utf8("{\"metadata.name\":\"Default Locale\"}"));
        resources.put("functions/CaseFunction.molang", utf8("return 1;"));
        resources.put("sounds/CaseSound.OGG", SILENCE);
        resources.put("sounds/OpusTrack.opus", SILENCE);
        resources.put("sounds/Custom.track", SILENCE);
        resources.put("sounds/README.txt", utf8("original model notes"));
        RawYsmModel model = read(resources);
        checkPlayer(model, "Case Skin");
        check(model.mainEntity.animationFiles.isEmpty(), "optional animation omitted");
        check(model.mainEntity.textures.get("Case Skin").subTextures.size() == 1, "main PBR subtexture");
        check(model.vehicles.getFirst().matchIds[1].equals("#minecraft:boats"), "modern array match ID and tag");
        check(model.vehicles.getFirst().textures.values().iterator().next().subTextures.size() == 1, "subentity PBR");
        checkArrow(model, "older keyed projectile syntax");
        check(model.languageFiles.containsKey("en_us") && model.functionFiles.containsKey("CaseFunction")
                && model.soundFiles.keySet().equals(java.util.Set.of("CaseSound", "OpusTrack", "Custom")), "default global resource directories and Ogg formats");
    }

    private static void verifyIncompleteAttachments() throws Exception {
        Map<String, byte[]> resources = descriptor("\"projectiles\":{"
                + "\"minecraft:arrow\":{\"model\":\"Models/Main.json\",\"texture\":\"Textures/Case Skin.png\"},"
                + "\"minecraft:trident\":{\"model\":\"Models/Main.json\",\"texture\":\"missing.png\"}},"
                + "\"vehicles\":[{\"match\":\"minecraft:pig\",\"texture\":\"Textures/Case Skin.png\"}]");
        RawYsmModel model = read(resources);
        checkPlayer(model, "Case Skin");
        checkArrow(model, "valid attachment survives incomplete siblings");
        check(model.vehicles.isEmpty(), "attachment without geometry is skipped");
        try (var cache = YSMBinarySerializer.serialize(model, 32, false);
             var reader = new YSMBinaryDeserializer(cache.toArray(), 32)) {
            checkArrow(reader.deserializeKeepOpen(), "complete attachment remains in model cache");
        }
    }

    private static void verifyPortableReferences(Path work) throws IOException {
        Map<String, byte[]> resources = descriptor("");
        String descriptor = new String(resources.get("ysm.json"), StandardCharsets.UTF_8);
        descriptor = descriptor.replace("Models/Main.json", "./Empty/../Models/Main.json")
                .replace("Models/", "Models\\\\")
                .replace("Textures/", "Textures\\\\")
                .replace("Controllers/", "Controllers\\\\");
        resources.put("ysm.json", utf8(descriptor));
        Path directory = work.resolve("Portable!");
        writeDirectory(directory, resources);
        RawYsmModel disk = read(directory);
        checkPlayer(disk, "Case Skin");
        check(disk.mainEntity.animationControllerFiles.getFirst().name.equals("Case.controller"), "controller basename casing");
        check(disk.mainEntity.textures.get("Case Skin").subTextures.size() == 1, "portable normal map path");
        var windowsPaths = new LinkedHashMap<String, byte[]>();
        resources.forEach((key, bytes) -> windowsPaths.put(".\\" + key.replace('/', '\\'), bytes));
        RawYsmModel memory = read(windowsPaths);
        checkPlayer(memory, "Case Skin");
        check(disk.properties.sha256.equals(memory.properties.sha256), "same files share the folder digest across carriers");

        Path rootArchive = directory.resolve("Root.Archive.ZIP");
        Path groupArchive = directory.resolve("Grouped.ZIP");
        writeZip(rootArchive, Map.of("", resources));
        writeZip(groupArchive, Map.of("Wrapper/", resources, "Group/包/", resources));
        try (var mounted = FileSystems.newFileSystem(rootArchive)) {
            RawYsmModel zip = read(mounted.getPath("/"));
            checkPlayer(zip, "Case Skin");
            check(zip.properties.sha256.equals(disk.properties.sha256), "root ZIP preserves folder digest");
        }
        try (var mounted = FileSystems.newFileSystem(groupArchive)) {
            check(!YSMFolderDeserializer.isModelFolder(mounted.getPath("/")), "grouped ZIP root is a container");
            checkPlayer(read(mounted.getPath("/Wrapper")), "Case Skin");
            checkPlayer(read(mounted.getPath("/Group/包")), "Case Skin");
        }
    }

    private static void verifyLegacyDescriptorArrow() throws IOException {
        String arrow = """
                "arrow": {"model":"Models/Main.json","texture":"Textures/Case Skin.png",
                          "animation":"Animations/Arrow.animation.json"}
                """;
        RawYsmModel legacy = read(descriptor(arrow));
        checkArrow(legacy, "files.arrow before YSM 2.5.0");
        check(legacy.projectiles.getFirst().animationFiles.get("sub_anim").animations.containsKey("idle"), "legacy descriptor arrow animation");
        RawYsmModel modern = read(descriptor(arrow + """
                ,"projectiles":[{"match":["minecraft:trident"],"model":"Models/Main.json","texture":"Textures/Case Skin.png"}]
                """));
        check(modern.projectiles.size() == 1 && modern.projectiles.getFirst().matchIds[0].equals("minecraft:trident"),
                "modern projectiles take precedence over obsolete arrow section");
    }

    private static void verifyDeclaredGlobalResources(Path work) throws IOException {
        Map<String, byte[]> resources = descriptor("""
                "sound_path":"./Media\\\\Sounds/", "function_path":"Media/Other/../Functions", "language_path":"./"
                """);
        resources.put("sounds/Old.ogg", SILENCE);
        resources.put("Media/Sounds/CaseSound.ogg", SILENCE);
        resources.put("Media/Sounds/notes.txt", utf8("ignored"));
        resources.put("Media/SoundsElsewhere/Other.ogg", SILENCE);
        resources.put("functions/Old.molang", utf8("return 0;"));
        resources.put("Media/Functions/CaseFunction@player_init.molang", utf8("return 1;"));
        resources.put("Media/Functions/A@player_init.molang", utf8("return 0;"));
        resources.put("lang/en_us.json", utf8("{\"metadata.name\":\"Old\"}"));
        resources.put("en_us.json", utf8("{\"metadata.name\":\"Authored Locale\"}"));
        Path directory = work.resolve("Declared Paths");
        writeDirectory(directory, resources);
        RawYsmModel disk = read(directory);
        check(disk.soundFiles.keySet().equals(java.util.Set.of("CaseSound")), "declared sound directory and case-sensitive basename");
        var callbackOrder = List.of("A@player_init", "CaseFunction@player_init");
        check(List.copyOf(disk.functionFiles.keySet()).equals(callbackOrder), "authored function directory and stable callback order");
        check(disk.languageFiles.get("en_us").data.get("metadata.name").equals("Authored Locale"), "declared language directory and locale");
        RawYsmModel memory = read(resources);
        check(disk.properties.sha256.equals(memory.properties.sha256)
                && List.copyOf(memory.functionFiles.keySet()).equals(callbackOrder), "global resource order and digest agree across carriers");
        resources.put("Media/Functions/CaseFunction@player_init.molang", utf8("return 2;"));
        check(!memory.properties.sha256.equals(read(resources).properties.sha256), "editing only a bundled global resource changes the digest");
    }

    private static Map<String, byte[]> descriptor(String extraFiles) throws IOException {
        String json = """
                {"spec":2,"properties":{"default_texture":"Case Skin"},"files":{
                  "player":{"model":{"main":"Models/Main.json","arm":"Models/Arm.json"},
                    "texture":[{"uv":"Textures/Case Skin.png","normal":"Textures/Normal.png"}],
                    "animation_controllers":["Controllers/Case.controller.json"]}
                """;
        Map<String, byte[]> resources = new LinkedHashMap<>();
        resources.put("ysm.json", utf8(json + (extraFiles.isEmpty() ? "" : "," + extraFiles) + "}}"));
        resources.put("Models/Main.json", utf8(GEOMETRY));
        resources.put("Models/Arm.json", utf8(GEOMETRY));
        resources.put("Controllers/Case.controller.json", utf8(CONTROLLER));
        resources.put("Animations/Arrow.animation.json", utf8(ANIMATION));
        resources.put("Textures/Case Skin.png", texture());
        resources.put("Textures/Normal.png", texture());
        resources.put("Textures/Specular.png", texture());
        return resources;
    }

    private static void checkPlayer(RawYsmModel model, String texture) {
        check(model.mainEntity.mainModel != null && model.mainEntity.armModel != null, "main and arm model");
        check(model.mainEntity.mainModel.bones.getFirst().name.equals("CaseBone"), "geometry bone name casing");
        check(model.mainEntity.mainModel.bones.getFirst().cubes.getFirst().faces.size() == 6, "box UV geometry");
        check(model.mainEntity.textures.containsKey(texture), "authored texture key " + texture);
        check(model.properties.defaultTexture.equals(texture), "authored default texture key " + texture);
    }

    private static void checkArrow(RawYsmModel model, String context) {
        check(model.projectiles.size() == 1, context + " count");
        RawYsmModel.RawSubEntity arrow = model.projectiles.getFirst();
        check(arrow.matchIds.length == 1 && arrow.matchIds[0].equals("minecraft:arrow"), context + " ID");
        check(arrow.model != null && !arrow.textures.isEmpty(), context + " geometry and texture");
    }

    private static RawYsmModel read(Path source) throws IOException {
        check(YSMFolderDeserializer.isModelFolder(source), "recognized model folder " + source);
        try (var parser = new YSMFolderDeserializer(source)) {
            return parser.deserialize();
        }
    }

    private static RawYsmModel read(Map<String, byte[]> source) throws IOException {
        try (var parser = new YSMFolderDeserializer(new LinkedHashMap<>(source))) {
            return parser.deserialize();
        }
    }

    private static void writeDirectory(Path root, Map<String, byte[]> resources) throws IOException {
        for (var entry : resources.entrySet()) {
            Path file = root.resolve(entry.getKey());
            Files.createDirectories(file.getParent());
            Files.write(file, entry.getValue());
        }
    }

    private static void writeZip(Path path, Map<String, Map<String, byte[]>> models) throws IOException {
        try (var zip = new ZipOutputStream(Files.newOutputStream(path))) {
            for (var model : models.entrySet()) {
                for (var entry : model.getValue().entrySet()) {
                    zip.putNextEntry(new ZipEntry(model.getKey() + entry.getKey()));
                    zip.write(entry.getValue());
                    zip.closeEntry();
                }
            }
        }
    }

    private static byte[] texture() throws IOException {
        var image = new BufferedImage(2, 2, BufferedImage.TYPE_INT_ARGB);
        image.setRGB(0, 0, 0xffff0000);
        try (var output = new ByteArrayOutputStream()) {
            check(ImageIO.write(image, "png", output), "PNG writer");
            return output.toByteArray();
        }
    }

    private static byte[] utf8(String content) {
        return content.getBytes(StandardCharsets.UTF_8);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
