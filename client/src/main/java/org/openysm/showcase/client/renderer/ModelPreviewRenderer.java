package org.openysm.showcase.client.renderer;

import org.openysm.showcase.publication.client.ShowcaseAttachments;
import org.openysm.showcase.publication.client.ShowcaseClient;
import org.openysm.showcase.capability.PlayerCapability;
import org.openysm.showcase.capability.VehicleCapability;
import org.openysm.showcase.client.animation.AnimationTracker;
import org.openysm.showcase.client.entity.CustomPlayerEntity;
import org.openysm.showcase.client.entity.PlayerPreviewEntity;
import org.openysm.showcase.config.GeneralConfig;
import org.openysm.showcase.geckolib3.core.processor.IBone;
import org.openysm.showcase.geckolib3.geo.animated.AnimatedGeoModel;
import org.openysm.showcase.geckolib3.util.RenderUtils;
import org.openysm.showcase.util.AnimatableCacheUtil;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.openysm.showcase.internal.compat.firstperson.FirstPersonCompat;
import org.openysm.showcase.internal.compat.oculus.OculusCompat;
import org.openysm.showcase.internal.compat.touhoulittlemaid.TouhouLittleMaidCompat;

import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ExecutionException;

/** Extracts GUI entity states. GuiEntityRendererMixin submits custom geometry into vanilla's picture pass. */
public final class ModelPreviewRenderer {
    private static boolean isPreviewMode;
    private static boolean isExtraPlayerMode;
    private static boolean isFirstPersonMode;
    private static final Set<EntityRenderState> OVERLAY_STATES = Collections.synchronizedSet(
            Collections.newSetFromMap(new WeakHashMap<>()));

    private ModelPreviewRenderer() {}

    public static void setPreviewMode(boolean previewMode) { isPreviewMode = previewMode; }
    public static boolean isPreview() { return isPreviewMode; }
    public static void setExtraPlayerMode(boolean extraPlayerMode) { isExtraPlayerMode = extraPlayerMode; }
    public static boolean isExtraPlayer() { return isExtraPlayerMode; }
    public static void setFirstPersonMode(boolean firstPersonMode) { isFirstPersonMode = firstPersonMode; }

    public static boolean isFirstPerson() {
        return isFirstPersonMode || OculusCompat.isPBRActive() || FirstPersonCompat.isFirstPersonActive();
    }

    public static boolean isFirstPersonOnRenderThread() {
        return isFirstPersonMode && !FirstPersonCompat.isFirstPersonActive();
    }

    public static boolean isOverlayState(EntityRenderState state) {
        return OVERLAY_STATES.contains(state);
    }

    public static void renderVehicleModel(Entity entity, PoseStack poseStack, float partialTick) {
        Entity vehicle = entity.getVehicle();
        if (vehicle == null) return;
        VehicleCapability.get(vehicle).ifPresent(cap -> {
            var client = Minecraft.getInstance();
            if (client.player != null && (!entity.isInvisibleTo(client.player) || client.shouldEntityAppearGlowing(entity))) {
                ShowcaseAttachments.prepareForRender(cap);
            }
            int index = vehicle.getPassengers().indexOf(entity);
            if (!cap.isModelInitialized() || !cap.isModelReady() || index < 0) return;
            AnimatedGeoModel model = cap.getCurrentModel();
            if (model == null || index >= model.passengerGroupChains().size()) return;
            List<IBone> chain = model.passengerGroupChains().get(index);
            if (chain == null) return;
            float yaw = CustomVehicleRenderer.getBodyRotation(vehicle, Mth.lerp(partialTick, vehicle.yRotO, vehicle.getYRot()), partialTick);
            poseStack.mulPose(Axis.YP.rotationDegrees(180.0F - yaw));
            RenderUtils.prepMatrixForLocator(poseStack, chain);
            poseStack.mulPose(Axis.YN.rotationDegrees(180.0F - yaw));
            double offset = -(vehicle.getPassengerRidingPosition(entity).y - vehicle.getY());
            if ((entity instanceof Player && PlayerCapability.get(entity).isPresent()) || TouhouLittleMaidCompat.isMaidRideable(entity)) {
                offset -= 0.5D;
            }
            poseStack.translate(0.0D, offset, 0.0D);
        });
    }

