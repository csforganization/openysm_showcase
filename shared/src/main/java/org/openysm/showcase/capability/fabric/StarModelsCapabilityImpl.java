package org.openysm.showcase.capability.fabric;

import org.openysm.showcase.capability.StarModelsCapability;
import org.openysm.showcase.fabric.YsmComponents;
import net.minecraft.world.entity.player.Player;

import java.util.Optional;

public final class StarModelsCapabilityImpl {

    private StarModelsCapabilityImpl() {
    }

    public static Optional<StarModelsCapability> get(Player player) {
        StarModelsComponent component = YsmComponents.STAR_MODELS.getNullable(player);
        return component == null ? Optional.empty() : Optional.of(component.capability());
    }
}
