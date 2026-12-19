package org.openysm.showcase.publication;

import com.github.luben.zstd.ZstdCompressCtx;
import com.github.luben.zstd.ZstdOutputStreamNoFinalizer;
import org.openysm.showcase.resource.pojo.RawYsmModel;
import org.openysm.showcase.resource.pojo.RawYsmModel.*;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HexFormat;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/** Deterministic local codec limits and concurrency checks. */
public final class LookPackageStress {
    private static final int PACKED_LIMIT = 4 << 20;
    private static final int BODY_LIMIT = 32 << 20;
    private static final int WORKERS = 4;
    private static final int ROUNDS = 12;
    private static final String MAX_NAME = "界".repeat(84) + "🦊";
    private static final String MAX_SOURCE = "return 1; /* " + " ".repeat((256 << 10) - 23) + "界🦊 */";
    private static final String SOURCE_128 = "return 1;" + " ".repeat(119);
    private static final int[] CHUNKS = {1, 3, 127, 4093, 65_536};

    public static void main(String[] args) throws Exception {
        Path scratch = Files.createTempDirectory("openysm-look-stress-");
        try {
            checkStreams(scratch.resolve("streams.pack"));
            LookPackage.Descriptor limits = checkLegacyModel(scratch.resolve("legacy.pack"));
            LookPackage.Descriptor expanded = checkLargerModel(scratch.resolve("expanded.pack"));
            checkResourceBudget(scratch.resolve("resource.pack"));
            checkPackedOnlyExpansion(scratch.resolve("expanded-beyond-256.pack"));
            checkStructuralNames(scratch.resolve("identifiers.pack"));
            LookPackage.Descriptor sources = checkSourceLimits(scratch.resolve("sources.pack"));
            checkFrameLimits();
            checkParallel(scratch);
            System.out.printf("Look package stress passed (%d concurrent pack/validate/read rounds, "
                            + "%d chunk sizes, legacy %d/%d bytes, expanded %d/%d bytes, expression limits %d/%d bytes)%n",
                    WORKERS * ROUNDS, CHUNKS.length, limits.packedBytes(), limits.unpackedBytes(),
                    expanded.packedBytes(), expanded.unpackedBytes(), sources.packedBytes(), sources.unpackedBytes());
        } finally {
            try (var files = Files.newDirectoryStream(scratch)) {
                for (Path file : files) Files.delete(file);
            }
            Files.delete(scratch);
        }
    }

    private static void checkStreams(Path target) throws Exception {
        RawYsmModel model = smallModel(29);
        var descriptor = LookPackage.pack(model, target, PACKED_LIMIT, BODY_LIMIT);
        byte[] packed = Files.readAllBytes(target);
        check(ByteBuffer.wrap(packed).getInt() == 0x59534d4c && ByteBuffer.wrap(packed).getInt(4) == 5, "v5 header bytes");
        check(descriptor.packedBytes() == packed.length, "exact packed size");
        check(descriptor.sha256().equals(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(packed))),
                "hash includes the complete packed frame");
        check(descriptor.equals(LookPackage.pack(model, target, packed.length, descriptor.unpackedBytes())), "exact pack limits");
        check(Arrays.equals(packed, Files.readAllBytes(target)), "exact pack bytes with exact limits");
        reject(LookPackage.Problem.PACKED_SIZE, () -> LookPackage.pack(model, target, packed.length - 1, BODY_LIMIT));
        reject(LookPackage.Problem.SIZE, () -> LookPackage.pack(model, target, PACKED_LIMIT, descriptor.unpackedBytes() - 1));