    public static void submitLivingEntityPreview(GuiGraphicsExtractor graphics, int left, int top, int right, int bottom,
                                                  int displaySize, float partialTick, PlayerPreviewEntity animatable,
                                                  boolean disablePreviewRotation, boolean hideEquipment) {
        Player player = animatable.getEntity();
        if (player == null || !validBounds(left, top, right, bottom, displaySize)) return;
        AvatarRenderState state;
        if (hideEquipment) {
            EquipmentSlot[] slots = EquipmentSlot.values();
            ItemStack[] saved = new ItemStack[slots.length];
            try {
                for (int i = 0; i < slots.length; ++i) {
                    saved[i] = player.getItemBySlot(slots[i]);
                    if (!saved[i].isEmpty()) player.setItemSlot(slots[i], ItemStack.EMPTY);
                }
                state = playerState(player, partialTick);
            } finally {
                for (int i = 0; i < slots.length; ++i) {
                    if (saved[i] != null && !saved[i].isEmpty()) player.setItemSlot(slots[i], saved[i]);
                }
            }
        } else {
            state = playerState(player, partialTick);
        }
        state.bodyRot = disablePreviewRotation ? 180.0F : 200.0F;
        state.yRot = 0.0F;
        state.xRot = 0.0F;
        float scale = displaySize / player.getScale();
        Vector3f translation = new Vector3f(0.0F, player.getBbHeight() / 2.0F + (disablePreviewRotation ? 5.5F / scale : 0.0F), 0.0F);
        PreviewEntityRegistry.register(state, animatable);
        submit(graphics, state, scale, translation, disablePreviewRotation ? 0.0F : -10.0F, left, top, right, bottom);
    }

    public static void submitCurrentPlayerPreview(GuiGraphicsExtractor graphics, int left, int top, int right, int bottom,
                                                   int displaySize, float mouseX, float mouseY, LocalPlayer player, float partialTick) {
        if (!validBounds(left, top, right, bottom, displaySize)) return;
        AvatarRenderState state = extractCurrentAvatar(player, partialTick);
        if (state == null) return;
        float mouseYaw = (float) Math.atan(((left + right) / 2.0F - mouseX) / 40.0F);
        float mousePitch = (float) Math.atan(((top + bottom) / 2.0F - mouseY) / 40.0F) * 20.0F;
        state.bodyRot = 180.0F + mouseYaw * 20.0F;
        state.yRot = mouseYaw * 20.0F;
        state.xRot = -mousePitch;
        submit(graphics, state, displaySize / player.getScale(), new Vector3f(0.0F, player.getBbHeight() / 2.0F + 0.0625F, 0.0F),
                mousePitch, left, top, right, bottom);
    }

    private static AvatarRenderState extractCurrentAvatar(LocalPlayer player, float partialTick) {
        PlayerCapability cap = PlayerCapability.get(player).orElse(null);
        if (cap != null && cap.isModelActive() && !player.isSpectator()
                && !ShowcaseClient.isLocalVanilla() && !GeneralConfig.DISABLE_SELF_MODEL.get()) {
            cap.tickModel();
            AvatarRenderState state = playerState(player, partialTick);
            PreviewEntityRegistry.register(state, cap);
            return state;
        }
        if (extractVanillaState(player, partialTick) instanceof AvatarRenderState state) {
            state.lightCoords = LightCoordsUtil.FULL_BRIGHT;
            return state;
        }
        return null;
    }

    public static void submitPlayerOverlay(GuiGraphicsExtractor graphics, LocalPlayer player, double x, double y,
                                            float scale, float yawOffset, float partialTick) {
        if (!Float.isFinite(scale) || scale <= 0.0F) return;
        int centerX = (int) Math.round(x + scale * 0.5F);
        int centerY = (int) Math.round(y + scale);
        int halfWidth = Math.max(1, Math.round(scale * 2.0F));
        int halfHeight = Math.max(1, Math.round(scale * 2.5F));
        if (centerX + halfWidth <= 0 || centerY + halfHeight <= 0
                || centerX - halfWidth >= graphics.guiWidth() || centerY - halfHeight >= graphics.guiHeight()) return;
        AvatarRenderState state = extractCurrentAvatar(player, partialTick);
        if (state == null) return;
        state.bodyRot = 180.0F - yawOffset;
        OVERLAY_STATES.add(state);
        submit(graphics, state, scale / player.getScale(), new Vector3f(0.0F, player.getBbHeight() / 2.0F, 0.0F), 0.0F,
                centerX - halfWidth, centerY - halfHeight, centerX + halfWidth, centerY + halfHeight);
    }

