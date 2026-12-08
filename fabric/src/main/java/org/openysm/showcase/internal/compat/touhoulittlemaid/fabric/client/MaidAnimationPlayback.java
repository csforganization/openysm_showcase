package org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client;

import it.unimi.dsi.fastutil.floats.FloatArrayList;
import it.unimi.dsi.fastutil.ints.Int2FloatOpenHashMap;
import org.openysm.showcase.client.animation.molang.MolangEventDispatcher;
import org.openysm.showcase.client.animation.molang.struct.RoamingStruct;
import org.openysm.showcase.geckolib3.core.enums.PlayState;
import org.openysm.showcase.geckolib3.core.event.predicate.AnimationEvent;
import org.openysm.showcase.geckolib3.core.molang.util.StringPool;
import org.openysm.showcase.molang.runtime.ExpressionEvaluator;
import org.openysm.showcase.publication.LookProtocol.Playback;
import org.openysm.showcase.publication.client.ShowcaseMaidClient;

import java.util.LinkedHashMap;
import java.util.Map;

/** Binds the selected action and model variables to this maid's existing animation processor. */
final class MaidAnimationPlayback {
    private final ShowcaseMaidAnimatable maid;
    private final Int2FloatOpenHashMap scalars = new Int2FloatOpenHashMap();
    private RoamingStruct roaming;
    private Playback state = Playback.EMPTY;
    private String appliedAction = "";
    private long appliedStart;
    private long nextFlush;
    private boolean handlingEvent;

    MaidAnimationPlayback(ShowcaseMaidAnimatable maid) {
        this.maid = maid;
    }

    void reset() {
        state = Playback.EMPTY;
        appliedAction = "";
        appliedStart = 0;
        nextFlush = 0;
        scalars.clear();
        roaming = new RoamingStruct(maid.getModelAssembly().getModelData().getHashId(), new Int2FloatOpenHashMap());
    }

    void bind(Playback next) {
        if (!state.values().equals(next.values())) {
            Int2FloatOpenHashMap restoredRoaming = new Int2FloatOpenHashMap();
            next.values().forEach((name, value) -> {
                if (name.startsWith("v.roaming.")) {
                    int key = StringPool.getName(name.substring(10));
                    if (key != StringPool.NONE) restoredRoaming.put(key, value.floatValue());
                } else if (name.startsWith("v.") && name.indexOf('.', 2) < 0 && !name.equals("v.roaming")) {
                    int key = StringPool.getName(name.substring(2));
                    if (key != StringPool.NONE) scalars.put(key, value.floatValue());
                }
            });
            roaming.restoreValues(restoredRoaming);
        }
        state = next;
    }

    void setup() {
        maid.getEvaluationContext().setRoamingProperties(roaming);
        maid.getEvaluationContext().applyShowcaseScalars(scalars);
    }

    void flushRoaming() {
        long now = clock();
        if (!roaming.hasPendingChanges() || now < nextFlush) return;
        var changes = roaming.consumePendingBoneData().changedVariables();
        if (!ShowcaseMaidClient.canEditCosmetics(maid)) return;
        nextFlush = now + 4;
        Map<String, Float> values = new LinkedHashMap<>();
        changes.forEach((name, value) -> {
            String key = StringPool.getString(name);
            if (values.size() < org.openysm.showcase.publication.LookProtocol.MAX_VALUES
                    && key != null && !key.isEmpty() && key.length() <= RoamingStruct.MAX_VAR_NAME_LENGTH
                    && Float.isFinite(value) && Math.abs(value) <= 1_000_000) {
                values.put("v.roaming." + key, value);
            }
        });
        if (!values.isEmpty()) ShowcaseMaidClient.sendValues(maid, values);
    }

    PlayState animate(AnimationEvent<ShowcaseMaidAnimatable> event, ExpressionEvaluator<?> evaluator) {
        String action = state.action();
        long clock = clock();
        if (action.isEmpty() || state.end() > 0 && clock >= state.end() || maid.getAnimation(action) == null) {
            appliedAction = "";
            return PlayState.STOP;
        }
        var controller = event.getController();
        if (!action.equals(appliedAction) || state.start() != appliedStart) {
            appliedAction = action;
            appliedStart = state.start();
            controller.stopTransition();
            controller.setAnimation(action);
            controller.seekPendingAnimation(Math.max(0, clock - appliedStart));
        } else {
            controller.setAnimation(action);
        }
        return PlayState.CONTINUE;
    }

    void runEvent(float[] arguments) {
        var values = maid.getAnimationExpressions(MolangEventDispatcher.SYNC);
        var assembly = maid.getModelAssembly();
        var look = ShowcaseMaidClient.peekLook(maid.getEntity());
        if (handlingEvent || values == null || assembly == null || look == null || look.assembly() != assembly) return;
        var call = MolangEventDispatcher.createExpression(values, FloatArrayList.wrap(arguments));
        maid.executeExpression(evaluator -> {
            var current = ShowcaseMaidClient.peekLook(maid.getEntity());
            if (handlingEvent || current == null || current.revision() != look.revision()
                    || current.assembly() != assembly || !current.model().equals(look.model())
                    || !(maid.getEntity() instanceof MaidRenderAttachment attached)
                    || attached.openysm_showcase$getAnimatable() != maid) return null;
            handlingEvent = true;
            try {
                return call.evalSafe(evaluator);
            } finally {
                handlingEvent = false;
            }
        }, true, false, null);
    }

    boolean handlingEvent() { return handlingEvent; }

    private long clock() {
        return maid.getEntity().level().getLevelData().getGameTime();
    }
}
