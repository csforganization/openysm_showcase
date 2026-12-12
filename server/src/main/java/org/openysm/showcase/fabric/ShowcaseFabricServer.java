package org.openysm.showcase.fabric;

import net.fabricmc.api.EnvType;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.loader.api.FabricLoader;
import org.openysm.showcase.internal.zstd.ModelZstd;
import net.neoforged.fml.config.ModConfig;
import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.config.ServerConfig;
import org.openysm.showcase.event.CapabilityEvent;
import org.openysm.showcase.event.CommandRegistry;
import org.openysm.showcase.event.EnterServerEvent;
import org.openysm.showcase.event.PlayerLogoutEvent;
import org.openysm.showcase.event.ServerStartupEvent;
import org.openysm.showcase.internal.api.config.ConfigRegistration;
import org.openysm.showcase.internal.api.network.fabric.YSMChannelServerImpl;
import org.openysm.showcase.model.IntegratedHostPolicy;
import org.openysm.showcase.publication.server.ShowcaseServer;

/** Logical server entrypoint: dedicated and installed LAN hosts. */
public final class ShowcaseFabricServer implements ModInitializer {
    @Override
    public void onInitialize() {
        // Integrated LAN hosts share the client JVM and must not load the dedicated server's DLL.
        if (FabricLoader.getInstance().getEnvironmentType() == EnvType.SERVER) {
            ModelZstd.enableServer(ServerZstd::open);
        }
        register(ShowcaseFabricIds.SERVER);
    }

    static void register(String ownerId) {
        ConfigRegistration.register(ownerId, ModConfig.Type.SERVER, ServerConfig.buildSpec(),
                OpenYsmShowcase.SERVER_CONFIG_ID + "-server.toml");
        ShowcaseFabricCore.initialize();
        IntegratedHostPolicy.installLegacyFormRelay(() -> ServerConfig.LOW_BANDWIDTH_USAGE != null
                && !ServerConfig.LOW_BANDWIDTH_USAGE.get());
        ServerStartupEvent.register();
        EnterServerEvent.register();
        PlayerLogoutEvent.register();
        YSMChannelServerImpl.registerReceiver();
        CommandRegistry.registerServer();
        CapabilityEvent.register();
        FabricCapabilityHooks.register();
        ShowcaseServer.register();
    }
}
