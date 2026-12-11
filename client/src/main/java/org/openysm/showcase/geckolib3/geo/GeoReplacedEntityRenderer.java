package org.openysm.showcase.geckolib3.geo;

import org.openysm.showcase.capability.VehicleCapability;
import org.openysm.showcase.client.entity.LivingAnimatable;
import org.openysm.showcase.client.renderer.CrowdRenderDetail;
import org.openysm.showcase.client.renderer.ModelPreviewRenderer;
import org.openysm.showcase.geckolib3.core.event.predicate.AnimationEvent;
import org.openysm.showcase.geckolib3.core.util.Color;
import org.openysm.showcase.geckolib3.extended.LivingEntityRendererAccessor;
import org.openysm.showcase.geckolib3.geo.animated.AnimatedGeoModel;
import org.openysm.showcase.geckolib3.model.provider.data.EntityModelData;
import org.openysm.showcase.geckolib3.util.EModelRenderCycle;
import org.openysm.showcase.geckolib3.util.IRenderCycle;
import org.openysm.showcase.mixin.client.LivingEntityAccessor;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.HumanoidMobRenderer;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.openysm.showcase.internal.api.client.RenderLivingBridge;

import java.util.List;
import java.util.Optional;

public abstract class GeoReplacedEntityRenderer<TEntity extends Player, T extends LivingAnimatable<TEntity>, S extends AvatarRenderState> extends LivingEntityRenderer<TEntity, S, PlayerModel> implements IGeoRenderer<T> {

    public final List<GeoLayerRenderer<T>> layerRenderers = new ObjectArrayList<>();

    public Matrix4f dispatchedMat = new Matrix4f();

    public Matrix4f renderEarlyMat = new Matrix4f();

    public SubmitNodeCollector rtb;

    private IRenderCycle currentModelRenderCycle = EModelRenderCycle.INITIAL;

    public GeoReplacedEntityRenderer(EntityRendererProvider.Context context) {
        super(context, new PlayerModel(context.bakeLayer(ModelLayers.PLAYER_SLIM), true), 0.5f);
        this.rtb = null;
    }

    public static int packOverlayCoords(LivingEntity entity, float u) {
        return OverlayTexture.pack(OverlayTexture.u(u), OverlayTexture.v(entity.hurtTime > 0 || entity.deathTime > 0));
    }

    @Override
    @NotNull
    public IRenderCycle getCurrentModelRenderCycle() {
        return this.currentModelRenderCycle;
    }

    @Override
    public void setCurrentModelRenderCycle(IRenderCycle cycle) {
        this.currentModelRenderCycle = cycle;
    }

    @Override
    public void renderEarly(T animatable, PoseStack poseStack, float partialTick, SubmitNodeCollector bufferSource, VertexConsumer buffer, int packedLight, int packedOverlayIn, float red, float green, float blue, float alpha) {
        // 使用 .set 来避免每次渲染创建新的 Matrix4f, 减少 allocation rate
        this.renderEarlyMat.set(poseStack.last().pose());
        IGeoRenderer.super.renderEarly(animatable, poseStack, partialTick, bufferSource, buffer, packedLight, packedOverlayIn, red, green, blue, alpha);
    }

    public void renderEntity(T t, S state, float entityYaw, float partialTick, PoseStack poseStack, SubmitNodeCollector bufferSource, int packedLight) {
        renderEntityWithTexture(t, state, null, entityYaw, partialTick, poseStack, bufferSource, packedLight);
    }

