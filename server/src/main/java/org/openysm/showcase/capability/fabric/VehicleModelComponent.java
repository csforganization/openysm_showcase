package org.openysm.showcase.capability.fabric;

import org.openysm.showcase.capability.VehicleModelCapability;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import org.ladysnake.cca.api.v3.component.Component;

public final class VehicleModelComponent implements Component {

    // This component exists on every entity. Allocate the backing map only for actual riders.
    private VehicleModelCapability capability;

    public VehicleModelCapability capability() {
        if (capability == null) capability = new VehicleModelCapability();
        return capability;
    }

    public boolean hasModel() {
        return capability != null && capability.isInitialized();
    }

    @Override
    public void readData(ValueInput input) {
        capability = null;
        input.read("VehicleModel", CompoundTag.CODEC)
                .filter(tag -> tag.getBoolean("initialized").orElse(false))
                .ifPresent(tag -> capability().deserializeNBT(tag));
    }

    @Override
    public void writeData(ValueOutput output) {
        if (hasModel()) output.store("VehicleModel", CompoundTag.CODEC, capability.serializeNBT());
    }
}
