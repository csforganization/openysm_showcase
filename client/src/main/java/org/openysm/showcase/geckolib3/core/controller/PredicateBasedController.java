package org.openysm.showcase.geckolib3.core.controller;

import org.openysm.showcase.audio.PlaybackFlags;
import org.openysm.showcase.client.animation.IAnimationPredicate;
import org.openysm.showcase.geckolib3.core.AnimatableEntity;
import org.openysm.showcase.geckolib3.core.builder.ILoopType;
import org.openysm.showcase.geckolib3.core.enums.AnimationState;
import org.openysm.showcase.geckolib3.core.enums.PlayState;
import org.openysm.showcase.geckolib3.core.event.predicate.AnimationEvent;
import org.openysm.showcase.geckolib3.core.keyframe.AnimationPoint;
import org.openysm.showcase.geckolib3.core.keyframe.BoneAnimationQueue;
import org.openysm.showcase.geckolib3.core.keyframe.ConstantPoint;
import org.openysm.showcase.geckolib3.core.keyframe.TransitionPoint;
import org.openysm.showcase.geckolib3.core.molang.context.AnimationContext;
import org.openysm.showcase.geckolib3.core.molang.value.IValue;
import org.openysm.showcase.geckolib3.core.snapshot.BoneTopLevelSnapshot;
import org.openysm.showcase.geckolib3.core.util.EulerNlerpScratch;
import org.openysm.showcase.geckolib3.core.util.MathUtil;
import org.openysm.showcase.geckolib3.core.util.TransitionVector3f;
import org.openysm.showcase.geckolib3.util.IInterpolable;
import org.openysm.showcase.geckolib3.util.TicksInterpolator;
import org.openysm.showcase.molang.runtime.ExpressionEvaluator;
import it.unimi.dsi.fastutil.objects.Object2ReferenceMap;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;

import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

public class PredicateBasedController<T extends AnimatableEntity<?>> implements IAnimationController<T> {

    private final String name;

    private final IAnimationPredicate<T> predicate;

    private final AnimationControllerInstance transitionInterpolator;

    private final boolean deprecatedMode;

    private final PlaybackFlags playbackFlags;

    private final float transitionLengthTicks;

    @Nullable
    private IValue soundIValue;

    private boolean needsReset;
    private float playbackRate = 1.0f;
    private float lastClockTick = Float.NaN;
    private double playbackTickOffset;

    public PredicateBasedController(T animatable, String name, float transitionLengthTicks, IAnimationPredicate<T> predicate) {
        this(animatable, name, transitionLengthTicks, predicate, false);
    }

    @Deprecated
    public PredicateBasedController(T animatable, String name, float transitionLengthTicks, IAnimationPredicate<T> predicate, boolean deprecatedMode) {
        this.name = name;
        this.predicate = predicate;
        this.transitionInterpolator = new AnimationControllerInstance(animatable, transitionLengthTicks, true);
        this.transitionLengthTicks = transitionLengthTicks;
        this.deprecatedMode = deprecatedMode;
        this.playbackFlags = new PlaybackFlags(false);
    }

    @Override
    public void process(AnimationEvent<T> event, ExpressionEvaluator<AnimationContext<?>> evaluator, boolean isMoving) {
        event.setController(this);
        PlayState playState = handleSoundExpression(evaluator);
        if (playState == null) {
            playState = this.predicate.predicate(event, evaluator);
        }
        event.setController(null);
        float tick = event.currentTick;
        if (tick > this.lastClockTick && this.playbackRate != 1.0f) {
            this.playbackTickOffset += (tick - this.lastClockTick) * ((double) this.playbackRate - 1.0);
        }
        this.lastClockTick = tick;
        this.playbackRate = 1.0f;
        float playbackTick = (float) (tick + this.playbackTickOffset);
        if (playState == PlayState.CONTINUE) {
            this.transitionInterpolator.process(playbackTick, evaluator, isMoving);
            this.needsReset = false;
        } else if (playState == PlayState.STOP) {
            AnimationState state = this.transitionInterpolator.getAnimationState();
            if (state == AnimationState.BEGINNING_TRANSITION || state == AnimationState.RUNNING) {
                this.transitionInterpolator.beginEndingTransition(playbackTick, evaluator);
                this.transitionInterpolator.resetRequestedAnimation();
            }
            if (state == AnimationState.ENDING_TRANSITION) {
                this.transitionInterpolator.process(playbackTick, evaluator, isMoving);
            }
            this.needsReset = false;
        } else if (playState == PlayState.PAUSE) {
            this.transitionInterpolator.process(playbackTick, evaluator, false);
            this.transitionInterpolator.resetAllQueues();
            this.needsReset = true;
        }
        event.getAnimatable().setAnimationState(this.name, this.transitionInterpolator.getAnimationState());
    }

