package org.openysm.showcase.publication.test.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.world.entity.projectile.Projectile;
import org.openysm.showcase.capability.ProjectileCapability;
import org.openysm.showcase.client.renderer.CustomProjectileRenderer;
import org.openysm.showcase.publication.test.WireTap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(CustomProjectileRenderer.class)
abstract class ArrowCutoverMixin {
    @Inject(method = "renderProjectile", at = @At("RETURN"))
    private static void observe(Projectile entity, EntityRenderState state, float tick, PoseStack pose,
                                SubmitNodeCollector collector, int light, CallbackInfoReturnable<Boolean> result) {
        WireTap.attachmentDraw(entity.getId(), result.getReturnValue(), ProjectileCapability.get(entity).orElse(null));
    }
}
