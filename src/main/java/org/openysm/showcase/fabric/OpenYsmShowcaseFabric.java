package org.openysm.showcase.fabric;

import net.fabricmc.api.ModInitializer;
import org.openysm.showcase.fabric.client.ShowcaseFabricClientMain;
import org.openysm.showcase.internal.api.PlatformAPI;

/** Internal Loom regression entrypoint, not included in either distribution. */
public final class OpenYsmShowcaseFabric implements ModInitializer {
    @Override
    public void onInitialize() {
        ShowcaseFabricServer.register(ShowcaseFabricIds.DEVELOPMENT);
        if (!PlatformAPI.isServer()) ShowcaseFabricClientMain.register(ShowcaseFabricIds.DEVELOPMENT);
    }
}