    @Nullable
    private PlayState handleSoundExpression(ExpressionEvaluator<AnimationContext<?>> expressionEvaluator) {
        if (this.soundIValue == null) {
            return null;
        }
        this.playbackFlags.setStopped(this.transitionInterpolator.isAnimationFinished());
        this.playbackFlags.setPaused(this.transitionInterpolator.isAnimationFinished());
        expressionEvaluator.entity().setPlaybackFlags(this.playbackFlags);
        expressionEvaluator.entity().setAnimationControllerContext(this.transitionInterpolator.getContext());
        expressionEvaluator.entity().setIsClientSide(true);
        int state = this.soundIValue.evalAsInt(expressionEvaluator);
        expressionEvaluator.entity().setIsClientSide(false);
        expressionEvaluator.entity().setAnimationControllerContext(null);
        expressionEvaluator.entity().setPlaybackFlags(null);
        switch (state) {
            case 2:
                return PlayState.CONTINUE;
            case 3:
                return PlayState.STOP;
            case 4:
                return PlayState.PAUSE;
            default:
                return null;
        }
    }

    @Override
    public void init(List<BoneTopLevelSnapshot> list, Object2ReferenceMap<String, List<IValue>> object2ReferenceMap) {
        resetPlaybackClock();
        this.transitionInterpolator.initBoneQueues(list);
        this.transitionInterpolator.setTransitionInterpolator(new TicksInterpolator(this.transitionLengthTicks));
        this.soundIValue = null;
        List<IValue> list2 = object2ReferenceMap.get(this.name.replace(".", "_ctrl_"));
        if (list2 != null && !list2.isEmpty()) {
            this.soundIValue = list2.get(0);
        }
    }

    @Override
    public String getName() {
        return this.name;
    }

    @Override
    public String getCurrentAnimation() {
        if (this.transitionInterpolator.getAnimationState() == AnimationState.IDLE) {
            return "Coded";
        }
        return "Coded -> " + this.transitionInterpolator.getCurrentAnimation().animationName;
    }

    @Override
    public @Nullable org.openysm.showcase.geckolib3.core.builder.Animation selectedClip() {
        return transitionInterpolator.getCurrentAnimation();
    }

    @Override
    public boolean isPosePaused() {
        return needsReset;
    }

    public void setAnimation(String animationName) {
        this.transitionInterpolator.setAnimation(animationName, null);
    }

    public void setAnimation(String animation, @Nullable ILoopType loopType) {
        this.transitionInterpolator.setAnimation(animation, loopType);
    }

    /** Changes how fast this controller's clock advances for the current predicate evaluation. */
    public void setPlaybackRate(float rate) {
        this.playbackRate = Float.isFinite(rate) && rate >= 0.0f ? rate : 1.0f;
    }

    private void resetPlaybackClock() {
        this.lastClockTick = Float.NaN;
        this.playbackTickOffset = 0.0;
        this.playbackRate = 1.0f;
    }

    public void seekPendingAnimation(long elapsedTicks, boolean terminalHold) {
        this.transitionInterpolator.seekPendingAnimation(elapsedTicks, terminalHold);
    }

    public void captureSelectedTimeline(Consumer<java.util.Map<String, Object>> sink) {
        this.transitionInterpolator.setTimelineSink(sink);
    }

    public void setTransitionLengthTicks(float ticks) {
        if (this.transitionInterpolator.getInterpolated() != ticks) {
            this.transitionInterpolator.setTransitionInterpolator(new TicksInterpolator(ticks));
        }
    }

    public void setInterpolator(IInterpolable interpolator) {
        this.transitionInterpolator.setTransitionInterpolator(interpolator);
    }

    public void evaluateExpressions(ExpressionEvaluator<AnimationContext<?>> evaluator) {
        this.transitionInterpolator.executeRenderLayers(evaluator);
    }

    @Override
    public void forEachTransform(Consumer<BoneTransformProvider> consumer) {
        if (!this.needsReset) {
            final var queues = this.transitionInterpolator.getActiveBoneAnimationQueues();
            final int size = queues.size();
            for (int i = 0; i < size; i++) {
                consumer.accept(queues.get(i).transformProviderRecord);
            }
        }
    }

    public void clearAnimation() {
        resetPlaybackClock();
        this.transitionInterpolator.cancelAnimation();
    }

    @Override
    public void reset() {
        resetPlaybackClock();
        this.transitionInterpolator.fullReset();
        this.soundIValue = null;
    }

    public void stopTransition() {
        this.transitionInterpolator.resetRequestedAnimation();
    }

    public void beginEndTransition(float currentTick, ExpressionEvaluator<AnimationContext<?>> evaluator) {
        this.transitionInterpolator.beginEndingTransition(currentTick, evaluator);
    }

