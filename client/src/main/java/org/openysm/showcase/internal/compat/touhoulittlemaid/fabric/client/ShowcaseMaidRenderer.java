package org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.util.ARGB;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.TamableAnimal;
import org.jetbrains.annotations.Nullable;
import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.client.renderer.CrowdRenderDetail;
import org.openysm.showcase.client.renderer.CustomEntityTranslucentRenderType;
import org.openysm.showcase.client.renderer.RenderContext;
import org.openysm.showcase.client.renderer.RendererManager;
import org.openysm.showcase.config.GeneralConfig;
import org.openysm.showcase.geckolib3.geo.NativeModelRenderer;
import org.openysm.showcase.geckolib3.geo.animated.AnimatedGeoModel;
import org.openysm.showcase.geckolib3.geo.render.built.GeoModel;
import org.openysm.showcase.internal.compat.touhoulittlemaid.client.MaidRoulette;
import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.MaidIntegration;
import org.openysm.showcase.publication.client.CarpetTargets;
import org.openysm.showcase.publication.client.ShowcaseMaidClient;
import org.openysm.showcase.publication.client.ShowcaseMaidClient.RenderLook;

/** Shared body submission. A false result leaves the caller's native body dispatch untouched. */
public final class ShowcaseMaidRenderer {
    private static final int TARGET_OUTLINE = 0xFFFFCC55;

    private ShowcaseMaidRenderer() {}

    @FunctionalInterface
    public interface RotationSetup {
        void apply(LivingEntityRenderState state, PoseStack poses, float bodyYaw, float scale);
    }

    public static boolean submit(Object nativeRenderer, LivingEntityRenderState state, PoseStack poses,
                                 SubmitNodeCollector collector, RotationSetup setupRotations) {
        if (!RenderSystem.isOnRenderThread()) return false;
        LiequanMaidRenderAccess access = LiequanMaidRenderAccess.get(state);
        if (access == null || !(state instanceof MaidFrame frame)) return false;
        var maid = frame.openysm_showcase$resolve();
        if (!(maid instanceof MaidRenderAttachment attachment) || !MaidIntegration.isMaid(maid)) return false;
        if (state.isInvisible || state.isInvisibleToPlayer || maid.isRemoved()
                || maid.level() != Minecraft.getInstance().level) {
            attachment.openysm_showcase$setAnimatable(null);
            return false;
        }
        // The crosshair has been resolved for this frame when the maid is submitted.
        if (MaidRoulette.shouldOutline(maid)) state.outlineColor = TARGET_OUTLINE;
        var look = ShowcaseMaidClient.renderLook(maid);
        var animatable = prepare(maid, attachment, look);
        return animatable != null && submitBody(animatable, look, state, poses, collector, setupRotations,
                frame.openysm_showcase$partialTick(), access, nativeRenderer);
    }

    /** Also used by the action command when the tracked bot hasn't entered the camera frustum. */
    public static @Nullable ShowcaseMaidAnimatable prepareBot(LivingEntity entity, @Nullable RenderLook look) {
        if (!RenderSystem.isOnRenderThread() || !OpenYsmShowcase.isAvailable() || !(entity instanceof RemotePlayer)
                || !(entity instanceof MaidRenderAttachment attachment) || !CarpetTargets.isBot(entity)) return null;
        return prepare(entity, attachment, look);
    }

    public static boolean submitBot(RemotePlayer bot, AvatarRenderState state, PoseStack poses,
                                    SubmitNodeCollector collector, CameraRenderState camera, RotationSetup setupRotations) {
        if (!RenderSystem.isOnRenderThread() || state.isInvisible || state.isInvisibleToPlayer || state.isSpectator
                || bot.isRemoved() || bot.level() != Minecraft.getInstance().level) return false;
        // Vanilla also consumes this color when the bot has no look or its assets aren't ready.
        if (CarpetTargets.shouldOutline(bot)) state.outlineColor = TARGET_OUTLINE;
        if (!OpenYsmShowcase.isAvailable() || GeneralConfig.DISABLE_OTHER_MODEL.get()) return false;
        var look = ShowcaseMaidClient.renderLook(bot);
        var animatable = prepareBot(bot, look);
        if (animatable == null) return false;
        float partialTick = Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaPartialTick(true);
        RenderContext.enter(collector, camera);
        try {
            return submitBody(animatable, look, state, poses, collector, setupRotations, partialTick, null, null);
        } finally {
            RenderContext.exit();
        }
    }

    private static @Nullable ShowcaseMaidAnimatable prepare(LivingEntity entity, MaidRenderAttachment attachment,
                                                            @Nullable RenderLook look) {
        if (look == null || !look.assembly().getAnimationBundle().getTextures().containsKey(look.texture())) {
            attachment.openysm_showcase$setAnimatable(null);
            return null;
        }
        var geometry = look.assembly().getAnimationBundle().getMainModel();
        if (geometry.bakedBones().isEmpty()
                || (!geometry.hasSurfaceKind(GeoModel.CULLABLE) && !geometry.hasSurfaceKind(GeoModel.TWO_SIDED))) {
            attachment.openysm_showcase$setAnimatable(null);
            return null;
        }
        ShowcaseMaidAnimatable animatable = attachment.openysm_showcase$getAnimatable();
        if (animatable == null || animatable.getEntity() != entity) {
            animatable = new ShowcaseMaidAnimatable(entity);
            attachment.openysm_showcase$setAnimatable(animatable);
        }
        return animatable.prepare(look) ? animatable : null;
    }

    private static boolean submitBody(ShowcaseMaidAnimatable animatable, RenderLook look, LivingEntityRenderState state,
                                      PoseStack poses, SubmitNodeCollector collector, RotationSetup setupRotations,
                                      float partialTick, @Nullable LiequanMaidRenderAccess access, @Nullable Object nativeRenderer) {
        var entity = animatable.getEntity();
        var bundle = look.assembly().getAnimationBundle();
        var geometry = bundle.getMainModel();
        var animated = animatable.getCurrentModel();
        int detail = CrowdRenderDetail.level(entity, state);
        animatable.animate(state, access, partialTick);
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
            if (access != null && entity instanceof TamableAnimal maid && access.needsSeatContact(maid, state)) {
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
            if (layersFirst) submitGear(entity, state, poses, collector, animated, partialTick, access, nativeRenderer);
            CrowdRenderDetail.submittedBody();
            var bodyMesh = bundle.requestCrowdMesh(detail);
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
            if (!layersFirst) submitGear(entity, state, poses, collector, animated, partialTick, access, nativeRenderer);
        } finally {
            poses.popPose();
        }
        ShowcaseMaidClient.submitted(entity, look);
        return true;
    }

    private static void submitGear(LivingEntity entity, LivingEntityRenderState state, PoseStack poses,
                                   SubmitNodeCollector collector, AnimatedGeoModel model, float partialTick,
                                   @Nullable LiequanMaidRenderAccess access, @Nullable Object nativeRenderer) {
        if (access != null) {
            access.submitGear(nativeRenderer, state, poses, collector, model);
        } else if (entity instanceof RemotePlayer bot && state instanceof AvatarRenderState avatar) {
            RendererManager.getPlayerRenderer().submitEquipment(bot, model, avatar, poses, collector, partialTick);
        }
    }
}
