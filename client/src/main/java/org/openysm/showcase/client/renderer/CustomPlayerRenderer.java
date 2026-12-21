package org.openysm.showcase.client.renderer;

import org.openysm.showcase.capability.PlayerCapability;
import org.openysm.showcase.geckolib3.geo.NativeModelRenderer;
import org.openysm.showcase.geckolib3.geo.animated.AnimatedGeoModel;
import net.minecraft.client.renderer.texture.OverlayTexture;
import org.openysm.showcase.client.entity.PlayerPreviewEntity;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import net.minecraft.network.chat.Component;
import net.minecraft.world.scores.DisplaySlot;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.Scoreboard;
import org.openysm.showcase.internal.compat.touhoulittlemaid.TouhouLittleMaidCompat;
import org.openysm.showcase.internal.compat.gun.swarfare.SWarfareCompat;
import org.openysm.showcase.client.entity.CustomPlayerEntity;
import org.openysm.showcase.client.renderer.layer.CustomPlayerArmorLayer;
import org.openysm.showcase.client.renderer.layer.CustomPlayerElytraLayer;
import org.openysm.showcase.client.renderer.layer.CustomPlayerItemInHandLayer;
import org.openysm.showcase.client.renderer.layer.CustomPlayerParrotLayer;
import org.openysm.showcase.event.api.SpecialPlayerRenderEvent;
import org.openysm.showcase.geckolib3.geo.GeoReplacedEntityRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.texture.MissingTextureAtlasSprite;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.scores.Team;
import org.jetbrains.annotations.NotNull;

public class CustomPlayerRenderer extends GeoReplacedEntityRenderer<Player, CustomPlayerEntity, AvatarRenderState> {

    private Identifier currentTexture;
    private Player currentPlayer;
    private final CustomPlayerItemInHandLayer hands;
    private final CustomPlayerElytraLayer wings;
    private final CustomPlayerArmorLayer armor;

    public CustomPlayerRenderer(EntityRendererProvider.Context context) {
        super(context);
        hands = new CustomPlayerItemInHandLayer(Minecraft.getInstance().gameRenderer.itemInHandRenderer);
        wings = new CustomPlayerElytraLayer(context);
        armor = new CustomPlayerArmorLayer(context);
        addLayerRenderer(hands);
        addLayerRenderer(wings);
        addLayerRenderer(new CustomPlayerParrotLayer(context));
        addLayerRenderer(armor);
    }

    /** Use the supplied rig, without looking up or modifying a logged-in player's capability. */
    public void submitEquipment(Player player, AnimatedGeoModel model, AvatarRenderState state, PoseStack poses,
                                SubmitNodeCollector collector, float partialTick) {
        hands.renderHeldItems(player, model, poses, collector, state.lightCoords, partialTick);
        wings.renderWings(player, model, state, poses, collector, state.lightCoords);
        armor.renderHead(player, model, poses, collector, state.lightCoords);
    }

    public void render(Player player, AvatarRenderState renderState, float entityYaw, float partialTick, PoseStack poseStack, SubmitNodeCollector bufferSource, int packedLight) {
        PlayerCapability capability;
        if (SWarfareCompat.isPlayerAiming(player) || (capability = PlayerCapability.get(player).orElse(null)) == null) {
            return;
        }
        this.currentPlayer = player;
        capability.tickModel();
        SpecialPlayerRenderEvent renderEvent = new SpecialPlayerRenderEvent(player, capability, capability.getModelId());
        this.currentTexture = renderEvent.getTextureLocation();
        if (SpecialPlayerRenderEvent.post(renderEvent).isFalse()) {
            return;
        }
        renderEntityWithTexture(capability, renderState, renderEvent.getTextureLocation(), entityYaw, partialTick, poseStack, bufferSource, packedLight);
    }

    public void submitFirstPersonAttackEffects(LocalPlayer player, PlayerCapability capability, CameraRenderState camera,
                                              float partialTick, PoseStack poses, SubmitNodeCollector collector) {
        var renderEvent = new SpecialPlayerRenderEvent(player, capability, capability.getModelId());
        if (SpecialPlayerRenderEvent.post(renderEvent).isFalse()) return;
        var event = capability.processAnimation(partialTick);
        var model = capability.getCurrentModel();
        if (event == null || model == null) return;
        capability.resetAnimationState();
        NativeModelRenderer.resolveLocators(model);
        var visibility = capability.getEvaluationContext().firstPersonVisibility();
        var bundle = capability.getModelAssembly().getAnimationBundle();
        if (visibility == null || bundle.getMainModel() != model.getGeoModel()) return;
        Identifier texture = renderEvent.getTextureLocation();
        int textureIndex = texture == null ? capability.getTextureIndex() : 0;
        if (texture == null) texture = capability.getTextureLocation();
        var material = getRenderType(texture, true, false, model.getGeoModel().isTranslucentTexture(textureIndex));
        if (material == null) return;
        var hands = RendererManager.getHandRenderer();
        var effects = hands.prepareItemsAndEffects(player, capability, model, visibility, texture, material);
        if (effects == null) return;

        var vanilla = Minecraft.getInstance().getEntityRenderDispatcher().getPlayerRenderer(player);
        var state = vanilla.createRenderState(player, partialTick);
        var offset = vanilla.getRenderOffset(state);
        poses.pushPose();
        try {
            poses.translate(state.x - camera.pos.x + offset.x, state.y - camera.pos.y + offset.y, state.z - camera.pos.z + offset.z);
            applyEntityPose(player, state, poses, event.getModelData(), partialTick);
            float width = capability.getHeightScale();
            poses.scale(width, capability.getWidthScale(), width);
            NativeModelRenderer.submitMesh(collector, poses, material, texture, effects, model.getMatrixData(),
                    null, 0, state.lightCoords, OverlayTexture.NO_OVERLAY, 1, 1, 1, 1);
        } finally {
            poses.popPose();
        }
    }

