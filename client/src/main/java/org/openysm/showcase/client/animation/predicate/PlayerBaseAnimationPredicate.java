package org.openysm.showcase.client.animation.predicate;

import org.openysm.showcase.client.animation.IAnimationPredicate;
import org.openysm.showcase.client.animation.molang.ShowcaseStateValues;
import org.openysm.showcase.client.entity.CustomPlayerEntity;
import org.openysm.showcase.geckolib3.core.event.predicate.AnimationEvent;
import org.openysm.showcase.geckolib3.core.enums.PlayState;
import org.openysm.showcase.client.entity.IPreviewAnimatable;
import org.openysm.showcase.molang.runtime.ExpressionEvaluator;

public class PlayerBaseAnimationPredicate implements IAnimationPredicate<CustomPlayerEntity> {
    @Override
    public PlayState predicate(AnimationEvent<CustomPlayerEntity> event, ExpressionEvaluator<?> evaluator) {
        CustomPlayerEntity playerEntity = event.getAnimatable();
        if (playerEntity instanceof IPreviewAnimatable previewAnimatable) {
            if (previewAnimatable.getAnimationStateMachine().hasAnimation()) {
                return IAnimationPredicate.playLoopAnimation(event, previewAnimatable.getAnimationStateMachine().getCurrentAnimation());
            }
            return PlayState.STOP;
        }
        if (playerEntity.isModelSwitching()) {
            var controller = event.getController();
            if (playerEntity.isDisabledState()) {
                playerEntity.enableModel();
                playerEntity.setSelectedController(controller);
                controller.stopTransition();
                controller.captureSelectedTimeline(playerEntity.selectedTimelineSink());
                controller.setAnimation(playerEntity.getSelectedModelId());
                var incoming = playerEntity.takeIncomingAction();
                if (incoming != null) {
                    long clock = playerEntity.getEntity().level().getLevelData().getGameTime();
                    long seek = ShowcaseStateValues.selectedSeek(incoming, clock);
                    if (seek >= 0) controller.seekPendingAnimation(seek, incoming.held(clock));
                }
                return PlayState.CONTINUE;
            }
            return IAnimationPredicate.predicate(event, playerEntity.getSelectedModelId());
        }
        return PlayState.STOP;
    }
}