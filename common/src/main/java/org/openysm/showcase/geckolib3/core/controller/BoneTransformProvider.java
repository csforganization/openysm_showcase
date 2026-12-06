package org.openysm.showcase.geckolib3.core.controller;

import org.openysm.showcase.geckolib3.core.snapshot.BoneTopLevelSnapshot;
import org.openysm.showcase.geckolib3.core.molang.context.AnimationContext;
import org.openysm.showcase.geckolib3.core.util.TransitionVector3f;
import org.openysm.showcase.molang.runtime.ExpressionEvaluator;
import org.jetbrains.annotations.Nullable;

public interface BoneTransformProvider {
    BoneTopLevelSnapshot getBoneTarget();

    @Nullable
    TransitionVector3f getRotation(ExpressionEvaluator<AnimationContext<?>> evaluator);

    @Nullable
    TransitionVector3f getPosition(ExpressionEvaluator<AnimationContext<?>> evaluator);

    @Nullable
    TransitionVector3f getScale(ExpressionEvaluator<AnimationContext<?>> evaluator);
}