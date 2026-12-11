package org.openysm.showcase.publication.test.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderType;
import org.openysm.showcase.geckolib3.geo.NativeModelRenderer;
import org.openysm.showcase.geckolib3.geo.render.built.GeoModel;
import org.openysm.showcase.publication.test.LodPlayerProbe;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = NativeModelRenderer.class, remap = false)
abstract class LodPlayerMeshMixin {
    // Called after the collector accepts the draw. animation is the frozen copy held by its draw callback.
    @Inject(method = "submit", at = @At("RETURN"))
    private static void showcase$lodPlayerSubmitted(SubmitNodeCollector collector, PoseStack poses, RenderType material,
                                                     GeoModel mesh, float[] animation, int mask, int light, int overlay,
                                                     float red, float green, float blue, float alpha, boolean useNative,
                                                     CallbackInfo ignored) {
        LodPlayerProbe.submitted(mesh, animation);
    }
}
