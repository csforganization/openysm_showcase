package org.openysm.showcase.internal.api.config.fabric;

import fuzs.forgeconfigapiport.fabric.api.v5.ConfigRegistry;
import fuzs.forgeconfigapiport.fabric.impl.config.ForgeConfigApiPortConfig;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.common.ModConfigSpec;
import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.config.ServerConfig;

import java.nio.file.Files;
import java.nio.file.Path;

public final class ConfigRegistrationImpl {

    private ConfigRegistrationImpl() {
    }

    public static void register(String modId, ModConfig.Type type, ModConfigSpec spec) {
        if (type == ModConfig.Type.SERVER && OpenYsmShowcase.MOD_ID.equals(modId)) {
            String file = modId + "-server.toml";
            Path instanceFile = FabricLoader.getInstance().getConfigDir().resolve(file);
            // Migrate before Forge Config API Port loads the instance config or a world override.
            Identifier migrate = Identifier.fromNamespaceAndPath(modId, "migrate_server_config");
            ServerLifecycleEvents.SERVER_STARTING.addPhaseOrdering(migrate, Identifier.fromNamespaceAndPath("forgeconfigapiport", "before"));
            ServerLifecycleEvents.SERVER_STARTING.register(migrate, server -> {
                Path worldFile = server.getWorldPath(LevelResource.ROOT).resolve("serverconfig").resolve(file);
                if (Files.notExists(worldFile) && Files.notExists(instanceFile)) {
                    Path template = ForgeConfigApiPortConfig.getDefaultConfigsDirectory().resolve(file);
                    ServerConfig.migrateUploadSize(template, instanceFile);
                } else {
                    ServerConfig.migrateUploadSize(instanceFile, instanceFile);
                    ServerConfig.migrateUploadSize(worldFile, worldFile);
                }
            });
        }
        ConfigRegistry.INSTANCE.register(modId, type, spec);
    }
}
