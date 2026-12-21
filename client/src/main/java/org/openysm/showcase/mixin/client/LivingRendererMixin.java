package org.openysm.showcase.mixin.client;

import org.openysm.showcase.geckolib3.extended.LivingEntityRendererAccessor;
import org.openysm.showcase.client.event.ReplacePlayerRenderEvent;
import org.openysm.showcase.client.renderer.EntityRenderStateBindings;
import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client.ShowcaseMaidRenderer;
import org.openysm.showcase.publication.client.CarpetTargets;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

@Mixin({LivingEntityRenderer.class})
public abstract class LivingRendererMixin extends EntityRenderer<LivingEntity, LivingEntityRenderState> implements LivingEntityRendererAccessor {
    public LivingRendererMixin(EntityRendererProvider.Context pContext) {
        super(pContext);
    }

    @Shadow protected abstract void setupRotations(LivingEntityRenderState state, PoseStack poses, float yaw, float scale);

    @Inject(method = "submit(Lnet/minecraft/client/renderer/entity/state/LivingEntityRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/level/CameraRenderState;)V",
            at = @At("HEAD"), cancellable = true)
    private void openysm_showcase$submitPlayerModel(LivingEntityRenderState state, PoseStack pose, SubmitNodeCollector collector,
                                       CameraRenderState camera, CallbackInfo ci) {
        if (!(state instanceof AvatarRenderState avatar) || !(EntityRenderStateBindings.get(state) instanceof Player player)) return;
        if (player instanceof RemotePlayer remote && CarpetTargets.isBot(remote)) {
            // A confirmed bot has only one appearance owner. Unready looks fall back to vanilla,
            // not to a player capability left over from a login with the same UUID.
            if (ShowcaseMaidRenderer.submitBot(remote, avatar, pose, collector, camera, this::setupRotations)) {
                super.submit(state, pose, collector, camera);
                ci.cancel();
            }
            return;
        }
        if (ReplacePlayerRenderEvent.onRenderPlayerPre(player, avatar,
                Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaPartialTick(true), pose, collector, camera)) {
            ci.cancel();
        }
    }

    @Unique
    @Override
    public void tlm$renderNameTag(LivingEntityRenderState state, PoseStack pPoseStack, SubmitNodeCollector collector, CameraRenderState cameraState) {
        super.submitNameDisplay(state, pPoseStack, collector, cameraState);
    }
}
