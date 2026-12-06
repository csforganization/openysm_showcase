package org.openysm.showcase.config;

import org.openysm.showcase.OpenYsmShowcase;
import dev.architectury.registry.registries.DeferredRegister;
import dev.architectury.registry.registries.RegistrySupplier;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;

public class ModSoundEvents {

    public static final DeferredRegister<SoundEvent> REGISTER = DeferredRegister.create(OpenYsmShowcase.MOD_ID, Registries.SOUND_EVENT);

    public static final RegistrySupplier<SoundEvent> CUSTOM_SOUND = REGISTER.register("custom",
            () -> SoundEvent.createFixedRangeEvent(Identifier.fromNamespaceAndPath(OpenYsmShowcase.MOD_ID, "custom"), 16.0f));
}
