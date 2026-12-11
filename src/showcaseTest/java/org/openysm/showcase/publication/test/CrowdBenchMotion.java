package org.openysm.showcase.publication.test;

import org.openysm.showcase.geckolib3.core.molang.context.AnimationContext;
import org.openysm.showcase.geckolib3.core.molang.util.StringPool;
import org.openysm.showcase.geckolib3.geo.render.built.GeoModel;
import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client.ShowcaseMaidAnimatable;

/** Validate authored behavior on one stable subject per probe model in the motion fixture only. */
final class CrowdBenchMotion {
    private static final int EVENTS = StringPool.computeIfAbsent("crowd_events");
    private static final int WRITES = StringPool.computeIfAbsent("crowd_bone_writes");
    static final String COLUMNS = ",timeline_on_reuse,moving_pose,changed_on_reuse,bone_checks,bone_misses";

    private final int[][] observations;
    private int poseMaid = -1;
    private int writeMaid = -1;
    private int poseFrame = -1;
    private int timelineCount = -1;
    private int writes = -1;
    private boolean sampled;
    private float lastX = Float.NaN;
    private float lastY = Float.NaN;
    private int first = -1;
    private int second = -1;

    CrowdBenchMotion(int frames) {
        observations = new int[frames][5];
    }

    void evaluated(int frame, ShowcaseMaidAnimatable maid, AnimationContext<?> context, boolean tick, boolean sampled) {
        int id = maid.getEntity().getId();
        if (id == poseMaid || poseMaid == -1 && maid.getModelId().equals("crowd-1")) {
            poseMaid = id;
            poseFrame = frame;
            this.sampled = sampled;
            int next = number(context, EVENTS);
            if (timelineCount >= 0 && next > timelineCount && tick && !sampled) observations[frame][0]++;
            timelineCount = next;
        } else if (id == writeMaid || writeMaid == -1 && maid.getModelId().equals("crowd-5")) {
            writeMaid = id;
            int next = number(context, WRITES);
            if (writes >= 0) {
                observations[frame][3]++;
                if (!sampled || next <= writes) observations[frame][4]++;
            }
            writes = next;
        }
    }

    void submitted(int frame, int id, GeoModel mesh, float[] transform) {
        if (id != poseMaid || poseFrame != frame) return;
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
        if (Math.abs(nextX - lastX) > 1e-4f || Math.abs(nextY - lastY) > 1e-4f) {
            observations[frame][sampled ? 1 : 2]++;
        }
        lastX = nextX;
        lastY = nextY;
    }

    void append(StringBuilder csv, int frame) {
        for (int count : observations[frame]) csv.append(',').append(count);
    }

    private static int number(AnimationContext<?> context, int field) {
        var value = context.scopedStorage().getScoped(field);
        return value instanceof Number number ? number.intValue() : 0;
    }
}
