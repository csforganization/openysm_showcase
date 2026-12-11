package org.openysm.showcase.client.model;

import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import org.openysm.showcase.geckolib3.core.builder.Animation;
import org.openysm.showcase.geckolib3.core.builder.AnimationController;
import org.openysm.showcase.geckolib3.core.molang.value.IValue;
import org.openysm.showcase.geckolib3.geo.render.built.GeoModel;

/** Load-time check for animation tiers. Reusing a pose must not drop scripts or give behavior stale bone inputs. */
final class WorldPoseEligibility {
    private WorldPoseEligibility() {}

    static boolean canReduce(GeoModel main, Iterable<Animation> animations, Iterable<AnimationController> controllers,
                             ModelResourceBundle resources) {
        if (readsPose(resources.getFunctions().values())) return false;
        for (var event : resources.getEvents().values()) if (readsPose(event)) return false;
        for (var controller : controllers) {
            for (var state : controller.getStates().values()) {
                if (readsPose(state.getPreExpressions()) || readsPose(state.getPostExpressions())) return false;
                for (var clip : state.getAnimations()) if (readsPose(clip.getRight())) return false;
                for (var transition : state.getTransitions()) if (readsPose(transition.right())) return false;
            }
        }
        var targets = new IntOpenHashSet();
        for (var bone : main.topLevelBones()) targets.add(bone.getBoneId());
        for (var animation : animations) {
            if (readsPose(animation.blendWeight)) return false;
            for (var instruction : animation.customInstructionKeyframes) {
                for (var value : instruction.getEventData()) if (readsPose(value)) return false;
            }
            // The runtime cannot evaluate an absent bone's channel; events above are independent of that lookup.
            for (var track : animation.boneAnimations) {
                if (targets.contains(track.boneId) && !track.canSkipEvaluation()) return false;
            }
        }
        return true;
    }

    private static boolean readsPose(Iterable<IValue> values) {
        for (var value : values) if (readsPose(value)) return true;
        return false;
    }

    private static boolean readsPose(IValue value) {
        return value != null && value.readsRenderedPose();
    }
}
