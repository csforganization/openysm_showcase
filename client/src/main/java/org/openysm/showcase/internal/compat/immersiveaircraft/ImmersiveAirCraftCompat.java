package org.openysm.showcase.internal.compat.immersiveaircraft;

import org.openysm.showcase.client.entity.GeckoVehicleEntity;
import org.openysm.showcase.geckolib3.core.event.predicate.AnimationEvent;
import org.openysm.showcase.internal.compat.immersiveaircraft.fabric.ImmersiveAirCraftCompatImpl;
import org.joml.Vector3f;

import java.util.Optional;

public final class ImmersiveAirCraftCompat {

    private ImmersiveAirCraftCompat() {
    }

    public static boolean isLoaded() {
        return ImmersiveAirCraftCompatImpl.isLoaded();
    }

    public static Optional<Vector3f> getAircraftRotation(AnimationEvent<GeckoVehicleEntity> event) {
        return ImmersiveAirCraftCompatImpl.getAircraftRotation(event);
    }
}
