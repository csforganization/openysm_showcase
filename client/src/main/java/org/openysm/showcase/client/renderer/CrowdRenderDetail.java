package org.openysm.showcase.client.renderer;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.world.entity.Entity;
import org.openysm.showcase.config.GeneralConfig;

import java.lang.ref.WeakReference;

/** Render-thread policy shared by player and maid body submissions. No entity scan or allocation per body. */
public final class CrowdRenderDetail {
    static final int START_COUNT = 8;
    static final int KEEP_COUNT = 6;
    static final double FAR_DISTANCE_SQUARED = 20 * 20;
    private static final Frame FRAMES = new Frame();

    private CrowdRenderDetail() {}

    public static void beginWorldFrame(Minecraft client, boolean panoramic) {
        var optimization = GeneralConfig.CROWD_OPTIMIZATION;
        FRAMES.begin(client.level, !panoramic && client.player != null && optimization != null && optimization.get());
    }

    public static void endWorldFrame() {
        FRAMES.end();
    }

    /** Only call for a custom body about to be submitted, not for its layers or outline. */
    public static boolean useReducedBody(Entity entity, EntityRenderState state) {
        if (!FRAMES.active || ModelPreviewRenderer.isPreview()) return false;
        var client = Minecraft.getInstance();
        return FRAMES.body(entity == client.player || entity == client.getCameraEntity(), state.distanceToCameraSq);
    }

    static final class Frame {
        private WeakReference<Object> world;
        private int bodies;
        private boolean active;
        private boolean crowded;

        void begin(Object world, boolean enabled) {
            active = enabled && world != null;
            if (!active) {
                this.world = null;
                crowded = false;
            } else if (this.world == null || this.world.get() != world) {
                this.world = new WeakReference<>(world);
                crowded = false;
            }
            bodies = 0;
        }

        boolean body(boolean protectedBody, double distanceSquared) {
            if (!active) return false;
            if (bodies < START_COUNT) bodies++;
            return crowded && !protectedBody && distanceSquared >= FAR_DISTANCE_SQUARED && Double.isFinite(distanceSquared);
        }

        void end() {
            crowded = active && bodies >= (crowded ? KEEP_COUNT : START_COUNT);
            active = false;
        }
    }
}
