package org.openysm.showcase.internal.compat.simpleplanes;

import org.openysm.showcase.client.entity.GeckoVehicleEntity;
import org.openysm.showcase.geckolib3.core.event.predicate.AnimationEvent;
import org.openysm.showcase.internal.compat.simpleplanes.fabric.SimplePlanesCompatImpl;
import org.joml.Vector3f;

import java.util.Optional;

public final class SimplePlanesCompat {

    private SimplePlanesCompat() {
    }

    public static boolean isLoaded() {
        return SimplePlanesCompatImpl.isLoaded();
    }

    public static Optional<Vector3f> getSimplePlanesRotation(AnimationEvent<GeckoVehicleEntity> event) {
        return SimplePlanesCompatImpl.getSimplePlanesRotation(event);
    }
}
