package org.openysm.showcase.client.renderer;

import org.openysm.showcase.capability.PlayerCapability;
import org.openysm.showcase.client.model.FirstPersonParts;
import org.openysm.showcase.config.GeneralConfig;
import org.openysm.showcase.internal.compat.HoldMyItemsCompat;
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
    private HeldItems heldItems;
    private HeldItem drawnMain, drawnOff;
    private HeldItems lowering;
    private HeldItem mainEffect, offEffect;
    private ArmEffect mainArmEffect, offArmEffect;

    public void beginWorldFrame() {
        mainEffect = offEffect = null;
        mainArmEffect = offArmEffect = null;
        lowering = heldItems != null && (drawnMain != null || drawnOff != null)
                ? new HeldItems(heldItems.player(), heldItems.parts(), heldItems.arm(), heldItems.texture(),
                        heldItems.material(), drawnMain, drawnOff) : null;
        drawnMain = drawnOff = null;
        heldItems = null;
    }

    private static FirstPersonParts.@Nullable ItemAction itemBinding(LocalPlayer player, PlayerCapability cap, FirstPersonParts parts,
                                                FirstPersonVisibility visibility, InteractionHand hand, boolean gripHidden,
                                                boolean otherGripHidden, float[] pose) {
        if (GeneralConfig.DISABLE_SELF_HANDS.get()) return null;
        var stack = player.getItemInHand(hand);
        boolean main = hand == InteractionHand.MAIN_HAND;
        if (stack.isEmpty() || stack.has(DataComponents.MAP_ID)) return null;

        var config = cap.getModelConfig();
        String expected = (main ? config.getHoldMainhand() : config.getHoldOffhand()).heldClip(player, hand, stack);
        boolean holding = visibility.matchesHold(hand, expected);
        String hold = visibility.activeHold(hand);
        if (gripHidden && player.isUsingItem() && player.getUsedItemHand() == hand) {
            String use = (main ? config.getUseMainhand() : config.getUseOffhand()).doTest(stack);
            String matchedHold = holding ? hold : null;
            String activeUse = visibility.activeUse(hand);
            if (parts.matchesAction(use, activeUse, matchedHold, otherGripHidden)
                    && parts.hasUseBinding(activeUse, matchedHold, otherGripHidden)) {
                return new FirstPersonParts.ItemAction(activeUse, matchedHold);
            }
        }
        boolean boundHold = holding && parts.hasBinding(hold);
        String activeSwing = visibility.activeSwing(hand);
        if (activeSwing != null) {
            String swing = (main ? config.getSwingMainhand() : config.getSwingOffhand()).doTest(stack);
            if (parts.matchesAction(swing, activeSwing, null, false)) {
                // Authored clips can outlast the vanilla arm swing. Keep a proven replacement until its pose releases it.
                if (boundHold ? gripHidden && parts.swingReplacesHold(activeSwing, hold, pose)
                        : player.swinging && player.swingingArm == hand && parts.hasBinding(activeSwing)) {
                    return new FirstPersonParts.ItemAction(activeSwing, null);
                }
            }
        }
        return boundHold ? new FirstPersonParts.ItemAction(hold, null) : null;
    }

    @Nullable GeoModel prepareItemsAndEffects(LocalPlayer player, PlayerCapability capability, AnimatedGeoModel model,
                                              FirstPersonVisibility visibility, Identifier texture, RenderType material) {
        var mainGrip = model.rightHandBones();
        var offGrip = model.leftHandBones();
        boolean mainHidden = !mainGrip.isEmpty() && RenderUtils.isLocatorHidden(mainGrip);
        boolean offHidden = !offGrip.isEmpty() && RenderUtils.isLocatorHidden(offGrip);
        var parts = capability.getModelAssembly().getAnimationBundle().firstPersonParts();
        var matrices = model.getMatrixData();
        var selection = parts.select(matrices, visibility,
                itemBinding(player, capability, parts, visibility, InteractionHand.MAIN_HAND, mainHidden, offHidden, matrices),
                itemBinding(player, capability, parts, visibility, InteractionHand.OFF_HAND, offHidden, mainHidden, matrices), mainHidden, offHidden);
        // Paused holds already own their restored pose. Only the live model buffer needs freezing.
        float[] pose = null;
        if (selection.mainItem() != null || selection.offItem() != null) {
            pose = selection.itemPose() == matrices ? matrices.clone() : selection.itemPose();
        }
        var main = selection.mainBound() ? heldItem(player.getMainHandItem(), selection.mainItem(), pose, mainGrip, selection.mainPaused(), parts) : null;
        var off = selection.offBound() ? heldItem(player.getOffhandItem(), selection.offItem(), pose, offGrip, selection.offPaused(), parts) : null;
        if (lowering != null && (lowering.player() != player || lowering.parts() != parts
                || lowering.arm() != player.getMainArm() || !lowering.texture().equals(texture)
                || GeneralConfig.DISABLE_SELF_HANDS.get())) lowering = null;
        var effects = selection.effects();
        if (!effects.isEmpty() && !GeneralConfig.DISABLE_SELF_HANDS.get() && HoldMyItemsCompat.enabled()) {
            // Never carry FX through lowering or use scales synthesized for a paused item.
            float[] fxPose = pose != null && selection.itemPose() == matrices ? pose : matrices.clone();
            mainEffect = itemEffect(effects, InteractionHand.MAIN_HAND, main, fxPose);
            offEffect = itemEffect(effects, InteractionHand.OFF_HAND, off, fxPose);
            mainArmEffect = armEffect(effects, InteractionHand.MAIN_HAND, mainGrip, fxPose);
            offArmEffect = armEffect(effects, InteractionHand.OFF_HAND, offGrip, fxPose);
        }
        if (main != null || off != null || lowering != null || mainArmEffect != null || offArmEffect != null) {
            heldItems = new HeldItems(player, parts, player.getMainArm(), texture, material, main, off);
        }
        return effects.world();
    }

    private static @Nullable HeldItem itemEffect(FirstPersonParts.Effects effects, InteractionHand hand,
                                                 @Nullable HeldItem item, float[] pose) {
        // HMI's custom block renderer can bypass renderItem. Don't discard its world effects.
        if (item == null || item.stack().getItem() instanceof net.minecraft.world.item.BlockItem) return null;
        var mesh = effects.takeItem(hand);
        return mesh == null ? null : new HeldItem(item.stack(), mesh, pose, item.modelToItem());
    }

    private static @Nullable ArmEffect armEffect(FirstPersonParts.Effects effects, InteractionHand hand,
                                                 List<IBone> grip, float[] pose) {
        if (effects.isEmpty()) return null;
        String shoulder = hand == InteractionHand.MAIN_HAND ? "RightArm" : "LeftArm";
        var path = new PoseStack();
        for (var bone : grip) {
            if (!shoulder.equals(bone.getName())) {
                RenderUtils.prepMatrixForBone(path, bone);
                continue;
            }
            RenderUtils.translateMatrixToBone(path, bone);
            RenderUtils.translateAndRotateMatrixForBone(path, bone);
            var anchor = path.last().pose();
            if (!anchor.isFinite() || Math.abs(anchor.determinant3x3()) < 1e-6f) return null;
            var mesh = effects.takeArm(hand);
            return mesh == null ? null : new ArmEffect(mesh, pose, anchor.invert());
        }
        return null;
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
        boolean main = arm == items.arm();
        var effect = main ? mainEffect : offEffect;
        if (effect != null && ItemStack.matches(stack, effect.stack())) {
            // This is additive, not a replacement. An unbound item must still reach HMI.
            submitMesh(items, effect, poses, collector, light);
            if (main) mainEffect = null;
            else offEffect = null;
        }
        var item = main ? items.main() : items.off();
        // Only carry a mesh actually submitted last frame while vanilla still requests that old stack.
        // Once it requests the live stack, even a deliberately unbound pose must win immediately.
        if (lowering != null && !ItemStack.matches(stack, main ? player.getMainHandItem() : player.getOffhandItem())) {
            item = main ? lowering.main() : lowering.off();
        }
        if (item == null || !ItemStack.matches(stack, item.stack())) return false;
        if (item.mesh() == null) return true; // The authored binding is active but this pose hides its selected mesh.
        submitMesh(items, item, poses, collector, light);
        if (main) drawnMain = item;
        else drawnOff = item;
        return true;
    }

    private static void submitMesh(HeldItems items, HeldItem item, PoseStack poses, SubmitNodeCollector collector, int light) {
        poses.pushPose();
        try {
            poses.mulPose(item.modelToItem());
            NativeModelRenderer.submitMesh(collector, poses, items.material(), items.texture(), item.mesh(),
                    item.pose(), null, 0, light, OverlayTexture.NO_OVERLAY, 1, 1, 1, 1);
        } finally {
            poses.popPose();
        }
    }

    // HMI moves the arm independently of the item, and can submit an arm with no item at all.
    public void submitArmEffect(LocalPlayer player, HumanoidArm arm, PoseStack poses, SubmitNodeCollector collector, int light) {
        var items = heldItems;
        if (!handPass || items == null || items.player() != player) return;
        boolean main = arm == items.arm();
        var effect = main ? mainArmEffect : offArmEffect;
        if (effect == null) return;
        if (main) mainArmEffect = null;
        else offArmEffect = null;
        poses.pushPose();
        try {
            // AvatarRenderer's shoulder pivot in model pixels, followed by the YSM axis conversion.
            poses.translate((arm == HumanoidArm.RIGHT ? -5 : 5) / 16f, 2 / 16f, 0);
            poses.scale(-1, -1, 1);
            poses.mulPose(effect.modelToShoulder());
            NativeModelRenderer.submitMesh(collector, poses, items.material(), items.texture(), effect.mesh(),
                    effect.pose(), null, 0, light, OverlayTexture.NO_OVERLAY, 1, 1, 1, 1);
        } finally {
            poses.popPose();
        }
    }

    private record ArmEffect(GeoModel mesh, float[] pose, Matrix4f modelToShoulder) {}

    private record HeldItem(ItemStack stack, GeoModel mesh, float[] pose, Matrix4f modelToItem) {}

    private record HeldItems(LocalPlayer player, FirstPersonParts parts, HumanoidArm arm, Identifier texture, RenderType material,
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
        Identifier texture = event.getTextureLocation() == null ? capability.getTextureLocation() : event.getTextureLocation();
        var bundle = this.geoModel.getModelAssembly().getAnimationBundle();
        capability.awaitAsyncResult();
        var body = capability.getCurrentModel();
        var arms = model.getMatrixData();
        if (body != null && body.getGeoModel() == bundle.getMainModel() && model.getGeoModel() == bundle.getArmModel()) {
            arms = bundle.firstPersonArmPose(body.getMatrixData(), arms);
        }
        return new PreparedPose(model, texture, CustomEntityTranslucentRenderType.get(texture), arms);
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

    public record PreparedPose(AnimatedGeoModel model, Identifier texture, RenderType material, float[] arms) {
        public void submit(PoseStack poses, SubmitNodeCollector collector, int light, int part) {
            NativeModelRenderer.submitMesh(collector, poses, material, texture, model.getGeoModel(),
                    part == 3 ? model.getMatrixData() : arms,
                    model.getAbsPivotData(), part, light, OverlayTexture.NO_OVERLAY, 1, 1, 1, 1);
        }
    }
}
