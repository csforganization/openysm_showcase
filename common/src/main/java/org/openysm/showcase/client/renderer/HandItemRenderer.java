package org.openysm.showcase.client.renderer;

import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.capability.PlayerCapability;
import org.openysm.showcase.config.GeneralConfig;
import org.openysm.showcase.internal.compat.gun.swarfare.SWarfareCompat;
import org.openysm.showcase.internal.compat.slashblade.SlashBladeCompat;
import org.openysm.showcase.publication.client.ShowcaseClient;
import org.openysm.showcase.client.entity.PlayerGeoEntity;
import org.openysm.showcase.client.model.ModelAssembly;
import org.openysm.showcase.event.api.SpecialPlayerRenderEvent;
import org.openysm.showcase.geckolib3.geo.LayerTypeConstants;
import org.openysm.showcase.geckolib3.geo.NativeModelRenderer;
import org.openysm.showcase.geckolib3.geo.animated.AnimatedGeoModel;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.HumanoidArm;

public class HandItemRenderer {

    private PlayerGeoEntity geoModel = null;

    public static boolean submitAuthoredItem(LivingEntity entity, ItemStack stack, ItemDisplayContext context,
                                             PoseStack poses, SubmitNodeCollector collector, int light) {
        var client = Minecraft.getInstance();
        if (!OpenYsmShowcase.isAvailable() || !(entity instanceof LocalPlayer player) || player != client.player
                || !context.firstPerson() || stack.isEmpty() || player.isSpectator() || ShowcaseClient.isLocalVanilla()
                || GeneralConfig.DISABLE_SELF_MODEL.get() || GeneralConfig.DISABLE_SELF_HANDS.get()
                || SWarfareCompat.isGunItem(stack) || SlashBladeCompat.isSlashBladeItem(stack)) return false;
        boolean left = context == ItemDisplayContext.FIRST_PERSON_LEFT_HAND;
        InteractionHand hand = left == (player.getMainArm() == HumanoidArm.LEFT) ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND;
        if (!ItemStack.matches(stack, player.getItemInHand(hand))) return false;
        var cap = PlayerCapability.get(player).orElse(null);
        if (cap == null || !cap.isModelActive() || !cap.isModelReady()) return false;
        var bundle = cap.getModelAssembly().getAnimationBundle();
        var binding = bundle.firstPersonHeldItems().get(hand);
        var main = cap.getCurrentModel();
        if (binding == null || main == null || main.getGeoModel() != bundle.getMainModel()) return false;
        var conditions = bundle.getConditionManager();
        var hold = hand == InteractionHand.MAIN_HAND ? conditions.getHoldMainhand() : conditions.getHoldOffhand();
        if (hold == null) return false;
        float[] pose = binding.select(main.getMatrixData(), hold.doTest(player, hand));
        if (pose == null) return false;
        var event = new SpecialPlayerRenderEvent(player, cap, cap.getModelId());
        if (SpecialPlayerRenderEvent.post(event).isFalse()) return false;
        Identifier texture = event.getTextureLocation() == null ? cap.getTextureLocation() : event.getTextureLocation();
        poses.pushPose();
        try {
            // The enclosing vanilla hand pass already supplies swing, equip and handed translation.
            poses.mulPose(Axis.XP.rotationDegrees(90f));
            float scale = binding.displayScale();
            poses.scale(scale, scale, scale);
            poses.translate(-binding.gripX(), -binding.gripY(), -binding.gripZ());
            NativeModelRenderer.submitMesh(collector, poses, CustomEntityTranslucentRenderType.get(texture), texture,
                    binding.mesh(), pose, null, 0, light, OverlayTexture.NO_OVERLAY, 1, 1, 1, 1);
        } finally {
            poses.popPose();
        }
        return true;
    }

    public @Nullable AnimatedGeoModel prepareHandPose(LocalPlayer player, PlayerCapability capability, float partialTick) {
        if (this.geoModel == null || this.geoModel.getEntity() != player || this.geoModel.getPlayerCapability() != capability) {
            this.geoModel = new PlayerGeoEntity(player, capability);
        }
        this.geoModel.tickModel();
        return this.geoModel.processAnimationImpl(partialTick, true) == null ? null : this.geoModel.getCurrentModel();
    }

    public void renderHandItem(LocalPlayer localPlayer, ModelAssembly modelAssembly, PlayerCapability capability, HumanoidArm arm, PoseStack poseStack, SubmitNodeCollector bufferSource, int packedLight, float partialTick) {
        AnimatedGeoModel model = prepareHandPose(localPlayer, capability, partialTick);
        if (model == null) return;
        SpecialPlayerRenderEvent event = new SpecialPlayerRenderEvent(localPlayer, capability, capability.getModelId());
        if (SpecialPlayerRenderEvent.post(event).isFalse()) {
            return;
        }
        Identifier texture = event.getTextureLocation() == null ? capability.getTextureLocation() : event.getTextureLocation();
        int renderPartMask = arm == HumanoidArm.LEFT ? LayerTypeConstants.TYPE_LEFT : LayerTypeConstants.TYPE_RIGHT;
        poseStack.pushPose();
        if (arm == HumanoidArm.LEFT) {
            poseStack.translate(0.25d, 1.8d, 0.0d);
        } else {
            poseStack.translate(-0.25d, 1.8d, 0.0d);
        }
        poseStack.scale(-1.0f, -1.0f, 1.0f);
        NativeModelRenderer.submitMesh(bufferSource, poseStack, CustomEntityTranslucentRenderType.get(texture), texture, model.getGeoModel(), model.getMatrixData(), model.getAbsPivotData(), renderPartMask, packedLight, OverlayTexture.NO_OVERLAY, 1.0f, 1.0f, 1.0f, 1.0f);
        poseStack.popPose();
    }
}