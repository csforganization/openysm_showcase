package org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.TamableAnimal;

/** Samples this maid's observed stride and jump, once per client tick. */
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
    private double lastY;
    private double lastZ;
    private boolean jumping;
    private int lastVerticalTick;
    private float speed;
    private boolean fast;

    void sample(TamableAnimal maid, LivingEntityRenderState state, int tick, boolean stationaryPose) {
        if (stationaryPose) {
            lastTick = Integer.MIN_VALUE;
            speed = 0.0f;
            fast = false;
            jumping = false;
            return;
        }
        if (lastTick == tick) return;
        boolean nonTickingReplica = maid.level() instanceof ClientLevel level && !level.isTickingEntity(maid);

        int elapsed = lastTick == Integer.MIN_VALUE ? 0 : tick - lastTick;
        double x = maid.getX();
        double z = maid.getZ();
        boolean continuous = elapsed > 0 && elapsed <= MAX_SAMPLE_TICKS;
        float measured = continuous ? (float) (Math.hypot(x - lastX, z - lastZ) / elapsed) : 0.0f;
        double y = nonTickingReplica && maid.isInterpolating() ? maid.getInterpolation().position().y : maid.getY();
        double rise = y - lastY;
        lastTick = tick;
        lastX = x;
        lastY = y;
        lastZ = z;
        if (!Float.isFinite(measured) || measured > MAX_CONTINUOUS_SPEED) {
            jumping = false;
            speed = 0.0f;
            fast = false;
            return;
        }

        // A stationary replica can report !onGround and even retain an old upward velocity.
        // Require an observed ascent, then bridge the apex and sparse position packets until landing.
        if (!continuous || maid.onGround() || !Double.isFinite(rise) || Math.abs(rise) > 1.5
                || maid.isInWater() || maid.isInLava() || maid.isFallFlying() || maid.onClimbable()) {
            jumping = false;
        } else if (Math.abs(rise) > MIN_MOVEMENT) {
            jumping |= rise > 0;
            lastVerticalTick = tick;
        } else if (tick - lastVerticalTick > MAX_SAMPLE_TICKS) {
            jumping = false;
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

    boolean jumping() {
        return jumping;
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
