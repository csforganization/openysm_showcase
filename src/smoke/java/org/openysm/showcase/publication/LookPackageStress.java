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
            LookPackage.Descriptor limits = checkModelLimits(scratch.resolve("limits.pack"));
            LookPackage.Descriptor sources = checkSourceLimits(scratch.resolve("sources.pack"));
            checkFrameLimits();
            checkParallel(scratch);
            System.out.printf("Look package stress passed (%d concurrent pack/validate/read rounds, "
                            + "%d chunk sizes, model limits %d/%d bytes, expression limits %d/%d bytes)%n",
                    WORKERS * ROUNDS, CHUNKS.length, limits.packedBytes(), limits.unpackedBytes(),
                    sources.packedBytes(), sources.unpackedBytes());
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

    private static LookPackage.Descriptor checkModelLimits(Path target) throws Exception {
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

        var firstChannel = rotation.getFirst();
        firstChannel.rotation.add(firstChannel.rotation.getLast());
        reject(() -> LookPackage.pack(model, target, PACKED_LIMIT, BODY_LIMIT));
        firstChannel.rotation.removeLast();
        rotation.getLast().rotation.add(firstChannel.rotation.getFirst());
        reject(LookPackage.Problem.KEYFRAMES, () -> LookPackage.pack(model, target, PACKED_LIMIT, BODY_LIMIT));
        rotation.getLast().rotation.clear();

        model.mainEntity.armModel = new RawGeometry();
        model.mainEntity.armModel.bones.add(geometry.bones.getFirst());
        reject(() -> LookPackage.pack(model, target, PACKED_LIMIT, BODY_LIMIT));
        model.mainEntity.armModel = null;
        geometry.bones.get(64).parentName = "bone63";
        reject(() -> LookPackage.pack(model, target, PACKED_LIMIT, BODY_LIMIT));
        geometry.bones.get(64).parentName = null;

        model.mainEntity.textures.get(MAX_NAME).width++;
        reject(LookPackage.Problem.TEXTURE, () -> LookPackage.pack(model, target, PACKED_LIMIT, BODY_LIMIT));
        return descriptor;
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
        reject(LookPackage.Problem.EXPRESSION, () -> LookPackage.pack(model, target, PACKED_LIMIT, BODY_LIMIT));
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
