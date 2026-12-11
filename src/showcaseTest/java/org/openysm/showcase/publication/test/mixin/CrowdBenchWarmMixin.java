package org.openysm.showcase.publication.test.mixin;

import com.github.tartaricacid.touhoulittlemaid.client.renderer.entity.EntityMaidRenderer;
import org.openysm.showcase.publication.test.CrowdBenchProbe;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The coordinator only sends the cold public-model workload after ordinary Tsumugi rendering is warm. */
@Mixin(value = EntityMaidRenderer.class, remap = false)
abstract class CrowdBenchWarmMixin {
    @Inject(method = "submit(Lcom/github/tartaricacid/touhoulittlemaid/client/renderer/entity/state/EntityMaidRenderState;"
            + "Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;"
            + "Lnet/minecraft/client/renderer/state/level/CameraRenderState;)V", at = @At("RETURN"))
    private void observeWarmMaid(CallbackInfo ignored) {
        CrowdBenchProbe.warmMaidSubmitted();
    }
}
