package org.openysm.showcase.client.renderer;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.world.entity.Entity;
import org.openysm.showcase.config.GeneralConfig;
import org.openysm.showcase.config.LodStrength;

import java.lang.ref.WeakReference;

/** Render-thread policy shared by player and maid body submissions. No entity scan or allocation per body. */
public final class CrowdRenderDetail {
    private static final int BODIES_PER_LEVEL = 3;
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
        int ceiling = GeneralConfig.LOD_STRENGTH.get().level();
        int crowd = GeneralConfig.LOD_CROWD_TRIGGER.get() ? GeneralConfig.LOD_CROWD_COUNT.get() : 0;
        int distance = GeneralConfig.LOD_DISTANCE_TRIGGER.get() ? GeneralConfig.LOD_DISTANCE_BLOCKS.get() : 0;
        boolean sampleFps = GeneralConfig.LOD_FPS_TRIGGER.get()
                && client.isWindowActive() && !client.isPaused() && client.gui.screen() == null;
        long now = sampleFps ? System.nanoTime() : 0;
        int targetFps = sampleFps ? GeneralConfig.LOD_MIN_FPS.get() : 0;
        FRAMES.begin(client.level, ceiling, crowd, distance, targetFps, sampleFps ? frameRateCap(client, now) : 0, now);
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

    public static int level(Entity entity, EntityRenderState state) {
        if (!FRAMES.active || ModelPreviewRenderer.isPreview()) return 0;
        var client = Minecraft.getInstance();
        return FRAMES.detail(entity == client.player || entity == client.getCameraEntity(), state.distanceToCameraSq);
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
        private int ceiling;
        private int distanceBlocks;
        private final int[] distanceSquared = new int[LodStrength.EXTREME.level()];
        private boolean active;
        private int crowdLevel;
        private int sceneLevel;

        void begin(Object world, int ceiling, int crowdThreshold, int distanceBlocks, int targetFps, int capFps, long now) {
            active = ceiling > 0 && world != null && (crowdThreshold > 0 || distanceBlocks > 0 || targetFps > 0);
            if (!active) {
                this.world = null;
                crowdLevel = 0;
                fps.reset();
                return;
            }
            if (this.world == null || this.world.get() != world) {
                this.world = new WeakReference<>(world);
                crowdLevel = 0;
                fps.reset();
            }
            if (this.crowdThreshold != crowdThreshold) crowdLevel = 0;
            this.crowdThreshold = crowdThreshold;
            this.ceiling = ceiling;
            if (this.distanceBlocks != distanceBlocks) {
                this.distanceBlocks = distanceBlocks;
                int step = Math.max(8, distanceBlocks / 2);
                for (int i = 0; i < distanceSquared.length; i++) {
                    int blocks = distanceBlocks + step * (i <= 2 ? i : 2 * i - 2);
                    distanceSquared[i] = blocks * blocks;
                }
            }
            sceneLevel = Math.max(Math.min(ceiling, crowdLevel), fps.sample(now, targetFps, capFps, ceiling));
            bodies = 0;
        }

        void countBody() {
            if (active && crowdThreshold > 0) bodies++;
        }

        int detail(boolean protectedBody, double distanceSquared) {
            if (!active || protectedBody || !Double.isFinite(distanceSquared) || distanceSquared < 0) return 0;
            // The distance threshold gates only distance. Never veto another trigger or add their levels.
            int level = sceneLevel;
            if (distanceBlocks > 0) {
                while (level < ceiling && distanceSquared >= this.distanceSquared[level]) level++;
            }
            return level;
        }

        void end() {
            if (!active || crowdThreshold == 0) {
                crowdLevel = 0;
            } else if (bodies < crowdThreshold) {
                // Only the initial trigger uses the original 75% release threshold.
                crowdLevel = crowdLevel > 0 && bodies * 4 >= crowdThreshold * 3 ? 1 : 0;
            } else {
                int next = 1 + (bodies - crowdThreshold) / BODIES_PER_LEVEL;
                crowdLevel = Math.min(next, LodStrength.EXTREME.level());
            }
            active = false;
        }
    }
}
