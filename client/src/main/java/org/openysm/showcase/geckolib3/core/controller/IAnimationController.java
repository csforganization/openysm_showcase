package org.openysm.showcase.geckolib3.core.controller;

import org.jetbrains.annotations.Nullable;
import org.openysm.showcase.geckolib3.core.AnimatableEntity;
import org.openysm.showcase.geckolib3.core.builder.Animation;
import org.openysm.showcase.geckolib3.core.event.predicate.AnimationEvent;
import org.openysm.showcase.geckolib3.core.molang.value.IValue;
import org.openysm.showcase.geckolib3.core.snapshot.BoneTopLevelSnapshot;
import org.openysm.showcase.geckolib3.core.molang.context.AnimationContext;
import org.openysm.showcase.molang.runtime.ExpressionEvaluator;
import it.unimi.dsi.fastutil.objects.Object2ReferenceMap;

import java.util.List;
import java.util.function.Consumer;

public interface IAnimationController<T extends AnimatableEntity<?>> {
    String getName();

    String getCurrentAnimation();

    /** The unambiguous clip selected by this controller, not its HUD label. */
    default @Nullable Animation selectedClip() { return null; }

    /** Visits clips selected by the current controller state and its active conditions. */
    default void forEachSelectedClip(Consumer<Animation> consumer) {
        var clip = selectedClip();
        if (clip != null) consumer.accept(clip);
    }

    /** The selected clip remains valid, but supplies no transforms in this pose. */
    default boolean isPosePaused() { return false; }

    void init(List<BoneTopLevelSnapshot> list, Object2ReferenceMap<String, List<IValue>> object2ReferenceMap);

    void process(AnimationEvent<T> event, ExpressionEvaluator<AnimationContext<?>> evaluator, boolean z);

    void forEachTransform(Consumer<BoneTransformProvider> consumer);

    void reset();

    @Deprecated
    default boolean isDeprecatedMode() {
        return false;
    }
}