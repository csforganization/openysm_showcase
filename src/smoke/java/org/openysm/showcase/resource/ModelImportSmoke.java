package org.openysm.showcase.resource;

import org.openysm.showcase.internal.legacy.AESUtil;
import org.openysm.showcase.internal.legacy.DeflateUtil;
import org.openysm.showcase.internal.legacy.YesModelUtils;
import org.openysm.showcase.publication.LookPackage;
import org.openysm.showcase.geckolib3.core.builder.ILoopType;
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
            verifyImplicitAnimationLength(work);
            verifyAuthorAvatars();
            System.out.println("Portable references, authored global paths, legacy descriptor arrow, and animation lengths passed");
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

    private static void verifyImplicitAnimationLength(Path work) throws Exception {
        Map<String, byte[]> resources = descriptor("");
        String manifest = new String(resources.get("ysm.json"), StandardCharsets.UTF_8);
        resources.put("ysm.json", utf8(manifest.replace("\"animation_controllers\"",
                "\"animation\":{\"main\":\"Animations/Timed.json\"},\"animation_controllers\"")));
        resources.put("Animations/Timed.json", utf8("""
                {"format_version":"1.8.0","animations":{
                  "timed":{"loop":true,"bones":{
                    "CaseBone":{"rotation":{"0":0,"1":45},"position":{"1.5":8,"0":0},
                                "scale":{"0":1,"1.75":{"pre":1,"post":2}}},
                    "UnusedBone":{"position":{"0.5":3}}},"timeline":{"1":"v.mid = 1;"}},
                  "terminal_sound":{"loop":true,"bones":{"CaseBone":{"position":{"1":8}}},
                                    "sound_effects":{"1":{"effect":"fixture_pop"}}},
                  "late_instruction":{"loop":"hold_on_last_frame","bones":{"CaseBone":{"position":{"1":8}}},
                                      "timeline":{"2":"v.event = 1;"}},
                  "explicit":{"animation_length":0.5,"bones":{"CaseBone":{"position":{"1":8}}}},
                  "explicit_zero":{"animation_length":0,"bones":{"CaseBone":{"position":{"1":8}}}},
                  "static":{"bones":{"CaseBone":{"scale":2,"rotation":{"0":45}}}},
                  "timeline_only":{"timeline":{"2":"v.event = 1;"}}
                }}
                """));
        Path directory = work.resolve("Implicit Animation Length");
        writeDirectory(directory, resources);
        RawYsmModel folder = read(directory);
        checkAnimationLengths(folder, "folder", false);
        checkAnimationLengths(read(resources), "in-memory folder adapter", false);
        try (var body = YSMBinarySerializer.serialize(folder, 32, true);
             var decoder = new YSMBinaryDeserializer(body.toArray(), 32)) {
            var cached = decoder.deserializeKeepOpen();
            cached.properties.sha256 = folder.properties.sha256;
            checkAnimationLengths(cached, "format-32 cache", false);
            Path pack = work.resolve("implicit-animation-length.look");
            int limit = 1 << 20;
            var descriptor = LookPackage.pack(cached, pack, limit, limit);
            try (var stream = Files.newInputStream(pack)) {
                var observer = LookPackage.readExact(stream, descriptor.packedBytes(), descriptor.unpackedBytes());
                observer.properties.sha256 = descriptor.sha256();
                checkAnimationLengths(observer, "LOOK round-trip", true);
            }
        }
    }

    private static void checkAnimationLengths(RawYsmModel model, String stage, boolean published) {
        var raw = model.mainEntity.animationFiles.get("main").animations;
        check(raw.get("timed").length == Float.POSITIVE_INFINITY, stage + " still uses the existing on-wire default");
        var scale = raw.get("timed").boneAnimations.getFirst().scale.getLast();
        check(scale.timestamp == 1.75f && scale.hasPreData && scale.preData[0].equals(1f) && scale.postData[0].equals(2f),
                stage + " preserves the terminal authored keyframe");
        var bundle = published ? YSMClientMapper.buildPublishedBundle(model) : YSMClientMapper.buildParsedBundle(model, "timed");
        var clips = bundle.getMainModelData().getAnimations().get("main").getAnimations();
        var timed = clips.get("timed");
        check(timed.animationLength == 35f && timed.loop == ILoopType.EDefaultLoopTypes.LOOP,
                stage + " uses the longest authored transform channel for an implicit loop period");
        check(clips.get("explicit").animationLength == 10f && clips.get("explicit_zero").animationLength == 0f,
                stage + " preserves explicit lengths even when shorter than the transform track");
        check(clips.get("terminal_sound").animationLength == Float.POSITIVE_INFINITY
                        && clips.get("late_instruction").animationLength == Float.POSITIVE_INFINITY,
                stage + " cannot shorten the clip across its terminal sound or later script");
        check(clips.get("static").animationLength == Float.POSITIVE_INFINITY
                        && clips.get("timeline_only").animationLength == Float.POSITIVE_INFINITY
                        && raw.get("timeline_only").timelineEvents.getFirst().timestamp == 2f,
                stage + " preserves static and timeline-only durations and the timeline event");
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

    private static RawYsmModel authors(String first, String second) throws IOException {
        var files = descriptor("");
        String json = new String(files.get("ysm.json"), StandardCharsets.UTF_8);
        String metadata = """
                {"metadata":{"authors":[{"name":"No image"},
                  {"name":"Same","role":"Model","avatar":"%s"},
                  {"name":"Other","avatar":"green.png"},
                  {"name":"Same","role":"Art","avatar":"%s"}]},
                """.formatted(first, second);
        files.put("ysm.json", utf8(metadata + json.substring(1)));
        files.put("red.png", texture(0xffff0000));
        files.put("green.png", texture(0xff00ff00));
        files.put("blue.png", texture(0xff0000ff));
        return read(files);
    }

    private static RawYsmModel cachedAuthors(RawYsmModel source) throws Exception {
        try (var body = YSMBinarySerializer.serialize(source, 32, true);
             var reader = new YSMBinaryDeserializer(body.toArray(), 32)) {
            return reader.deserializeKeepOpen();
        }
    }

    private static void verifyAuthorAvatars() throws Exception {
        var both = authors("red.png", "blue.png");
        var cached = cachedAuthors(both);
        var one = authors("", "blue.png");
        var other = authors("blue.png", "");
        for (var source : List.of(one, other)) {
            source.metadata.authors.remove(2); // No intervening named image to disambiguate the two rows.
        }
        var left = cachedAuthors(one).metadata.authors;
        var right = cachedAuthors(other).metadata.authors;
        check(left.get(0).avatarImage.name.equals("Same") && right.get(0).avatarImage.name.equals("Same")
                && java.util.Arrays.equals(left.get(0).avatarImage.data, right.get(0).avatarImage.data)
                && left.get(1).avatarImage == null && right.get(1).avatarImage == null
                && left.get(2).avatarImage == null && right.get(2).avatarImage == null, "sparse legacy ambiguity");
        System.out.println("Swapping the only avatar between adjacent same-name rows gives indistinguishable cached avatar records");
        int red = 0xffff0000, green = 0xff00ff00, blue = 0xff0000ff;
        checkAvatarPixels(cached, 0, red, green, blue);
        checkAvatarPixels(both, 0, red, green, blue);
        checkAvatarPixels(one, 0, 0, blue);
        checkAvatarPixels(other, 0, blue, 0);
        checkAvatarPixels(cachedAuthors(one), 0, blue, blue); // Ambiguous: original lookup, not a guessed assignment.
        checkAvatarPixels(cachedAuthors(authors("", "blue.png")), 0, 0, green, blue);
        checkAvatarPixels(cachedAuthors(authors("red.png", "")), 0, red, green, 0);
        java.util.Collections.swap(cached.metadata.authors, 0, 1); // Images no longer follow display order.
        checkAvatarPixels(cached, blue, 0, green, blue);
        System.out.println("Author avatar pixels passed: same-name rows, sparse sources, ordered, ambiguous and unordered caches");
    }

    private static void checkAvatarPixels(RawYsmModel model, int... expected) {
        var images = YSMClientMapper.buildAvatarTextures(model.metadata, model.formatVersion);
        for (int i = 0; i < expected.length; i++) {
            int actual = 0;
            if (images.get(i) != null) {
                try (var image = images.get(i).decode()) { actual = image.getPixel(0, 0); }
            }
            check(actual == expected[i], "format " + model.formatVersion + " author " + i + " expected "
                    + Integer.toHexString(expected[i]) + " got " + Integer.toHexString(actual));
        }
    }

    private static byte[] texture() throws IOException {
        return texture(0xffff0000);
    }

    private static byte[] texture(int color) throws IOException {
        var image = new BufferedImage(2, 2, BufferedImage.TYPE_INT_ARGB);
        image.setRGB(0, 0, color);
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
