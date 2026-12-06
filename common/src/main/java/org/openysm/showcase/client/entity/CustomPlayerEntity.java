package org.openysm.showcase.client.entity;

import org.openysm.showcase.publication.client.ShowcaseModels;
import org.openysm.showcase.geckolib3.core.controller.controllers.PlayerAnimationController;
import org.openysm.showcase.client.animation.molang.MolangEventDispatcher;
import org.openysm.showcase.client.model.ModelAssembly;
import org.openysm.showcase.internal.compat.oculus.OculusCompat;
import org.openysm.showcase.geckolib3.core.event.predicate.AnimationEvent;
import org.openysm.showcase.geckolib3.core.molang.value.IValue;
import org.openysm.showcase.geckolib3.core.enums.AnimationState;
import org.openysm.showcase.molang.runtime.Struct;
import org.openysm.showcase.network.NetworkHandler;
import org.openysm.showcase.network.message.C2SPlayAnimationPacket;
import it.unimi.dsi.fastutil.floats.FloatArrayList;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Player;
import org.jetbrains.annotations.Nullable;

import java.util.List;

public abstract class CustomPlayerEntity extends LivingAnimatable<Player> implements RoamingPropertyHolder {

    public final boolean isLocalPlayer;

    public boolean isModelSwitching;

    public String selectedModelId;

    public boolean isDisabled;

    private List<IValue> syncIValues;
    private long incomingActionTicks;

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
        return null;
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