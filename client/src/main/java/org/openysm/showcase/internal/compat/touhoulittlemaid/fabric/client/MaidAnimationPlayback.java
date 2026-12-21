package org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client;

import it.unimi.dsi.fastutil.floats.FloatArrayList;
import it.unimi.dsi.fastutil.ints.Int2FloatOpenHashMap;
import org.openysm.showcase.client.animation.molang.MolangEventDispatcher;
import org.openysm.showcase.client.animation.molang.ShowcaseStateValues;
import org.openysm.showcase.client.model.ModelAssembly;
import net.minecraft.client.Minecraft;
import org.openysm.showcase.client.animation.molang.struct.RoamingStruct;
import org.openysm.showcase.geckolib3.core.enums.PlayState;
import org.openysm.showcase.geckolib3.core.event.predicate.AnimationEvent;
import org.openysm.showcase.molang.runtime.ExpressionEvaluator;
import org.openysm.showcase.molang.runtime.Struct;
import org.openysm.showcase.publication.LookProtocol;
import org.openysm.showcase.publication.LookProtocol.Playback;
import org.openysm.showcase.geckolib3.core.molang.util.StringPool;
import org.openysm.showcase.publication.client.ShowcaseMaidClient;

import java.util.LinkedHashMap;
import java.util.Map;

/** Binds the selected action and model variables to this maid's existing animation processor. */
final class MaidAnimationPlayback {
    private final ShowcaseMaidAnimatable maid;
    private final Map<Integer, Object> pendingValues = new LinkedHashMap<>();
    private Struct roaming;
    private Playback state = Playback.EMPTY;
    private String appliedAction = "";
    private long appliedStart;
    private boolean appliedHold;
    private long nextFlush;
    private boolean handlingEvent;

    MaidAnimationPlayback(ShowcaseMaidAnimatable maid) {
        this.maid = maid;
    }

    void reset() {
        state = Playback.EMPTY;
        appliedAction = "";
        appliedStart = 0;
        appliedHold = false;
        nextFlush = 0;
        pendingValues.clear();
        roaming = maid.getModelId().startsWith("showcase:") ? new ShowcaseStateValues.InstanceRoaming()
                : new RoamingStruct(maid.getModelAssembly().getModelData().getHashId(), new Int2FloatOpenHashMap());
    }

    void bind(Playback next) {
        if (state == next) return;
        if (!state.values().equals(next.values())) {
            var changes = ShowcaseStateValues.changed(state.values(), next.values());
            if (roaming instanceof ShowcaseStateValues.InstanceRoaming instance) {
                ShowcaseStateValues.updateRoaming(instance, state.values(), next.values(), changes.roaming());
            } else ((RoamingStruct) roaming).restoreValues(changes.roaming());
            pendingValues.putAll(changes.flat());
        }
        state = next;
    }

    void setup() {
        maid.getEvaluationContext().setRoamingProperties(roaming);
        if (!pendingValues.isEmpty()) {
            maid.getEvaluationContext().applyShowcaseValues(pendingValues);
            pendingValues.clear();
        }
    }

    void flushRoaming() {
        if (!(this.roaming instanceof RoamingStruct roaming)) return;
        long now = clock();
        if (!roaming.hasPendingChanges() || now < nextFlush) return;
        var changes = roaming.consumePendingBoneData().changedVariables();
        if (!ShowcaseMaidClient.canEditCosmetics(maid)) return;
        nextFlush = now + 4;
        var values = new LinkedHashMap<String, Object>();
        changes.forEach((name, value) -> {
            String field = StringPool.getString(name);
            String key = "v.roaming." + field;
            if (field != null && values.size() < LookProtocol.MAX_VALUES && LookProtocol.validStateValue(key, value)) {
                values.put(key, value);
            }
        });
        if (!values.isEmpty()) ShowcaseMaidClient.sendValues(maid, values, false);
    }

    PlayState animate(AnimationEvent<ShowcaseMaidAnimatable> event, ExpressionEvaluator<?> evaluator) {
        String action = state.action();
        long clock = clock();
        if (action.isEmpty() || maid.getAnimation(action) == null) {
            appliedAction = "";
            return PlayState.STOP;
        }
        var controller = event.getController();
        if (!action.equals(appliedAction) || state.start() != appliedStart || state.hold() != appliedHold) {
            if (!ShowcaseStateValues.canStartSelected(state, clock)) return PlayState.STOP;
            appliedAction = action;
            appliedStart = state.start();
            appliedHold = state.hold();
            var look = ShowcaseMaidClient.peekLook(maid.getEntity());
            controller.captureSelectedTimeline(ShowcaseMaidClient.canEditCosmetics(maid) && look != null
                    ? changed -> publish(look, changed) : null);
            controller.stopTransition();
            controller.setAnimation(action);
            long seek = ShowcaseStateValues.selectedSeek(state, clock);
            if (seek >= 0) controller.seekPendingAnimation(seek, state.held(clock));
        } else {
            controller.setAnimation(action);
        }
        return PlayState.CONTINUE;
    }

    void runEvent(float[] arguments) { runEvent(arguments, true); }

    void runEvent(float[] arguments, boolean capture) {
        var values = maid.getAnimationExpressions(MolangEventDispatcher.SYNC);
        var assembly = maid.getModelAssembly();
        var look = ShowcaseMaidClient.peekLook(maid.getEntity());
        if (handlingEvent || values == null || assembly == null || look == null || look.assembly() != assembly) return;
        var call = MolangEventDispatcher.createExpression(values, FloatArrayList.wrap(arguments));
        maid.executeExpression(evaluator -> {
            if (handlingEvent || !matches(look, assembly)) return null;
            handlingEvent = true;
            try {
                return ShowcaseStateValues.evaluate(evaluator, () -> call.evalSafe(evaluator),
                        capture && ShowcaseMaidClient.canEditCosmetics(maid) ? changed -> publish(look, changed) : null);
            } finally {
                handlingEvent = false;
            }
        }, true, false, null);
    }

    private void publish(ShowcaseMaidClient.RenderLook look, Map<String, Object> writes) {
        Minecraft.getInstance().execute(() -> {
            if (matches(look, look.assembly())) ShowcaseMaidClient.sendValues(maid, writes, false);
        });
    }

    private boolean matches(ShowcaseMaidClient.RenderLook look, ModelAssembly assembly) {
        var current = ShowcaseMaidClient.peekLook(maid.getEntity());
        return current != null && current.revision() == look.revision() && current.assembly() == assembly
                && current.model().equals(look.model()) && maid.getModelAssembly() == assembly
                && maid.getEntity() instanceof MaidRenderAttachment attached && attached.openysm_showcase$getAnimatable() == maid;
    }

    boolean handlingEvent() { return handlingEvent; }

    private long clock() {
        return maid.getEntity().level().getLevelData().getGameTime();
    }
}
