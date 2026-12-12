package org.openysm.showcase.publication.test.mixin;

import org.openysm.showcase.client.renderer.layer.CustomPlayerParrotLayer;
import org.openysm.showcase.publication.test.ScenarioClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(CustomPlayerParrotLayer.class)
abstract class ShoulderOutlineMixin {
    @ModifyArg(method = "renderOnShoulder", index = 6, at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/SubmitNodeCollector;submitModel(Lnet/minecraft/client/model/Model;Ljava/lang/Object;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/rendertype/RenderType;IIILnet/minecraft/client/renderer/feature/ModelFeatureRenderer$CrumblingOverlay;)V"))
    private int observe(int color) {
        ScenarioClient.shoulderOutline(color);
        return color;
    }
}
