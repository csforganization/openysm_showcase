package org.openysm.showcase.client.animation.predicate;

import org.openysm.showcase.client.animation.IAnimationPredicate;
import org.openysm.showcase.geckolib3.core.AnimatableEntity;
import org.openysm.showcase.geckolib3.core.event.predicate.AnimationEvent;
import org.openysm.showcase.geckolib3.core.enums.PlayState;
import org.openysm.showcase.molang.runtime.ExpressionEvaluator;

public class NamedAnimationPredicate<T extends AnimatableEntity<?>> implements IAnimationPredicate<T> {

    private final String animationName;

    public NamedAnimationPredicate(String animationName) {
        this.animationName = animationName;
    }

    @Override
    public PlayState predicate(AnimationEvent<T> event, ExpressionEvaluator<?> evaluator) {
        return IAnimationPredicate.playLoopAnimation(event, this.animationName);
    }
}