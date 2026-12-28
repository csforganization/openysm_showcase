package org.openysm.showcase.capability.fabric;

import org.openysm.showcase.capability.ProjectileModelCapability;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import org.ladysnake.cca.api.v3.component.Component;

public final class ProjectileModelComponent implements Component {

    private final ProjectileModelCapability capability = new ProjectileModelCapability();

    public ProjectileModelCapability capability() {
        return capability;
    }

    @Override
    public void readData(ValueInput input) {
        if (capability.isInitialized()) capability.copyFrom(new ProjectileModelCapability());
        input.read("ProjectileModel", CompoundTag.CODEC).ifPresent(capability::deserializeNBT);
    }

    @Override
    public void writeData(ValueOutput output) {
        if (capability.isInitialized()) output.store("ProjectileModel", CompoundTag.CODEC, capability.serializeNBT());
    }
}
