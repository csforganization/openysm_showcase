package org.openysm.showcase;

import org.openysm.showcase.util.obfuscate.Keep;
import net.minecraft.network.chat.Component;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * TODO:
 * 默认模型应该就在模组架加载的时候就预加载了
 * 其它模型统统都是进入世界后加载
 */
public class OpenYsmShowcase {
    public static final String MOD_ID = "openysm_showcase";
    public static final String CLIENT_CONFIG_ID = "openysm_showcase_client";
    public static final String SERVER_CONFIG_ID = "openysm_showcase_server";
    public static final Logger LOGGER = LogManager.getLogger(MOD_ID);

    private OpenYsmShowcase() {
    }

    @Keep
    public static boolean isAvailable() {
        return true; // Java rendering is available without the optional native library.
    }

    public static boolean isOnAndroid() {
        return NativeLibLoader.isOnAndroid();
    }

    public static Component getUnavailableComponent() {
        return NativeLibLoader.getErrorComponent();
    }

    public static String getErrorMessage() {
        return NativeLibLoader.getErrorMessage();
    }
}
