package org.openysm.showcase.mixin.client;

import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.access.IEntityRenderDispatcher;
import org.openysm.showcase.client.renderer.CustomFishingHookRenderer;
import org.openysm.showcase.client.renderer.CustomProjectileRenderer;
import org.openysm.showcase.client.renderer.CustomVehicleRenderer;
import org.openysm.showcase.client.renderer.EntityRenderStateBindings;
import org.openysm.showcase.client.renderer.ModelPreviewRenderer;
import org.openysm.showcase.client.renderer.RenderContext;
import org.openysm.showcase.client.renderer.RendererManager;
import org.openysm.showcase.client.renderer.VehicleRenderer;
import org.openysm.showcase.config.GeneralConfig;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.FishingHook;
import net.minecraft.world.entity.projectile.Projectile;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(EntityRenderDispatcher.class)
public abstract class EntityRenderDispatcherMixin implements IEntityRenderDispatcher {

    @Override
    @Unique
    public Entity openysm_showcase$getEntityForState(EntityRenderState state) {
        return EntityRenderStateBindings.get(state);
    }

    @WrapWithCondition(
            method = "submit(Lnet/minecraft/client/renderer/entity/state/EntityRenderState;Lnet/minecraft/client/renderer/state/level/CameraRenderState;DDDLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;)V",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/entity/EntityRenderer;submit(Lnet/minecraft/client/renderer/entity/state/EntityRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/level/CameraRenderState;)V"
            )
    )
    private boolean openysm_showcase$wrapEntityRendererSubmit(
            EntityRenderer<?, ?> renderer,
            EntityRenderState state,
            PoseStack poseStack,
            SubmitNodeCollector collector,
            CameraRenderState cameraState
    ) {
        if (!OpenYsmShowcase.isAvailable()) {
            return true;
        }
        Entity entity = EntityRenderStateBindings.get(state);
        if (entity == null) {
            return true;
        }

        float partialTick = Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaPartialTick(true);
        int packedLight = state.lightCoords;

        RenderContext.enter(collector, cameraState);
        try {
            if (entity instanceof Projectile projectile) {
                if (!GeneralConfig.DISABLE_PROJECTILE_MODEL.get()) {
                    boolean callOriginal;
                    if (projectile instanceof FishingHook fishingHook) {
                        callOriginal = CustomFishingHookRenderer.tryRenderCustomHook(fishingHook, state, partialTick, poseStack, collector, packedLight);
                    } else {
                        callOriginal = CustomProjectileRenderer.renderProjectile(projectile, state, partialTick, poseStack, collector, packedLight);
                    }
                    return callOriginal;
                }
                return true;
            }
            if (!GeneralConfig.DISABLE_VEHICLE_MODEL.get()) {
                VehicleRenderer vehicleRenderer = RendererManager.getVehicleRenderer();
                vehicleRenderer.extractRenderState(entity, state, partialTick);
                ModelPreviewRenderer.renderVehicleModel(entity, poseStack, partialTick);
                return CustomVehicleRenderer.renderVehicle(entity, state, entity.getRotationVector().x, partialTick, poseStack, collector, packedLight);
            }
            return true;
        } finally {
            RenderContext.exit();
        }
    }
}
