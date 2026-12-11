package org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.util.ARGB;
import net.minecraft.world.entity.Pose;
import org.openysm.showcase.client.renderer.CrowdRenderDetail;
import org.openysm.showcase.client.renderer.CustomEntityTranslucentRenderType;
import org.openysm.showcase.geckolib3.geo.NativeModelRenderer;
import org.openysm.showcase.geckolib3.geo.render.built.GeoModel;
import org.openysm.showcase.internal.compat.touhoulittlemaid.client.MaidRoulette;
import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.MaidIntegration;
import org.openysm.showcase.publication.client.ShowcaseMaidClient;

/** Called after Tsumugi's bubble pass. A false result leaves its body dispatch untouched. */
public final class ShowcaseMaidRenderer {
    private ShowcaseMaidRenderer() {}

    @FunctionalInterface
    public interface RotationSetup {
        void apply(LivingEntityRenderState state, PoseStack poses, float bodyYaw, float scale);
    }

    public static boolean submit(Object nativeRenderer, LivingEntityRenderState state, PoseStack poses,
                                 SubmitNodeCollector collector, RotationSetup setupRotations) {
        if (!RenderSystem.isOnRenderThread()) return false;
        TsumugiMaidRenderAccess access = TsumugiMaidRenderAccess.get(state);
        if (access == null) return false;
        var maid = access.maid(state);
        if (!(maid instanceof MaidRenderAttachment attachment) || !MaidIntegration.isMaid(maid)) return false;
        if (state.isInvisible || state.isInvisibleToPlayer || maid.isRemoved()
                || maid.level() != Minecraft.getInstance().level) {
            attachment.openysm_showcase$setAnimatable(null);
            return false;
        }
        // The crosshair has been resolved for this frame when the maid is submitted.
        if (MaidRoulette.shouldOutline(maid)) state.outlineColor = 0xFFFFCC55;
        var look = ShowcaseMaidClient.renderLook(maid);
        if (look == null || !look.assembly().getAnimationBundle().getTextures().containsKey(look.texture())) {
            attachment.openysm_showcase$setAnimatable(null);
            return false;
        }
        var bundle = look.assembly().getAnimationBundle();
        var geometry = bundle.getMainModel();
        if (geometry.bakedBones().isEmpty()
                || (!geometry.hasSurfaceKind(GeoModel.CULLABLE) && !geometry.hasSurfaceKind(GeoModel.TWO_SIDED))) {
            attachment.openysm_showcase$setAnimatable(null);
            return false;
        }
        ShowcaseMaidAnimatable animatable = attachment.openysm_showcase$getAnimatable();
        if (animatable == null) {
            animatable = new ShowcaseMaidAnimatable(maid);
            attachment.openysm_showcase$setAnimatable(animatable);
        }
        if (!animatable.prepare(look)) return false;
        var animated = animatable.getCurrentModel();

        int detail = CrowdRenderDetail.effects(maid, state);
        // Seat alignment reads the current pose to move the whole rendered body, not just an animated limb.
        boolean seatContact = access.needsSeatContact(maid, state);
        animatable.animate(state, access, !seatContact && (detail & CrowdRenderDetail.ANIMATION) != 0 && animatable.canReduceWorldPose());
        animatable.resetAnimationState();
        var texture = animatable.getTextureLocation();
        var layer = geometry.isTranslucentTexture(animatable.getTextureIndex())
                ? CustomEntityTranslucentRenderType.get(texture) : RenderTypes.entityCutout(texture);
        poses.pushPose();
        try {
            if (state.hasPose(Pose.SLEEPING) && state.bedOrientation != null) {
                float offset = state.eyeHeight - 0.1f;
                poses.translate(-state.bedOrientation.getStepX() * offset, 0, -state.bedOrientation.getStepZ() * offset);
            }
            poses.scale(state.scale, state.scale, state.scale);
            setupRotations.apply(state, poses, state.bodyRot, state.scale);
            // As in IGeoRenderer, YSM meshes are already feet-relative and Y-up.
            float width = animatable.getHeightScale();
            float height = animatable.getWidthScale();
            double verticalOffset = 0.01f;
            if (seatContact) {
                var vehicle = maid.getVehicle();
                if (vehicle == null) {
                    // Minecraft's feet position is already resolved against the floor collision shape.
                    verticalOffset = -height * animatable.seatSupport.floorHeight(animated);
                } else {
                    float riderHeight = animatable.seatSupport.riderHeight(animated);
                    if (Float.isFinite(riderHeight)) {
                        verticalOffset += access.riderSeatLift(maid, vehicle) / state.scale - height * riderHeight;
                    }
                }
            }
            poses.translate(0.0, verticalOffset, 0.0);
            poses.scale(width, height, width);
            int overlay = LivingEntityRenderer.getOverlayCoords(state, 0.0f);
            boolean layersFirst = animatable.isRenderLayersFirst();
            if (layersFirst) access.submitGear(nativeRenderer, state, poses, collector, animated);
            CrowdRenderDetail.submittedBody();
            var bodyMesh = (detail & CrowdRenderDetail.GEOMETRY) != 0 ? bundle.requestCrowdMesh() : geometry;
            NativeModelRenderer.submitMesh(collector, poses, layer, texture, bodyMesh,
                    animated.getMatrixData(), animated.getAbsPivotData(), 0,
                    state.lightCoords, overlay, 1, 1, 1, 1);
            int outline = state.outlineColor;
            if (outline != 0) {
                // The outline RenderType routes custom geometry to the outline target and samples texture alpha.
                NativeModelRenderer.submitMesh(collector, poses, RenderTypes.outline(texture), texture, bodyMesh,
                        animated.getMatrixData(), null, 0, state.lightCoords, overlay,
                        ARGB.redFloat(outline), ARGB.greenFloat(outline), ARGB.blueFloat(outline), ARGB.alphaFloat(outline));
            }
            if (!layersFirst) access.submitGear(nativeRenderer, state, poses, collector, animated);
        } finally {
            poses.popPose();
        }
        ShowcaseMaidClient.submitted(maid, look);
        return true;
    }
}
