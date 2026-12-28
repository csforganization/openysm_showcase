package org.openysm.showcase.fabric.client;

import org.openysm.showcase.client.ClientModelManager;
import org.openysm.showcase.NativeLibLoader;
import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.client.renderer.AnimationDebugOverlay;
import org.openysm.showcase.client.renderer.ExtraPlayerOverlay;
import org.openysm.showcase.client.renderer.ModelSyncStateOverlay;
import org.openysm.showcase.publication.client.ShowcaseClient;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import org.openysm.showcase.internal.api.client.HudOverlay;
import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client.MaidPanel;

public final class OpenYsmShowcaseFabricClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        if (!OpenYsmShowcase.isAvailable()) return;
        NativeLibLoader.init();
        org.openysm.showcase.model.IntegratedHostPolicy.install(new org.openysm.showcase.model.IntegratedHostPolicy.Provider() {
            @Override public boolean clientOnly() { return org.openysm.showcase.client.ClientOnlyMode.isActive(); }
            @Override public boolean isLocalHost(java.util.UUID player) {
                if (player == null) return false;
                var minecraft = Minecraft.getInstance();
                if (minecraft.getUser() != null && player.equals(minecraft.getUser().getProfileId())) return true;
                return minecraft.player != null && player.equals(minecraft.player.getUUID());
            }
        });
        ShowcaseClient.register();
        MaidPanel.register();
        HudOverlay debugOverlay = AnimationDebugOverlay.createOverlay();
        HudOverlay loadingOverlay = new ExtraPlayerOverlay();
        HudOverlay syncOverlay = new ModelSyncStateOverlay();
        HudElementRegistry.addLast(Identifier.fromNamespaceAndPath(OpenYsmShowcase.MOD_ID, "openysm"), (guiGraphics, tickDelta) -> {
            Minecraft mc = Minecraft.getInstance();
            int w = mc.getWindow().getGuiScaledWidth();
            int h = mc.getWindow().getGuiScaledHeight();
            float partial = tickDelta.getGameTimeDeltaPartialTick(false);
            debugOverlay.render(guiGraphics, mc.font, partial, w, h);
            loadingOverlay.render(guiGraphics, mc.font, partial, w, h);
            syncOverlay.render(guiGraphics, mc.font, partial, w, h);
        });

        ClientModelManager.loadDefaultModel();
    }
}
