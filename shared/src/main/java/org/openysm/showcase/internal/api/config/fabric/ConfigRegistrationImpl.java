package org.openysm.showcase.internal.api.config.fabric;

import fuzs.forgeconfigapiport.fabric.api.v5.ConfigRegistry;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.common.ModConfigSpec;

public final class ConfigRegistrationImpl {

    private ConfigRegistrationImpl() {
    }

    public static void register(String modId, ModConfig.Type type, ModConfigSpec spec, String fileName) {
        ConfigRegistry.INSTANCE.register(modId, type, spec, fileName);
    }
}