        byte[] suffixed = Arrays.copyOf(packed, packed.length + 1);
        suffixed[packed.length] = 71;
        for (int chunk : CHUNKS) {
            check(descriptor.equals(LookPackage.validate(new ChunkedInput(packed, chunk), packed.length, descriptor.unpackedBytes())),
                    "chunked validation descriptor");
            var stream = new ChunkedInput(suffixed, chunk);
            var modelCopy = LookPackage.readExact(stream, packed.length, descriptor.unpackedBytes());
            check(stream.read() == 71, "readExact leaves the next caller byte unread");
            checkSmallModel(model, modelCopy);
        }
        reject(() -> LookPackage.validate(new ChunkedInput(suffixed, 1), packed.length, BODY_LIMIT));
        reject(() -> LookPackage.readExact(new ChunkedInput(packed, 3), packed.length, descriptor.unpackedBytes() + 1));
        int[] truncations = {0, 7, 8, 12, 13, packed.length / 2, packed.length - 4, packed.length - 1};
        for (int length : truncations) {
            byte[] truncated = Arrays.copyOf(packed, length);
            reject(() -> LookPackage.validate(new ChunkedInput(truncated, 3), packed.length, BODY_LIMIT));
            reject(() -> LookPackage.readExact(new ChunkedInput(truncated, 1), packed.length, descriptor.unpackedBytes()));
        }
    }

    private static LookPackage.Descriptor checkLegacyModel(Path target) throws Exception {
        RawYsmModel model = model(2048, 2048, 31);
        var geometry = model.mainEntity.mainModel;
        var face = new RawFace();
        face.positions[3] = new float[]{65536f, -65536f, Float.MIN_VALUE};
        face.normal[0] = -0f;
        var cube = new RawCube();
        cube.faces = Collections.nCopies(6, face);
        for (int index = 0; index < 2048; index++) {
            var bone = new RawBone();
            bone.name = "bone" + index;
            if (index % 64 != 0) bone.parentName = "bone" + (index - 1);
            bone.cubes = Collections.nCopies(8, cube);
            geometry.bones.add(bone);
        }
        var animation = animation(model, "limit");
        var rotation = animation.boneAnimations;
        for (int index = 0; index < 1025; index++) {
            var channel = new RawBoneAnimation();
            channel.boneName = geometry.bones.get(index).name;
            if (index < 48) {
                for (int frame = 0; frame < 4096; frame++) {
                    var keyframe = new RawKeyframe();
                    keyframe.timestamp = frame;
                    keyframe.postData = new Object[]{-0f, 1f, frame * 0.5f};
                    channel.rotation.add(keyframe);
                }
            }
            rotation.add(channel);
        }
        // The first name is referenced and the last remains literal after the name table fills.
        for (int index : new int[]{0, 1024}) {
            var repeated = new RawBoneAnimation();
            repeated.boneName = rotation.get(index).boneName;
            rotation.add(repeated);
        }
        var descriptor = LookPackage.pack(model, target, PACKED_LIMIT, BODY_LIMIT);
        check(descriptor.unpackedBytes() == 28_685_131, "exact v5 model body size");
        check(LookPackage.validate(target, descriptor.packedBytes(), descriptor.unpackedBytes()).equals(descriptor), "model limit validation");
        RawYsmModel decoded;
        try (var stream = Files.newInputStream(target)) {
            decoded = LookPackage.readExact(stream, descriptor.packedBytes(), descriptor.unpackedBytes());
        }
        var bones = decoded.mainEntity.mainModel.bones;
        check(bones.size() == 2048 && bones.get(63).parentName.equals("bone62") && bones.get(64).parentName.isEmpty(),
                "2048 bones and depth-64 chains");
        int cubes = 0;
        int faces = 0;
        for (var bone : bones) {
            cubes += bone.cubes.size();
            for (var value : bone.cubes) faces += value.faces.size();
        }
        check(cubes == 16_384 && faces == 98_304, "exact geometry totals");
        var lastFace = bones.getLast().cubes.getLast().faces.getLast();
        check(Arrays.equals(lastFace.positions[3], face.positions[3]) && Float.floatToRawIntBits(lastFace.normal[0]) == 0x80000000,
                "face coordinate limits, signed zero and subnormal");
        var channels = decoded.mainEntity.animationFiles.get("main").animations.get("limit").boneAnimations;
        check(channels.stream().mapToInt(channel -> channel.rotation.size()).sum() == 196_608, "exact keyframe total");
        var lastFrame = channels.get(47).rotation.getLast();
        check(lastFrame.timestamp == 4095f && lastFrame.postData[0].equals(-0f) && lastFrame.postData[1].equals(1f)
                && lastFrame.postData[2].equals(2047.5f), "last keyframe preserves vector and time");
        check(channels.get(1025).boneName.equals("bone0") && channels.getLast().boneName.equals("bone1024"),
                "bone name reference and literal after table saturation");
        var texture = decoded.mainEntity.textures.get(MAX_NAME);
        check(texture.width == 2048 && texture.height == 2048 && texture.imageFormat == -1
                && Arrays.equals(texture.data, model.mainEntity.textures.get(MAX_NAME).data), "maximum-dimension RGBA");

        cube.faces = Collections.nCopies(7, face);
        reject(() -> LookPackage.pack(model, target, PACKED_LIMIT, BODY_LIMIT));
        cube.faces = Collections.nCopies(6, face);
        geometry.bones.get(64).parentName = "bone63";
        reject(() -> LookPackage.pack(model, target, PACKED_LIMIT, BODY_LIMIT));
        geometry.bones.get(64).parentName = null;

        model.mainEntity.textures.get(MAX_NAME).width++;
        reject(LookPackage.Problem.TEXTURE, () -> LookPackage.pack(model, target, PACKED_LIMIT, BODY_LIMIT));
        return descriptor;
    }

    private static LookPackage.Descriptor checkLargerModel(Path target) throws Exception {
        RawYsmModel model = model(1, 1, 11);
        var geometry = model.mainEntity.mainModel;
        var cube = new RawCube();
        cube.faces = Collections.nCopies(6, new RawFace());
        for (int i = 0; i < 2050; i++) {
            var bone = new RawBone();
            bone.name = "expanded" + i;
            if (i == 0) bone.cubes = Collections.nCopies(16_385, cube);
            geometry.bones.add(bone);
        }
        var large = animation(model, "expanded");
        var track = new RawBoneAnimation();
        track.boneName = geometry.bones.getFirst().name;
        var frame = new RawKeyframe();
        frame.timestamp = 1.5f;
        frame.postData = new Object[]{0f, 1f, -0f};
        track.rotation = Collections.nCopies(200_000, frame);
        large.boneAnimations.add(track);
        var emptyTrack = new RawBoneAnimation();
        emptyTrack.boneName = track.boneName;
        large.boneAnimations.addAll(Collections.nCopies(32_769, emptyTrack));
        large.timelineEvents = Collections.nCopies(8200, new RawTimelineEvent());
        var animations = model.mainEntity.animationFiles.get("main").animations;
        for (int i = 0; i < 2050; i++) {
            var clip = new RawAnimation();
            clip.name = "clip" + i;
            animations.put(clip.name, clip);
        }
        for (int i = 0; i < 16; i++) model.mainEntity.animationFiles.put("slot" + i, new RawAnimationFile());
        for (int i = 0; i < 33; i++) {
            var texture = new RawTexture();
            texture.name = "texture" + i;
            texture.width = texture.height = 1;
            texture.imageFormat = -1;
            texture.data = new byte[]{12, 34, 56, -1};
            model.mainEntity.textures.put(texture.name, texture);
        }
        for (int i = 0; i < 33; i++) model.mainEntity.animationControllerFiles.add(new RawAnimationControllerFile());
        var controllers = model.mainEntity.animationControllerFiles.getFirst().controllers;
        for (int i = 0; i < 257; i++) {
            var controller = new RawAnimationController();
            controller.animationName = "controller" + i;
            controllers.put(controller.animationName, controller);
        }
        var controller = controllers.get("controller0");
        for (int i = 0; i < 2050; i++) {
            var state = new RawControllerState();
            state.name = "state" + i;
            controller.states.add(state);
        }
        controller.states.getFirst().transitions = Collections.nCopies(8200, java.util.Map.entry("state1", ""));
        var attachment = new RawSubEntity();
        attachment.model = new RawGeometry();
        attachment.textures.put(MAX_NAME, model.mainEntity.textures.get(MAX_NAME));
        attachment.textures.put("texture0", model.mainEntity.textures.get("texture0"));
        model.vehicles.addAll(Collections.nCopies(17, attachment));
        for (int i = 0; i < 65; i++) model.languageFiles.put("locale" + i, new RawLanguageFile());

        var descriptor = LookPackage.pack(model, target, PACKED_LIMIT, BODY_LIMIT);
        check(descriptor.equals(LookPackage.validate(target, PACKED_LIMIT, BODY_LIMIT)), "stream validation accepts expanded model");
        try (var input = Files.newInputStream(target)) {
            var copy = LookPackage.readExact(input, descriptor.packedBytes(), descriptor.unpackedBytes());
            var entity = copy.mainEntity;
            var bones = entity.mainModel.bones;
            check(bones.size() == 2050 && bones.getFirst().cubes.size() == 16_385
                    && bones.getFirst().cubes.stream().mapToInt(c -> c.faces.size()).sum() == 98_310, "expanded geometry");
            var clip = entity.animationFiles.get("main").animations.get("expanded");
            var frames = clip.boneAnimations.getFirst().rotation;
            check(frames.size() == 200_000 && frames.getLast().timestamp == 1.5f
                    && Arrays.equals(frames.getLast().postData, frame.postData), "200000 frames in one channel");
            check(entity.animationFiles.size() == 17 && entity.animationFiles.get("main").animations.size() == 2051
                    && clip.boneAnimations.size() == 32_770 && clip.timelineEvents.size() == 8200,
                    "expanded animation files, clips, tracks and events");
            var file = entity.animationControllerFiles.getFirst();
            var states = file.controllers.get("controller0").states;
            check(entity.animationControllerFiles.size() == 33 && file.controllers.size() == 257
                    && states.size() == 2050 && states.getFirst().transitions.size() == 8200,
                    "expanded controller files, controllers, states and edges");
            int attachmentTextures = copy.vehicles.stream().mapToInt(vehicle -> vehicle.textures.size()).sum();
            check(entity.textures.size() == 34 && attachmentTextures + entity.textures.size() == 68
                    && copy.vehicles.size() == 17 && copy.languageFiles.size() == 65, "expanded textures, attachments and locales");
        }
        reject(LookPackage.Problem.PACKED_SIZE,
                () -> LookPackage.pack(model, target, descriptor.packedBytes() - 1, BODY_LIMIT));
        return descriptor;
    }

    private static void checkStructuralNames(Path target) throws Exception {
        var model = model(1, 1, 17);
        var file = new RawAnimationControllerFile();
        var controller = new RawAnimationController();
        controller.animationName = "test";
        controller.initialState = "initial";
        file.controllers.put(controller.animationName, controller);
        model.mainEntity.animationControllerFiles.add(file);
        var state = new RawControllerState();
        state.name = controller.initialState;
        controller.states.add(state);
        // Repeated usages of the same identifiers cost collection storage but only two pool entries.
        state.transitions = new ArrayList<>(Collections.nCopies(65_536, java.util.Map.entry("next", "")));
        var descriptor = LookPackage.pack(model, target, PACKED_LIMIT, BODY_LIMIT);
        check(descriptor.equals(LookPackage.validate(target, PACKED_LIMIT, BODY_LIMIT)), "shared identifiers use one pool entry each");
        for (int i = 0; i < state.transitions.size(); i++) {
            state.transitions.set(i, java.util.Map.entry("target" + i, ""));
        }
        reject(LookPackage.Problem.RESOURCE, () -> LookPackage.pack(model, target, PACKED_LIMIT, BODY_LIMIT));
    }

    private static void checkResourceBudget(Path target) throws Exception {
        var model = model(1, 1, 3);
        var animation = animation(model, "resource");
        var track = new RawBoneAnimation();
        track.boneName = "bone";
        var frame = new RawKeyframe();
        frame.postData = new Object[]{0f, 0f, 0f};
        track.rotation = Collections.nCopies(265_000, frame);
        animation.boneAnimations.add(track);
        var oneTrack = LookPackage.pack(model, target, PACKED_LIMIT, BODY_LIMIT);
        check(oneTrack.equals(LookPackage.validate(target, PACKED_LIMIT, BODY_LIMIT)), "one large channel fits the budget");
        track.position = track.rotation;
        var twoTracks = LookPackage.pack(model, target, PACKED_LIMIT, BODY_LIMIT);
        check(twoTracks.equals(LookPackage.validate(target, PACKED_LIMIT, BODY_LIMIT)),
                "current profile does not apply aggregate decoded-object estimates");
        check(LookPackage.verifyBody(target, PACKED_LIMIT, BODY_LIMIT).readers().equals(java.util.Set.of(LookPackage.Profile.CURRENT)),
                "repetitive samples are v20 only");
        reject(LookPackage.Problem.RESOURCE, () -> LookPackage.validate(target, PACKED_LIMIT, BODY_LIMIT, LookPackage.Profile.V19));

        // Highly repetitive valid samples are not rejected by an estimated decoded-resource budget.
        var raw = new ByteArrayOutputStream();
        LookPackagePayload.write(new DataOutputStream(raw), () -> BODY_LIMIT - raw.size(), model);
        byte[] tiny = frame(raw.toByteArray(), 20, false);
        check(LookPackage.validate(new ByteArrayInputStream(tiny), tiny.length, BODY_LIMIT).unpackedBytes() == raw.size(),
                "current validation accepts repetitive samples");
        check(!LookPackage.read(new ByteArrayInputStream(tiny), tiny.length, BODY_LIMIT).mainEntity.animationFiles.isEmpty(),
                "current reader keeps repetitive samples");

        // Real samples have distinct times. Require a dense animation to survive the entire
        // new path without moving the v17 limit or depending on the writer's maxPacked.
        track.rotation = denseSamples(530_000);
        track.position = Collections.emptyList();
        var dense = LookPackage.pack(model, target, PACKED_LIMIT, BODY_LIMIT);
        var classified = LookPackage.verifyBody(target, dense.packedBytes(), dense.unpackedBytes());
        check(dense.equals(classified.descriptor()) && classified.readers().equals(
                java.util.Set.of(LookPackage.Profile.CURRENT, LookPackage.Profile.V19)), "v19 keeps its earned keyframe allowance");
        check(dense.equals(LookPackage.validate(target, PACKED_LIMIT, BODY_LIMIT, LookPackage.Profile.V19)),
                "v19 direct preflight agrees with the server");
        try (var in = Files.newInputStream(target)) {
            var copy = LookPackage.readExact(in, dense.packedBytes(), dense.unpackedBytes());
            var decoded = copy.mainEntity.animationFiles.get("main").animations.get("resource").boneAnimations.getFirst().rotation;
            check(decoded.size() == track.rotation.size() && decoded.getLast().timestamp == track.rotation.getLast().timestamp
                    && Arrays.equals(decoded.getLast().postData, track.rotation.getLast().postData), "dense samples kept exactly");
        }
        reject(LookPackage.Problem.RESOURCE, () -> LookPackage.validate(target, PACKED_LIMIT, BODY_LIMIT, LookPackage.Profile.V17));
        reject(LookPackage.Problem.RESOURCE, () -> LookPackage.pack(model, target, PACKED_LIMIT, BODY_LIMIT, LookPackage.Profile.V17));
        // A very dense channel still fits the declared frame and packed cap.
        track.rotation = Collections.nCopies(3_000_000, frame);
        var many = LookPackage.pack(model, target, PACKED_LIMIT, BODY_LIMIT);
        check(many.packedBytes() <= PACKED_LIMIT && many.unpackedBytes() < BODY_LIMIT,
                "large current channel follows the configured packed-byte limit");
    }

    private static void checkPackedOnlyExpansion(Path target) throws Exception {
        var model = model(1, 1, 31);
        model.mainEntity.textures.clear();
        byte[] zeroPixels = new byte[4 << 20];
        for (int i = 0; i < 65; i++) {
            var texture = new RawTexture();
            texture.name = "mass" + i;
            texture.width = texture.height = 1024;
            texture.imageFormat = -1;
            texture.data = zeroPixels;
            model.mainEntity.textures.put(texture.name, texture);
        }
        model.properties.defaultTexture = "mass0";
        var descriptor = LookPackage.pack(model, target, PACKED_LIMIT);
        check(descriptor.unpackedBytes() > 256L * 1024 * 1024 && descriptor.packedBytes() < PACKED_LIMIT,
                "body beyond 256 MiB is accepted below the configured packed limit");
        check(LookPackage.verifyBody(target, PACKED_LIMIT, descriptor.unpackedBytes()).readers().equals(java.util.Set.of(LookPackage.Profile.CURRENT)),
                "server-side streaming validation does not enforce decoded-size policy");
    }

    private static java.util.List<RawKeyframe> denseSamples(int count) {
        return new java.util.AbstractList<>() {
            @Override public int size() { return count; }
            @Override public RawKeyframe get(int i) {
                int bits = 0x3f000000 | ((i * 0x9e3779b9) >>> 9);
                var key = new RawKeyframe(new Object[]{Float.intBitsToFloat(bits), 1f, -0f}, null);
                key.timestamp = i / 20f;
                return key;
            }
        };
    }

    /** Native frames that previously exceeded the estimated keyframe budget now pass unchanged. */
    public static void checkNativeDensePacking() throws Exception {
        var model = model(1, 1, 3);
        var track = new RawBoneAnimation();
        track.boneName = "bone";
        track.rotation = denseSamples(680_000);
        animation(model, "resource").boneAnimations.add(track);
        Path target = Files.createTempFile("showcase-dense-", ".look");
        try {
            var result = LookPackage.pack(model, target, PACKED_LIMIT, BODY_LIMIT);
            check(result.equals(LookPackage.validate(target, PACKED_LIMIT, BODY_LIMIT)), "native frame and hash");
            reject(LookPackage.Problem.RESOURCE,
                    () -> LookPackage.validate(target, PACKED_LIMIT, BODY_LIMIT, LookPackage.Profile.V19));
            try (var in = Files.newInputStream(target)) {
                var copy = LookPackage.readExact(in, result.packedBytes(), result.unpackedBytes());
                var frames = copy.mainEntity.animationFiles.get("main").animations.get("resource").boneAnimations.getFirst().rotation;
                check(frames.size() == track.rotation.size() && Arrays.equals(frames.getLast().postData,
                        track.rotation.getLast().postData), "JNI packing preserves dense animation");
            }
            reject(LookPackage.Problem.PACKED_SIZE, () -> LookPackage.pack(model, target, result.packedBytes() - 1, BODY_LIMIT));
            reject(LookPackage.Problem.RESOURCE,
                    () -> LookPackage.pack(model, target, PACKED_LIMIT, BODY_LIMIT, LookPackage.Profile.V17));
        } finally {
            Files.deleteIfExists(target);
        }
    }

    private static LookPackage.Descriptor checkSourceLimits(Path target) throws Exception {
        var model = model(1, 1, 5);
        var animation = animation(model, "source");
        for (int i = 0; i < 64; i++) {
            var event = new RawTimelineEvent();
            event.timestamp = i;
            event.events = Collections.nCopies(1024, SOURCE_128);
            animation.timelineEvents.add(event);
        }
        var descriptor = LookPackage.pack(model, target, PACKED_LIMIT, BODY_LIMIT);
        check(descriptor.unpackedBytes() == 8_520_648, "exact v5 expression body size");
        check(descriptor.equals(LookPackage.validate(target, PACKED_LIMIT, BODY_LIMIT)), "65536 items and 8 MiB of expression source");
        try (var input = Files.newInputStream(target)) {
            var decoded = LookPackage.readExact(input, descriptor.packedBytes(), descriptor.unpackedBytes());
            var events = decoded.mainEntity.animationFiles.get("main").animations.get("source").timelineEvents;
            check(events.size() == 64 && events.getLast().events.size() == 1024
                    && SOURCE_128.equals(events.getLast().events.getLast()), "exact expression source materialized");
        }
        animation.blendWeight = "";
        var moreItems = LookPackage.pack(model, target, PACKED_LIMIT, BODY_LIMIT);
        check(moreItems.equals(LookPackage.validate(target, PACKED_LIMIT, BODY_LIMIT)), "65537 sources at the same byte budget");
        animation.blendWeight = MAX_SOURCE;
        animation.timelineEvents.getLast().events = Collections.nCopies(1023, SOURCE_128);
        reject(LookPackage.Problem.EXPRESSION, () -> LookPackage.pack(model, target, PACKED_LIMIT, BODY_LIMIT));

        animation.timelineEvents.removeLast();
        animation.timelineEvents.removeLast();
        var maxItem = LookPackage.pack(model, target, PACKED_LIMIT, BODY_LIMIT);
        check(maxItem.equals(LookPackage.validate(target, PACKED_LIMIT, BODY_LIMIT)), "256 KiB text at the 8 MiB aggregate limit");
        try (var input = Files.newInputStream(target)) {
            var decoded = LookPackage.readExact(input, maxItem.packedBytes(), maxItem.unpackedBytes());
            check(MAX_SOURCE.equals(decoded.mainEntity.animationFiles.get("main").animations.get("source").blendWeight),
                    "maximum text with supplementary UTF-8 near the end");
        }
        animation.blendWeight = MAX_SOURCE + " ";
        reject(() -> LookPackage.pack(model, target, PACKED_LIMIT, BODY_LIMIT));
        return descriptor;
    }

    private static void checkFrameLimits() throws Exception {
        var model = model(1024, 512, 7);
        var raw = new ByteArrayOutputStream();
        LookPackagePayload.write(new DataOutputStream(raw), () -> BODY_LIMIT - raw.size(), model);
        byte[] body = raw.toByteArray();
        check(body.length > 2 << 20, "body crosses the native history window size");
        byte[] allowed = frame(body, 20, false);
        byte[] wider = frame(body, 21, false);
        // Streaming compressors encode the window in the one-byte descriptor after the frame flags.
        check((allowed[12] & 32) == 0 && Byte.toUnsignedInt(allowed[13]) == 80
                && (wider[12] & 32) == 0 && Byte.toUnsignedInt(wider[13]) == 88, "1 MiB and 2 MiB frame window descriptors");
        check(LookPackage.validate(new ChunkedInput(allowed, 4093), allowed.length, body.length).unpackedBytes() == body.length,
                "1 MiB declared window accepted at the exact output budget");
        reject(() -> LookPackage.validate(new ChunkedInput(wider, 4093), wider.length, body.length));
        byte[] trailing = frame(body, 20, true);
        reject(() -> LookPackage.validate(new ChunkedInput(trailing, 4093), trailing.length, body.length));
        reject(() -> LookPackage.validate(new ChunkedInput(trailing, 4093), trailing.length, body.length + 1));

        byte[] exactWindow = Arrays.copyOf(body, 1 << 20);
        byte[] single = singleSegmentFrame(exactWindow);
        // Compare the raw stream so this case checks framing independently of the model schema.
        try (var input = new LookPackageFrame.Input(new ChunkedInput(Arrays.copyOfRange(single, 8, single.length), 4093))) {
            check(Arrays.equals(input.readAllBytes(), exactWindow), "single segment at the exact window cap decoded exactly");
        }
        byte[] widerByOne = Arrays.copyOf(body, exactWindow.length + 1);
        byte[] singleWide = singleSegmentFrame(widerByOne);
        reject(() -> new LookPackageFrame.Input(new ChunkedInput(Arrays.copyOfRange(singleWide, 8, singleWide.length), 4093)).close());
    }

    private static byte[] singleSegmentFrame(byte[] body) throws IOException {
        try (var compressor = new ZstdCompressCtx().setWindowLog(22).setChecksum(true)) {
            byte[] frame = compressor.compress(body);
            check((frame[4] & 0x20) != 0, "one-shot encoder writes a single-segment header");
            var bytes = new ByteArrayOutputStream(8 + frame.length);
            var header = new DataOutputStream(bytes);
            header.writeInt(0x59534d4c);
            header.writeInt(LookPackage.VERSION);
            bytes.write(frame);
            return bytes.toByteArray();
        }
    }

    private static byte[] frame(byte[] body, int window, boolean trailing) throws IOException {
        var bytes = new ByteArrayOutputStream();
        var header = new DataOutputStream(bytes);
        header.writeInt(0x59534d4c);
        header.writeInt(LookPackage.VERSION);
        try (var compressed = new ZstdOutputStreamNoFinalizer(bytes).setWindowLog(window).setChecksum(true)) {
            compressed.write(body);
            if (trailing) compressed.write(0);
        }
        return bytes.toByteArray();
    }

    private static void checkParallel(Path scratch) throws Exception {
        var shared = smallModel(101);
        Path referenceFile = scratch.resolve("reference.pack");
        var reference = LookPackage.pack(shared, referenceFile, PACKED_LIMIT, BODY_LIMIT);
        byte[] expected = Files.readAllBytes(referenceFile);
        var ready = new CountDownLatch(WORKERS);
        var release = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(WORKERS)) {
            var results = new ArrayList<Future<?>>();
            for (int worker = 0; worker < WORKERS; worker++) {
                Path target = scratch.resolve("worker-" + worker + ".pack");
                var independent = smallModel(200 + worker);
                results.add(executor.submit(() -> {
                    ready.countDown();
                    check(release.await(10, TimeUnit.SECONDS), "parallel start");
                    for (int round = 0; round < ROUNDS; round++) {
                        var source = round % 2 == 0 ? shared : independent;
                        var descriptor = LookPackage.pack(source, target, PACKED_LIMIT, BODY_LIMIT);
                        byte[] packed = Files.readAllBytes(target);
                        if (source == shared) {
                            check(descriptor.equals(reference) && Arrays.equals(packed, expected), "parallel deterministic pack");
                        }
                        int chunk = CHUNKS[round % CHUNKS.length];
                        check(descriptor.equals(LookPackage.validate(new ChunkedInput(packed, chunk), packed.length,
                                descriptor.unpackedBytes())), "parallel validation");
                        checkSmallModel(source, LookPackage.readExact(new ChunkedInput(packed, chunk), packed.length,
                                descriptor.unpackedBytes()));
                    }
                    return null;
                }));
            }
            try {
                check(ready.await(10, TimeUnit.SECONDS), "parallel workers ready");
            } finally {
                release.countDown();
            }
            for (var result : results) result.get(30, TimeUnit.SECONDS);
        }
    }

    private static RawYsmModel smallModel(int seed) {
        var model = model(19, 17, seed);
        var animation = animation(model, "edge");
        animation.blendWeight = MAX_SOURCE;
        var channel = new RawBoneAnimation();
        channel.boneName = MAX_NAME;
        var keyframe = new RawKeyframe();
        keyframe.timestamp = -0f;
        keyframe.postData = new Object[]{"return 1; /* 界🦊 */", -0f, Float.MIN_VALUE};
        channel.rotation.add(keyframe);
        animation.boneAnimations.add(channel);
        return model;
    }

    private static RawYsmModel model(int width, int height, int seed) {
        var result = new RawYsmModel();
        result.mainEntity.mainModel = new RawGeometry();
        result.properties.defaultTexture = MAX_NAME;
        var texture = new RawTexture();
        texture.name = MAX_NAME;
        texture.width = width;
        texture.height = height;
        texture.imageFormat = -1;
        texture.data = new byte[width * height * 4];
        byte[] noise = new byte[Math.min(texture.data.length, 160 << 10)];
        new Random(seed).nextBytes(noise);
        System.arraycopy(noise, 0, texture.data, 0, noise.length);
        result.mainEntity.textures.put(texture.name, texture);
        return result;
    }

    private static RawAnimation animation(RawYsmModel model, String name) {
        var animation = new RawAnimation();
        animation.name = name;
        animation.length = 86400f;
        var file = new RawAnimationFile();
        file.animations.put(name, animation);
        model.mainEntity.animationFiles.put("main", file);
        return animation;
    }

    private static void checkSmallModel(RawYsmModel expected, RawYsmModel actual) {
        check(MAX_NAME.equals(actual.properties.defaultTexture)
                && Arrays.equals(expected.mainEntity.textures.get(MAX_NAME).data, actual.mainEntity.textures.get(MAX_NAME).data),
                "256-byte Unicode texture name and exact pixel data");
        var animation = actual.mainEntity.animationFiles.get("main").animations.get("edge");
        var channel = animation.boneAnimations.getFirst();
        var keyframe = channel.rotation.getFirst();
        check(MAX_NAME.equals(channel.boneName) && MAX_SOURCE.equals(animation.blendWeight)
                && Float.floatToRawIntBits(keyframe.timestamp) == 0x80000000
                && Arrays.equals(keyframe.postData, new Object[]{"return 1; /* 界🦊 */", -0f, Float.MIN_VALUE}),
                "256 KiB expression, supplementary UTF-8 and exact float bits");
    }

    private static void reject(IoAction action) throws Exception {
        reject(null, action);
    }

    private static void reject(LookPackage.Problem problem, IoAction action) throws Exception {
        try {
            action.run();
        } catch (IOException expected) {
            if (problem != null) {
                check(expected instanceof LookPackage.Rejected rejection && rejection.problem() == problem,
                        "diagnostic category " + problem + " for " + expected);
            }
            return;
        }
        throw new AssertionError("out-of-bounds package was accepted");
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    @FunctionalInterface
    private interface IoAction {
        void run() throws IOException;
    }

    private static final class ChunkedInput extends InputStream {
        private final ByteArrayInputStream input;
        private final int chunk;

        ChunkedInput(byte[] bytes, int chunk) {
            input = new ByteArrayInputStream(bytes);
            this.chunk = chunk;
        }

        @Override public int read() { return input.read(); }

        @Override public int read(byte[] bytes, int offset, int length) {
            return input.read(bytes, offset, Math.min(length, chunk));
        }

        @Override public void close() { throw new AssertionError("the caller owns the input"); }
    }
}
