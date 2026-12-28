package org.openysm.showcase.publication.test.mixin;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client.MaidFrame;
import com.github.tartaricacid.touhoulittlemaid.client.renderer.entity.EntityMaidRenderer;
import com.github.tartaricacid.touhoulittlemaid.client.renderer.entity.state.EntityMaidRenderState;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import org.openysm.showcase.publication.test.MaidFixtureClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = EntityMaidRenderer.class, remap = false)
abstract class MaidNativeDrawMixin {
    @Inject(method = "submit(Lcom/github/tartaricacid/touhoulittlemaid/client/renderer/entity/state/EntityMaidRenderState;"
            + "Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;"
            + "Lnet/minecraft/client/renderer/state/level/CameraRenderState;)V", at = {
            @At(value = "INVOKE", shift = At.Shift.AFTER,
                    target = "Lnet/minecraft/client/renderer/entity/MobRenderer;submit(Lnet/minecraft/client/renderer/entity/state/LivingEntityRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/level/CameraRenderState;)V"),
            @At(value = "INVOKE", shift = At.Shift.AFTER,
                    target = "Lcom/github/tartaricacid/touhoulittlemaid/client/renderer/entity/gecko/GeckoEntityMaidRenderer;submit(Lnet/minecraft/client/renderer/entity/state/LivingEntityRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;Lnet/minecraft/client/renderer/state/level/CameraRenderState;)V")}, require = 2)
    private void showcase$observed(EntityMaidRenderState state, PoseStack poses, SubmitNodeCollector collector,
                                   CameraRenderState camera, CallbackInfo info) {
        // Inventory/atlas previews can be submitted without a live world entity.
        if (net.minecraft.client.Minecraft.getInstance().gui.screen() != null
                || !(MaidFrame.entity(state) instanceof EntityMaid maid)) return;
        MaidFixtureClient.observeOutline(maid, state.outlineColor);
        var texture = ((EntityMaidRenderer) (Object) this).getTextureLocation(state);
        MaidFixtureClient.observe(maid, "native:" + state.modelType + ":" + state.modelId + ":" + texture);
    }
}
