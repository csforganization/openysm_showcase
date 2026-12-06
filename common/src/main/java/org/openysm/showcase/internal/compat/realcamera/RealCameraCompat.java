package org.openysm.showcase.internal.compat.realcamera;

import org.openysm.showcase.internal.compat.realcamera.fabric.RealCameraCompatImpl;

public final class RealCameraCompat {

    private RealCameraCompat() {
    }

    public static boolean isLoaded() {
        return RealCameraCompatImpl.isLoaded();
    }

    public static boolean isActive() {
        return RealCameraCompatImpl.isActive();
    }
}
