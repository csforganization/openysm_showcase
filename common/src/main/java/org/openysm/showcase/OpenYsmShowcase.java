package org.openysm.showcase;

import org.openysm.showcase.config.GeneralConfig;
import org.openysm.showcase.config.ModSoundEvents;
import org.openysm.showcase.config.ServerConfig;
import org.openysm.showcase.event.YsmEventBootstrap;
import org.openysm.showcase.util.obfuscate.Keep;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.neoforged.fml.config.ModConfig;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.openysm.showcase.internal.api.PlatformAPI;
import org.openysm.showcase.internal.api.config.ConfigRegistration;

/**
 * TODO:
 * 默认模型应该就在模组架加载的时候就预加载了
 * 其它模型统统都是进入世界后加载
 */
public class OpenYsmShowcase {
    public static final String MOD_ID = "openysm_showcase";
    public static final Logger LOGGER = LogManager.getLogger(MOD_ID);

    private OpenYsmShowcase() {
    }

    public static void init() {
        LOGGER.info("Initializing OpenYSM Showcase on {}", PlatformAPI.getPlatformName());
        NativeLibLoader.initAndroidCodec();
        initConfig();
        YsmEventBootstrap.register();
    }

    private static void initConfig() {
        ConfigRegistration.register(MOD_ID, ModConfig.Type.CLIENT, GeneralConfig.buildSpec());
        ConfigRegistration.register(MOD_ID, ModConfig.Type.SERVER, ServerConfig.buildSpec());
        if (!PlatformAPI.isServer()) {
            ModSoundEvents.REGISTER.register();
        }
    }

    @Keep
    public static boolean isAvailable() {
        return true; // Java rendering is available without the optional native library.
    }

    public static boolean isOnAndroid() {
        return NativeLibLoader.isOnAndroid();
    }

    @Environment(EnvType.CLIENT)
    public static void sendUnavailableMessage() {
        LocalPlayer localPlayer = Minecraft.getInstance().player;
        if (localPlayer != null) {
            localPlayer.sendSystemMessage(getUnavailableComponent());
        }
    }

    public static Component getUnavailableComponent() {
        return NativeLibLoader.getErrorComponent();
    }

    public static String getErrorMessage() {
        return NativeLibLoader.getErrorMessage();
    }
}
