package org.openysm.showcase;

import org.openysm.showcase.resource.pojo.RawYsmModel;
import org.openysm.showcase.resource.pojo.RawYsmModel.*;
import org.openysm.showcase.publication.LookPackage;
import org.openysm.showcase.publication.LookPackage.Problem;
import org.openysm.showcase.publication.LookPackageCompatibilitySmoke;
import org.openysm.showcase.audio.ModelOggTrack;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.HexFormat;
import java.util.Map;
import java.util.function.IntSupplier;

/** Standalone codec checks. Runs without Fabric, the game, or a graphics context. */
public final class LookPackageSmoke {
    private static final int MAX = 1 << 20;
    private static final String ROAMING_EXPRESSION = "v.roaming.show_hands ? 12 : (variable.roaming.other_hand ? 6 : 0)";

    private static final String LONG_SOURCE = "temp.flag = 1; ".repeat(125) + "return temp.flag ?? 0;";
    private static final String FUNCTION_SOURCE = "return " + "1 + ".repeat(478) + "1;";
    // 20 ms of synthetically generated mono silence (Opus in Ogg).
    private static final byte[] OGG = Base64.getDecoder().decode(
            "T2dnUwACAAAAAAAAAABTn9haAAAAAAfyxW4BE09wdXNIZWFkAQE4AYC7AAAAAABPZ2dTAAAAAAAAAAAAAFOf2FoBAAAArq9KCQE+"
            + "T3B1c1RhZ3MNAAAATGF2ZjYzLjE2LjEwMAEAAAAdAAAAZW5jb2Rlcj1MYXZjNjMuMjQuMTAwIGxpYm9wdXNPZ2dTAAT4BAAAAAAA"
            + "AFOf2FoCAAAATaWjxwIDA/j//vj//g==");

