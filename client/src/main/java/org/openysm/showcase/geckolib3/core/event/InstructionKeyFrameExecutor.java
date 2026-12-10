package org.openysm.showcase.geckolib3.core.event;

import org.openysm.showcase.geckolib3.core.keyframe.event.EventKeyFrame;
import org.openysm.showcase.geckolib3.core.molang.value.IValue;
import org.openysm.showcase.geckolib3.core.molang.context.AnimationContext;
import org.openysm.showcase.molang.runtime.ExpressionEvaluator;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.openysm.showcase.client.animation.molang.ShowcaseStateValues;

public class InstructionKeyFrameExecutor {

    private final List<EventKeyFrame<IValue[]>> list;

    private int nextIndex = 0;

    private final Consumer<Map<String, Object>> stateSink;

    public InstructionKeyFrameExecutor(List<EventKeyFrame<IValue[]>> list) {
        this(list, null);
    }

    public InstructionKeyFrameExecutor(List<EventKeyFrame<IValue[]>> list, Consumer<Map<String, Object>> stateSink) {
        this.list = list;
        this.stateSink = stateSink;
    }

    private void evalValues(ExpressionEvaluator<AnimationContext<?>> evaluator, IValue[] values, boolean isClientSide) {
        if (stateSink != null && isClientSide) {
            ShowcaseStateValues.evaluate(evaluator, () -> {
                for (IValue value : values) value.evalSafe(evaluator);
                return null;
            }, stateSink);
        } else {
            for (IValue value : values) value.evalSafe(evaluator);
        }
    }

    public void executeTo(ExpressionEvaluator<AnimationContext<?>> evaluator, float currentTick, boolean isClientSide) {
        evaluator.entity().setIsClientSide(isClientSide);
        while (!reachEnd()) {
            EventKeyFrame<IValue[]> keyFrame = this.list.get(this.nextIndex);
            if (keyFrame.getStartTick() > currentTick) {
                break;
            }
            evalValues(evaluator, keyFrame.getEventData(), isClientSide);
            this.nextIndex++;
        }
        evaluator.entity().setIsClientSide(false);
    }

    public void executeRemaining(ExpressionEvaluator<AnimationContext<?>> evaluator, boolean isClientSide) {
        evaluator.entity().setIsClientSide(isClientSide);
        for (int i = this.nextIndex; i < this.list.size(); i++) {
            evalValues(evaluator, this.list.get(i).getEventData(), isClientSide);
        }
        evaluator.entity().setIsClientSide(false);
        this.nextIndex = this.list.size();
    }

    public void skipThrough(float tick) {
        while (!reachEnd() && this.list.get(this.nextIndex).getStartTick() <= tick) this.nextIndex++;
    }

    public boolean reachEnd() {
        return this.nextIndex >= this.list.size();
    }

    public void reset() {
        this.nextIndex = 0;
    }
}