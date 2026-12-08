package org.openysm.showcase.client.renderer.layer;

import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.world.InteractionHand;
import org.openysm.showcase.internal.compat.slashblade.SlashBladeRenderer;
import org.openysm.showcase.internal.compat.slashblade.SlashBladeCompat;
import org.openysm.showcase.internal.compat.gun.swarfare.SWarfareCompat;
import org.openysm.showcase.client.entity.CustomPlayerEntity;
import org.openysm.showcase.client.renderer.FirstPersonBody;
import org.openysm.showcase.client.renderer.RenderContext;
import org.openysm.showcase.geckolib3.geo.GeoLayerRenderer;
import org.openysm.showcase.geckolib3.geo.animated.AnimatedGeoModel;
import org.openysm.showcase.internal.compat.gun.tacz.TacCompat;
import org.openysm.showcase.geckolib3.util.RenderUtils;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import com.mojang.math.Axis;

public class CustomPlayerItemInHandLayer extends GeoLayerRenderer<CustomPlayerEntity> {

    private final ItemInHandRenderer itemRenderer;

    public CustomPlayerItemInHandLayer(ItemInHandRenderer itemInHandRenderer) {
        this.itemRenderer = itemInHandRenderer;
    }

    @Override
    public void render(AvatarRenderState state, PoseStack poseStack, SubmitNodeCollector bufferSource, int packedLightIn, CustomPlayerEntity entityLivingBaseIn, float limbSwing, float limbSwingAmount, float partialTick, float ageInTicks, float netHeadYaw, float headPitch) {
        LivingEntity entity = entityLivingBaseIn.getEntity();
        AnimatedGeoModel animatedGeoModel = entityLivingBaseIn.getCurrentModel();
        if (animatedGeoModel == null) {
            return;
        }
        ItemStack offhandItem = entity.getOffhandItem();
        ItemStack mainHandItem = entity.getMainHandItem();
        boolean cameraBody = RenderContext.isFirstPersonBody(entity);
        boolean main = !cameraBody || FirstPersonBody.usesWorldItem(animatedGeoModel, InteractionHand.MAIN_HAND, mainHandItem);
        boolean off = !cameraBody || FirstPersonBody.usesWorldItem(animatedGeoModel, InteractionHand.OFF_HAND, offhandItem);
        if (!offhandItem.isEmpty() || !mainHandItem.isEmpty()) {
            poseStack.pushPose();
            if (main && (!animatedGeoModel.rightHandBones().isEmpty()
                    || cameraBody && !animatedGeoModel.leftHandChains().isEmpty())) {
                if (SlashBladeCompat.isSlashBladeItem(mainHandItem)) {
                    SlashBladeRenderer.renderOnEntity(entity, animatedGeoModel, poseStack, bufferSource, packedLightIn, mainHandItem, partialTick);
                } else {
                    TacCompat.handleGunSound(entity, mainHandItem);
                    renderItem(animatedGeoModel, entity, mainHandItem, ItemDisplayContext.THIRD_PERSON_RIGHT_HAND, HumanoidArm.RIGHT, poseStack, bufferSource, packedLightIn);
                    TacCompat.handleItemSound(mainHandItem);
                }
            }
            if (off && (!animatedGeoModel.leftHandBones().isEmpty()
                    || cameraBody && !animatedGeoModel.rightHandChain().isEmpty())) {
                if (SlashBladeCompat.isSlashBladeItem(offhandItem)) {
                    SlashBladeRenderer.renderRightWaist(animatedGeoModel, poseStack, bufferSource, packedLightIn, offhandItem);
                } else {
                    if (!SWarfareCompat.isGunItem(offhandItem)) {
                        renderItem(animatedGeoModel, entity, offhandItem, ItemDisplayContext.THIRD_PERSON_LEFT_HAND, HumanoidArm.LEFT, poseStack, bufferSource, packedLightIn);
                    }
                }
            }
            poseStack.popPose();
            if (off) {
                TacCompat.applyItemTransform(offhandItem, animatedGeoModel, entity, poseStack, packedLightIn, partialTick);
                SWarfareCompat.applyGunTransform(offhandItem, animatedGeoModel, entity, poseStack, packedLightIn, partialTick);
            }
        }
    }

    public void renderItem(AnimatedGeoModel model, LivingEntity livingEntity, ItemStack itemStack, ItemDisplayContext itemDisplayContext, HumanoidArm humanoidArm, PoseStack poseStack, SubmitNodeCollector multiBufferSource, int i) {
        if (!itemStack.isEmpty()) {
            SubmitNodeCollector collector = RenderContext.collector();
            if (collector == null) {
                return;
            }
            boolean isLeftHand = humanoidArm == HumanoidArm.LEFT;
            poseStack.pushPose();
            if (!applyItemBoneTransform(humanoidArm, poseStack, model)) {
                poseStack.translate(0.0d, -0.0625d, -0.1d);
                poseStack.mulPose(Axis.XP.rotationDegrees(-90.0f));
                if (SWarfareCompat.isGunItem(itemStack)) {
                    poseStack.translate(0.1d, 0.0d, 0.0d);
                    poseStack.scale(1.25f, 1.25f, 1.25f);
                }
                this.itemRenderer.renderItem(livingEntity, itemStack, itemDisplayContext, poseStack, collector, i);
            }
            poseStack.popPose();
            (isLeftHand ? model.rightHandChain() : model.leftHandChains()).forEach(list -> {
                poseStack.pushPose();
                if (!RenderUtils.isLocatorHidden(list) && !RenderUtils.prepMatrixForLocator(poseStack, list)) {
                    poseStack.translate(0.0d, -0.0625d, -0.1d);
                    poseStack.mulPose(Axis.XP.rotationDegrees(-90.0f));
                    if (SWarfareCompat.isGunItem(itemStack)) {
                        poseStack.scale(1.25f, 1.25f, 1.25f);
                    }
                    this.itemRenderer.renderItem(livingEntity, itemStack, itemDisplayContext, poseStack, collector, i);
                }
                poseStack.popPose();
            });
        }
    }

    public boolean applyItemBoneTransform(HumanoidArm humanoidArm, PoseStack poseStack, AnimatedGeoModel model) {
        var locator = humanoidArm == HumanoidArm.LEFT ? model.leftHandBones() : model.rightHandBones();
        return locator.isEmpty() || RenderUtils.isLocatorHidden(locator) || RenderUtils.prepMatrixForLocator(poseStack, locator);
    }
}