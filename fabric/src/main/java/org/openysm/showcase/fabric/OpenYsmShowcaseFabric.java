package org.openysm.showcase.fabric;

import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.publication.server.ShowcaseServer;
import net.fabricmc.api.ModInitializer;

public final class OpenYsmShowcaseFabric implements ModInitializer {
    @Override
    public void onInitialize() {
        OpenYsmShowcase.init();
        FabricCapabilityHooks.register();
        ShowcaseServer.register();
    }
}
