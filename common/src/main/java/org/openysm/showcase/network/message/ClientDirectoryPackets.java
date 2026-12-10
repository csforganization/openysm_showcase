package org.openysm.showcase.network.message;

import it.unimi.dsi.fastutil.ints.Int2FloatOpenHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.apache.commons.lang3.StringUtils;
import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.capability.AuthModelsCapability;
import org.openysm.showcase.capability.PlayerCapability;
import org.openysm.showcase.capability.ProjectileCapability;
import org.openysm.showcase.capability.StarModelsCapability;
import org.openysm.showcase.capability.VehicleCapability;
import org.openysm.showcase.model.format.AttachmentModelState;
import org.openysm.showcase.client.ClientModelCatalog;
import org.openysm.showcase.client.ClientModelManager;
import org.openysm.showcase.client.ClientOnlyMode;
import org.openysm.showcase.event.EntityJoinCallbackEvent;
import org.openysm.showcase.geckolib3.resource.GeckoLibCache;
import org.openysm.showcase.internal.api.network.PacketContext;
import org.openysm.showcase.internal.compat.touhoulittlemaid.TouhouMaidCompat;
import org.openysm.showcase.molang.parser.ParseException;
import org.openysm.showcase.internal.api.network.fabric.client.YSMChannelClientImpl;
import org.openysm.showcase.network.NetworkHandler;
import org.openysm.showcase.publication.client.ShowcaseClient;

/** Applies already-decoded directory messages on the client side. */
public final class ClientDirectoryPackets {
    private ClientDirectoryPackets() {}

    public static void receive(Object packet, PacketContext context) {
        switch (packet) {
            case S2CModelSyncPayload message -> onModelSync(message, context);
            case S2CExecuteMolangPacket message -> onExecuteMolang(message, context);
            case S2CSetModelAndTexturePacket message -> onSetModelAndTexture(message, context);
            case S2CSyncAuthModelsPacket message -> onSyncAuthModels(message, context);
            case S2CSyncStarModelsPacket message -> onSyncStarModels(message, context);
            case S2CSyncProjectileModelPacket message -> onSyncProjectileModel(message, context);
            case S2CSyncAnimationExpressionPacket message -> onSyncAnimationExpression(message, context);
            case S2CSyncPlayerStatePacket message -> onSyncPlayerState(message, context);
            case S2CSyncVehicleModelPacket message -> onSyncVehicleModel(message, context);
            case S2CVersionCheckPacket message -> onVersionCheck(message, context);
            case S2CCatalogPart message -> onCatalogPart(message, context);
            default -> throw new IllegalStateException("No client directory handler for " + packet.getClass());
        }
    }

    private static void onModelSync(S2CModelSyncPayload message, PacketContext ctx) {
        if (ctx.isClientSide()) {
            ctx.enqueueWork(() -> ClientModelManager.startSync(ctx.getConnection(), message.data()));
        }
    }

    private static void onExecuteMolang(S2CExecuteMolangPacket message, PacketContext ctx) {
        if (ctx.isClientSide()) {
            ctx.enqueueWork(() -> executeMolang(message));
        }
    }

