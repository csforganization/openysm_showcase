package org.openysm.showcase.fabric;

import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.capability.fabric.StarModelsComponent;
import org.ladysnake.cca.api.v3.component.ComponentKey;
import org.ladysnake.cca.api.v3.component.ComponentRegistryV3;
import org.ladysnake.cca.api.v3.entity.EntityComponentFactoryRegistry;
import org.ladysnake.cca.api.v3.entity.EntityComponentInitializer;
import org.ladysnake.cca.api.v3.entity.RespawnCopyStrategy;
import net.minecraft.resources.Identifier;

public final class YsmComponents implements EntityComponentInitializer {

    public static final ComponentKey<StarModelsComponent> STAR_MODELS = ComponentRegistryV3.INSTANCE.getOrCreate(
            Identifier.fromNamespaceAndPath(OpenYsmShowcase.MOD_ID, "star_models"),
            StarModelsComponent.class
    );

    @Override
    public void registerEntityComponentFactories(EntityComponentFactoryRegistry registry) {
        registry.registerForPlayers(STAR_MODELS, p -> new StarModelsComponent(), RespawnCopyStrategy.ALWAYS_COPY);
    }
}
