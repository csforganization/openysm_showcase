package org.openysm.showcase.network.message;

import java.util.Map;
import java.util.UUID;
import net.minecraft.network.Connection;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import org.apache.commons.lang3.StringUtils;
import org.openysm.showcase.capability.AuthModelsCapability;
import org.openysm.showcase.capability.ModelInfoCapability;
import org.openysm.showcase.capability.StarModelsCapability;
import org.openysm.showcase.capability.VehicleModelCapability;
import org.openysm.showcase.config.ServerConfig;
import org.openysm.showcase.internal.api.item.ToolActionBridge;
import org.openysm.showcase.internal.api.network.PacketContext;
import org.openysm.showcase.internal.api.network.YSMChannel;
import org.openysm.showcase.internal.compat.touhoulittlemaid.TouhouMaidCompat;
import org.openysm.showcase.model.ServerModelManager;
import org.openysm.showcase.network.NetworkHandler;
import org.openysm.showcase.publication.server.ShowcaseServer;
import org.openysm.showcase.resource.models.ModelProperties;
import org.openysm.showcase.util.YSMThreadPool;
import org.openysm.showcase.util.data.OrderedStringMap;

/** Applies already-decoded directory messages on the server side. */
public final class ServerDirectoryPackets {
    private ServerDirectoryPackets() {}

    public static void receive(Object packet, PacketContext context) {
        switch (packet) {
            case C2SModelSyncPayload message -> onModelSync(message, context);
            case C2SRequestSwitchModelPacket message -> onRequestSwitchModel(message, context);
            case C2SPlayAnimationPacket message -> onPlayAnimation(message, context);
            case C2SSetStarModelPacket message -> onSetStarModel(message, context);
            case C2SCompleteFeedbackPacket message -> onCompleteFeedback(message, context);
            case C2SRequestExecuteMolangPacket message -> onRequestExecuteMolang(message, context);
            case C2SSyncAnimationExpressionPacket message -> onSyncAnimationExpression(message, context);
            case C2SSwingArmPacket message -> onSwingArm(message, context);
            case C2SVersionCheckPacket message -> onVersionCheck(message, context);
            case C2SCatalogRequest message -> onCatalogRequest(message, context);
            default -> throw new IllegalStateException("No server directory handler for " + packet.getClass());
        }
    }

    private static void onModelSync(C2SModelSyncPayload message, PacketContext ctx) {
        if (ctx.isServerSide() && ctx.getSender() != null) {
            UUID playerId = ctx.getSender().getUUID();
            Connection connection = ctx.getConnection();
            YSMThreadPool.submitSync(() -> ServerModelManager.nativeSendModelData(playerId, connection, message.data()));
        }
    }

    private static void onRequestSwitchModel(C2SRequestSwitchModelPacket message, PacketContext ctx) {
        if (ctx.isServerSide()) {
            ctx.enqueueWork(() -> {
                ServerPlayer sender = ctx.getSender();
                if (sender != null && ServerConfig.CAN_SWITCH_MODEL.get()) {
                    switchModel(message, sender);
                }
            });
        }
    }

    private static void switchModel(C2SRequestSwitchModelPacket message, ServerPlayer sender) {
        ModelInfoCapability.get(sender).ifPresent(cap -> {
            AuthModelsCapability.get(sender).ifPresent(cap2 -> {
                String str = message.modelId();
                if (!ServerModelManager.getServerModelInfo().containsKey(str) || ((ServerModelManager.getAuthModels().contains(str) && !cap2.containsModel(message.modelId())) || !ServerModelManager.getServerModelInfo().get(str).getModelInfo().getTextures().contains(message.textureId()))) {
                    cap.resetToDefault();
                } else {
                    cap.setModelAndTexture(message.modelId(), message.textureId());
                }
                cap.stopAnimation(sender);
            });
        });
    }

    private static void onPlayAnimation(C2SPlayAnimationPacket message, PacketContext ctx) {
        if (ctx.isServerSide()) {
            ctx.enqueueWork(() -> {
                ServerPlayer sender = ctx.getSender();
                if (sender == null) {
                    return;
                }
                playAnimation(message, sender);
            });
        }
    }

    private static void playAnimation(C2SPlayAnimationPacket message, ServerPlayer sender) {
        if (message.entityId() != -1) {
            Entity entity = sender.level().getEntity(message.entityId());
            if (TouhouMaidCompat.isMaidEntity(entity)) {
                TouhouMaidCompat.registerAnimationRoulette(entity, message.category(), message.animationIndex());
                return;
            }
            return;
        }

        ModelInfoCapability.get(sender).ifPresent(modelInfoCap -> {
            if (message.animationIndex() == -1) {
                modelInfoCap.stopAnimation(sender);
            } else {
                ServerModelManager.getModelDefinition(modelInfoCap.getModelId()).ifPresent(serverModelCap -> {
                    OrderedStringMap<String, String> extraAnimations;
                    ModelProperties modelProperties = serverModelCap.getLoadedModelData().getModelProperties();
                    Map<String, OrderedStringMap<String, String>> extraAnimationClassify = modelProperties.getExtraAnimationClassify();
                    if (StringUtils.isNotBlank(message.category()) && extraAnimationClassify.containsKey(message.category())) {
                        extraAnimations = extraAnimationClassify.get(message.category());
                    } else {
                        extraAnimations = modelProperties.getExtraAnimation();
                    }
                    if (extraAnimations.size() > message.animationIndex()) {
                        modelInfoCap.playAnimation(sender, extraAnimations.getKeyAt(message.animationIndex()));
                    }
                });
            }
        });
    }