    public void renderEntityWithTexture(T t, S state, @Nullable Identifier identifier, float entityYaw, float partialTick, PoseStack poseStack, SubmitNodeCollector multiBufferSource, int packedLight) {
        boolean fireRenderEvents = !ModelPreviewRenderer.isPreview();
        if (fireRenderEvents && RenderLivingBridge.firePre(t.getEntity(), this, partialTick, poseStack, multiBufferSource, packedLight)) {
            return;
        }
        TEntity entity = t.getEntity();

        float savedYBodyRot = 0.0f, savedYBodyRotO = 0.0f;
        float savedYHeadRot = 0.0f, savedYHeadRotO = 0.0f;
        float savedYRot = 0.0f, savedYRotO = 0.0f;
        float savedXRot = 0.0f, savedXRotO = 0.0f;
        boolean syncRotationsForPreview = org.openysm.showcase.client.renderer.ModelPreviewRenderer.isPreview() && entity != null;
        if (syncRotationsForPreview) {
            savedYBodyRot = entity.yBodyRot;
            savedYBodyRotO = entity.yBodyRotO;
            savedYHeadRot = entity.yHeadRot;
            savedYHeadRotO = entity.yHeadRotO;
            savedYRot = entity.getYRot();
            savedYRotO = entity.yRotO;
            savedXRot = entity.getXRot();
            savedXRotO = entity.xRotO;

            float bodyRot = state.bodyRot;
            float headYaw = state.bodyRot + state.yRot;
            entity.yBodyRot = bodyRot;
            entity.yBodyRotO = bodyRot;
            entity.yHeadRot = headYaw;
            entity.yHeadRotO = headYaw;
            entity.setYRot(headYaw);
            entity.yRotO = headYaw;
            entity.setXRot(state.xRot);
            entity.xRotO = state.xRot;
        }
        int detail = entity != null && t.isModelReady() ? CrowdRenderDetail.effects(entity, state) : 0;
        AnimationEvent<?> event;
        try {
            event = (detail & CrowdRenderDetail.ANIMATION) != 0 && t.canReduceWorldPose()
                    ? t.processReducedWorldPose(partialTick) : t.processAnimation(partialTick);
        } finally {
            if (syncRotationsForPreview) {
                entity.yBodyRot = savedYBodyRot;
                entity.yBodyRotO = savedYBodyRotO;
                entity.yHeadRot = savedYHeadRot;
                entity.yHeadRotO = savedYHeadRotO;
                entity.setYRot(savedYRot);
                entity.yRotO = savedYRotO;
                entity.setXRot(savedXRot);
                entity.xRotO = savedXRotO;
            }
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (event != null && minecraft.player != null) {
            EntityModelData modelData = event.getModelData();
            // 使用 .set 来避免每次渲染创建新的 Matrix4f, 减少 allocation rate
            this.dispatchedMat.set(poseStack.last().pose());
            setCurrentModelRenderCycle(EModelRenderCycle.INITIAL);
            poseStack.pushPose();
            applyEntityPose(entity, state, poseStack, modelData, partialTick);
            AnimatedGeoModel animatedGeoModel = t.getCurrentModel();
            int textureIndex = identifier == null ? t.getTextureIndex() : 0;
            RenderType renderType = getRenderType(identifier == null ? t.getTextureLocation() : identifier, isBodyVisible(state) && !entity.isInvisibleTo(minecraft.player), minecraft.shouldEntityAppearGlowing(entity), t.getCurrentModel().getGeoModel().isTranslucentTexture(textureIndex));
            boolean useExtraPlayer = t.isRenderLayersFirst();
            Color color = getRenderColor(t, partialTick, poseStack, multiBufferSource, null, packedLight);
            renderWithBone(animatedGeoModel, t, partialTick, poseStack, multiBufferSource, null, packedLight, packOverlayCoords(entity, getHurtOverlayProgress(entity, partialTick)), color.getRed() / 255.0f, color.getGreen() / 255.0f, color.getBlue() / 255.0f, color.getAlpha() / 255.0f);
            if (useExtraPlayer && !entity.isSpectator()) {
                render(t, state, partialTick, poseStack, multiBufferSource, packedLight, event, modelData);
            }
            if (renderType != null) {
                var bundle = t.getModelAssembly().getAnimationBundle();
                var geometry = animatedGeoModel.getGeoModel();
                if (t.isModelReady() && geometry == bundle.getMainModel()) {
                    CrowdRenderDetail.submittedBody();
                    if ((detail & CrowdRenderDetail.GEOMETRY) != 0) geometry = bundle.requestCrowdMesh();
                }
                renderBodyMesh(animatedGeoModel, geometry, t, renderType, identifier == null ? t.getTextureLocation() : identifier,
                        poseStack, multiBufferSource, packedLight, packOverlayCoords(entity, getHurtOverlayProgress(entity, partialTick)),
                        color.getRed() / 255.0f, color.getGreen() / 255.0f, color.getBlue() / 255.0f, color.getAlpha() / 255.0f);
            }
            if (!useExtraPlayer && !entity.isSpectator()) {
                render(t, state, partialTick, poseStack, multiBufferSource, packedLight, event, modelData);
            }
            poseStack.popPose();
        }
        net.minecraft.client.renderer.SubmitNodeCollector activeCollector = org.openysm.showcase.client.renderer.RenderContext.collector();
        net.minecraft.client.renderer.state.level.CameraRenderState activeCameraState = org.openysm.showcase.client.renderer.RenderContext.camera();
        if (activeCollector != null && activeCameraState != null
                && entity != null && entity != minecraft.getCameraEntity()) {
            ((LivingEntityRendererAccessor) this).tlm$renderNameTag(state, poseStack, activeCollector, activeCameraState);
        }
        if (fireRenderEvents) RenderLivingBridge.firePost(entity, this, partialTick, poseStack, multiBufferSource, packedLight);
    }

    protected final void applyEntityPose(TEntity entity, S state, PoseStack poses, EntityModelData modelData, float partialTick) {
        Direction bedOrientation;
        if (entity.getPose() == Pose.SLEEPING && (bedOrientation = entity.getBedOrientation()) != null) {
            float eyeHeight = entity.getEyeHeight(Pose.STANDING) - 0.1f;
            poses.translate(-bedOrientation.getStepX() * eyeHeight, 0.0f, -bedOrientation.getStepZ() * eyeHeight);
        }
        setupRotations(entity, state, poses, modelData.lerpedAge, modelData.lerpBodyRot, partialTick, 1.0f);
        var vehicle = entity.getVehicle();
        if (vehicle != null) {
            VehicleCapability.get(vehicle).ifPresent(cap -> {
                var offset = cap.getExpressionOffset();
                if (offset != null) poses.mulPose(new Quaternionf().rotateZYX(offset.z, 0.0f, offset.x).invert());
            });
        }
        preRenderCallback(entity, poses, partialTick);
        poses.translate(0.0f, 0.01f, 0.0f);
    }

    public void render(T entity, S state, float partialTick, PoseStack poseStack, SubmitNodeCollector bufferSource, int packedLightIn, AnimationEvent<?> event, EntityModelData data) {
        for (GeoLayerRenderer<T> layerRenderer : this.layerRenderers) {
            layerRenderer.render(state, poseStack, bufferSource, packedLightIn, entity, event.getLimbSwing(), event.getLimbSwingAmount(), partialTick, data.lerpedAge, data.rawNetHeadYaw, data.rawHeadPitch);
        }
    }

    public float getHurtOverlayProgress(TEntity entity, float partialTick) {
        return 0.0f;
    }

    public void preRenderCallback(TEntity entity, PoseStack poseStack, float partialTick) {
    }

    public void setupRotations(TEntity tentity, S state, PoseStack poseStack, float ageInTicks, float rotationYaw, float partialTicks, float scale) {
        int t = tentity.deathTime;
        boolean zIsAutoSpinAttack = tentity.isAutoSpinAttack();
        if (t > 0) {
            tentity.deathTime = 0;
        }
        if (zIsAutoSpinAttack) {
            ((LivingEntityAccessor) tentity).invokeSetLivingEntityFlag(4, false);
        }
        if (tentity.onClimbable()) {
            Optional<BlockPos> lastClimbablePos = tentity.getLastClimbablePos();
            if (lastClimbablePos.isPresent()) {
                Optional<Direction> optionalValue = tentity.level().getBlockState(lastClimbablePos.get()).getOptionalValue(HorizontalDirectionalBlock.FACING);
                if (optionalValue.isPresent()) {
                    rotationYaw = optionalValue.get().getOpposite().get2DDataValue() * 90;
                }
            }
        }
        super.setupRotations(state, poseStack, rotationYaw, scale);
        if (t > 0) {
            tentity.deathTime = t;
        }
        if (zIsAutoSpinAttack) {
            ((LivingEntityAccessor) tentity).invokeSetLivingEntityFlag(4, true);
        }
    }

    @Override
    public boolean shouldShowName(TEntity entity, double distance) {
        double d = entity.isDiscrete() ? 32.0d : 64.0d;
        return distance < d * d && entity == this.entityRenderDispatcher.crosshairPickEntity && entity.hasCustomName() && !Minecraft.getInstance().gui.hud.isHidden();
    }

    public final boolean addLayerRenderer(GeoLayerRenderer<T> layerRenderer) {
        return this.layerRenderers.add(layerRenderer);
    }

    @Override
    public SubmitNodeCollector getCurrentRTB() {
        return this.rtb;
    }

    @Override
    public void setCurrentRTB(SubmitNodeCollector bufferSource) {
        this.rtb = bufferSource;
    }

    @Override
    public void extractRenderState(TEntity entity, S state, float partialTick) {
        super.extractRenderState(entity, state, partialTick);
        HumanoidMobRenderer.extractHumanoidRenderState(entity, state, partialTick, this.itemModelResolver);
    }
}
