package org.openysm.showcase.internal.compat.optifine;

import org.openysm.showcase.internal.compat.optifine.fabric.OptiFineDetectorImpl;

public final class OptiFineDetector {

    private OptiFineDetector() {
    }

    public static boolean isOptifinePresent() {
        return OptiFineDetectorImpl.isOptifinePresent();
    }
}
