package org.openysm.showcase.client.event;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import org.openysm.showcase.OpenYsmShowcase;

public final class ClientUnavailableMessage {
    private ClientUnavailableMessage() {
    }

    public static void send() {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player != null) {
            player.sendSystemMessage(OpenYsmShowcase.getUnavailableComponent());
        }
    }
}
