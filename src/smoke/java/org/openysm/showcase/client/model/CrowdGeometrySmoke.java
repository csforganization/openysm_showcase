package org.openysm.showcase.client.model;

import org.openysm.showcase.geckolib3.geo.render.built.GeoBone;
import org.openysm.showcase.geckolib3.geo.render.built.GeoModel;
import org.openysm.showcase.resource.models.GeometryDescription;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/** Exercise bounded scheduling and native-cache ownership without a game window. */
public final class CrowdGeometrySmoke {
    private CrowdGeometrySmoke() {}

    public static void run(boolean nativeEnabled) throws ReflectiveOperationException {
        var queue = new ArrayDeque<Runnable>();
        var now = new AtomicLong(-100); // nanoTime() has no guaranteed sign.
        var budget = new Semaphore(1024);
        var lane = new CrowdGeometry.Lane(task -> {
            if (queue.size() == 1) throw new RejectedExecutionException();
            queue.addLast(task);
        }, budget, 1024, now::get);
        GeoModel original = mesh(() -> {});
        var first = new CrowdGeometry(original, lane);
        var second = new CrowdGeometry(original, lane);
        check(queue.isEmpty(), "idle models do no background work");
        for (int i = 0; i < 40; i++) check(first.request() == original, "pending requests render the original");
        check(queue.size() == 1, "many entities using one model only submit one job");
        check(second.request() == original && queue.size() == 1, "a full queue must not block or enqueue more");
        work(queue);
        check(second.request() == original && queue.isEmpty(), "rejection cooldown prevents a retry every frame");

        GeoModel reduced = first.request();
        check(reduced != original && reduced.bakedBones().getFirst().cubes.size() == 4, "publish the prepared subset");
        int packed = (int) reduced.packedNativeCacheBytes();
        check(budget.availablePermits() == 1024 - packed, "hold exactly one reservation for a shared model");
        var nativeHandle = GeoModel.class.getDeclaredField("nativeModelHandle");
        nativeHandle.setAccessible(true);
        check((nativeHandle.getLong(reduced) != 0) == nativeEnabled, "native cache is built before the first world draw");
        // The second job can retry after queue saturation, but not if memory is already reserved.
        now.addAndGet(TimeUnit.SECONDS.toNanos(1));
        check(second.request() == original && queue.size() == 1, "retry after queue cooldown");
        check(budget.tryAcquire(1024 - packed), "fixture fills the remaining budget");
        work(queue);
        check(second.request() == original && queue.isEmpty(), "budget miss must back off instead of using more memory");
        budget.release(1024 - packed);
        first.close();
        first.close();
        check(first.request() == original && nativeHandle.getLong(reduced) == 0 && budget.availablePermits() == 1024,
                "closing releases the handle and budget exactly once and reverts to full geometry");
        now.addAndGet(TimeUnit.SECONDS.toNanos(5));
        second.request();
        work(queue);
        check(second.request() != original, "pending demand gets a mesh after space is available");
        second.close();

        var cancelled = new CrowdGeometry(original, lane);
        cancelled.request();
        cancelled.close();
        work(queue);
        check(cancelled.request() == original && budget.availablePermits() == 1024, "evicted queued jobs publish nothing");

        var raced = new AtomicReference<CrowdGeometry>();
        GeoModel invalidatedDuringWork = mesh(() -> raced.get().close());
        var active = new CrowdGeometry(invalidatedDuringWork, lane);
        raced.set(active);
        active.request();
        work(queue);
        check(active.request() == invalidatedDuringWork && budget.availablePermits() == 1024,
                "release during preparation cannot publish a late mesh or leak its reservation");
        System.out.println("Crowd geometry preparation passed: bounded queue and budget, prepared JNI/fallback, eviction and retry.");
    }

    private static GeoModel mesh(Runnable onInspected) {
        String[][] locators = new String[35][];
        Arrays.setAll(locators, i -> new String[0]);
        var full = new GeoModel(new GeoBone[0], locators, new boolean[3],
                new GeometryDescription("geometry.crowd_queue_smoke", 16, 16, 1, 1, new double[3]), new boolean[1]) {
            @Override public long packedNativeCacheBytes() {
                onInspected.run();
                return super.packedNativeCacheBytes();
            }
        };
        var bone = new GeoModel.BakedBone();
        for (int i = 0; i < 24; i++) {
            var cube = new GeoModel.BakedCube();
            var face = new GeoModel.BakedQuad();
            float size = i < 4 ? 1f : .1f;
            float[] pos = {0, 0, 0, size, 0, 0, size, size, 0, 0, size, 0};
            System.arraycopy(pos, 0, face.positions, 0, pos.length);
            face.normal[2] = 1;
            cube.quads.add(face);
            bone.cubes.add(cube);
        }
        full.setBakedBones(List.of(bone));
        return full;
    }

    private static void work(ArrayDeque<Runnable> queue) {
        var task = new FutureTask<Void>(queue.removeFirst(), null);
        Thread.ofPlatform().daemon().start(task);
        try {
            task.get(5, TimeUnit.SECONDS);
        } catch (Exception error) {
            throw new AssertionError("Crowd geometry worker did not finish", error);
        }
    }

    private static void check(boolean ok, String why) {
        if (!ok) throw new AssertionError(why);
    }
}
