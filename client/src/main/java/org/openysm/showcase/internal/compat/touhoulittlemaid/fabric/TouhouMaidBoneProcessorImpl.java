package org.openysm.showcase.internal.compat.touhoulittlemaid.fabric;

import org.openysm.showcase.geckolib3.geo.animated.AnimatedGeoBone;
import org.openysm.showcase.geckolib3.geo.animated.AnimatedGeoModel;
import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client.TsumugiMaidLocators;

public final class TouhouMaidBoneProcessorImpl {

    private TouhouMaidBoneProcessorImpl() {
    }

    public static Object createLocationBone(AnimatedGeoBone bone) {
        return MaidIntegration.supported() ? TsumugiMaidLocators.createBone(bone) : null;
    }

    public static Object createLocationModel(AnimatedGeoModel model) {
        return MaidIntegration.supported() ? TsumugiMaidLocators.createModel(model) : null;
    }
}
