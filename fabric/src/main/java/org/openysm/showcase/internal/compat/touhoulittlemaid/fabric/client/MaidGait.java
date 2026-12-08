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

    void sample(TamableAnimal maid, LivingEntityRenderState state, int tick, boolean seated) {
        if (seated) {
            lastTick = Integer.MIN_VALUE;
            speed = 0.0f;
            fast = false;
            return;
        }
        if (lastTick == tick) return;

        int elapsed = lastTick == Integer.MIN_VALUE ? 0 : tick - lastTick;
        double x = maid.getX();
        double z = maid.getZ();
        float measured = elapsed > 0 && elapsed <= MAX_SAMPLE_TICKS
                ? (float) (Math.hypot(x - lastX, z - lastZ) / elapsed) : 0.0f;
        lastTick = tick;
        lastX = x;
        lastZ = z;
        if (measured > MAX_CONTINUOUS_SPEED) {
            speed = 0.0f;
            fast = false;
            return;
        }

        if (measured < MIN_MOVEMENT && maid.isInterpolating()
                && maid.level() instanceof ClientLevel level && !level.isTickingEntity(maid)) {
            // Tsumugi estimates a stalled replica's speed from the interpolation target.
            // It multiplies by four, as vanilla does, and its synthetic phase wraps every 100 ticks.
            measured = state.walkAnimationSpeed / 4.0f;
        }
        speed = elapsed > 0 && elapsed <= MAX_SAMPLE_TICKS
                ? Mth.lerp(Math.min(1.0f, 0.45f * elapsed), speed, measured) : measured;
        fast = speed >= (fast ? RUN_STOP : RUN_START);
    }

    boolean moving() {
        return speed >= MIN_MOVEMENT;
    }

    boolean fast() {
        return fast;
    }

    float playbackRate(boolean runClip) {
        // The shipped run loop is shorter and has a longer stride than the walk loop.
        return Mth.clamp(speed / (runClip ? RUN_REFERENCE : WALK_REFERENCE), 0.15f, 2.5f);
    }
}
