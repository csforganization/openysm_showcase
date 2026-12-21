package org.openysm.showcase.publication.test.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import org.openysm.showcase.geckolib3.geo.NativeModelRenderer;
import org.openysm.showcase.geckolib3.geo.render.built.GeoModel;
import org.openysm.showcase.publication.test.CrowdBenchProbe;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = NativeModelRenderer.class, remap = false)
abstract class CrowdBenchBackendMixin {
    @Redirect(method = "draw", at = @At(value = "INVOKE", target = "Lorg/openysm/showcase/geckolib3/geo/render/built/GeoModel;"
            + "renderNative(Lcom/mojang/blaze3d/vertex/VertexConsumer;[F[FIIIFFFF)Z"))
    private static boolean observeNative(GeoModel mesh, VertexConsumer consumer, float[] matrices, float[] animation,
                                         int mask, int light, int overlay, float red, float green, float blue, float alpha) {
        long start = CrowdBenchProbe.REAL_MODELS && CrowdBenchProbe.isMeasuring() ? System.nanoTime() : 0;
        boolean emitted = mesh.renderNative(consumer, matrices, animation, mask, light, overlay, red, green, blue, alpha);
        if (emitted) CrowdBenchProbe.draw(mesh, true, start == 0 ? 0 : System.nanoTime() - start);
        return emitted;
    }

    @Unique private static long showcase$javaStarted;

    @Inject(method = "drawJava", at = @At("HEAD"))
    private static void startJava(VertexConsumer consumer, PoseStack.Pose pose, GeoModel mesh, float[] animation,
                                  int mask, int light, int overlay, float red, float green, float blue, float alpha,
                                  CallbackInfo ignored) {
        showcase$javaStarted = CrowdBenchProbe.REAL_MODELS && CrowdBenchProbe.isMeasuring() ? System.nanoTime() : 0;
    }

    @Inject(method = "drawJava", at = @At("RETURN"))
    private static void observeJava(VertexConsumer consumer, PoseStack.Pose pose, GeoModel mesh, float[] animation,
                                    int mask, int light, int overlay, float red, float green, float blue, float alpha,
                                    CallbackInfo ignored) {
        CrowdBenchProbe.draw(mesh, false, showcase$javaStarted == 0 ? 0 : System.nanoTime() - showcase$javaStarted);
    }
}
