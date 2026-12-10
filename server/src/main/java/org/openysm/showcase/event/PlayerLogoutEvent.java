package org.openysm.showcase.event;

import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.model.ServerModelManager;
import org.openysm.showcase.network.NetworkHandler;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;

public final class PlayerLogoutEvent {

    private PlayerLogoutEvent() {
    }

    public static void register() {
        ServerPlayerEvents.LEAVE.register(player -> {
            if (!OpenYsmShowcase.isAvailable()) {
                return;
            }
            ServerModelManager.endPlayerSync(player.getUUID(), NetworkHandler.getPlayerConnection(player));
        });
    }
}
