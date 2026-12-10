package org.openysm.showcase.internal.compat.touhoulittlemaid;

import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.MaidCapabilityBridgeImpl;
import net.minecraft.world.entity.Entity;

import java.util.Optional;

public final class MaidCapabilityBridge {

    private MaidCapabilityBridge() {
    }

    public static Optional<Object> get(Entity entity) {
        return MaidCapabilityBridgeImpl.get(entity);
    }
}
