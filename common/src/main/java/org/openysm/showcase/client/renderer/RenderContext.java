package org.openysm.showcase.client.renderer;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.world.entity.Entity;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import org.jetbrains.annotations.Nullable;

public final class RenderContext {
    private static final ThreadLocal<SubmitNodeCollector> COLLECTOR = new ThreadLocal<>();
    private static final ThreadLocal<CameraRenderState> CAMERA = new ThreadLocal<>();
    private static final ThreadLocal<LocalPlayer> CAMERA_BODY = new ThreadLocal<>();

    private RenderContext() {
    }

    public static void enter(SubmitNodeCollector collector, CameraRenderState cameraState) {
        COLLECTOR.set(collector);
        CAMERA.set(cameraState);
    }

    public static void enterFirstPerson(SubmitNodeCollector collector, CameraRenderState cameraState, LocalPlayer player) {
        enter(collector, cameraState);
        CAMERA_BODY.set(player);
    }

    public static boolean isFirstPersonBody() {
        return CAMERA_BODY.get() != null;
    }

    public static boolean isFirstPersonBody(Entity entity) {
        return entity != null && entity == CAMERA_BODY.get();
    }

    public static void exit() {
        CAMERA_BODY.remove();
        COLLECTOR.remove();
        CAMERA.remove();
    }

    @Nullable
    public static SubmitNodeCollector collector() {
        return COLLECTOR.get();
    }

    @Nullable
    public static CameraRenderState camera() {
        return CAMERA.get();
    }
}
