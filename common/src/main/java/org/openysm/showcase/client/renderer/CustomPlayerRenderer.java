package org.openysm.showcase.client.renderer;

import org.openysm.showcase.capability.PlayerCapability;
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
import org.openysm.showcase.geckolib3.geo.NativeModelRenderer;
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

    public CustomPlayerRenderer(EntityRendererProvider.Context context) {
        super(context);
        addLayerRenderer(new CustomPlayerItemInHandLayer(Minecraft.getInstance().gameRenderer.itemInHandRenderer));
        addLayerRenderer(new CustomPlayerElytraLayer(context));
        addLayerRenderer(new CustomPlayerParrotLayer(context));
        addLayerRenderer(new CustomPlayerArmorLayer(context));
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

    /** Draws the local attack effect on the same world pose as the ordinary player body. */
    public void submitFirstPersonAttackEffects(LocalPlayer player, PlayerCapability cap, CameraRenderState camera,
                                               float partialTick, PoseStack poses, SubmitNodeCollector collector) {
        if (SWarfareCompat.isPlayerAiming(player)) return;
        var model = cap.getCurrentModel();
        if (model == null) return;
        var event = cap.processAnimation(partialTick);
        if (event == null) return;
        var effects = cap.getModelAssembly().getAnimationBundle().firstPersonAttackEffects();
        float[] animation = effects.isolate(model.getMatrixData(), cap.getAnimationData());
        if (animation == null) return;
        var renderEvent = new SpecialPlayerRenderEvent(player, cap, cap.getModelId());
        if (SpecialPlayerRenderEvent.post(renderEvent).isFalse()) return;
        Identifier override = renderEvent.getTextureLocation();
        Identifier texture = override == null ? cap.getTextureLocation() : override;
        var mesh = model.getGeoModel();
        var material = getRenderType(texture, true, false, mesh.isTranslucentTexture(override == null ? cap.getTextureIndex() : 0));
        var vanilla = Minecraft.getInstance().getEntityRenderDispatcher().getPlayerRenderer(player);
        var state = vanilla.createRenderState(player, partialTick);
        var offset = vanilla.getRenderOffset(state);
        poses.pushPose();
        try {
            poses.translate(state.x - camera.pos.x + offset.x, state.y - camera.pos.y + offset.y, state.z - camera.pos.z + offset.z);
            applyEntityPose(player, state, poses, event.getModelData(), partialTick);
            poses.scale(cap.getHeightScale(), cap.getWidthScale(), cap.getHeightScale());
            NativeModelRenderer.submitMesh(collector, poses, material, texture, mesh, animation, null, 0,
                    state.lightCoords, packOverlayCoords(player, getHurtOverlayProgress(player, partialTick)), 1, 1, 1, 1);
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