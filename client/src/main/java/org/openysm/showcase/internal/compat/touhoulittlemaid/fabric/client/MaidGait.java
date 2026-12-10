package org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.TamableAnimal;

/** Smooths this maid's observed horizontal travel in blocks per client tick. */
final class MaidGait {
    private static final float MIN_MOVEMENT = 0.05f / 4.0f;
    private static final float RUN_START = 0.19f;
    private static final float RUN_STOP = 0.17f;
    private static final float WALK_REFERENCE = 0.14f;
    private static final float RUN_REFERENCE = 0.24f;
    private static final int MAX_SAMPLE_TICKS = 4;
    private static final float MAX_CONTINUOUS_SPEED = 0.85f;

    private int lastTick = Integer.MIN_VALUE;
    private double lastX;
    private double lastZ;
    private float speed;
    private boolean fast;
    private boolean nonTickingReplica;

    void sample(TamableAnimal maid, LivingEntityRenderState state, int tick, boolean seated) {
        if (seated) {
            lastTick = Integer.MIN_VALUE;
            speed = 0.0f;
            fast = false;
            nonTickingReplica = false;
            return;
        }
        nonTickingReplica = maid.level() instanceof ClientLevel level && !level.isTickingEntity(maid);
        if (lastTick == tick) return;

        int elapsed = lastTick == Integer.MIN_VALUE ? 0 : tick - lastTick;
        double x = maid.getX();
        double z = maid.getZ();
        boolean continuous = elapsed > 0 && elapsed <= MAX_SAMPLE_TICKS;
        float measured = continuous ? (float) (Math.hypot(x - lastX, z - lastZ) / elapsed) : 0.0f;
        lastTick = tick;
        lastX = x;
        lastZ = z;
        if (!Float.isFinite(measured) || measured > MAX_CONTINUOUS_SPEED) {
            speed = 0.0f;
            fast = false;
            return;
        }

        if (measured < MIN_MOVEMENT && nonTickingReplica && maid.isInterpolating()
                && Float.isFinite(state.walkAnimationSpeed)) {
            // Tsumugi estimates a stalled replica's stride from the interpolation target in vanilla stride units.
            measured = Math.max(0.0f, state.walkAnimationSpeed / 4.0f);
        }
        speed = continuous ? Mth.lerp(Math.min(1.0f, 0.45f * elapsed), speed, measured) : measured;
        fast = speed >= (fast ? RUN_STOP : RUN_START);
    }

    boolean moving() {
        return speed >= MIN_MOVEMENT;
    }

    boolean hasGroundGait(TamableAnimal maid) {
        // A non-ticking replica can lack onGround even while moving across the floor.
        return maid.onGround() || nonTickingReplica && moving() && !maid.isInWater();
    }

    float speed() {
        return speed;
    }

    boolean fast() {
        return fast;
    }

    float playbackRate(boolean runClip) {
        // The shipped run loop is shorter and has a longer stride than the walk loop.
        return Mth.clamp(speed / (runClip ? RUN_REFERENCE : WALK_REFERENCE), 0.15f, 2.5f);
    }
}
