package org.openysm.showcase.client.renderer;

import org.openysm.showcase.capability.PlayerCapability;
import org.openysm.showcase.client.model.FirstPersonParts;
import org.openysm.showcase.config.GeneralConfig;
import org.openysm.showcase.geckolib3.core.processor.FirstPersonVisibility;
import org.openysm.showcase.geckolib3.core.processor.IBone;
import org.openysm.showcase.geckolib3.geo.render.built.GeoModel;
import org.openysm.showcase.geckolib3.util.RenderUtils;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix4f;

import org.openysm.showcase.client.entity.PlayerGeoEntity;
import org.openysm.showcase.event.api.SpecialPlayerRenderEvent;
import org.openysm.showcase.geckolib3.core.controller.IAnimationController;
import org.openysm.showcase.geckolib3.geo.LayerTypeConstants;
import org.openysm.showcase.geckolib3.geo.NativeModelRenderer;
import org.openysm.showcase.geckolib3.geo.animated.AnimatedGeoModel;
import com.mojang.blaze3d.vertex.PoseStack;
import org.jetbrains.annotations.Nullable;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.HumanoidArm;

import java.util.List;

public class HandItemRenderer {

    private PlayerGeoEntity geoModel;
    private boolean handPass;
    private boolean posePrepared;
    private PreparedPose handPose;
    private int animatedArms;
    private HeldItems heldItems;

    public void beginWorldFrame() {
        heldItems = null;
    }

    private static @Nullable String itemBinding(LocalPlayer player, PlayerCapability cap, FirstPersonParts parts,
                                                FirstPersonVisibility visibility, InteractionHand hand, boolean gripHidden,
                                                boolean otherGripHidden) {
        if (GeneralConfig.DISABLE_SELF_HANDS.get()) return null;
        var stack = player.getItemInHand(hand);
        boolean main = hand == InteractionHand.MAIN_HAND;
        if (stack.isEmpty() || stack.has(DataComponents.MAP_ID)) return null;

        var config = cap.getModelConfig();
        String hold = (main ? config.getHoldMainhand() : config.getHoldOffhand()).doTest(stack);
        boolean holding = hold.equals(visibility.activeHold(hand));
        if (gripHidden && player.isUsingItem() && player.getUsedItemHand() == hand) {
            String use = (main ? config.getUseMainhand() : config.getUseOffhand()).doTest(stack);
            if (use.equals(visibility.activeUse(hand)) && parts.hasUseBinding(use, holding ? hold : null, otherGripHidden)) return use;
        }
        if (holding && parts.hasBinding(hold)) return hold;
        if (player.swinging && player.swingingArm == hand) {
            String swing = (main ? config.getSwingMainhand() : config.getSwingOffhand()).doTest(stack);
            if (swing.equals(visibility.activeSwing(hand)) && parts.hasBinding(swing)) return swing;
        }
        return null;
    }

    @Nullable GeoModel prepareItemsAndEffects(LocalPlayer player, PlayerCapability capability, AnimatedGeoModel model,
                                              FirstPersonVisibility visibility, Identifier texture, RenderType material) {
        var mainGrip = model.rightHandBones();
        var offGrip = model.leftHandBones();
        boolean mainHidden = !mainGrip.isEmpty() && RenderUtils.isLocatorHidden(mainGrip);
        boolean offHidden = !offGrip.isEmpty() && RenderUtils.isLocatorHidden(offGrip);
        var parts = capability.getModelAssembly().getAnimationBundle().firstPersonParts();
        var selection = parts.select(model.getMatrixData(), visibility,
                itemBinding(player, capability, parts, visibility, InteractionHand.MAIN_HAND, mainHidden, offHidden),
                itemBinding(player, capability, parts, visibility, InteractionHand.OFF_HAND, offHidden, mainHidden), mainHidden, offHidden);
        float[] pose = selection.mainItem() != null || selection.offItem() != null ? selection.itemPose().clone() : null;
        var main = selection.mainBound() ? heldItem(player.getMainHandItem(), selection.mainItem(), pose, mainGrip, selection.mainPaused(), parts) : null;
        var off = selection.offBound() ? heldItem(player.getOffhandItem(), selection.offItem(), pose, offGrip, selection.offPaused(), parts) : null;
        if (main != null || off != null) heldItems = new HeldItems(player, texture, material, main, off);
        return selection.effects();
    }

    private static @Nullable HeldItem heldItem(ItemStack stack, @Nullable GeoModel mesh, float[] pose,
                                               List<IBone> grip, boolean pausedHold, FirstPersonParts parts) {
        if (stack.isEmpty() || grip.isEmpty()) return null;
        if (mesh != null && pose == null) return null;
        var gripPose = new PoseStack();
        for (int i = 0; i < grip.size() - 1; i++) {
            var bone = grip.get(i);
            if (parts.isNonDrawingBone(bone.getBoneId()) && bone.getScaleX() == 0f
                    && bone.getScaleY() == 0f && bone.getScaleZ() == 0f) {
                // A collapsed locator-only parent hides the stack but does not collapse any
                // rendered descendant. Preserve its pivot/rotation without the hide scale.
                RenderUtils.translateMatrixToBone(gripPose, bone);
                RenderUtils.translateAndRotateMatrixForBone(gripPose, bone);
                RenderUtils.translateAwayFromPivotPoint(gripPose, bone);
            } else {
                RenderUtils.prepMatrixForBone(gripPose, bone);
            }
        }
        var locator = grip.getLast();
        RenderUtils.translateMatrixToBone(gripPose, locator);
        RenderUtils.translateAndRotateMatrixForBone(gripPose, locator);
        // The terminal locator's zero scale hides the vanilla stack. It does not define the physical grip.
        if (!pausedHold && locator.getScaleX() != 0f && locator.getScaleY() != 0f && locator.getScaleZ() != 0f) {
            RenderUtils.scaleMatrixForBone(gripPose, locator);
        }
        var gripMatrix = gripPose.last().pose();
        float determinant = gripMatrix.determinant3x3();
        if (!Float.isFinite(determinant) || Math.abs(determinant) < 1e-6f) return null;
        var modelToItem = new Matrix4f().rotateX((float) (Math.PI / 2)).translate(0, 0.0625f, 0.1f)
                .mul(gripMatrix.invert());
        return modelToItem.isFinite() ? new HeldItem(stack.copy(), mesh, pose, modelToItem) : null;
    }

