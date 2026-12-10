package org.openysm.showcase.internal.api.client;

import com.mojang.blaze3d.platform.InputConstants;
import org.openysm.showcase.internal.api.client.fabric.KeyMappingFactoryImpl;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.resources.Identifier;

public final class KeyMappingFactory {

    public static final KeyMapping.Category YSM_CATEGORY = KeyMapping.Category.register(
            Identifier.fromNamespaceAndPath("openysm_showcase", "main"));

    private KeyMappingFactory() {
    }

    public static KeyMapping createInGameAlt(String name, InputConstants.Type type, int keyCode, KeyMapping.Category category) {
        return KeyMappingFactoryImpl.createInGameAlt(name, type, keyCode, category);
    }

    public static KeyMapping createInGameNone(String name, InputConstants.Type type, int keyCode, KeyMapping.Category category) {
        return KeyMappingFactoryImpl.createInGameNone(name, type, keyCode, category);
    }

    public static boolean isActiveAndMatches(KeyMapping keyMapping, KeyEvent event) {
        return KeyMappingFactoryImpl.isActiveAndMatches(keyMapping, event);
    }
}
