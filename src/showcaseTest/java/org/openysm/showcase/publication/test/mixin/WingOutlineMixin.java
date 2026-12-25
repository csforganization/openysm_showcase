package org.openysm.showcase.publication.test.mixin;

import org.openysm.showcase.client.renderer.layer.CustomPlayerElytraLayer;
import org.openysm.showcase.publication.test.ScenarioClient;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArgs;
import org.spongepowered.asm.mixin.injection.invoke.arg.Args;

@Mixin(CustomPlayerElytraLayer.class)
abstract class WingOutlineMixin {
    @ModifyArgs(method = "renderWings", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/SubmitNodeCollector;submitModel(Lnet/minecraft/client/model/Model;Ljava/lang/Object;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/rendertype/RenderType;IIILnet/minecraft/client/renderer/feature/ModelFeatureRenderer$CrumblingOverlay;)V"))
    private void fallback(Args args) {
        ScenarioClient.wingOutline("fallback", args.get(1), args.get(6));
    }

    @ModifyArgs(method = "renderWings", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/entity/layers/EquipmentLayerRenderer;renderLayers(Lnet/minecraft/client/resources/model/EquipmentClientInfo$LayerType;Lnet/minecraft/resources/ResourceKey;Lnet/minecraft/client/model/Model;Ljava/lang/Object;Lnet/minecraft/world/item/ItemStack;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;ILnet/minecraft/resources/Identifier;II)V"))
    private void equipped(Args args) {
        ScenarioClient.wingOutline("standard", args.get(3), args.get(9));
    }
}
