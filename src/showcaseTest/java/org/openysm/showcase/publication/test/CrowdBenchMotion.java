package org.openysm.showcase.publication.test;

import java.util.Locale;
import org.openysm.showcase.geckolib3.core.molang.context.AnimationContext;
import org.openysm.showcase.geckolib3.core.molang.util.StringPool;
import org.openysm.showcase.geckolib3.geo.render.built.GeoModel;
import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client.ShowcaseMaidAnimatable;

/** Validate authored behavior on one stable subject per probe model in the motion fixture only. */
final class CrowdBenchMotion {
    private static final int EVENTS = StringPool.computeIfAbsent("crowd_events");
    private static final int WRITES = StringPool.computeIfAbsent("crowd_bone_writes");
    private static final int READS = StringPool.computeIfAbsent("crowd_bone_reads");
    private static final int READ = StringPool.computeIfAbsent("crowd_bone_read");

    private enum Observation {
        TIMELINE_STEPS, MOVING_POSE, BONE_CHECKS, BONE_MISSES, READ_CHECKS, READ_MISSES,
        SEAT_CHECKS, SEAT_MISSES, SEAT_OFFSET_CHANGES, RIDER_CHECKS, RIDER_MISSES, RIDER_OFFSET_CHANGES
    }

    static final String COLUMNS;
    static {
        var columns = new StringBuilder();
        for (var observation : Observation.values()) columns.append(',').append(observation.name().toLowerCase(Locale.ROOT));
        COLUMNS = columns.toString();
    }

    private final int[][] observations;
    private int poseMaid = -1;
    private int writeMaid = -1;
    private int readMaid = -1;
    private int seatMaid = -1;
    private int riderMaid = -1;
    private float lastSeatOffset = Float.NaN;
    private float lastRiderOffset = Float.NaN;
    private int timelineCount;
    private int writes = -1;
    private int reads;
    private float lastX = Float.NaN;
    private float lastY = Float.NaN;
    private int first = -1;
    private int second = -1;

    CrowdBenchMotion(int frames) {
        observations = new int[frames][Observation.values().length];
    }

    void evaluated(int frame, ShowcaseMaidAnimatable maid, AnimationContext<?> context, boolean tick) {
        int id = maid.getEntity().getId();
        if (id == poseMaid || poseMaid == -1 && maid.getModelId().equals("crowd-1")) {
            poseMaid = id;
            int next = number(context, EVENTS);
            if (tick && next > timelineCount) observed(frame, Observation.TIMELINE_STEPS);
            timelineCount = next;
        } else if (id == writeMaid || writeMaid == -1 && maid.getModelId().equals("crowd-5")) {
            writeMaid = id;
            int next = number(context, WRITES);
            if (writes >= 0) {
                observed(frame, Observation.BONE_CHECKS);
                if (next <= writes) observed(frame, Observation.BONE_MISSES);
            }
            writes = next;
        } else if (id == readMaid || readMaid == -1 && maid.getModelId().equals("crowd-2")) {
            readMaid = id;
            int next = number(context, READS);
            if (next > reads) {
                observed(frame, Observation.READ_CHECKS);
                if (!(context.scopedStorage().getScoped(READ) instanceof Number value) || !Float.isFinite(value.floatValue())) {
                    observed(frame, Observation.READ_MISSES);
                }
            }
            reads = next;
        } else if (id == riderMaid || riderMaid == -1 && maid.getModelId().equals("crowd-3") && maid.getEntity().isPassenger()) {
            riderMaid = id;
            observed(frame, Observation.RIDER_CHECKS);
            if (!maid.getEntity().isPassenger()) observed(frame, Observation.RIDER_MISSES);
        } else if (id == seatMaid || seatMaid == -1 && maid.getModelId().equals("crowd-3") && maid.maidSitting()) {
            seatMaid = id;
            observed(frame, Observation.SEAT_CHECKS);
            if (!maid.maidSitting()) observed(frame, Observation.SEAT_MISSES);
        }
    }

    void submitted(int frame, int id, GeoModel mesh, float[] transform, float seatOffset) {
        if (id == seatMaid) {
            if (!Float.isFinite(seatOffset)) observed(frame, Observation.SEAT_MISSES);
            if (Math.abs(seatOffset - lastSeatOffset) > 1e-5f) observed(frame, Observation.SEAT_OFFSET_CHANGES);
            lastSeatOffset = seatOffset;
        }
        if (id == riderMaid) {
            if (!Float.isFinite(seatOffset)) observed(frame, Observation.RIDER_MISSES);
            if (Math.abs(seatOffset - lastRiderOffset) > 1e-5f) observed(frame, Observation.RIDER_OFFSET_CHANGES);
            lastRiderOffset = seatOffset;
        }
        if (id != poseMaid) return;
        if (first < 0 || second < 0) {
            var bones = mesh.bakedBones();
            for (int i = 0; i < bones.size(); i++) {
                if (bones.get(i).name.equals("strand_0")) first = i * 12;
                if (bones.get(i).name.equals("strand_15")) second = i * 12;
            }
            if (first < 0 || second < 0) throw new IllegalStateException("Motion fixture bones missing");
        }
        float nextX = transform[first], nextY = transform[second];
        if (!Float.isFinite(nextX) || !Float.isFinite(nextY)) throw new IllegalStateException("Non-finite crowd fixture pose");
        // Normal refresh skips may submit the same pose. Assert motion across the window, not on each draw.
        if (Math.abs(nextX - lastX) > 1e-4f || Math.abs(nextY - lastY) > 1e-4f) observed(frame, Observation.MOVING_POSE);
        lastX = nextX;
        lastY = nextY;
    }

    void append(StringBuilder csv, int frame) {
        for (int count : observations[frame]) csv.append(',').append(count);
    }

    private void observed(int frame, Observation observation) {
        observations[frame][observation.ordinal()]++;
    }

    private static int number(AnimationContext<?> context, int field) {
        var value = context.scopedStorage().getScoped(field);
        return value instanceof Number number ? number.intValue() : 0;
    }
}
