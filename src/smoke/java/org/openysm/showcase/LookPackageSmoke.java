package org.openysm.showcase;

import org.openysm.showcase.resource.pojo.RawYsmModel;
import org.openysm.showcase.resource.pojo.RawYsmModel.*;
import org.openysm.showcase.publication.LookPackage;
import org.openysm.showcase.publication.LookPackage.Problem;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.HexFormat;
import java.util.Map;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;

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
        Path first = Files.createTempFile("openysm-look-", ".pack");
        Path second = Files.createTempFile("openysm-look-", ".pack");
        try {
            check(LookPackage.VERSION == 3, "runtime format version");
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

            rejected(Problem.SIZE, () -> LookPackage.pack(model, second, descriptor.packedBytes() - 1, MAX));
            rejected(Problem.SIZE, () -> LookPackage.pack(model, second, MAX, descriptor.unpackedBytes() - 1));
            rejected(() -> LookPackage.validate(first, packed.length - 1, MAX));
            rejected(() -> LookPackage.readExact(new ByteArrayInputStream(packed), packed.length, descriptor.unpackedBytes() + 1));
            rejected(() -> LookPackage.read(new ByteArrayInputStream(packed), packed.length, descriptor.unpackedBytes() - 1));
            rejected(() -> decode(Arrays.copyOf(packed, packed.length - 1)));
            rejected(() -> decode(nextFrame));
            byte[] wrongVersion = packed.clone();
            wrongVersion[7] = 2;
            rejected(() -> decode(wrongVersion));
            byte[] raw = new InflaterInputStream(new ByteArrayInputStream(packed, 8, packed.length - 8)).readAllBytes();
            rejected(() -> decode(frame(packed, Arrays.copyOf(raw, raw.length + 1))));
            byte[] nonFinite = raw.clone();
            ByteBuffer.wrap(nonFinite).putFloat(Float.NaN);
            rejected(() -> decode(frame(packed, nonFinite)));
            byte[] malformedFace = raw.clone();
            int faceVertex = -1;
            var meshView = ByteBuffer.wrap(malformedFace);
            for (int i = 0; i <= malformedFace.length - 12; i++) {
                if (meshView.getFloat(i) == 1f && meshView.getFloat(i + 4) == 2f && meshView.getFloat(i + 8) == 3f) {
                    faceVertex = i;
                    break;
                }
            }
            check(faceVertex >= 0, "found face vertex");
            meshView.putFloat(faceVertex, Float.POSITIVE_INFINITY);
            rejectedByBoth(second, packed, malformedFace);
            byte[] excessiveActions = raw.clone();
            ByteBuffer rawView = ByteBuffer.wrap(excessiveActions);
            int defaultTextureBytes = rawView.getInt(8);
            rawView.putInt(8 + 4 + defaultTextureBytes + 3, Integer.MAX_VALUE);
            rejected(() -> decode(frame(packed, excessiveActions)));
            byte[] oversizedTexture = raw.clone();
            int textureOffset = -1;
            for (int i = 0; i < raw.length - 5; i++) {
                if (ByteBuffer.wrap(raw).getInt(i) == ((3 << 16) | 2) && raw[i + 5] == 0x11) {
                    textureOffset = i;
                    break;
                }
            }
            check(textureOffset >= 0, "found texture dimensions");
            ByteBuffer.wrap(oversizedTexture).putShort(textureOffset, (short) 2049);
            rejected(() -> decode(frame(packed, oversizedTexture)));
            byte[] invalidTextureEncoding = raw.clone();
            invalidTextureEncoding[textureOffset + 4] = 3;
            Files.write(second, frame(packed, invalidTextureEncoding));
            rejected(() -> LookPackage.validate(second, MAX, MAX));
            rejected(() -> decode(frame(packed, invalidTextureEncoding)));
            assertRawPixels(first, sample());
            byte[] malformedSource = raw.clone();
            int sourceOffset = locate(raw, LONG_SOURCE);
            malformedSource[sourceOffset] = (byte) 0xC0; // overlong UTF-8
            rejectedByBoth(second, packed, malformedSource);
            byte[] malformedFunction = raw.clone();
            malformedFunction[locate(raw, FUNCTION_SOURCE)] = (byte) 0xFF;
            rejectedByBoth(second, packed, malformedFunction);
            byte[] badReference = raw.clone();
            int reference = locate(raw, ROAMING_EXPRESSION) - 16;
            check((Short.toUnsignedInt(ByteBuffer.wrap(raw).getShort(reference))) == 0x8000,
                    "repeated animation bone uses the first dictionary slot");
            ByteBuffer.wrap(badReference).putShort(reference, (short) 0x8001);
            rejectedByBoth(second, packed, badReference);
            byte[] badKeyframeFlags = raw.clone();
            badKeyframeFlags[reference + 10] = 3;
            rejectedByBoth(second, packed, badKeyframeFlags);
            byte[] badKeyframeMask = raw.clone();
            badKeyframeMask[reference + 11] = (byte) 0x80;
            rejectedByBoth(second, packed, badKeyframeMask);
            byte[] excessiveSource = raw.clone();
            ByteBuffer.wrap(excessiveSource).putInt(sourceOffset - 4, 8193);
            rejected(() -> decode(frame(packed, excessiveSource)));
            byte[] excessiveSound = raw.clone();
            ByteBuffer.wrap(excessiveSound).putInt(locate(raw, "OggS") - 4, (4 << 20) + 1);
            rejected(() -> decode(frame(packed, excessiveSound)));
            byte[] invalidMatch = raw.clone();
            invalidMatch[locate(raw, "#example:weapons/arrows") + 1] = 'E';
            rejected(() -> decode(frame(packed, invalidMatch)));
            byte[] invalidTarget = raw.clone();
            int transitionCondition = locate(raw, "ctrl.walk && q.ground_speed > 0.1");
            invalidTarget[transitionCondition - 5] = 0;
            rejected(() -> decode(frame(packed, invalidTarget)));

            // The server validates framing, sizes and UTF-8 without parsing scripts or media.
            byte[] opaqueScripts = raw.clone();
            opaqueScripts[sourceOffset] = '@';
            check(decode(frame(packed, opaqueScripts)).mainEntity.animationFiles.get("main").animations.get("walk")
                    .timelineEvents.getFirst().events.getFirst().startsWith("@"), "codec preserves source without parsing");
            byte[] invalidOgg = raw.clone();
            invalidOgg[locate(raw, "OggS")] = '!';
            Files.write(second, frame(packed, invalidOgg));
            check(LookPackage.validate(second, MAX, MAX).unpackedBytes() == raw.length, "server consumes opaque media");
            rejected(() -> decode(frame(packed, invalidOgg)));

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
        }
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

    private static void rejectedByBoth(Path path, byte[] packed, byte[] payload) throws Exception {
        byte[] invalid = frame(packed, payload);
        Files.write(path, invalid);
        rejected(() -> LookPackage.validate(path, MAX, MAX));
        rejected(() -> decode(invalid));
    }

    private static RawYsmModel sample() throws IOException {
        RawYsmModel model = new RawYsmModel();
        model.modelId = "/source/private/model.ysm";
        model.metadata.name = "editor metadata";
        model.properties.guiForeground = "/source/private/overlay.png";
        model.properties.defaultTexture = "skin";
        model.properties.heightScale = 0.9f;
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
        check(walk.loopMode == 1 && channel[0].equals("math.sin(query.anim_time * 360) * 15")
                && channel[1].equals(-86400f), "walking animation");
        check(walk.timelineEvents.getFirst().timestamp == 0.125f && walk.timelineEvents.getFirst().events.getFirst().equals(LONG_SOURCE)
                && walk.timelineEvents.getFirst().events.getLast().equals("return v.roaming.show_hands;")
                && walk.soundEffects.getFirst().timestamp == 0.25f && walk.soundEffects.getFirst().effectName.equals("step"), "animation events");
        var wave = model.mainEntity.animationFiles.get("extra").animations.get(model.properties.extraAnimations.get("extra0"));
        check(wave != null && ROAMING_EXPRESSION.equals(wave.boneAnimations.getFirst().rotation.getFirst().postData[0])
                && "variable.show_hands ? 1 : 0".equals(wave.blendWeight), "custom action and scalar/roaming configuration reads");
        RawKeyframe waveFrame = wave.boneAnimations.getFirst().rotation.getFirst();
        check(waveFrame.interpolationMode == 2 && waveFrame.hasPreData && waveFrame.postData[2].equals(1f)
                && waveFrame.preData[0].equals(-0f) && waveFrame.preData[1].equals(0f)
                && waveFrame.preData[2].equals(Float.MIN_VALUE), "bit-exact keyframe pre/post vectors");
        var states = model.mainEntity.animationControllerFiles.getFirst().controllers.get("controller.walk").states;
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
        int offset = new String(bytes, StandardCharsets.ISO_8859_1).indexOf(value);
        check(offset >= 0, "located synthetic field " + (value.length() > 40 ? value.substring(0, 40) : value));
        return offset;
    }

    private static RawYsmModel decode(byte[] bytes) throws IOException {
        return LookPackage.read(new ByteArrayInputStream(bytes), bytes.length, MAX);
    }

    private static byte[] frame(byte[] original, byte[] payload) throws IOException {
        var bytes = new ByteArrayOutputStream();
        bytes.write(original, 0, 8);
        try (var deflate = new DeflaterOutputStream(bytes)) {
            deflate.write(payload);
        }
        return bytes.toByteArray();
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
