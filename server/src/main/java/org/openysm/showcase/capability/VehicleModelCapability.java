package org.openysm.showcase.capability;

import org.openysm.showcase.capability.fabric.VehicleModelCapabilityImpl;
import net.minecraft.world.entity.Entity;

import org.openysm.showcase.model.format.AttachmentModelState;

import java.util.Optional;

public final class VehicleModelCapability extends AttachmentModelState {

    public static Optional<VehicleModelCapability> get(Entity entity) {
        return VehicleModelCapabilityImpl.get(entity);
    }
}
