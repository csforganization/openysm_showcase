package org.openysm.showcase.util;

import org.openysm.showcase.client.entity.IPreviewAnimatable;
import org.openysm.showcase.client.entity.PlayerGeoEntity;
import org.openysm.showcase.client.renderer.ModelPreviewRenderer;
import org.openysm.showcase.geckolib3.core.AnimatableEntity;
import org.openysm.showcase.geckolib3.core.molang.context.IContext;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.GameType;
import org.openysm.showcase.internal.compat.oculus.OculusCompat;

public final class CameraUtil {
    public static boolean isLocalFirstPerson(Minecraft client) {
        return localPlayerView(client).isFirstPerson();
    }

    private static CameraType localPlayerView(Minecraft client) {
        var selected = client.options.getCameraType();
        if (!selected.isFirstPerson()) return selected;

        // Free cameras can leave F5 in first person even though they no longer show the player's eyes.
        var camera = client.gameRenderer.mainCamera();
        return client.player != null && camera.entity() == client.player && !camera.isDetached()
                ? selected : CameraType.THIRD_PERSON_BACK;
    }

    public static boolean isBodySpectator(Entity entity) {
        if (entity instanceof LocalPlayer player) {
            var client = Minecraft.getInstance();
            var cameraEntity = client.getCameraEntity();
            if (player == client.player && cameraEntity != null && cameraEntity != player) {
                // Free cameras may temporarily report the body as a spectator for terrain rendering.
                return player.gameMode() == GameType.SPECTATOR;
            }
        }
        return entity.isSpectator();
    }

    public static int getCameraType(IContext<? extends Entity> context) {
        var client = context.mc();
        if (context.entity() == client.player
                && (context.geoInstance() instanceof PlayerGeoEntity || ModelPreviewRenderer.isFirstPerson())) {
            return localPlayerView(client).ordinal();
        }
        return CameraType.THIRD_PERSON_FRONT.ordinal();
    }

    public static boolean isFirstPerson(AnimatableEntity<? extends Entity> animatableEntity) {
        var client = Minecraft.getInstance();
        return animatableEntity.getEntity() == client.player && ModelPreviewRenderer.isFirstPerson()
                && !OculusCompat.isPBRActive() && isLocalFirstPerson(client);
    }

    public static boolean isThirdPerson(IContext<? extends Entity> IContext) {
        return isThirdPersonModel(IContext.geoInstance());
    }

    public static boolean isThirdPersonModel(AnimatableEntity<?> model) {
        return (model instanceof IPreviewAnimatable) || ModelPreviewRenderer.isPreview();
    }
}