    public static void submitTexturePreview(GuiGraphicsExtractor graphics, int left, int top, int right, int bottom,
                                             float anchorX, float anchorY, float zoom, float pitch, float yaw,
                                             PlayerPreviewEntity animatable, boolean ground, float partialTick) {
        Player player = animatable.getEntity();
        if (player == null || !validBounds(left, top, right, bottom, zoom)) return;
        AnimationTracker tracker = animatable.getAnimationStateMachine();
        boolean bed = tracker.isCurrentAnimation("sleep");
        boolean horse = tracker.isCurrentAnimation("ride");
        boolean pig = tracker.isCurrentAnimation("ride_pig");
        boolean boat = tracker.isCurrentAnimation("boat");
        Pose pose = player.getPose();
        Pose previewPose = pose;
        if (bed) previewPose = Pose.SLEEPING;
        else if (tracker.isCurrentAnimation("swim") || tracker.isCurrentAnimation("swim_stand")) previewPose = Pose.SWIMMING;
        else if (tracker.isCurrentAnimation("sneak") || tracker.isCurrentAnimation("sneaking")) previewPose = Pose.CROUCHING;
        AvatarRenderState state;
        if (previewPose == pose) {
            state = playerState(player, partialTick);
        } else {
            player.setPose(previewPose);
            try {
                state = playerState(player, partialTick);
            } finally {
                player.setPose(pose);
            }
        }
        state.bodyRot = bed ? yaw - 90.0F : -yaw;
        state.yRot = Mth.wrapDegrees(180.0F + yaw);
        state.xRot = 0.0F;
        EntityType<? extends Entity> vehicle = horse ? EntityTypes.HORSE : pig ? EntityTypes.PIG : boat ? EntityTypes.OAK_BOAT : null;
        VehicleScene vehicleScene = extractVehicleScenery(player, vehicle, partialTick);
        ItemStackRenderState bedModel = bed ? extractSceneryItem("red_bed") : null;
        GroundScene groundScene = ground ? new GroundScene(extractSceneryItem("grass_block"),
                extractSceneryItem("short_grass"), extractSceneryItem("red_tulip")) : null;
        PreviewEntityRegistry.SceneryRenderer scenery = groundScene != null || bedModel != null || vehicleScene != null ?
                (poses, collector, light) -> submitScenery(poses, collector, light, yaw, vehicleScene, bedModel, groundScene) : null;
        PreviewEntityRegistry.register(state, animatable, scenery, null);
        float poseOffset = horse ? 0.85F : pig ? 0.3125F : boat ? -0.45F : tracker.isCurrentAnimation("sit") ? -0.5F : 0.0F;
        float scale = zoom / player.getScale();
        Vector3f translation = new Vector3f((anchorX - (left + right) / 2.0F) / scale,
                (anchorY - (top + bottom) / 2.0F) / scale + 0.8F + poseOffset, 0.0F);
        submit(graphics, state, scale, translation, -10.0F + pitch, left, top, right, bottom);
    }

    public static void submitSettingsPreview(GuiGraphicsExtractor graphics, int left, int top, int right, int bottom,
                                              float anchorX, float anchorY, float zoom, float pitch, float yaw,
                                              LivingEntity entity, CustomPlayerEntity custom, float partialTick) {
        if (!validBounds(left, top, right, bottom, zoom)) return;
        LivingEntityRenderState state;
        if (custom != null && entity instanceof Player player) {
            state = playerState(player, partialTick);
            PreviewEntityRegistry.register(state, custom);
        } else {
            EntityRenderState extracted = extractVanillaState(entity, partialTick);
            if (!(extracted instanceof LivingEntityRenderState living)) return;
            state = living;
            state.lightCoords = LightCoordsUtil.FULL_BRIGHT;
        }
        state.bodyRot = -yaw;
        state.yRot = Mth.wrapDegrees(180.0F + yaw);
        state.xRot = 0.0F;
        float scale = zoom / entity.getScale();
        Vector3f translation = new Vector3f((anchorX - (left + right) / 2.0F) / scale,
                (anchorY - (top + bottom) / 2.0F) / scale + 0.8F, 0.0F);
        submit(graphics, state, scale, translation, -10.0F + pitch, left, top, right, bottom);
    }

    /** Submits a detached avatar, either with its borrowed OpenYSM model or as vanilla. */
    public static void submitAdminPreview(GuiGraphicsExtractor graphics, int left, int top, int right, int bottom,
                                          PlayerPreviewEntity preview, boolean custom, float zoom, float yaw,
                                          float pitch, float partialTick) {
        if (!validBounds(left, top, right, bottom, zoom)
                || !(preview.getEntity() instanceof AbstractClientPlayer player)
                || player.level() != Minecraft.getInstance().level || (custom && !preview.isModelReady())) return;

        AvatarRenderState state;
        if (custom) {
            state = playerState(player, partialTick);
            PreviewEntityRegistry.register(state, preview);
        } else {
            // Extract directly so the world-render mixin cannot attach a gameplay capability to the dummy.
            state = new AvatarRenderState();
            Minecraft.getInstance().getEntityRenderDispatcher().getPlayerRenderer(player)
                    .extractRenderState(player, state, partialTick);
            state.lightCoords = LightCoordsUtil.FULL_BRIGHT;
        }
        state.nameTag = null;
        state.bodyRot = yaw;
        state.yRot = 0.0F;
        state.xRot = 0.0F;
        float scale = zoom / player.getScale();
        submit(graphics, state, scale, new Vector3f(0.0F, player.getBbHeight() / 2.0F, 0.0F),
                pitch, left, top, right, bottom);
    }