    public static void main(String[] args) throws Exception {
        Path scratch = Files.createTempDirectory("openysm-look-smoke-");
        Path first = scratch.resolve("first.pack");
        Path second = scratch.resolve("second.pack");
        try {
            check(LookPackage.VERSION == 5, "runtime format version");
            RawYsmModel model = sample();
            var descriptor = LookPackage.pack(model, first, MAX, MAX);
            var repeated = LookPackage.pack(model, second, MAX, MAX);
            byte[] packed = Files.readAllBytes(first);
            check(descriptor.equals(repeated) && Files.mismatch(first, second) == -1, "deterministic pack");
            check(LookPackage.validate(first, descriptor.packedBytes(), descriptor.unpackedBytes()).equals(descriptor), "validated descriptor");
            String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(packed));
            check(hash.equals(descriptor.sha256()) && packed.length == descriptor.packedBytes(), "exact SHA-256 and length");

            byte[] nextFrame = Arrays.copyOf(packed, packed.length + 1);
            nextFrame[packed.length] = 127;
            var stream = new ByteArrayInputStream(nextFrame) {
                @Override public void close() { throw new AssertionError("caller owns stream"); }
            };
            var decoded = LookPackage.readExact(stream, packed.length, descriptor.unpackedBytes());
            check(stream.read() == 127, "one frame consumed");
            assertModel(decoded);

            rejected(Problem.PACKED_SIZE, () -> LookPackage.pack(model, second, descriptor.packedBytes() - 1, MAX));
            rejected(Problem.SIZE, () -> LookPackage.pack(model, second, MAX, descriptor.unpackedBytes() - 1));
            rejected(() -> LookPackage.validate(first, packed.length - 1, MAX));
            rejected(() -> LookPackage.readExact(new ByteArrayInputStream(packed), packed.length, descriptor.unpackedBytes() + 1));
            rejected(() -> LookPackage.read(new ByteArrayInputStream(packed), packed.length, descriptor.unpackedBytes() - 1));
            rejected(() -> decode(Arrays.copyOf(packed, packed.length - 1)));
            rejected(() -> decode(nextFrame));
            byte[] wrongVersion = packed.clone();
            wrongVersion[7] = 4;
            rejected(() -> decode(wrongVersion));
            check(LookPackage.validate(new ByteArrayInputStream(packed), packed.length, descriptor.unpackedBytes())
                    .equals(descriptor), "validate from an exact network body");
            rejected(() -> LookPackage.validate(new ByteArrayInputStream(nextFrame), packed.length, descriptor.unpackedBytes()));
            byte[] concatenated = Arrays.copyOf(packed, 2 * packed.length - 8);
            System.arraycopy(packed, 8, concatenated, packed.length, packed.length - 8);
            rejected(() -> decode(concatenated));
            byte[] checksumMismatch = packed.clone();
            checksumMismatch[checksumMismatch.length - 1] ^= 1;
            rejected(() -> decode(checksumMismatch));
            byte[] missingChecksumFlag = packed.clone();
            missingChecksumFlag[12] &= (byte) ~4;
            rejected(() -> decode(missingChecksumFlag));
            byte[] declaredDictionary = packed.clone();
            declaredDictionary[12] |= 1;
            rejected(() -> decode(declaredDictionary));
            checkBody(model);
            checkMultiplexedSound(second, descriptor);
            assertRawPixels(first, sample());
            LookPackageCompatibilitySmoke.run(second);

            RawAnimation walk = model.mainEntity.animationFiles.get("main").animations.get("walk");
            Object[] keyframe = walk.boneAnimations.getFirst().rotation.getFirst().postData;
            Object expression = keyframe[0];
            keyframe[0] = 1.0d;
            rejected(() -> LookPackage.pack(model, second, MAX, MAX));
            keyframe[0] = "\uD800";
            rejected(() -> LookPackage.pack(model, second, MAX, MAX));
            keyframe[0] = expression;
            for (int i = 0; i < 9; i++) {
                var event = new RawTimelineEvent();
                event.events = Collections.nCopies(128, "x".repeat(8192));
                walk.timelineEvents.add(event);
            }
            rejected(Problem.EXPRESSION, () -> LookPackage.pack(model, second, MAX, 16 << 20));
            walk.timelineEvents.clear();

            var texture = model.mainEntity.textures.get("skin");
            texture.imageFormat = 4;
            rejected(Problem.TEXTURE, () -> LookPackage.pack(model, second, MAX, MAX));
            texture.imageFormat = 2;
            model.mainEntity.mainModel.bones.getFirst().parentName = "leg";
            rejected(() -> LookPackage.pack(model, second, MAX, MAX));
            System.out.println("Look package smoke passed (" + descriptor.packedBytes() + " packed, " + descriptor.unpackedBytes() + " unpacked bytes)");
        } finally {
            Files.deleteIfExists(first);
            Files.deleteIfExists(second);
            Files.delete(scratch);
        }
    }

    private static void checkMultiplexedSound(Path path, LookPackage.Descriptor audioOnly) throws Exception {
        var source = sample();
        var sound = source.soundFiles.get("step");
        // Synthetic video pages interleaved with the three pages of the silent Opus fixture.
        var id = new byte[42];
        ByteBuffer.wrap(id).put((byte) 0x80).put("theora".getBytes(StandardCharsets.US_ASCII));
        byte[] videoHead = videoPage(2, 0, id);
        byte[] videoEnd = videoPage(4, 1, new byte[]{0x40});
        byte[] head = Arrays.copyOf(OGG, 47);
        byte[] tags = Arrays.copyOfRange(OGG, 47, 137);
        byte[] body = Arrays.copyOfRange(OGG, 137, OGG.length);
        for (boolean videoFirst : new boolean[]{true, false}) {
            var mixed = videoFirst ? pages(videoHead, head, tags, videoEnd, body)
                    : pages(head, videoHead, tags, body, videoEnd);
            sound.data = mixed;
            byte[] original = mixed.clone();
            rejected(() -> ModelOggTrack.check(mixed));
            var packed = LookPackage.pack(source, path, MAX, MAX);
            check(audioOnly.equals(packed) && Arrays.equals(mixed, original) && sound.data == mixed,
                    "only original audio pages are sent and the source is untouched");
            check(Arrays.equals(decode(Files.readAllBytes(path)).soundFiles.get("step").data, OGG), "observer audio");
        }
        var corrupt = videoEnd.clone();
        corrupt[corrupt.length - 1] ^= 1;
        var damaged = body.clone();
        damaged[damaged.length - 1] ^= 1;
        for (byte[] invalid : new byte[][]{
                pages(videoHead, head, tags, corrupt, body), pages(videoHead, head, tags, videoEnd, damaged),
                pages(videoHead, head, tags, body), pages(head, videoHead, tags, videoEnd),
                pages(videoHead, head, tags, videoPage(4, 2, id), body),
                pages(videoHead, head, tags, videoEnd, body, videoEnd),
                pages(videoHead, head, tags, videoEnd, body, new byte[]{1}),
                pages(videoHead, head, head, tags, videoEnd, body), pages(videoHead, videoEnd),
                pages(videoHead, head, tags, videoEnd, Arrays.copyOf(body, body.length - 1))}) {
            sound.data = invalid;
            rejected(Problem.AUDIO, () -> LookPackage.pack(source, path, MAX, MAX));
        }
        System.out.println("Multiplexed Ogg passed: both header orders, audio-only projection, corruption and truncation");
    }

    private static byte[] pages(byte[]... parts) {
        var out = new ByteArrayOutputStream();
        for (byte[] part : parts) out.writeBytes(part);
        return out.toByteArray();
    }

    private static byte[] videoPage(int flags, int sequence, byte[] payload) {
        var page = ByteBuffer.allocate(28 + payload.length).order(ByteOrder.LITTLE_ENDIAN);
        page.putInt(0x5367674f).put((byte) 0).put((byte) flags).putLong(0L).putInt(123).putInt(sequence)
                .putInt(0).put((byte) 1).put((byte) payload.length).put(payload);
        int crc = 0;
        for (byte b : page.array()) {
            crc ^= (b & 0xff) << 24;
            for (int bit = 0; bit < 8; bit++) crc = (crc << 1) ^ (crc < 0 ? 0x04c11db7 : 0);
        }
        return page.putInt(22, crc).array();
    }

    private static void assertRawPixels(Path path, RawYsmModel model) throws IOException {
        RawTexture texture = model.mainEntity.textures.get("skin");
        texture.width = texture.height = 17;
        texture.imageFormat = -1;
        texture.data = new byte[17 * 17 * 4];
        new java.util.Random(212).nextBytes(texture.data);
        texture.data[3] = 0;
        var descriptor = LookPackage.pack(model, path, MAX, MAX);
        check(LookPackage.validate(path, MAX, MAX).equals(descriptor), "server validates bounded raw texture");
        byte[] frame = Files.readAllBytes(path);
        check(Arrays.equals(decode(frame).mainEntity.textures.get("skin").data, texture.data),
                "exact RGBA bytes including transparent colors");
    }

    /** Test schema bytes directly, independent of the packed frame and compression method. */
    private static void checkBody(RawYsmModel model) throws Exception {
        Class<?> payload = Class.forName("org.openysm.showcase.publication.LookPackagePayload");
        Method write = payload.getDeclaredMethod("write", DataOutputStream.class, IntSupplier.class, RawYsmModel.class);
        Method read = payload.getDeclaredMethod("read", DataInputStream.class, IntSupplier.class, boolean.class);
        write.setAccessible(true);
        read.setAccessible(true);
        var buffer = new ByteArrayOutputStream();
        invoke(write, new DataOutputStream(buffer), (IntSupplier) () -> MAX - buffer.size(), model);
        byte[] raw = buffer.toByteArray();
        readBody(read, raw, false);
        assertModel(readBody(read, raw, true));

        // The sample's scales occupy 8 bytes, followed by a short name and one flags byte.
        int displayFlags = 9 + Byte.toUnsignedInt(raw[8]);
        int actions = displayFlags + 1;
        check(raw[8] == 4 && raw[displayFlags] == 7 && raw[actions] == 2, "shortest property/count encoding");
        rejectedByBoth(read, replace(raw, 8, 1, 0x84, 0)); // noncanonical length
        rejectedByBoth(read, replace(raw, actions, 1, 0x82, 0)); // noncanonical count
        for (boolean materialize : new boolean[]{false, true}) {
            // Integer.MAX_VALUE must fail the minimum-wire-size check without overflowing.
            rejected(Problem.SIZE, () -> readCountOnly(read, raw, actions, materialize, 0xff, 0xff, 0xff, 0xff, 7));
            // Counts are not gated by aggregate decoded-size estimates; truncated records still fail.
            rejected(() -> readCountOnly(read, raw, actions, materialize, 0x80, 0x89, 0x7a));
        }
        rejectedByBoth(read, replace(raw, actions, 1, 0xff, 0xff, 0xff, 0xff, 8)); // overflow
        rejectedByBoth(read, replace(raw, actions, 1, 0x80, 0x80, 0x80, 0x80, 0x80, 0)); // sixth byte
        rejectedByBoth(read, replace(Arrays.copyOf(raw, actions + 1), actions, 1, 0x80)); // EOF in varint
        for (boolean materialize : new boolean[]{false, true}) {
            rejected(Problem.SIZE, () -> readBody(read, Arrays.copyOf(raw, actions + 1), materialize));
        }
        rejectedByBoth(read, replace(raw, displayFlags, 1, 0x80));

        byte[] nonFinite = raw.clone();
        ByteBuffer.wrap(nonFinite).putFloat(Float.NaN);
        rejectedByBoth(read, nonFinite);
        byte[] malformedFace = raw.clone();
        byte[] vertex = ByteBuffer.allocate(12).putFloat(1f).putFloat(2f).putFloat(3f).array();
        ByteBuffer.wrap(malformedFace).putFloat(locate(raw, vertex), Float.POSITIVE_INFINITY);
        rejectedByBoth(read, malformedFace);

        int texture = locate(raw, new byte[]{3, 2, 0x11, 0x22, 0x33, 0x44});
        rejectedByBoth(read, replace(raw, texture, 1, 0)); // zero width
        rejectedByBoth(read, replace(raw, texture, 2, 0xff, 0xff, 0xff, 0xff, 7, 0xff, 0xff, 0xff, 0xff, 7)); // area * 4 overflows long
        rejectedByBoth(read, replace(raw, texture, 2, 0x80, 0x80, 1, 0x80, 0x80, 1)); // raster cannot fit frame
        rejectedByBoth(read, replace(raw, texture, 1, 0x81, 0x10)); // 2049 is valid but pixel data is truncated
        for (boolean materialize : new boolean[]{false, true}) {
            rejected(Problem.SIZE, () -> readBody(read, Arrays.copyOf(raw, texture + 2 + 23), materialize));
        }

        int source = locate(raw, LONG_SOURCE);
        rejectedByBoth(read, replace(raw, source, 1, 0xc0)); // overlong UTF-8
        rejectedByBoth(read, replace(raw, locate(raw, FUNCTION_SOURCE), 1, 0xff));
        int reference = locate(raw, ROAMING_EXPRESSION) - 10;
        check(raw[reference] == 1, "repeated animation bone uses one-byte reference to first slot");
        rejectedByBoth(read, replace(raw, reference, 1, 3)); // reference to undefined slot
        rejectedByBoth(read, replace(raw, reference + 1, 1, 0x80)); // reserved channel flag
        rejectedByBoth(read, replace(raw, reference + 2, 1, 0)); // marked channel with zero keyframes
        rejectedByBoth(read, replace(raw, reference + 7, 1, 3)); // reserved interpolation mode
        rejectedByBoth(read, replace(raw, reference + 8, 1, 0x80)); // invalid vector mask
        rejectedByBoth(read, replace(raw, source - 2, 2, 0x81, 0x80, 0x10)); // source length 262145
        int ogg = locate(raw, "OggS");
        rejectedByBoth(read, replace(raw, ogg - 2, 2, 0x81, 0x80, 0x80, 2)); // sound length 4 MiB + 1
        rejectedByBoth(read, replace(raw, locate(raw, "#example:weapons/arrows") + 1, 1, 'E'));
        int transitionCondition = locate(raw, "ctrl.walk && q.ground_speed > 0.1");
        rejectedByBoth(read, replace(raw, transitionCondition - 2, 1, 0)); // control character in target

        byte[] opaqueScripts = replace(raw, source, 1, '@');
        check(readBody(read, opaqueScripts, true).mainEntity.animationFiles.get("main").animations.get("walk")
                .timelineEvents.getFirst().events.getFirst().startsWith("@"), "codec preserves source without parsing");
        byte[] invalidOgg = replace(raw, ogg, 1, '!');
        readBody(read, invalidOgg, false);
        rejected(() -> readBody(read, invalidOgg, true));
    }

    private static byte[] replace(byte[] input, int offset, int removed, int... replacement) {
        var bytes = new ByteArrayOutputStream(input.length - removed + replacement.length);
        bytes.write(input, 0, offset);
        for (int value : replacement) bytes.write(value);
        bytes.write(input, offset + removed, input.length - offset - removed);
        return bytes.toByteArray();
    }

    private static void readCountOnly(Method read, byte[] raw, int offset, boolean materialize, int... count) throws Exception {
        byte[] prefix = replace(Arrays.copyOf(raw, offset + 1), offset, 1, count);
        var data = new ByteArrayInputStream(prefix);
        invoke(read, new DataInputStream(data), (IntSupplier) () -> (256 << 20) - prefix.length + data.available(), materialize);
    }

    private static RawYsmModel readBody(Method read, byte[] body, boolean materialize) throws Exception {
        var data = new ByteArrayInputStream(body);
        RawYsmModel model = (RawYsmModel) invoke(read, new DataInputStream(data), (IntSupplier) data::available, materialize);
        check(data.available() == 0, "body schema consumes exactly the fixture");
        return model;
    }

    private static Object invoke(Method method, Object... args) throws Exception {
        try {
            return method.invoke(null, args);
        } catch (InvocationTargetException e) {
            if (e.getCause() instanceof IOException cause) throw cause;
            throw e;
        }
    }

    private static void rejectedByBoth(Method read, byte[] payload) throws Exception {
        rejected(() -> readBody(read, payload, false));
        rejected(() -> readBody(read, payload, true));
    }

    private static RawYsmModel sample() throws IOException {
        RawYsmModel model = new RawYsmModel();
        model.modelId = "/source/private/model.ysm";
        model.metadata.name = "editor metadata";
        model.properties.guiForeground = "/source/private/overlay.png";
        model.properties.defaultTexture = "skin";
        model.properties.heightScale = 0.9f;
        model.properties.widthScale = -0f;
        model.properties.renderLayersFirst = true;
        model.properties.allCutout = true;
        model.properties.mergeMultilineExpr = true;
        model.properties.extraAnimations.put("extra0", "custom.wave");
        model.properties.extraAnimations.put("#greetings", "");
        var actionClass = new ExtraAnimationClassify();
        actionClass.id = "greetings";
        actionClass.extras.put("wave", "custom.wave / 你好");
        model.properties.extraAnimationClassifies.add(actionClass);
        model.properties.backgroundImages.add(new RawImage());
        model.functionFiles.put("fixture@player_init", new RawDataFile("private hash", FUNCTION_SOURCE.getBytes(StandardCharsets.UTF_8)));
        model.soundFiles.put("step", new RawDataFile("private hash", OGG));

        RawBone bone = new RawBone();
        bone.name = "leg";
        RawCube cube = new RawCube();
        RawFace face = new RawFace();
        face.positions[0] = new float[]{1f, 2f, 3f};
        cube.faces.add(face);
        bone.cubes.add(cube);
        model.mainEntity.mainModel = new RawGeometry();
        model.mainEntity.mainModel.identifier = "geometry.smoke";
        model.mainEntity.mainModel.bones.add(bone);
        model.mainEntity.armModel = new RawGeometry();

        RawTexture texture = new RawTexture();
        texture.name = "skin";
        texture.width = 3;
        texture.height = 2;
        texture.imageFormat = 2;
        var image = new BufferedImage(3, 2, BufferedImage.TYPE_INT_ARGB);
        image.setRGB(0, 0, 0x44112233);
        var png = new ByteArrayOutputStream();
        check(ImageIO.write(image, "png", png), "PNG fixture written");
        texture.data = png.toByteArray();
        var material = new RawTexture.SubTexture();
        material.specularType = 1;
        material.width = material.height = 1;
        material.imageFormat = -1;
        material.data = new byte[]{5, 6, 7, -1};
        texture.subTextures.add(material);
        model.mainEntity.textures.put(texture.name, texture);

        RawAnimationFile main = new RawAnimationFile();
        RawAnimation walk = animation("walk", "math.sin(query.anim_time * 360) * 15", 1);
        walk.blendWeight = -0f;
        var timeline = new RawTimelineEvent();
        timeline.timestamp = 0.125f;
        timeline.events.addAll(java.util.List.of(LONG_SOURCE, "return v.roaming.show_hands;"));
        walk.timelineEvents.add(timeline);
        var sound = new RawSoundEffect();
        sound.timestamp = 0.25f;
        sound.effectName = "step";
        walk.soundEffects.add(sound);
        main.animations.put(walk.name, walk);
        model.mainEntity.animationFiles.put("main", main);
        RawAnimationFile extra = new RawAnimationFile();
        RawAnimation wave = animation("custom.wave", ROAMING_EXPRESSION, 0);
        wave.length = Float.POSITIVE_INFINITY;
        wave.blendWeight = "variable.show_hands ? 1 : 0";
        RawKeyframe waveFrame = wave.boneAnimations.getFirst().rotation.getFirst();
        waveFrame.hasPreData = true;
        waveFrame.interpolationMode = 2;
        waveFrame.preData = new Object[]{-0f, 0f, Float.MIN_VALUE};
        extra.animations.put(wave.name, wave);
        model.mainEntity.animationFiles.put("extra", extra);

        RawAnimationControllerFile file = new RawAnimationControllerFile();
        file.name = "/source/private/main_controllers.json";
        RawAnimationController controller = new RawAnimationController();
        controller.animationName = "controller.walk";
        controller.initialState = "idle";
        RawControllerState idle = new RawControllerState();
        idle.name = "idle";
        idle.blendTransitionValue = -0f;
        idle.transitions.add(Map.entry("walk", "ctrl.walk && q.ground_speed > 0.1"));
        RawControllerState walking = new RawControllerState();
        walking.name = "walk";
        walking.animations.add(Map.entry("walk", "math.clamp(q.ground_speed, 0, 1)"));
        walking.transitions.add(Map.entry("idle", "!ctrl.walk"));
        walking.transitions.add(Map.entry("missing", "0"));
        walking.animations.add(Map.entry("", ""));
        walking.onEntry.add("v.look = 1;");
        walking.onExit.add("v.look = 0;");
        walking.soundEffects.add("step");
        walking.blendTransitionValue = 0.25f;
        walking.blendViaShortestPath = true;
        walking.blendTransitions.put(0f, 0f);
        walking.blendTransitions.put(1f, 1f);
        controller.states.add(idle);
        controller.states.add(walking);
        file.controllers.put(controller.animationName, controller);
        var inertController = new RawAnimationController();
        inertController.animationName = "controller.inert";
        inertController.initialState = "missing";
        file.controllers.put(inertController.animationName, inertController);
        model.mainEntity.animationControllerFiles.add(file);
        model.projectiles.add(attachment("minecraft:arrow", "#example:weapons/arrows", model.mainEntity.mainModel, texture, main, file));
        model.vehicles.add(attachment("minecraft:oak_boat", "#minecraft:boats", model.mainEntity.mainModel, texture, main, file));
        return model;
    }

    private static RawSubEntity attachment(String id, String tag, RawGeometry geometry, RawTexture texture,
                                           RawAnimationFile animations, RawAnimationControllerFile controllers) {
        var result = new RawSubEntity();
        result.matchIds = new String[]{id, tag};
        result.model = geometry;
        result.textures.put(texture.name, texture);
        result.animationFiles.put("sub_anim", animations);
        result.animationControllerFiles.add(controllers);
        return result;
    }

    private static RawAnimation animation(String name, String expression, int loop) {
        RawAnimation animation = new RawAnimation();
        animation.name = name;
        animation.length = 1f;
        animation.loopMode = loop;
        RawBoneAnimation bone = new RawBoneAnimation();
        bone.boneName = "leg";
        RawKeyframe frame = new RawKeyframe();
        frame.postData = new Object[]{expression, -86400f, 1f};
        bone.rotation.add(frame);
        animation.boneAnimations.add(bone);
        return animation;
    }

    private static void assertModel(RawYsmModel model) {
        check(model.modelId == null && model.metadata.name.isEmpty() && model.properties.guiForeground.isEmpty()
                && model.properties.backgroundImages.isEmpty()
                && model.mainEntity.animationControllerFiles.getFirst().name == null, "omitted local data");
        var function = model.functionFiles.get("fixture@player_init");
        check(function.hash.isEmpty() && FUNCTION_SOURCE.equals(new String(function.data, StandardCharsets.UTF_8)), "function file");
        check(Arrays.equals(model.soundFiles.get("step").data, OGG), "opaque Ogg asset");
        check(model.properties.renderLayersFirst && model.properties.allCutout && model.properties.heightScale == 0.9f
                && Float.floatToRawIntBits(model.properties.widthScale) == 0x80000000
                && model.properties.defaultTexture.equals("skin") && model.properties.mergeMultilineExpr, "display and expression properties");
        check(model.properties.extraAnimations.get("#greetings").isEmpty()
                && model.properties.extraAnimationClassifies.getFirst().id.equals("greetings")
                && model.properties.extraAnimationClassifies.getFirst().extras.get("wave").equals("custom.wave / 你好"), "submenu mappings");
        check(model.mainEntity.mainModel.bones.getFirst().cubes.getFirst().faces.getFirst().positions[0][2] == 3f
                && model.mainEntity.armModel.modelType == 2, "main and arm geometry");
        var texture = model.mainEntity.textures.get("skin");
        check(texture.imageFormat == -1 && texture.data.length == 24 && texture.data[0] == 0x11 && texture.data[3] == 0x44
                && texture.subTextures.getFirst().data[2] == 7, "pixel and material data");
        var walk = model.mainEntity.animationFiles.get("main").animations.get("walk");
        var channel = walk.boneAnimations.getFirst().rotation.getFirst().postData;
        check(walk.loopMode == 1 && Float.valueOf(-0f).equals(walk.blendWeight)
                && channel[0].equals("math.sin(query.anim_time * 360) * 15")
                && channel[1].equals(-86400f), "walking animation");
        check(walk.timelineEvents.getFirst().timestamp == 0.125f && walk.timelineEvents.getFirst().events.getFirst().equals(LONG_SOURCE)
                && walk.timelineEvents.getFirst().events.getLast().equals("return v.roaming.show_hands;")
                && walk.soundEffects.getFirst().timestamp == 0.25f && walk.soundEffects.getFirst().effectName.equals("step"), "animation events");
        var wave = model.mainEntity.animationFiles.get("extra").animations.get(model.properties.extraAnimations.get("extra0"));
        check(wave != null && wave.length == Float.POSITIVE_INFINITY && ROAMING_EXPRESSION.equals(wave.boneAnimations.getFirst().rotation.getFirst().postData[0])
                && "variable.show_hands ? 1 : 0".equals(wave.blendWeight), "custom action and scalar/roaming configuration reads");
        RawKeyframe waveFrame = wave.boneAnimations.getFirst().rotation.getFirst();
        check(waveFrame.interpolationMode == 2 && waveFrame.hasPreData && waveFrame.postData[2].equals(1f)
                && waveFrame.preData[0].equals(-0f) && waveFrame.preData[1].equals(0f)
                && waveFrame.preData[2].equals(Float.MIN_VALUE), "bit-exact keyframe pre/post vectors");
        var states = model.mainEntity.animationControllerFiles.getFirst().controllers.get("controller.walk").states;
        check(Float.floatToRawIntBits(states.getFirst().blendTransitionValue) == 0x80000000, "signed zero blend time");
        check(states.getFirst().transitions.getFirst().getValue().equals("ctrl.walk && q.ground_speed > 0.1")
                && states.getLast().blendViaShortestPath && states.getLast().blendTransitions.get(1f) == 1f, "transitions and blending");
        check(model.mainEntity.animationControllerFiles.getFirst().controllers.get("controller.inert").initialState.equals("missing")
                && states.getLast().transitions.getLast().getKey().equals("missing")
                && states.getLast().animations.getLast().getKey().isEmpty(), "unresolved controller references");
        check(states.getLast().onEntry.getFirst().equals("v.look = 1;") && states.getLast().onExit.getFirst().equals("v.look = 0;")
                && states.getLast().soundEffects.getFirst().equals("step"), "controller events");
        check(model.vehicles.getFirst().matchIds[0].equals("minecraft:oak_boat"), "vehicle registry id");
        var projectile = model.projectiles.getFirst();
        check(projectile.matchIds[0].equals("minecraft:arrow") && projectile.matchIds[1].equals("#example:weapons/arrows")
                && projectile.model.modelType == 3 && projectile.model.bones.getFirst().name.equals("leg")
                && projectile.textures.get("skin").imageFormat == -1
                && projectile.animationFiles.get("sub_anim").animations.get("walk").soundEffects.getFirst().effectName.equals("step")
                && projectile.animationControllerFiles.getFirst().controllers.containsKey("controller.walk"), "projectile runtime assets");
    }

    private static int locate(byte[] bytes, String value) {
        return locate(bytes, value.getBytes(StandardCharsets.US_ASCII));
    }

    private static int locate(byte[] bytes, byte[] value) {
        for (int i = 0; i <= bytes.length - value.length; i++) {
            if (Arrays.equals(bytes, i, i + value.length, value, 0, value.length)) return i;
        }
        throw new AssertionError("could not locate the synthetic field");
    }

    private static RawYsmModel decode(byte[] bytes) throws IOException {
        return LookPackage.read(new ByteArrayInputStream(bytes), bytes.length, MAX);
    }

    private static void rejected(Problem problem, ThrowingAction action) throws Exception {
        try {
            action.run();
        } catch (LookPackage.Rejected expected) {
            check(expected.problem() == problem, "rejection category: " + problem);
            return;
        }
        throw new AssertionError("invalid package was accepted: " + problem);
    }

    private static void rejected(ThrowingAction action) throws Exception {
        try {
            action.run();
        } catch (IOException expected) {
            return;
        }
        throw new AssertionError("invalid package was accepted");
    }

    private static void check(boolean condition, String label) {
        if (!condition) throw new AssertionError(label);
    }

    @FunctionalInterface
    private interface ThrowingAction { void run() throws Exception; }
}
