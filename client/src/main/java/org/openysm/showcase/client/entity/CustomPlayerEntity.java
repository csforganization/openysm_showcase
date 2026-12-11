package org.openysm.showcase.client.entity;

import org.openysm.showcase.publication.client.ShowcaseModels;
import org.openysm.showcase.client.animation.molang.ShowcaseStateValues;
import org.openysm.showcase.publication.LookProtocol.Playback;
import org.openysm.showcase.geckolib3.core.controller.controllers.PlayerAnimationController;
import org.openysm.showcase.geckolib3.core.controller.PredicateBasedController;
import org.openysm.showcase.client.animation.molang.MolangEventDispatcher;
import org.openysm.showcase.client.model.ModelAssembly;
import org.openysm.showcase.client.event.PlayerSkinTextureManager;
import net.minecraft.resources.Identifier;
import org.openysm.showcase.internal.compat.oculus.OculusCompat;
import org.openysm.showcase.geckolib3.core.event.predicate.AnimationEvent;
import org.openysm.showcase.geckolib3.core.molang.value.IValue;
import org.openysm.showcase.geckolib3.core.enums.AnimationState;
import org.openysm.showcase.molang.runtime.Int2FloatOpenHashMapStruct;
import org.openysm.showcase.molang.runtime.Struct;
import org.openysm.showcase.internal.api.network.fabric.client.YSMChannelClientImpl;
import org.openysm.showcase.network.message.C2SPlayAnimationPacket;
import it.unimi.dsi.fastutil.floats.FloatArrayList;
import it.unimi.dsi.fastutil.ints.Int2FloatOpenHashMap;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.function.Consumer;

public abstract class CustomPlayerEntity extends LivingAnimatable<Player> implements RoamingPropertyHolder {

    public final boolean isLocalPlayer;

    public boolean isModelSwitching;

    public String selectedModelId;

    public boolean isDisabled;

    private List<IValue> syncIValues;
    private Playback incomingAction;
    private Consumer<Map<String, Object>> timelineSink;
    private boolean showcaseAction;
    private long showcaseGeneration;
    private PredicateBasedController<CustomPlayerEntity> selectedController;
    private volatile boolean selectedHoldComplete;
    private Struct showcaseValues;
    private Map<String, ?> appliedShowcaseValues = Map.of();
    private final Map<Integer, Object> pendingShowcaseValues = new LinkedHashMap<>();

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
    public @NotNull Identifier getTextureLocation() {
        if (isModelReady()) {
            Identifier skin = PlayerSkinTextureManager.resolve(getModelId(), entity);
            if (skin != null) return skin;
        }
        return super.getTextureLocation();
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
        clearModelSwitch();
        this.selectedModelId = "idle";
        this.showcaseGeneration++;
        this.showcaseValues = null;
        this.appliedShowcaseValues = Map.of();
        this.pendingShowcaseValues.clear();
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

    /** Installs model-scoped snapshot changes without running model expressions. */
    public final void setShowcaseValues(Map<String, ?> values) {
        var changes = ShowcaseStateValues.changed(this.appliedShowcaseValues, values);
        if (!changes.flat().isEmpty() || !changes.roaming().isEmpty()) invalidateLodPose();
        this.appliedShowcaseValues = values;
        this.pendingShowcaseValues.putAll(changes.flat());
        if (isLocalPlayerModel()) {
            if (!changes.roaming().isEmpty()) this.showcaseValues = showcaseRoaming(changes.roaming());
        } else {
            this.showcaseValues = values.isEmpty() ? null : showcaseRoaming(ShowcaseStateValues.changed(Map.of(), values).roaming());
        }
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
        requestSelectedAction(str, null, false, null);
    }

    public void requestShowcaseAction(Playback action, Consumer<Map<String, Object>> sink) {
        requestSelectedAction(action.action(), action, true, sink);
    }

    private void requestSelectedAction(String name, Playback incoming, boolean showcase,
                                       Consumer<Map<String, Object>> sink) {
        clearModelSwitch();
        if (getModelAssembly() == null || getAnimation(name) == null) return;
        this.selectedModelId = name;
        this.incomingAction = incoming;
        this.timelineSink = sink;
        this.showcaseAction = showcase;
        invalidateLodPose();
        this.isModelSwitching = true;
        this.isDisabled = true;
    }

    public Playback takeIncomingAction() {
        Playback incoming = this.incomingAction;
        this.incomingAction = null;
        return incoming;
    }

    public Consumer<Map<String, Object>> selectedTimelineSink() { return this.timelineSink; }

    public boolean selectedHoldComplete() { return this.selectedHoldComplete; }

    public long showcaseGeneration() { return this.showcaseGeneration; }

    public void setSelectedController(PredicateBasedController<CustomPlayerEntity> controller) {
        this.selectedController = controller;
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
        if (this.isModelSwitching) invalidateLodPose();
        this.isModelSwitching = false;
        this.isDisabled = false;
        this.incomingAction = null;
        this.timelineSink = null;
        this.showcaseAction = false;
        this.selectedController = null;
        this.selectedHoldComplete = false;
    }

    @Override
    public void setupAnim(float seekTime, boolean isFirstPerson) {
        super.setupAnim(seekTime, isFirstPerson);
        getEvaluationContext().setRoamingProperties(getServerVarContainer());
        if (!this.pendingShowcaseValues.isEmpty()) {
            getEvaluationContext().applyShowcaseValues(this.pendingShowcaseValues);
            this.pendingShowcaseValues.clear();
        }
    }

    @Override
    public void afterSetupAnim(float seekTime, boolean isFirstPerson) {
        super.afterSetupAnim(seekTime, isFirstPerson);
        this.selectedHoldComplete = this.selectedController != null && this.selectedController.isHoldingLastFrame();
        if (getAnimationState(PlayerAnimationController.CAP_CONTROLLER_KEY) == AnimationState.IDLE
                && isModelSwitching() && !isDisabledState() && (this.showcaseAction || this.isLocalPlayer && isFirstPerson)) {
            boolean sendLegacyClear = !this.showcaseAction;
            clearModelSwitch();
            if (sendLegacyClear && !ShowcaseModels.playSelectedAction("") && YSMChannelClientImpl.isClientConnected()) {
                YSMChannelClientImpl.sendToServer(C2SPlayAnimationPacket.createDefault());
            }
        }
    }

    public void executeAnimationExpression(FloatArrayList floatArrayList) {
        ShowcaseModels.executePlayerEvent(this, floatArrayList);
    }

    public IValue selectedSyncExpression(FloatArrayList arguments) {
        return this.syncIValues == null ? null : MolangEventDispatcher.createExpression(this.syncIValues, arguments);
    }
}