    private static void onSetStarModel(C2SSetStarModelPacket message, PacketContext ctx) {
        if (ctx.isServerSide()) {
            ctx.enqueueWork(() -> {
                ServerPlayer sender = ctx.getSender();
                if (sender == null) {
                    return;
                }
                setStarModel(message, sender);
            });
        }
    }

    private static void setStarModel(C2SSetStarModelPacket message, ServerPlayer sender) {
        StarModelsCapability.get(sender).ifPresent(cap -> {
            if (message.isAdd()) {
                cap.addModel(message.modelId());
            } else {
                cap.removeModel(message.modelId());
            }
        });
    }

    private static void onCompleteFeedback(C2SCompleteFeedbackPacket message, PacketContext ctx) {
        if (ctx.isServerSide() && ctx.getSender() != null) {
            ServerPlayer sender = ctx.getSender();
            ctx.enqueueWork(() -> applyFeedback(message, sender));
        }
    }

    private static void applyFeedback(C2SCompleteFeedbackPacket message, ServerPlayer sender) {
        if (message.feedbackData().flags() != sender.getId()) return;
        ModelInfoCapability.get(sender).ifPresent(cap -> {
            cap.applyFeedback(sender, message.feedbackData());
            if (sender.getVehicle() != null && sender.getVehicle().getFirstPassenger() == sender) {
                VehicleModelCapability.get(sender.getVehicle()).ifPresent(vehicleCap ->
                        cap.getMolangVars().ifPresent(map -> vehicleCap.setModel(cap.getModelId(), map)));
            }
        });
    }

    private static void onRequestExecuteMolang(C2SRequestExecuteMolangPacket message, PacketContext ctx) {
        // Only the in-process host authors directory commands through this route.
        if (ctx.isServerSide() && ctx.getConnection().isMemoryConnection()) {
            ctx.enqueueWork(() -> requestMolang(message, ctx.getSender()));
        }
    }

    private static void requestMolang(C2SRequestExecuteMolangPacket message, ServerPlayer sender) {
        Entity entity;
        if (sender == null || !sender.isAlive() || (entity = sender.level().getEntity(message.entityId())) == null) {
            return;
        }
        NetworkHandler.sendToTrackingEntity(new S2CExecuteMolangPacket(message.entityId(), message.animationName()), entity);
    }

    private static void onSyncAnimationExpression(C2SSyncAnimationExpressionPacket message, PacketContext ctx) {
        ServerPlayer sender = ctx.getSender();
        if (ctx.isServerSide() && sender != null) {
            ctx.enqueueWork(() -> NetworkHandler.sendToTrackingEntityAndSelf(new S2CSyncAnimationExpressionPacket(sender.getId(), message.floatData()), sender));
        }
    }

    private static void onSwingArm(C2SSwingArmPacket message, PacketContext ctx) {
        ServerPlayer sender = ctx.getSender();
        if (ctx.isServerSide() && sender != null) {
            ctx.enqueueWork(() -> swingArm(message, sender));
        }
    }

    private static void swingArm(C2SSwingArmPacket message, ServerPlayer sender) {
        ItemStack itemInHand = sender.getItemInHand(message.hand());
        if (itemInHand.isEmpty() || !ToolActionBridge.onEntitySwing(itemInHand, sender)) {
            // Vanilla applies the swing duration and broadcasts to tracking players, excluding the sender.
            sender.swing(message.hand(), false);
        }
    }

    private static void onVersionCheck(C2SVersionCheckPacket message, PacketContext ctx) {
        ServerPlayer sender = ctx.getSender();
        if (sender != null && YSMChannel.canSendToClientPlayer(sender)
                && NetworkHandler.negotiateChannel(ctx.getConnection(), message.version())) {
            // If the initial S2C probe could not be sent yet, let this client probe complete both sides.
            NetworkHandler.sendServerVersionCheck(sender, false);
            ServerModelManager.validatePlayerModel(sender);
            ModelInfoCapability.get(sender).ifPresent(cap -> {
                boolean wasMandatory = cap.isMandatory();
                cap.setMandatory(false);
                cap.stopAnimation(sender);
                if (wasMandatory) ShowcaseServer.legacyOverrideChanged(sender);
            });
            AuthModelsCapability.get(sender).ifPresent(cap -> {
                NetworkHandler.sendToClientPlayer(new S2CSyncAuthModelsPacket(cap.getAuthModels()), sender);
            });
            StarModelsCapability.get(sender).ifPresent(cap -> {
                NetworkHandler.sendToClientPlayer(new S2CSyncStarModelsPacket(cap.getStarModels()), sender);
            });
            ServerModelManager.requestPlayerAuth(sender, null);
        }
    }

    private static void onCatalogRequest(C2SCatalogRequest message, PacketContext ctx) {
        var sender = ctx.getSender();
        if (ctx.isServerSide() && sender != null) {
            ctx.enqueueWork(() -> ServerModelManager.requestDirectoryBody(sender, ctx.getConnection(), message));
        }
    }
}
