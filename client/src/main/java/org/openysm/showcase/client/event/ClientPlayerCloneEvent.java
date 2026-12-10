package org.openysm.showcase.client.event;

import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.capability.PlayerCapability;
import org.openysm.showcase.internal.api.network.fabric.client.YSMChannelClientImpl;
import dev.architectury.event.events.client.ClientPlayerEvent;
import net.minecraft.client.player.LocalPlayer;
import org.openysm.showcase.internal.api.PlatformAPI;
import org.openysm.showcase.internal.api.capability.CapabilityLifecycle;

public final class ClientPlayerCloneEvent {

    private ClientPlayerCloneEvent() {
    }

    public static void register() {
        ClientPlayerEvent.CLIENT_PLAYER_RESPAWN.register(ClientPlayerCloneEvent::onClientPlayerRespawn);
    }

    private static void onClientPlayerRespawn(LocalPlayer oldPlayer, LocalPlayer newPlayer) {
        if (!OpenYsmShowcase.isAvailable() || !YSMChannelClientImpl.isClientConnected()) {
            return;
        }
        CapabilityLifecycle.revive(oldPlayer);
        PlayerCapability.get(oldPlayer).ifPresent(cap -> PlayerCapability.get(newPlayer).ifPresent(cap2 -> cap2.copyFrom(cap)));
        CapabilityLifecycle.invalidate(oldPlayer);
    }
}