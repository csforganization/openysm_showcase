package org.openysm.showcase.capability.fabric;

import org.openysm.showcase.capability.ModelInfoCapability;
import org.openysm.showcase.fabric.YsmServerComponents;
import net.minecraft.world.entity.player.Player;

import java.util.Optional;

public final class ModelInfoCapabilityImpl {

    private ModelInfoCapabilityImpl() {
    }

    public static Optional<ModelInfoCapability> get(Player player) {
        ModelInfoComponent component = YsmServerComponents.MODEL_INFO.getNullable(player);
        return component == null ? Optional.empty() : Optional.of(component.capability());
    }
}