    public boolean submitHeldItem(LocalPlayer player, ItemStack stack, ItemDisplayContext context, PoseStack poses,
                                  SubmitNodeCollector collector, int light) {
        var items = heldItems;
        if (items == null || items.player() != player || !handPass || !context.firstPerson() || stack.isEmpty()) return false;
        var arm = context == ItemDisplayContext.FIRST_PERSON_LEFT_HAND ? HumanoidArm.LEFT : HumanoidArm.RIGHT;
        var item = arm == player.getMainArm() ? items.main() : items.off();
        // Vanilla can still be drawing the previous stack while the hand lowers for an equipment change.
        if (item == null || !ItemStack.matches(stack, item.stack())) return false;
        if (item.mesh() == null) return true; // The authored binding is active but this pose hides its selected mesh.
        poses.pushPose();
        try {
            poses.mulPose(item.modelToItem());
            NativeModelRenderer.submitMesh(collector, poses, items.material(), items.texture(), item.mesh(),
                    item.pose(), null, 0, light, OverlayTexture.NO_OVERLAY, 1, 1, 1, 1);
        } finally {
            poses.popPose();
        }
        return true;
    }

    private record HeldItem(ItemStack stack, GeoModel mesh, float[] pose, Matrix4f modelToItem) {}

    private record HeldItems(LocalPlayer player, Identifier texture, RenderType material,
                             @Nullable HeldItem main, @Nullable HeldItem off) {}

    public void beginHandPass() {
        handPass = true;
    }

    public void endHandPass() {
        handPass = false;
        posePrepared = false;
        handPose = null;
    }

    public @Nullable PreparedPose prepareHandPose(LocalPlayer player, PlayerCapability capability, float partialTick) {
        if (handPass && posePrepared) return handPose;
        var result = evaluateHandPose(player, capability, partialTick);
        if (handPass) {
            handPose = result;
            posePrepared = true;
        }
        return result;
    }

    private @Nullable PreparedPose evaluateHandPose(LocalPlayer player, PlayerCapability capability, float partialTick) {
        if (this.geoModel == null || this.geoModel.getEntity() != player || this.geoModel.getPlayerCapability() != capability) {
            this.geoModel = new PlayerGeoEntity(player, capability);
        }
        this.geoModel.tickModel();
        var model = this.geoModel.getCurrentModel();
        if (model == null || this.geoModel.getModelAssembly() != capability.getModelAssembly()) return null;
        var event = new SpecialPlayerRenderEvent(player, capability, capability.getModelId());
        if (SpecialPlayerRenderEvent.post(event).isFalse() || this.geoModel.processAnimationImpl(partialTick, true) == null) return null;
        var bundle = capability.getModelAssembly().getAnimationBundle();
        animatedArms = 0;
        if (bundle.getArmModel() != bundle.getMainModel()) {
            for (IAnimationController<?> controller : this.geoModel.getAnimationData().getAnimationControllers()) {
                controller.forEachTransform(transform -> animatedArms |= bundle.getDedicatedArmParts(transform.getBoneTarget().bone.getBoneId()));
            }
        }
        Identifier texture = event.getTextureLocation() == null ? capability.getTextureLocation() : event.getTextureLocation();
        return new PreparedPose(model, texture, CustomEntityTranslucentRenderType.get(texture), animatedArms);
    }

    public boolean renderHandItem(LocalPlayer player, PlayerCapability capability, HumanoidArm arm, PoseStack poses,
                                  SubmitNodeCollector collector, int light, float partialTick) {
        var pose = prepareHandPose(player, capability, partialTick);
        if (pose == null) return false;
        poses.pushPose();
        try {
            poses.translate(arm == HumanoidArm.LEFT ? 0.25d : -0.25d, 1.8d, 0.0d);
            poses.scale(-1.0f, -1.0f, 1.0f);
            pose.submit(poses, collector, light, part(arm));
        } finally {
            poses.popPose();
        }
        return true;
    }

    private static int part(HumanoidArm arm) {
        return arm == HumanoidArm.LEFT ? LayerTypeConstants.TYPE_LEFT : LayerTypeConstants.TYPE_RIGHT;
    }

    public record PreparedPose(AnimatedGeoModel model, Identifier texture, RenderType material, int animatedArms) {
        public boolean animates(HumanoidArm arm) {
            return (animatedArms & part(arm)) != 0;
        }

        public void submit(PoseStack poses, SubmitNodeCollector collector, int light, int part) {
            NativeModelRenderer.submitMesh(collector, poses, material, texture, model.getGeoModel(), model.getMatrixData(),
                    model.getAbsPivotData(), part, light, OverlayTexture.NO_OVERLAY, 1, 1, 1, 1);
        }
    }
}
