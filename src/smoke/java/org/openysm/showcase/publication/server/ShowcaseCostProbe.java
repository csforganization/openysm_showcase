package org.openysm.showcase.publication.server;

import com.sun.management.ThreadMXBean;
import org.openysm.showcase.capability.fabric.VehicleModelComponent;
import org.openysm.showcase.internal.zstd.ModelZstd;
import org.openysm.showcase.publication.LookPackage;
import org.openysm.showcase.resource.pojo.RawYsmModel;
import org.openysm.showcase.resource.pojo.RawYsmModel.*;

import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/** Repeatable single-thread costs. This is diagnostic output, never a timing gate. */
public final class ShowcaseCostProbe {
    private static final ThreadMXBean THREAD = ManagementFactory.getPlatformMXBean(ThreadMXBean.class);
    private static volatile Object sink;

    @FunctionalInterface
    private interface Operation { Object run(int iteration) throws Exception; }

    private static void measure(String label, int count, Operation operation) throws Exception {
        long[] cpu = new long[7], allocated = new long[7];
        for (int batch = -3; batch < cpu.length; batch++) {
            long before = THREAD.getCurrentThreadCpuTime();
            long bytes = THREAD.getCurrentThreadAllocatedBytes();
            for (int i = 0; i < count; i++) sink = operation.run(i);
            long used = THREAD.getCurrentThreadAllocatedBytes() - bytes;
            long elapsed = THREAD.getCurrentThreadCpuTime() - before;
            if (batch >= 0) {
                allocated[batch] = used / count;
                cpu[batch] = elapsed / count;
            }
        }
        Arrays.sort(cpu);
        Arrays.sort(allocated);
        System.out.printf("cost %s ops=%d cpu_ns/op=%d allocated_B/op=%d%n", label, count, cpu[3], allocated[3]);
    }

    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("showcase-cost-");
        try {
            Path frame = root.resolve("frame.look");
            for (String codec : new String[]{"java", "jni"}) {
                if (codec.equals("jni")) ModelZstd.enableZstdNet();
                verify(codec, frame, 0, 0);
                verify(codec, frame, 32_768, 0);
                verify(codec, frame, 0, 4096);
            }
            var state = new HashMap<String, Float>();
            for (int i = 0; i < 64; i++) state.put("v.control_" + i, (float) i);
            var previous = Map.copyOf(state);
            var same = Map.of("v.control_7", 7f);
            var change = Map.of("v.control_7", 10f);
            measure("repeat-value", 10_000, i -> ShowcaseMotionStore.merge(previous, same));
            measure("change-value", 10_000, i -> ShowcaseMotionStore.merge(previous, change));
            // Registered on every entity, including those which never carry a rider.
            measure("unused-vehicle-component", 32_768, i -> new VehicleModelComponent());
            var saved = new ShowcaseSavedLooks(root);
            UUID[] blobs = new UUID[1024];
            for (int i = 0; i < blobs.length; i++) {
                blobs[i] = new UUID(42, i);
                var descriptor = new LookPackage.Descriptor("%064x".formatted(i), 64, 128);
                var entry = new ShowcaseSavedLooks.Entry("fixture", "skin", blobs[i], descriptor);
                if (!saved.put(new UUID(10, i), entry)) throw new AssertionError("fixture write failed");
            }
            measure("body-references", 16_384, i -> saved.references(blobs[i % blobs.length]));
        } finally {
            try (var paths = Files.walk(root)) {
                for (var path : paths.sorted(Collections.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }

    private static void verify(String codec, Path path, int events, int nodes) throws Exception {
        var model = new RawYsmModel();
        model.mainEntity.mainModel = new RawGeometry();
        var skin = new RawTexture();
        skin.name = "skin";
        skin.width = skin.height = 256;
        skin.imageFormat = -1;
        skin.data = new byte[256 * 256 * 4];
        new Random(126).nextBytes(skin.data);
        model.mainEntity.textures.put(skin.name, skin);
        var clip = new RawAnimation();
        clip.name = "idle";
        clip.length = 100;
        clip.timelineEvents = Collections.nCopies(events, new RawTimelineEvent());
        var file = new RawAnimationFile();
        file.animations.put(clip.name, clip);
        model.mainEntity.animationFiles.put("main", file);
        if (nodes != 0) {
            var controllers = new RawAnimationControllerFile();
            var controller = new RawAnimationController();
            controller.animationName = "cost";
            controllers.controllers.put(controller.animationName, controller);
            model.mainEntity.animationControllerFiles.add(controllers);
            for (int i = 0; i < nodes; i++) {
                var bone = new RawBone();
                bone.name = "node" + i;
                if (i > 0) bone.parentName = "node" + ((i - 1) / 2);
                model.mainEntity.mainModel.bones.add(bone);
                var animation = new RawAnimation();
                animation.name = "move" + i;
                file.animations.put(animation.name, animation);
                var state = new RawControllerState();
                state.name = "state" + i;
                controller.states.add(state);
            }
        }
        var descriptor = LookPackage.pack(model, path, 4 << 20);
        System.out.printf("frame events=%d nodes=%d %s%n", events, nodes, descriptor);
        String label = nodes == 0 ? "verify-" + events : "hierarchy-" + nodes;
        measure(codec + "-" + label, 12, i -> {
            var body = LookPackage.verifyBody(path, descriptor.packedBytes(), descriptor.unpackedBytes());
            if (!body.descriptor().equals(descriptor) || !body.textures().contains("skin")) throw new AssertionError();
            return body;
        });
    }
}
