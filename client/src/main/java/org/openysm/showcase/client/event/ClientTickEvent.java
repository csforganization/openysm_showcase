package org.openysm.showcase.client.event;

import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.audio.ObjectPool;
import org.openysm.showcase.capability.PlayerCapability;
import org.openysm.showcase.client.ClientModelManager;
import org.openysm.showcase.client.upload.UploadManager;
import org.openysm.showcase.publication.client.ShowcaseAttachments;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import org.openysm.showcase.internal.api.PlatformAPI;

public final class ClientTickEvent {

    private static int tickCount;

    private static int refreshRate = 60;

    private ClientTickEvent() {
    }

    public static void register() {
        dev.architectury.event.events.client.ClientTickEvent.CLIENT_PRE.register(ClientTickEvent::onClientPreTick);
    }

    private static void onClientPreTick(Minecraft client) {
        if (!OpenYsmShowcase.isAvailable()) {
            return;
        }
        tickCount++;
        ShowcaseAttachments.tick();
        UploadManager.processPendingUploads();
        ClientModelManager.updateModelLoadingMode();
        ClientModelManager.flushPendingModels();
        ObjectPool.cleanup();
        refreshRate = client.getWindow().getRefreshRate();
        LocalPlayer localPlayer = client.player;
        if (localPlayer != null) {
            PlayerCapability.get(localPlayer).ifPresent(cap -> cap.tickAnimations());
        }
    }

    public static int getTickCount() {
        return tickCount;
    }

    public static int getRefreshRate() {
        return refreshRate;
    }
}
