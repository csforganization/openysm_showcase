package org.openysm.showcase.internal.compat.touhoulittlemaid;

import org.openysm.showcase.geckolib3.geo.animated.AnimatedGeoBone;
import org.openysm.showcase.geckolib3.geo.animated.AnimatedGeoModel;
import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.TouhouMaidBoneProcessorImpl;

public final class TouhouMaidBoneProcessor {

    private TouhouMaidBoneProcessor() {
    }

    public static Object createLocationBone(AnimatedGeoBone bone) {
        return TouhouMaidBoneProcessorImpl.createLocationBone(bone);
    }

    public static Object createLocationModel(AnimatedGeoModel model) {
        return TouhouMaidBoneProcessorImpl.createLocationModel(model);
    }
}
