package org.openysm.showcase.capability.fabric;

import org.openysm.showcase.capability.VehicleModelCapability;
import org.openysm.showcase.fabric.YsmServerComponents;
import net.minecraft.world.entity.Entity;

import java.util.Optional;

public final class VehicleModelCapabilityImpl {

    private VehicleModelCapabilityImpl() {
    }

    public static Optional<VehicleModelCapability> get(Entity entity) {
        VehicleModelComponent component = YsmServerComponents.VEHICLE_MODEL.getNullable(entity);
        return component == null ? Optional.empty() : Optional.of(component.capability());
    }
}