    public boolean isHoldingLastFrame() {
        return this.transitionInterpolator.isHoldingLastFrame();
    }

    public boolean isPlaying() {
        return this.transitionInterpolator.isAnimationFinished();
    }

    public void markDirty() {
        this.transitionInterpolator.stopSound();
    }

    @Override
    @Deprecated
    public boolean isDeprecatedMode() {
        return this.deprecatedMode && this.transitionInterpolator.getAnimationState() == AnimationState.RUNNING;
    }

    public static final class TransformProviderRecord implements BoneTransformProvider {
        private final BoneAnimationQueue data;

        public TransformProviderRecord(BoneAnimationQueue data) {
            this.data = data;
        }

        @Override
        public BoneTopLevelSnapshot getBoneTarget() {
            return this.data.topLevelSnapshot;
        }

        // Each channel is a standalone sample; the composite controller instead accumulates minimum progress.
        final TransitionVector3f mutableVector = new TransitionVector3f(0, 0, 0);
        private final EulerNlerpScratch rotScratch = new EulerNlerpScratch();

        @Override
        public TransitionVector3f getRotation(ExpressionEvaluator<AnimationContext<?>> evaluator) {
            AnimationPoint point = this.data.rotationQueue;
            if (point == null) {
                return null;
            }
            if (point instanceof ConstantPoint) {
                mutableVector.set(point.getLerpPoint(evaluator));
                mutableVector.percentCompleted = point.getPercentCompleted();
                float blendWeight = this.data.getBlendWeight();
                if (blendWeight != 1.0f) {
                    mutableVector.mul(blendWeight);
                }
            } else if (point instanceof TransitionPoint transition) {
                Vector3f vector3fMul = transition.evaluateRaw(evaluator).mul(this.data.getBlendWeight());
                MathUtil.nlerpEulerAngles(transition.getLerpFactor(), transition.getOffsetPoint(), vector3fMul, this.data.topLevelSnapshot.bone.getInitialRotation(), vector3fMul, this.rotScratch);
                mutableVector.set(vector3fMul);
                mutableVector.percentCompleted = 0.0f;
            } else {
                mutableVector.set(point.getLerpPoint(evaluator));
                float blendWeight2 = this.data.getBlendWeight();
                if (blendWeight2 != 1.0f) {
                    mutableVector.mul(blendWeight2);
                }
                mutableVector.percentCompleted = 0.0f;
            }
            return mutableVector;
        }

        @Override
        public TransitionVector3f getPosition(ExpressionEvaluator<AnimationContext<?>> evaluator) {
            AnimationPoint point = this.data.positionQueue;
            if (point == null) {
                return null;
            }
            mutableVector.set(point.getLerpPoint(evaluator));
            float blendWeight = this.data.getBlendWeight();
            if (point instanceof ConstantPoint) {
                mutableVector.percentCompleted = point.getPercentCompleted();
            } else {
                if (point instanceof TransitionPoint) {
                    blendWeight = MathUtil.lerpValues(((TransitionPoint) point).getLerpFactor(), 1.0f, blendWeight);
                }
                mutableVector.percentCompleted = 0.0f;
            }
            if (blendWeight != 1.0f) {
                mutableVector.mul(blendWeight);
            }
            return mutableVector;
        }

        @Override
        public TransitionVector3f getScale(ExpressionEvaluator<AnimationContext<?>> evaluator) {
            AnimationPoint point = this.data.scaleQueue;
            if (point == null) {
                return null;
            }
            mutableVector.set(point.getLerpPoint(evaluator));
            float blendWeight = this.data.getBlendWeight();
            if (point instanceof ConstantPoint) {
                mutableVector.percentCompleted = point.getPercentCompleted();
            } else {
                if (point instanceof TransitionPoint) {
                    blendWeight = MathUtil.lerpValues(((TransitionPoint) point).getLerpFactor(), 1.0f, blendWeight);
                }
                mutableVector.percentCompleted = 0.0f;
            }
            if (blendWeight != 1.0f) {
                MathUtil.lerpAnglesInPlace(mutableVector, blendWeight, mutableVector);
            }
            return mutableVector;
        }

        public BoneAnimationQueue data() {
            return data;
        }

        @Override
        public boolean equals(Object obj) {
            if (obj == this) return true;
            if (obj == null || obj.getClass() != this.getClass()) return false;
            var that = (TransformProviderRecord) obj;
            return Objects.equals(this.data, that.data);
        }

        @Override
        public int hashCode() {
            return Objects.hash(data);
        }

        @Override
        public String toString() {
            return "TransformProviderRecord[" +
                    "data=" + data + ']';
        }

    }
}