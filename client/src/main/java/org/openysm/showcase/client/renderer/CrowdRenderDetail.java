package org.openysm.showcase.client.renderer;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.world.entity.Entity;
import org.openysm.showcase.config.GeneralConfig;

import java.lang.ref.WeakReference;

/** Render-thread policy shared by player and maid body submissions. No entity scan or allocation per body. */
public final class CrowdRenderDetail {
    public static final int ANIMATION = 1;
    public static final int GEOMETRY = 2;
    static final int NEAR_PROTECTION_BLOCKS = 8;
    private static final long REFRESH_RATE_CHECK_NANOS = 2_000_000_000L;
    private static final Frame FRAMES = new Frame();
    private static boolean refreshKnown;
    private static long nextRefreshCheck;
    private static int refreshRate;

    private CrowdRenderDetail() {}

    public static void beginWorldFrame(Minecraft client, boolean panoramic) {
        var optimization = GeneralConfig.LOD_OPTIMIZATION;
        if (panoramic || client.player == null || optimization == null || !optimization.get()) {
            FRAMES.begin(null, 0, 0, 0, 0, 0, 0);
            refreshKnown = false;
            return;
        }
        int effects = (GeneralConfig.LOD_GEOMETRY.get() ? GEOMETRY : 0)
                | (GeneralConfig.LOD_ANIMATION.get() ? ANIMATION : 0);
        int crowd = GeneralConfig.LOD_CROWD_TRIGGER.get() ? GeneralConfig.LOD_CROWD_COUNT.get() : 0;
        int distance = GeneralConfig.LOD_DISTANCE_TRIGGER.get() ? GeneralConfig.LOD_DISTANCE_BLOCKS.get() : 0;
        boolean sampleFps = effects != 0 && GeneralConfig.LOD_FPS_TRIGGER.get()
                && client.isWindowActive() && !client.isPaused() && client.gui.screen() == null;
        long now = sampleFps ? System.nanoTime() : 0;
        int targetFps = sampleFps ? GeneralConfig.LOD_MIN_FPS.get() : 0;
        FRAMES.begin(client.level, effects, crowd, distance, targetFps, sampleFps ? frameRateCap(client, now) : 0, now);
    }

    private static int frameRateCap(Minecraft client, long now) {
        int cap = client.getFramerateLimitTracker().getFramerateLimit();
        if (!client.options.enableVsync().get()) {
            refreshKnown = false;
            return cap;
        }
        if (!refreshKnown || now - nextRefreshCheck >= 0) {
            refreshRate = client.getWindow().getRefreshRate();
            nextRefreshCheck = now + REFRESH_RATE_CHECK_NANOS;
            refreshKnown = true;
        }
        return refreshRate <= 0 ? cap : cap <= 0 ? refreshRate : Math.min(cap, refreshRate);
    }

    public static void endWorldFrame() {
        FRAMES.end();
    }

    public static int effects(Entity entity, EntityRenderState state) {
        return !FRAMES.active || ModelPreviewRenderer.isPreview() ? 0 : effects(entity, state.distanceToCameraSq);
    }

    /** Animation workers use the same vanilla camera distance as entity-state extraction. */
    public static boolean useReducedPlayerPose(Minecraft client, Entity entity) {
        return FRAMES.active && (FRAMES.effects & ANIMATION) != 0 && entity != client.player && entity != client.getCameraEntity()
                && (FRAMES.detail(false, client.getEntityRenderDispatcher().distanceToSqr(entity)) & ANIMATION) != 0;
    }

    private static int effects(Entity entity, double distanceSquared) {
        var client = Minecraft.getInstance();
        return FRAMES.detail(entity == client.player || entity == client.getCameraEntity(), distanceSquared);
    }

    /** Count the actual world body once, never the preview, outline or an animation prepass. */
    public static void submittedBody() {
        if (FRAMES.active && !ModelPreviewRenderer.isPreview()) FRAMES.countBody();
    }

    static final class Frame {
        private WeakReference<Object> world;
        private final LodFrameRateTrigger fps = new LodFrameRateTrigger();
        private int bodies;
        private int crowdThreshold;
        private int effects;
        private double farSquared;
        private boolean active;
        private boolean crowded;
        private boolean slow;

        void begin(Object world, int effects, int crowdThreshold, int distanceBlocks, int targetFps, int capFps, long now) {
            active = effects != 0 && world != null && (crowdThreshold > 0 || distanceBlocks > 0 || targetFps > 0);
            if (!active) {
                this.world = null;
                crowded = false;
                fps.reset();
                return;
            }
            if (this.world == null || this.world.get() != world) {
                this.world = new WeakReference<>(world);
                crowded = false;
                fps.reset();
            }
            if (this.crowdThreshold != crowdThreshold) crowded = false;
            this.crowdThreshold = crowdThreshold;
            this.effects = effects;
            farSquared = distanceBlocks > 0 ? (double) distanceBlocks * distanceBlocks : Double.POSITIVE_INFINITY;
            slow = fps.sample(now, targetFps, capFps);
            bodies = 0;
        }

        void countBody() {
            if (active && bodies < crowdThreshold) bodies++;
        }

        int detail(boolean protectedBody, double distanceSquared) {
            if (!active || protectedBody || distanceSquared < NEAR_PROTECTION_BLOCKS * NEAR_PROTECTION_BLOCKS
                    || !Double.isFinite(distanceSquared)) return 0;
            return crowded || slow || distanceSquared >= farSquared ? effects : 0;
        }

        void end() {
            // Crowd retention is 75% of the selected entry count (rounded up).
            int keep = (crowdThreshold * 3 + 3) / 4;
            crowded = active && crowdThreshold > 0 && bodies >= (crowded ? keep : crowdThreshold);
            active = false;
        }
    }
}
