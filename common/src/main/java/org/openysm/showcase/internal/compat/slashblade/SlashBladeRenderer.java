package org.openysm.showcase.internal.compat.slashblade;

import org.openysm.showcase.geckolib3.geo.animated.AnimatedGeoModel;
import com.mojang.blaze3d.vertex.PoseStack;
import org.openysm.showcase.internal.compat.slashblade.fabric.SlashBladeRendererImpl;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;

public final class SlashBladeRenderer {

    private SlashBladeRenderer() {
    }

    public static void renderOnEntity(LivingEntity entity, AnimatedGeoModel model, PoseStack poseStack, SubmitNodeCollector bufferSource, int packedLight, ItemStack stack, float partialTick) {
        SlashBladeRendererImpl.renderOnEntity(entity, model, poseStack, bufferSource, packedLight, stack, partialTick);
    }

    public static void renderRightWaist(AnimatedGeoModel model, PoseStack poseStack, SubmitNodeCollector bufferSource, int packedLight, ItemStack stack) {
        SlashBladeRendererImpl.renderRightWaist(model, poseStack, bufferSource, packedLight, stack);
    }
}
