package org.openysm.showcase.geckolib3.core.controller;

import org.openysm.showcase.geckolib3.core.snapshot.BoneTopLevelSnapshot;
import org.openysm.showcase.geckolib3.core.molang.context.AnimationContext;
import org.openysm.showcase.geckolib3.core.util.TransitionVector3f;
import org.openysm.showcase.molang.runtime.ExpressionEvaluator;
import org.jetbrains.annotations.Nullable;
import org.openysm.showcase.geckolib3.core.keyframe.bone.BoneKeyFrame;

import java.util.List;
import java.util.function.Predicate;

public interface BoneTransformProvider {
    BoneTopLevelSnapshot getBoneTarget();

    /** Whether a contributing scale track matches the filter on its authored keyframes. */
    default boolean hasActiveScaleTrack(Predicate<List<BoneKeyFrame>> filter) {
        return false;
    }

    @Nullable
    TransitionVector3f getRotation(ExpressionEvaluator<AnimationContext<?>> evaluator);

    @Nullable
    TransitionVector3f getPosition(ExpressionEvaluator<AnimationContext<?>> evaluator);

    @Nullable
    TransitionVector3f getScale(ExpressionEvaluator<AnimationContext<?>> evaluator);
}