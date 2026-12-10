package org.openysm.showcase.config;

import org.openysm.showcase.OpenYsmShowcase;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;

public final class ModSoundEvents {
    private static final Identifier CUSTOM_SOUND_ID = Identifier.fromNamespaceAndPath(OpenYsmShowcase.MOD_ID, "custom");
    public static final SoundEvent CUSTOM_SOUND = SoundEvent.createFixedRangeEvent(CUSTOM_SOUND_ID, 16.0f);

    private ModSoundEvents() {}

    public static void register() {
        Registry.register(BuiltInRegistries.SOUND_EVENT, CUSTOM_SOUND_ID, CUSTOM_SOUND);
    }
}
