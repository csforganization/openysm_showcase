package org.openysm.showcase.client.entity;

import org.openysm.showcase.publication.client.ShowcaseModels;
import org.openysm.showcase.geckolib3.core.controller.controllers.PlayerAnimationController;
import org.openysm.showcase.client.animation.molang.MolangEventDispatcher;
import org.openysm.showcase.client.model.ModelAssembly;
import org.openysm.showcase.internal.compat.oculus.OculusCompat;
import org.openysm.showcase.geckolib3.core.event.predicate.AnimationEvent;
import org.openysm.showcase.geckolib3.core.molang.value.IValue;
import org.openysm.showcase.geckolib3.core.enums.AnimationState;
import org.openysm.showcase.geckolib3.core.molang.util.StringPool;
import org.openysm.showcase.molang.runtime.Int2FloatOpenHashMapStruct;
import org.openysm.showcase.molang.runtime.Struct;
import org.openysm.showcase.network.NetworkHandler;
import org.openysm.showcase.network.message.C2SPlayAnimationPacket;
import it.unimi.dsi.fastutil.floats.FloatArrayList;
import it.unimi.dsi.fastutil.ints.Int2FloatMap;
import it.unimi.dsi.fastutil.ints.Int2FloatMaps;
import it.unimi.dsi.fastutil.ints.Int2FloatOpenHashMap;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Player;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;

public abstract class CustomPlayerEntity extends LivingAnimatable<Player> implements RoamingPropertyHolder {

    public final boolean isLocalPlayer;

    public boolean isModelSwitching;

    public String selectedModelId;

    public boolean isDisabled;

    private List<IValue> syncIValues;
    private long incomingActionTicks;
    private Struct showcaseValues;
    private Int2FloatMap showcaseScalars = Int2FloatMaps.EMPTY_MAP;

    public CustomPlayerEntity(Player player, boolean isLocalPlayer, boolean isActive) {
        super(player, isActive);
        this.isModelSwitching = false;
        this.selectedModelId = "idle";
        this.isDisabled = false;
        this.syncIValues = null;
        this.isLocalPlayer = isLocalPlayer;
        if (player instanceof LocalPlayer) {
            markModelInitialized();
        }
    }

    @Override
    public void registerAnimationControllers() {
        getModelAssembly().getAnimationBundle().getPlayerControllerInstaller().accept(this);
    }

    @Override
    public void resetModel() {
        super.resetModel();
        this.syncIValues = null;
    }

    @Override
    public void reset() {
        super.reset();
        this.isModelSwitching = false;
        this.selectedModelId = "idle";
        this.isDisabled = false;
    }

    @Override
    public boolean shouldSkipAnimation(AnimationEvent<?> event) {
        return event.isFirstPerson() || (!this.isLocalPlayer && OculusCompat.isPBRActive());
    }

    @Override
    @Nullable
    public Struct getServerVarContainer() {
        return this.showcaseValues;
    }

    /** Applies server-validated cosmetic numbers without invoking a model event. */
    public final void setShowcaseValues(Map<String, Float> values) {
        if (values.isEmpty()) {
            this.showcaseValues = null;
            this.showcaseScalars = Int2FloatMaps.EMPTY_MAP;
            return;
        }
        var roaming = new Int2FloatOpenHashMap(values.size());
        var scalars = new Int2FloatOpenHashMap(values.size());
        values.forEach((name, value) -> {
            if (name.startsWith("v.roaming.") && name.length() > 10) {
                int key = StringPool.getName(name.substring(10));
                if (key != StringPool.NONE) roaming.put(key, value.floatValue());
            } else if (name.startsWith("v.") && name.length() > 2 && name.indexOf('.', 2) < 0 && !name.equals("v.roaming")) {
                int key = StringPool.getName(name.substring(2));
                if (key != StringPool.NONE) scalars.put(key, value.floatValue());
            }
        });
        this.showcaseValues = showcaseRoaming(roaming);
        this.showcaseScalars = scalars;
    }

    protected Struct showcaseRoaming(Int2FloatOpenHashMap values) {
        return new Int2FloatOpenHashMapStruct(values);
    }

    public boolean isLocalPlayerModel() {
        return this.isLocalPlayer;
    }

    @Override
    public void onModelLoaded(ModelAssembly context) {
        super.onModelLoaded(context);
        this.syncIValues = context.getExpressionCache().getEvents().get(MolangEventDispatcher.SYNC);
    }

    public void requestModelSwitch(String str) {
        requestModelSwitch(str, 0);
    }

    public void requestModelSwitch(String str, long elapsedTicks) {
        this.incomingActionTicks = Math.max(0, elapsedTicks);
        if (getModelAssembly() != null && getAnimation(str) != null) {
            this.selectedModelId = str;
            this.isModelSwitching = true;
            this.isDisabled = true;
            return;
        }
        this.isModelSwitching = false;
    }

    public void enableModel() {
        this.isDisabled = false;
    }

    public boolean isModelSwitching() {
        return this.isModelSwitching;
    }

    public boolean isDisabledState() {
        return this.isDisabled;
    }

    public String getSelectedModelId() {
        return this.selectedModelId;
    }

    public void clearModelSwitch() {
        this.isModelSwitching = false;
        this.incomingActionTicks = 0;
    }

    public long takeInitialActionTicks() {
        long elapsed = this.incomingActionTicks;
        this.incomingActionTicks = 0;
        return elapsed;
    }

    @Override
    public void setupAnim(float seekTime, boolean isFirstPerson) {
        super.setupAnim(seekTime, isFirstPerson);
        getEvaluationContext().setRoamingProperties(getServerVarContainer());
        if (!this.showcaseScalars.isEmpty()) getEvaluationContext().applyShowcaseScalars(this.showcaseScalars);
    }

    @Override
    public void afterSetupAnim(float seekTime, boolean isFirstPerson) {
        super.afterSetupAnim(seekTime, isFirstPerson);
        if (this.isLocalPlayer && isFirstPerson && isModelSwitching() && getAnimationState(PlayerAnimationController.CAP_CONTROLLER_KEY) == AnimationState.IDLE) {
            clearModelSwitch();
            if (!ShowcaseModels.playSelectedAction("") && NetworkHandler.isClientConnected()) {
                NetworkHandler.sendToServer(C2SPlayAnimationPacket.createDefault());
            }
        }
    }

    public void executeAnimationExpression(FloatArrayList floatArrayList) {
        if (this.syncIValues != null) {
            executeExpression(MolangEventDispatcher.createExpression(this.syncIValues, floatArrayList), true, false, null);
        }
    }
}