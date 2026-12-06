package org.openysm.showcase.capability.fabric;

import org.openysm.showcase.capability.AuthModelsCapability;
import org.openysm.showcase.fabric.YsmComponents;
import net.minecraft.world.entity.player.Player;

import java.util.Optional;

public final class AuthModelsCapabilityImpl {

    private AuthModelsCapabilityImpl() {
    }

    public static Optional<AuthModelsCapability> get(Player player) {
        AuthModelsComponent component = YsmComponents.AUTH_MODELS.getNullable(player);
        return component == null ? Optional.empty() : Optional.of(component.capability());
    }
}
