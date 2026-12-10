package org.openysm.showcase.fabric;

import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.Projectile;
import org.ladysnake.cca.api.v3.component.ComponentKey;
import org.ladysnake.cca.api.v3.component.ComponentRegistryV3;
import org.ladysnake.cca.api.v3.entity.EntityComponentFactoryRegistry;
import org.ladysnake.cca.api.v3.entity.EntityComponentInitializer;
import org.ladysnake.cca.api.v3.entity.RespawnCopyStrategy;
import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.capability.fabric.ModelInfoComponent;
import org.openysm.showcase.capability.fabric.ProjectileModelComponent;
import org.openysm.showcase.capability.fabric.VehicleModelComponent;

/** Entity components owned by the logical server; clients render from received state. */
public final class YsmServerComponents implements EntityComponentInitializer {
    public static final ComponentKey<ModelInfoComponent> MODEL_INFO = ComponentRegistryV3.INSTANCE.getOrCreate(
            Identifier.fromNamespaceAndPath(OpenYsmShowcase.MOD_ID, "model_info"), ModelInfoComponent.class);
    public static final ComponentKey<ProjectileModelComponent> PROJECTILE_MODEL = ComponentRegistryV3.INSTANCE.getOrCreate(
            Identifier.fromNamespaceAndPath(OpenYsmShowcase.MOD_ID, "projectile_model"), ProjectileModelComponent.class);
    public static final ComponentKey<VehicleModelComponent> VEHICLE_MODEL = ComponentRegistryV3.INSTANCE.getOrCreate(
            Identifier.fromNamespaceAndPath(OpenYsmShowcase.MOD_ID, "vehicle_model"), VehicleModelComponent.class);

    @Override
    public void registerEntityComponentFactories(EntityComponentFactoryRegistry registry) {
        registry.registerForPlayers(MODEL_INFO, player -> new ModelInfoComponent(), RespawnCopyStrategy.ALWAYS_COPY);
        registry.registerFor(Projectile.class, PROJECTILE_MODEL, projectile -> new ProjectileModelComponent());
        registry.registerFor(Entity.class, VEHICLE_MODEL, entity -> new VehicleModelComponent());
    }
}