    private static void executeMolang(S2CExecuteMolangPacket message) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null) {
            return;
        }
        for (int i : message.entityIds()) {
            Entity entity = minecraft.level.getEntity(i);
            if (entity instanceof Player) {
                PlayerCapability.get(entity).ifPresent(cap -> {
                    try {
                        cap.executeExpression(GeckoLibCache.parseSimpleExpression(message.expression()), true, false, null);
                    } catch (ParseException e) {
                        OpenYsmShowcase.LOGGER.error("Failed to execute molang " + message.expression(), e);
                    }
                });
            } else if (TouhouMaidCompat.isMaidEntity(entity)) {
                TouhouMaidCompat.playMaidAnimation(entity, message.expression());
            }
        }
    }

    private static void onSetModelAndTexture(S2CSetModelAndTexturePacket other, PacketContext ctx) {
        if (ctx.isClientSide()) {
            EntityJoinCallbackEvent.addCallback(other.entityId(), entity -> applyModelAndTexture(entity, other));
        }
    }

    private static void applyModelAndTexture(Entity entity, S2CSetModelAndTexturePacket other) {
        boolean keepLocalModel = entity == Minecraft.getInstance().player
                ? ClientOnlyMode.isForced() || ShowcaseClient.isLocalOverride() || ShowcaseClient.isLocalVanilla()
                : ShowcaseClient.appearance(entity.getUUID()) != null;
        PlayerCapability.get(entity).ifPresent(cap -> {
            if (!keepLocalModel) {
                if (ClientModelCatalog.isDirectoryKey(other.modelId())) {
                    cap.initModelWithTexture(other.modelId(), other.textureId());
                }
                cap.setForceDisabled(other.disabled());
            }
            applyPlayerState(entity, other.entityModelSync());
        });
    }

    private static void onSyncAuthModels(S2CSyncAuthModelsPacket message, PacketContext ctx) {
        if (ctx.isClientSide()) {
            ctx.enqueueWork(() -> applyAuthModels(message));
        }
    }


    private static void applyAuthModels(S2CSyncAuthModelsPacket message) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player != null) {
            AuthModelsCapability.get(minecraft.player).ifPresent(cap -> {
                cap.setAuthModels(message.authModels());
            });
        }
    }

    private static void onSyncStarModels(S2CSyncStarModelsPacket message, PacketContext ctx) {
        if (ctx.isClientSide()) {
            ctx.enqueueWork(() -> applyStarModels(message));
        }
    }

    private static void applyStarModels(S2CSyncStarModelsPacket message) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player != null) {
            StarModelsCapability.get(minecraft.player).ifPresent(cap -> cap.setStarModels(message.starModels()));
        }
    }

    private static void onSyncProjectileModel(S2CSyncProjectileModelPacket message, PacketContext ctx) {
        if (ctx.isClientSide()) {
            EntityJoinCallbackEvent.addCallback(message.entityId(), entity -> applyProjectile(entity, message));
        }
    }

    private static void applyProjectile(Entity entity, S2CSyncProjectileModelPacket message) {
        ProjectileCapability.get(entity).ifPresent(projectileCapability -> {
            projectileCapability.setTrackedPlayerOwner(message.playerOwner());
            String modelId = message.capability().getOwnerModelId();
            if (message.capability().isInitialized() && ClientModelCatalog.isDirectoryKey(modelId)) {
                projectileCapability.setFloatProperties(message.floatMap());
                projectileCapability.updateModelId(modelId);
            } else {
                projectileCapability.clearDirectoryModel();
            }
        });
    }

    private static void onSyncAnimationExpression(S2CSyncAnimationExpressionPacket message, PacketContext ctx) {
        if (ctx.isClientSide()) {
            ctx.enqueueWork(() -> {
                var client = Minecraft.getInstance();
                if (client.level == null) return;
                var entity = client.level.getEntity(message.entityId());
                if (entity == null || ShowcaseClient.appearance(entity.getUUID()) != null) return;
                PlayerCapability.get(entity).ifPresent(cap -> cap.executeAnimationExpression(message.floatData()));
            });
        }
    }

    private static void onSyncPlayerState(S2CSyncPlayerStatePacket message, PacketContext ctx) {
        if (ctx.isClientSide()) {
            EntityJoinCallbackEvent.addCallback(message.entityId, entity -> applyPlayerState(entity, message));
        }
    }

    private static void applyPlayerState(Entity entity, S2CSyncPlayerStatePacket message) {
        if (entity instanceof Player) {
            PlayerCapability.get(entity).ifPresent(cap -> {
                boolean managedAppearance = entity == Minecraft.getInstance().player
                        ? ShowcaseClient.isLocalOverride() || ShowcaseClient.isLocalVanilla()
                        : ShowcaseClient.appearance(entity.getUUID()) != null;
                if (!managedAppearance && (message.flags & 2048) != 0) {
                    if (!StringUtils.isEmpty(message.modelSwitchId)) {
                        cap.requestModelSwitch(message.modelSwitchId);
                    } else {
                        cap.clearModelSwitch();
                    }
                }
                if ((message.flags & 4096) != 0) {
                    if (message.isFullSync()) {
                        cap.updateMolangVars(message.molangHashId(), (Int2FloatOpenHashMap) message.molangVarData);
                    } else {
                        cap.enqueueMolangDelta(message.molangHashId(), message.molangVarData);
                    }
                }
                cap.getPositionTracker().applySyncMessage(message);
            });
        }
    }

    private static void onSyncVehicleModel(S2CSyncVehicleModelPacket message, PacketContext ctx) {
        if (ctx.isClientSide()) {
            EntityJoinCallbackEvent.addCallback(message.entityId(), entity -> applyVehicle(entity, message.capability(), message.floatMap()));
        }
    }

    private static void applyVehicle(Entity entity, AttachmentModelState capability, Int2FloatOpenHashMap floatMap) {
        String modelId = capability.getOwnerModelId();
        if (!ClientModelCatalog.isDirectoryKey(modelId)) return;
        VehicleCapability.get(entity).ifPresent(vehicleCapability -> {
            vehicleCapability.setOwnerModelId(modelId);
            vehicleCapability.setFloatMap(floatMap);
        });
    }

    private static void onVersionCheck(S2CVersionCheckPacket message, PacketContext ctx) {
        if (!NetworkHandler.VERSION.equals(message.version())) {
            return;
        }
        if (NetworkHandler.negotiateChannel(ctx.getConnection(), message.version())) {
            ctx.enqueueWork(() -> {
                ClientOnlyMode.leaveStandalone();
                ClientModelManager.onSyncConnected();
            });
        }
        // A server can retry its offer if our previous reply was not received.
        YSMChannelClientImpl.sendVersionCheck(ctx.getConnection());
    }

    private static void onCatalogPart(S2CCatalogPart message, PacketContext ctx) {
        if (ctx.isClientSide()) {
            ctx.enqueueWork(() -> ClientModelManager.receiveDirectoryPart(ctx.getConnection(), message));
        }
    }
}
