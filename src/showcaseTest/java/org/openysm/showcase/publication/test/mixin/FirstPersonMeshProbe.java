package org.openysm.showcase.publication.test.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.resources.Identifier;
import org.openysm.showcase.geckolib3.geo.NativeModelRenderer;
import org.openysm.showcase.geckolib3.geo.render.built.GeoModel;
import org.openysm.showcase.publication.test.FirstPersonProbe;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(NativeModelRenderer.class)
abstract class FirstPersonMeshProbe {
    @Inject(method = "draw", at = @At("HEAD"))
    private static void countGeometry(CallbackInfo ci) {
        FirstPersonProbe.countGeometry(false);
    }

    @Inject(method = "drawJava", at = @At("HEAD"))
    private static void countJavaGeometry(CallbackInfo ci) {
        FirstPersonProbe.countGeometry(true);
    }

    @Inject(method = "submitMesh", at = @At("HEAD"))
    private static void record(SubmitNodeCollector collector, PoseStack pose, RenderType type, Identifier texture,
                               GeoModel mesh, float[] animation, float[] locators, int mask, int light, int overlay,
                               float r, float g, float b, float a, CallbackInfo ci) {
        if (mask != 0 || locators != null) return;
        var bones = mesh.bakedBones();
        for (int i = 0; i < bones.size(); i++) {
            var bone = bones.get(i);
            if (!bone.cubes.isEmpty() && animation[i * 12 + 6] != 0f) FirstPersonProbe.geometry(bone.name);
        }
    }
}
