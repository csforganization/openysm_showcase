package org.openysm.showcase.client.renderer.layer;

import org.openysm.showcase.client.entity.CustomPlayerEntity;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;
import org.openysm.showcase.config.GeneralConfig;
import org.openysm.showcase.internal.compat.cosmeticarmorreworked.CosmeticArmorHelper;
import org.openysm.showcase.geckolib3.geo.GeoLayerRenderer;
import org.openysm.showcase.geckolib3.geo.animated.AnimatedGeoModel;
import org.openysm.showcase.geckolib3.util.RenderUtils;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.model.object.equipment.ElytraModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.layers.EquipmentLayerRenderer;
import net.minecraft.client.resources.model.EquipmentClientInfo;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.equipment.Equippable;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.PlayerModelPart;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import com.mojang.math.Axis;

public class CustomPlayerElytraLayer extends GeoLayerRenderer<CustomPlayerEntity> {

    private static final Identifier WINGS_LOCATION = Identifier.parse("textures/entity/equipment/wings/elytra.png");

    private final ElytraModel elytraModel;
    private final EquipmentLayerRenderer equipmentRenderer;

    public CustomPlayerElytraLayer(EntityRendererProvider.Context context) {
        this.equipmentRenderer = context.getEquipmentRenderer();
        this.elytraModel = new ElytraModel(context.getModelSet().bakeLayer(ModelLayers.ELYTRA));
    }

    @Override
    public void render(AvatarRenderState state, PoseStack poseStack, SubmitNodeCollector bufferSource, int packedLightIn, CustomPlayerEntity entityLivingBaseIn, float limbSwing, float limbSwingAmount, float partialTick, float ageInTicks, float netHeadYaw, float headPitch) {
        renderWings(entityLivingBaseIn.getEntity(), entityLivingBaseIn.getCurrentModel(), state, poseStack, bufferSource, packedLightIn);
    }

    public void renderWings(LivingEntity entity, AnimatedGeoModel animatedGeoModel, AvatarRenderState state,
                            PoseStack poseStack, SubmitNodeCollector bufferSource, int packedLightIn) {
        Identifier cloakTextureLocation;
        ItemStack stack = CosmeticArmorHelper.getElytraItem(entity);
        if (GeneralConfig.HIDE_VANILLA_ELYTRA.get() && stack.is(Items.ELYTRA)) return;
        if (!stack.isEmpty() && animatedGeoModel != null && !animatedGeoModel.elytraBones().isEmpty() && (entity instanceof AbstractClientPlayer abstractClientPlayer)) {
            net.minecraft.world.entity.player.PlayerSkin skin = abstractClientPlayer.getSkin();
            if (skin.elytra() != null) {
                cloakTextureLocation = skin.elytra().texturePath();
            } else if (skin.cape() != null && abstractClientPlayer.isModelPartShown(PlayerModelPart.CAPE)) {
                cloakTextureLocation = skin.cape().texturePath();
            } else {
                cloakTextureLocation = WINGS_LOCATION;
            }
            poseStack.pushPose();
            renderElytra(poseStack, animatedGeoModel);
//            poseStack.translate(0.0d, 1.5d, 0.0d);
            poseStack.mulPose(Axis.ZP.rotationDegrees(180.0f));
            Equippable equipment = stack.get(DataComponents.EQUIPPABLE);
            if (equipment != null && equipment.assetId().isPresent()) {
                equipmentRenderer.renderLayers(EquipmentClientInfo.LayerType.WINGS, equipment.assetId().get(),
                        elytraModel, state, stack, poseStack, bufferSource, packedLightIn, cloakTextureLocation, state.outlineColor, 0);
            } else {
                bufferSource.submitModel(elytraModel, state, poseStack, RenderTypes.armorCutoutNoCull(cloakTextureLocation),
                        packedLightIn, OverlayTexture.NO_OVERLAY, state.outlineColor, null);
            }
            poseStack.popPose();
        }
    }

    public void renderElytra(PoseStack poseStack, AnimatedGeoModel model) {
        RenderUtils.prepMatrixForLocator(poseStack, model.elytraBones());
    }
}
