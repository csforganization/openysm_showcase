package org.openysm.showcase.event;

import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.model.ServerModelManager;
import org.openysm.showcase.network.NetworkHandler;
import org.openysm.showcase.network.message.S2CSetModelAndTexturePacket;
import org.openysm.showcase.network.message.S2CSyncAuthModelsPacket;
import org.openysm.showcase.network.message.S2CSyncStarModelsPacket;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;

import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;

public final class EnterServerEvent {

    private EnterServerEvent() {
    }

    public static void register() {
        ServerPlayerEvents.JOIN.register(player -> {
            if (!OpenYsmShowcase.isAvailable()) {
                return;
            }
            NetworkHandler.sendServerVersionCheck(player, true);
            CapabilityEvent.getModelInfoCap(player).ifPresent(modelInfoCap -> {
                if (!NetworkHandler.isPlayerConnected(player) && !modelInfoCap.isMandatory()) {
                    modelInfoCap.markDirty();
                    return;
                }
                modelInfoCap.stopAnimation(player);
                Optional<S2CSetModelAndTexturePacket> optional = modelInfoCap.createSyncMessage(player, false);
                Consumer<? super S2CSetModelAndTexturePacket> consumer = message -> NetworkHandler.sendToClientPlayer(message, player);
                Objects.requireNonNull(modelInfoCap);
                optional.ifPresentOrElse(consumer, modelInfoCap::markDirty);
            });
            CapabilityEvent.getAuthModelsCap(player).ifPresent(authModelsCap -> {
                for (String modelId : ServerModelManager.getAuthModels()) {
                    authModelsCap.addModel(modelId);
                }
                NetworkHandler.sendToClientPlayer(new S2CSyncAuthModelsPacket(authModelsCap.getAuthModels()), player);
            });
            CapabilityEvent.getStarModelsCap(player).ifPresent(starModelsCap -> NetworkHandler.sendToClientPlayer(new S2CSyncStarModelsPacket(starModelsCap.getStarModels()), player));
        });
    }
}