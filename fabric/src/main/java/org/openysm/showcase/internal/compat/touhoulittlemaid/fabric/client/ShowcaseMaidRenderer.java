package org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.TamableAnimal;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.openysm.showcase.client.renderer.CustomEntityTranslucentRenderType;
import org.openysm.showcase.geckolib3.geo.NativeModelRenderer;
import org.openysm.showcase.geckolib3.geo.render.built.GeoModel;
import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.MaidIntegration;
import org.openysm.showcase.publication.client.ShowcaseMaidClient;

import java.util.WeakHashMap;

/** Called after Tsumugi's bubble pass. A false result leaves its body dispatch untouched. */
public final class ShowcaseMaidRenderer {
    private record Draft(ShowcaseMaidAnimatable animatable, ShowcaseMaidClient.RenderLook look) {}

    // An extracted GUI state can be rendered later in the frame. Its draft never binds to the live maid.
    private static final WeakHashMap<LivingEntityRenderState, Draft> DRAFTS = new WeakHashMap<>();

    private ShowcaseMaidRenderer() {}

    static void extractDraft(GuiGraphicsExtractor graphics, TamableAnimal maid, ShowcaseMaidAnimatable animatable,
                             ShowcaseMaidClient.RenderLook look, int left, int top, int right, int bottom,
                             float mouseX, float mouseY) {
        var dispatcher = Minecraft.getInstance().getEntityRenderDispatcher();
        if (!(dispatcher.getRenderer(maid).createRenderState(maid, 1) instanceof LivingEntityRenderState state)) return;
        float yaw = (float) Math.atan(((left + right) / 2.0f - mouseX) / 40) * 20;
        float pitch = (float) Math.atan(((top + bottom) / 2.0f - mouseY) / 40) * 20;
        state.bodyRot = 180 + yaw;
        state.yRot = yaw;
        state.xRot = -pitch;
        state.shadowPieces.clear();
        state.outlineColor = 0;
        state.nameTag = null;
        state.leashStates = null;
        state.boundingBoxWidth /= state.scale;
        state.boundingBoxHeight /= state.scale;
        state.scale = 1;
        var camera = new Quaternionf().rotationX((float) Math.toRadians(pitch));
        var rotation = new Quaternionf().rotationZ((float) Math.PI).mul(camera);
        DRAFTS.put(state, new Draft(animatable, look));
        graphics.entity(state, Math.min(right - left, bottom - top) * 0.44f,
                new Vector3f(0, state.boundingBoxHeight / 2 + 0.0625f, 0), rotation, camera, left, top, right, bottom);
    }

    @FunctionalInterface
    public interface RotationSetup {
        void apply(LivingEntityRenderState state, PoseStack poses, float bodyYaw, float scale);
    }

    public static boolean submit(Object nativeRenderer, LivingEntityRenderState state, PoseStack poses,
                                 SubmitNodeCollector collector, RotationSetup setupRotations) {
        if (!RenderSystem.isOnRenderThread()) return false;
        TsumugiMaidRenderAccess access = TsumugiMaidRenderAccess.get(state);
        if (access == null) return false;
        TamableAnimal maid = access.maid(state);
        if (!(maid instanceof MaidRenderAttachment attachment) || !MaidIntegration.isMaid(maid)) return false;
        Draft draft = DRAFTS.remove(state);
        if (state.isInvisible || state.isInvisibleToPlayer || maid.isRemoved()
                || maid.level() != Minecraft.getInstance().level) {
            if (draft == null) attachment.openysm_showcase$setAnimatable(null);
            return false;
        }
        var look = draft == null ? ShowcaseMaidClient.renderLook(maid) : draft.look();
        if (look == null || look.assembly() == null || look.texture() == null
                || !look.assembly().getAnimationBundle().getTextures().containsKey(look.texture())) {
            if (draft == null) attachment.openysm_showcase$setAnimatable(null);
            return false;
        }
        var geometry = look.assembly().getAnimationBundle().getMainModel();
        if (geometry.bakedBones().isEmpty()
                || (!geometry.hasSurfaceKind(GeoModel.CULLABLE) && !geometry.hasSurfaceKind(GeoModel.TWO_SIDED))) {
            if (draft == null) attachment.openysm_showcase$setAnimatable(null);
            return false;
        }
        ShowcaseMaidAnimatable animatable = draft == null ? attachment.openysm_showcase$getAnimatable() : draft.animatable();
        if (animatable == null) {
            animatable = new ShowcaseMaidAnimatable(maid);
            attachment.openysm_showcase$setAnimatable(animatable);
        }
        if (!animatable.prepare(look)) return false;
        var animated = animatable.getCurrentModel();

        animatable.updatePose(access.sitting(state), access.begging(state), state.xRot, state.yRot);
        if (animatable.processAnimationImpl(access.partialTick(state), false) == null) return false;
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
            poses.translate(0.0f, 0.01f, 0.0f);
            float width = animatable.getHeightScale();
            float height = animatable.getWidthScale();
            poses.scale(width, height, width);
            int overlay = LivingEntityRenderer.getOverlayCoords(state, 0.0f);
            boolean layersFirst = animatable.isRenderLayersFirst();
            if (layersFirst) access.submitGear(nativeRenderer, state, poses, collector, animated);
            NativeModelRenderer.submitMesh(collector, poses, layer, texture, geometry,
                    animated.getMatrixData(), animated.getAbsPivotData(), 0,
                    state.lightCoords, overlay, 1, 1, 1, 1);
            if (!layersFirst) access.submitGear(nativeRenderer, state, poses, collector, animated);
        } finally {
            poses.popPose();
        }
        return true;
    }
}