    @Override
    public boolean shouldShowName(Player entity, double distance) {
        Minecraft minecraft;
        LocalPlayer localPlayer;
        double dDistanceToSqr = distance;
        float nameRenderDistance = entity.isDiscrete() ? 32.0f : 64.0f;
        if (dDistanceToSqr >= nameRenderDistance * nameRenderDistance || (localPlayer = (minecraft = Minecraft.getInstance()).player) == null) {
            return false;
        }
        boolean isVisible = !entity.isInvisibleTo(localPlayer);
        if (entity != localPlayer) {
            Team team = entity.getTeam();
            Team team2 = localPlayer.getTeam();
            if (team != null) {
                switch (team.getNameTagVisibility()) {
                    case ALWAYS:
                        return isVisible;
                    case NEVER:
                        return false;
                    case HIDE_FOR_OTHER_TEAMS:
                        return team2 == null ? isVisible : team.isAlliedTo(team2) && (team.canSeeFriendlyInvisibles() || isVisible);
                    case HIDE_FOR_OWN_TEAM:
                        return team2 == null ? isVisible : !team.isAlliedTo(team2) && isVisible;
                    default:
                        throw new IncompatibleClassChangeError();
                }
            }
        }
        return !Minecraft.getInstance().gui.hud.isHidden() && entity != minecraft.getCameraEntity() && isVisible && !entity.isVehicle();
    }

    @Override
    public @NotNull AvatarRenderState createRenderState() {
        return new AvatarRenderState();
    }

    @NotNull
    public Identifier getTextureLocation(Player player) {
        return this.currentTexture == null ? PlayerCapability.get(player).map((cap) -> cap.getTextureLocation()).orElse(MissingTextureAtlasSprite.getLocation()) : this.currentTexture;
    }

    @Override
    public net.minecraft.resources.Identifier getTextureLocation(net.minecraft.client.renderer.entity.state.AvatarRenderState state) {
        if (this.currentTexture != null) {
            return this.currentTexture;
        }

        Player player = this.currentPlayer;
        if (player == null) {
            player = Minecraft.getInstance().player;
        }
        if (player != null) {
            return PlayerCapability.get(player)
                    .map(PlayerCapability::getTextureLocation)
                    .orElse(MissingTextureAtlasSprite.getLocation());
        }
        return MissingTextureAtlasSprite.getLocation();
    }

    // TODO: port to 1.21.4
//    @Override
//    protected void renderNameTag(AvatarRenderState entityRenderState, Component component, PoseStack poseStack, SubmitNodeCollector multiBufferSource, int i) {
//        Scoreboard scoreboard;
//        Objective displayObjective;
//        if (PlayerPreviewEntity.isPreviewPlayer(player)) {
//            return;
//        }
//        double dDistanceToSqr = this.entityRenderDispatcher.distanceToSqr(player);
//        poseStack.pushPose();
//        if (dDistanceToSqr < 100.0d && (displayObjective = (scoreboard = player.getScoreboard()).getDisplayObjective(DisplaySlot.BELOW_NAME)) != null) {
//            super.renderNameTag(entityRenderState, Component.literal(Integer.toString(scoreboard.getOrCreatePlayerScore(player, displayObjective).get())).append(" ").append(displayObjective.getDisplayName()), poseStack, multiBufferSource, i);
//            poseStack.translate(0.0d, 0.25875d, 0.0d);
//        }
//        super.renderNameTag(entityRenderState, component, poseStack, multiBufferSource, i);
//        poseStack.popPose();
//    }

    @Override
    public void setupRotations(Player player, AvatarRenderState state, PoseStack poseStack, float ageInTicks, float rotationYaw, float partialTicks, float scale) {
        super.setupRotations(player, state, poseStack, ageInTicks, rotationYaw, partialTicks, scale);
        Entity vehicle = player.getVehicle();
        if (TouhouLittleMaidCompat.isSimplePlanesEntity(vehicle) || TouhouLittleMaidCompat.isImmersiveAircraftEntity(vehicle)) {
            poseStack.translate(0.0d, 0.5d, 0.0d);
        }
    }
}
