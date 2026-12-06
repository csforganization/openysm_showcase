package org.openysm.showcase.publication.test;

import com.elfmcys.yesstevemodel.NativeLibLoader;
import com.elfmcys.yesstevemodel.capability.PlayerCapability;
import com.elfmcys.yesstevemodel.client.ClientModelManager;
import com.elfmcys.yesstevemodel.showcase.client.ShowcaseClient;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.core.UUIDUtil;

/** Compiled only against the historical .2 JAR; observes it without adding new channels. */
public final class LegacyClient implements ClientModInitializer {
    private static final UUID PUBLISHER = UUIDUtil.createOfflinePlayerUUID("Publisher");
    private static final AtomicInteger MODEL_PAYLOADS = new AtomicInteger();
    private String previous = "";

    public static void receivedModelPayload() {
        MODEL_PAYLOADS.incrementAndGet();
    }

    @Override
    public void onInitializeClient() {
        String role = System.getProperty("showcase.test.role");
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> {
            Signals.write("renderer-" + role, NativeLibLoader.isLoaded() ? "native" : "fallback");
            Signals.write("joined-" + role, handler.getConnection().getRemoteAddress().toString());
        });
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (client.level == null || client.player == null) return;
            var publisher = client.level.getPlayerByUUID(PUBLISHER);
            var cap = publisher == null ? null : PlayerCapability.get(publisher).orElse(null);
            var catalog = ClientModelManager.getModelAssemblyMap();
            boolean listed = catalog.keySet().stream().anyMatch(id -> id.contains("showcase-directory")
                    || id.contains("showcase-fixture"));
            String state = "ready=1\ntracked=" + (publisher != null) + "\nlisted=" + listed
                    + "\nrenderModel=" + (cap == null ? "" : cap.getModelId())
                    + "\nnegotiated=" + ShowcaseClient.negotiatedChannel()
                    + "\npublication=" + (ShowcaseClient.appearance(PUBLISHER) != null)
                    + "\nremoteAssembly=" + (ShowcaseClient.remoteAssembly(PUBLISHER) != null)
                    + "\nmodelPayloads=" + MODEL_PAYLOADS.get() + "\n";
            if (state.equals(previous)) return;
            previous = state;
            Signals.write("old-" + role, state);
        });
    }
}
