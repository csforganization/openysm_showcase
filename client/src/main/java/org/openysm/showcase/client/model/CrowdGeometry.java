package org.openysm.showcase.client.model;

import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.config.LodStrength;
import org.openysm.showcase.geckolib3.geo.render.built.CrowdMeshSimplifier;
import org.openysm.showcase.geckolib3.geo.render.built.GeoModel;

import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLongArray;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.function.LongSupplier;

/** Lazy shared bands, one pending build. No per-entity meshes or render-thread baking. */
final class CrowdGeometry {
    private static final int MIB = 1 << 20;
    private static final long MAX_SOURCE_BYTES = 32L * MIB;
    private static final long REJECT_RETRY = TimeUnit.SECONDS.toNanos(1);
    private static final long BUDGET_RETRY = TimeUnit.SECONDS.toNanos(5);
    private static final long HOT_NANOS = TimeUnit.SECONDS.toNanos(2);

    // Independent from the compressed model budget. Permits count packed geometry, not total process memory.
    record Lane(Executor executor, Semaphore bytes, int perMeshLimit, LongSupplier clock, Set<CrowdGeometry> residents) {
        Lane(Executor executor, Semaphore bytes, int perMeshLimit, LongSupplier clock) {
            this(executor, bytes, perMeshLimit, clock, Collections.newSetFromMap(new WeakHashMap<>()));
        }

        // Only the single geometry worker touches residents. Off-screen models no longer call request().
        boolean reserve(CrowdGeometry owner, int amount) {
            if (!bytes.tryAcquire(amount)) {
                long now = clock.getAsLong();
                residents.removeIf(model -> !model.trim(now));
                if (!bytes.tryAcquire(amount)) return false;
            }
            residents.add(owner);
            return true;
        }
    }

    private static class Shared {
        private static final boolean ANDROID = OpenYsmShowcase.isOnAndroid();
        private static final Lane LANE = new Lane(new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(4), task -> {
                    Thread thread = new Thread(task, "YSM-Crowd-Geometry");
                    thread.setDaemon(true);
                    thread.setPriority(Thread.NORM_PRIORITY - 1);
                    return thread;
                }), new Semaphore((ANDROID ? 8 : 24) * MIB), (ANDROID ? 2 : 4) * MIB, System::nanoTime);
    }

    private final GeoModel full;
    private final Lane lane;
    private record Prepared(GeoModel mesh, int bytes) {}
    private final AtomicReferenceArray<Prepared> bands = new AtomicReferenceArray<>(LodStrength.EXTREME.level());
    private final AtomicLongArray lastUse = new AtomicLongArray(bands.length());
    private final long[] retryAt = new long[bands.length()];
    private volatile boolean closed;
    private volatile boolean scheduled;
    private long nextTrim;

    CrowdGeometry(GeoModel full) {
        this(full, Shared.LANE);
    }

    CrowdGeometry(GeoModel full, Lane lane) {
        this.full = full;
        this.lane = lane;
        java.util.Arrays.fill(retryAt, lane.clock.getAsLong());
        nextTrim = retryAt[0] + HOT_NANOS;
    }

    GeoModel request(int level) {
        if (closed) return full;
        long now = lane.clock.getAsLong();
        int index = level - 1;
        lastUse.lazySet(index, now);
        Prepared result = bands.get(index);
        if (now - nextTrim >= 0) {
            nextTrim = now + HOT_NANOS;
            trim(now);
        }
        if (result != null) return result.mesh;
        if (!scheduled && now - retryAt[index] >= 0) schedule(index, now);
        // Fall back toward more detail only. A lower ceiling is respected on the very next frame.
        for (int i = index - 1; i >= 0; i--) {
            var warmer = bands.get(i);
            if (warmer != null) return warmer.mesh;
        }
        return full;
    }

    private boolean trim(long now) {
        boolean retained = false;
        for (int i = 0; i < bands.length(); i++) {
            Prepared entry = bands.get(i);
            if (entry == null || entry.mesh == full) continue;
            if (now - lastUse.get(i) >= HOT_NANOS && bands.compareAndSet(i, entry, null)) release(entry);
            else retained = true;
        }
        return retained;
    }

    private synchronized void schedule(int index, long now) {
        if (closed || scheduled || bands.get(index) != null || now - retryAt[index] < 0) return;
        scheduled = true;
        try {
            lane.executor.execute(() -> prepare(index));
        } catch (RejectedExecutionException saturated) {
            retryAt[index] = lane.clock.getAsLong() + REJECT_RETRY;
            scheduled = false;
        }
    }

    private void prepare(int index) {
        GeoModel unowned = null;
        int reserved = 0;
        try {
            if (closed) return;
            GeoModel candidate = full.packedNativeCacheBytes() <= MAX_SOURCE_BYTES
                    ? CrowdMeshSimplifier.simplify(full, LodStrength.forLevel(index + 1)) : full;
            if (closed) return;
            if (candidate != full) {
                long size = candidate.packedNativeCacheBytes();
                if (size > lane.perMeshLimit) {
                    candidate = full;
                } else if (!lane.reserve(this, (int) size)) {
                    retryAt[index] = lane.clock.getAsLong() + BUDGET_RETRY;
                    return;
                } else {
                    reserved = (int) size;
                    unowned = candidate;
                    if (closed) return;
                    candidate.buildNativeCache();
                }
            }
            synchronized (this) {
                if (!closed) {
                    bands.set(index, new Prepared(candidate, reserved));
                    unowned = null;
                }
            }
        } catch (RuntimeException | LinkageError failure) {
            OpenYsmShowcase.LOGGER.warn("Cannot prepare crowd geometry; using the full model", failure);
            synchronized (this) {
                if (!closed) bands.set(index, new Prepared(full, 0));
            }
        } finally {
            if (unowned != null) release(unowned, reserved);
            scheduled = false;
        }
    }

    void close() {
        synchronized (this) {
            closed = true;
        }
        for (int i = 0; i < bands.length(); i++) release(bands.getAndSet(i, null));
    }

    private void release(Prepared value) {
        if (value != null && value.mesh != full) release(value.mesh, value.bytes);
    }

    private void release(GeoModel retired, int bytes) {
        try {
            retired.freeNativeCache();
        } finally {
            lane.bytes.release(bytes);
        }
    }
}
