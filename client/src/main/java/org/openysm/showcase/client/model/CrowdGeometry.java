package org.openysm.showcase.client.model;

import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.geckolib3.geo.render.built.CrowdMeshSimplifier;
import org.openysm.showcase.geckolib3.geo.render.built.GeoModel;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/** A world body can request one reduced mesh. Workers never publish it before its SIMD cache is ready. */
final class CrowdGeometry {
    private static final int MIB = 1 << 20;
    private static final long MAX_SOURCE_BYTES = 32L * MIB;
    private static final long REJECT_RETRY = TimeUnit.SECONDS.toNanos(1);
    private static final long BUDGET_RETRY = TimeUnit.SECONDS.toNanos(5);

    // Independent from the compressed model budget. Permits count packed geometry, not total process memory.
    record Lane(Executor executor, Semaphore bytes, int perMeshLimit, LongSupplier clock) {}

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
    private volatile GeoModel prepared;
    private volatile boolean scheduled;
    private volatile long retryAt;
    private int reservation;

    CrowdGeometry(GeoModel full) {
        this(full, Shared.LANE);
    }

    CrowdGeometry(GeoModel full, Lane lane) {
        this.full = full;
        this.lane = lane;
        this.retryAt = lane.clock.getAsLong();
    }

    GeoModel request() {
        GeoModel result = prepared;
        if (result != null) return result;
        if (!scheduled && lane.clock.getAsLong() - retryAt >= 0) schedule();
        return full;
    }

    private synchronized void schedule() {
        if (prepared != null || scheduled || lane.clock.getAsLong() - retryAt < 0) return;
        scheduled = true;
        try {
            lane.executor.execute(this::prepare);
        } catch (RejectedExecutionException saturated) {
            retryAt = lane.clock.getAsLong() + REJECT_RETRY;
            scheduled = false;
        }
    }

    private void prepare() {
        GeoModel unowned = null;
        int reserved = 0;
        try {
            if (prepared != null) return;
            GeoModel candidate = full.packedNativeCacheBytes() <= MAX_SOURCE_BYTES ? CrowdMeshSimplifier.simplify(full) : full;
            if (candidate != full) {
                long size = candidate.packedNativeCacheBytes();
                if (size > lane.perMeshLimit) {
                    candidate = full;
                } else if (!lane.bytes.tryAcquire((int) size)) {
                    retryAt = lane.clock.getAsLong() + BUDGET_RETRY;
                    return;
                } else {
                    reserved = (int) size;
                    unowned = candidate;
                    if (prepared != null) return;
                    candidate.buildNativeCache();
                }
            }
            synchronized (this) {
                if (prepared == null) {
                    reservation = reserved;
                    prepared = candidate;
                    unowned = null;
                }
            }
        } catch (RuntimeException | LinkageError failure) {
            OpenYsmShowcase.LOGGER.warn("Cannot prepare crowd geometry; using the full model", failure);
            synchronized (this) {
                if (prepared == null) prepared = full;
            }
        } finally {
            if (unowned != null) release(unowned, reserved);
            scheduled = false;
        }
    }

    void close() {
        GeoModel retired;
        int bytes;
        synchronized (this) {
            retired = prepared;
            prepared = full;
            bytes = reservation;
            reservation = 0;
        }
        if (retired != null && retired != full) release(retired, bytes);
    }

    private void release(GeoModel retired, int bytes) {
        try {
            retired.freeNativeCache();
        } finally {
            lane.bytes.release(bytes);
        }
    }
}