    private static AvatarRenderState playerState(Player player, float partialTick) {
        AvatarRenderState state = new AvatarRenderState();
        RendererManager.getPlayerRenderer().extractRenderState(player, state, partialTick);
        state.lightCoords = LightCoordsUtil.FULL_BRIGHT;
        return state;
    }

    private static <E extends Entity> EntityRenderState extractVanillaState(E entity, float partialTick) {
        EntityRenderer<? super E, ?> renderer = Minecraft.getInstance().getEntityRenderDispatcher().getRenderer(entity);
        return renderer.createRenderState(entity, partialTick);
    }

    private static boolean validBounds(int left, int top, int right, int bottom, float size) {
        return left < right && top < bottom && Float.isFinite(size) && size > 0.0F;
    }

    private static void submit(GuiGraphicsExtractor graphics, LivingEntityRenderState state, float scale,
                               Vector3f offset, float pitch, int left, int top, int right, int bottom) {
        Quaternionf cameraTilt = pitch == 0.0F ? null : Axis.XP.rotationDegrees(pitch);
        Quaternionf rotation = Axis.ZP.rotationDegrees(180.0F);
        if (cameraTilt != null) rotation.mul(cameraTilt);
        graphics.enableScissor(left, top, right, bottom);
        try {
            graphics.entity(state, scale, offset, rotation, cameraTilt, left, top, right, bottom);
        } finally {
            graphics.disableScissor();
        }
    }

    private record VehicleScene(EntityRenderState state, double riderOffset) {}

    private record GroundScene(ItemStackRenderState block, ItemStackRenderState grass, ItemStackRenderState flower) {}

    private static VehicleScene extractVehicleScenery(Player rider, EntityType<? extends Entity> vehicleType, float partialTick) {
        if (vehicleType == null || rider.level() == null) return null;
        try {
            Entity vehicle = AnimatableCacheUtil.ENTITIES_CACHE.get(EntityType.getKey(vehicleType),
                    () -> org.openysm.showcase.client.entity.PreviewEntityIds.assign(vehicleType.create(rider.level(), EntitySpawnReason.LOAD)));
            return new VehicleScene(extractVanillaState(vehicle, partialTick), -(vehicle.getPassengerRidingPosition(rider).y - vehicle.getY()));
        } catch (ExecutionException ignored) {
            return null;
        }
    }

    private static ItemStackRenderState extractSceneryItem(String name) {
        Minecraft mc = Minecraft.getInstance();
        var item = BuiltInRegistries.ITEM.get(Identifier.withDefaultNamespace(name))
                .map(holder -> new ItemStack(holder.value())).orElse(ItemStack.EMPTY);
        var state = new ItemStackRenderState();
        mc.getItemModelResolver().updateForTopItem(state, item, ItemDisplayContext.NONE, mc.level, null, 0);
        return state;
    }

    private static void submitScenery(PoseStack poses, SubmitNodeCollector collector, int light, float yaw,
                                      VehicleScene vehicle, ItemStackRenderState bed, GroundScene ground) {
        if (vehicle != null && RenderContext.camera() != null) {
            vehicle.state.lightCoords = light;
            poses.pushPose();
            try {
                poses.mulPose(Axis.YP.rotationDegrees(yaw));
                Minecraft.getInstance().getEntityRenderDispatcher().submit(vehicle.state, RenderContext.camera(),
                        0.0D, vehicle.riderOffset, 0.0D, poses, collector);
            } finally {
                poses.popPose();
            }
        }
        if (bed != null) {
            poses.pushPose();
            try {
                poses.mulPose(Axis.YP.rotationDegrees(yaw + 180.0F));
                poses.translate(0.0D, 0.5D, 1.0D);
                bed.submit(poses, collector, light, OverlayTexture.NO_OVERLAY, 0);
            } finally {
                poses.popPose();
            }
        }
        if (ground != null) {
            poses.pushPose();
            try {
                poses.mulPose(Axis.YP.rotationDegrees(yaw));
                for (int x = -1; x <= 1; ++x) {
                    for (int z = -1; z <= 1; ++z) {
                        submitSceneryItem(poses, collector, light, ground.block, x, -0.5, z);
                    }
                }
                submitSceneryItem(poses, collector, light, ground.grass, 1, 0.5, -1);
                submitSceneryItem(poses, collector, light, ground.flower, 1, 0.5, 0);
            } finally {
                poses.popPose();
            }
        }
    }

    private static void submitSceneryItem(PoseStack poses, SubmitNodeCollector collector, int light, ItemStackRenderState item,
                                          double x, double y, double z) {
        poses.pushPose();
        try {
            poses.translate(x, y, z);
            item.submit(poses, collector, light, OverlayTexture.NO_OVERLAY, 0);
        } finally {
            poses.popPose();
        }
    }
}
