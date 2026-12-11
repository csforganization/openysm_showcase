package org.openysm.showcase.client.entity;

import org.openysm.showcase.client.ClientModelManager;
import org.openysm.showcase.audio.*;
import org.openysm.showcase.geckolib3.geo.render.built.GeoModel;
import org.openysm.showcase.client.animation.molang.MolangEventDispatcher;
import org.openysm.showcase.client.model.ModelAssembly;
import org.openysm.showcase.internal.compat.oculus.OculusCompat;
import org.openysm.showcase.client.animation.molang.PhysicsManager;
import org.openysm.showcase.client.animation.molang.MolangWatchRegistry;
import org.openysm.showcase.client.renderer.AnimationDebugOverlay;
import org.openysm.showcase.client.renderer.ModelPreviewRenderer;
import org.openysm.showcase.geckolib3.core.AnimatableEntity;
import org.openysm.showcase.geckolib3.core.event.predicate.AnimationEvent;
import org.openysm.showcase.geckolib3.core.molang.value.IValue;
import org.openysm.showcase.geckolib3.core.processor.AnimationProcessor;
import org.openysm.showcase.util.*;
import org.openysm.showcase.util.log.ChatLogger;
import org.openysm.showcase.util.log.ILogger;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.Future;

public abstract class GeoEntity<T extends Entity> extends AnimatableEntity<T> {
    private String modelId;

    private ModelAssembly modelAssembly;

    @Nullable
    private ModelAssembly transientModel;

    private ModelWrapper renderShape;

    private boolean loaded;

    private int updateTicks;

    @Nullable
    private PhysicsManager bones;

    @Nullable
    private MolangWatchRegistry boneLookup;

    @Nullable
    private List<IValue> renderLayers;

    @Nullable
    private Future<AnimationEvent<?>> modelFuture;
    private boolean reducedModelFuture;

    @Nullable
    public abstract GeoEntity.ModelWrapper buildRenderShape(ModelAssembly modelAssembly, boolean isDefault);

    public abstract GeoModel getAnimationProcessor();

    public GeoEntity(T t, boolean registerWithCache) {
        super(t);
        this.modelId = "default";
        if (registerWithCache) {
            EntityRenderCache.register(this);
        }
    }

    @Override
    public PhysicsManager getPhysicsManager() {
        if (ModelPreviewRenderer.isFirstPerson() || ModelPreviewRenderer.isExtraPlayer()) {
            return this.physicsManager;
        }
        if (this.bones == null) {
            this.bones = new PhysicsManager();
        }
        return this.bones;
    }

    @Nullable
    public List<IValue> getRenderLayers() {
        return this.renderLayers;
    }

    public void setBoneLookup(@Nullable MolangWatchRegistry watchRegistry) {
        this.boneLookup = watchRegistry;
    }

    @Override
    public void setupAnim(float seekTime, boolean isFirstPerson) {
        super.setupAnim(seekTime, isFirstPerson);
        if (this.boneLookup != null) {
            AnimationProcessor<T> processor = getEvaluationContext();
            processor.execute(evaluator -> {
                this.boneLookup.evauatePreAnimation(evaluator);
                return null;
            }, false, true, null);
            processor.execute(it -> {
                this.boneLookup.evaluatePostAnimation(it);
                return null;
            }, false, false, null);
        }
    }

    public void tickModel() {
        if (this.updateTicks < this.entity.tickCount) {
            refreshModel();
            this.updateTicks = this.entity.tickCount;
        }
    }

    public final ModelAssembly getModelAssembly() {
        return this.modelAssembly;
    }

    public final void setModelId(String str) {
        this.transientModel = null;
        this.modelId = str;
        refreshModel();
    }

    protected final void setTransientModel(String id, ModelAssembly assembly) {
        this.transientModel = assembly;
        this.modelId = id;
        refreshModel();
    }

    public final boolean hasTransientModel() {
        return activeModelOverride() != null;
    }

    @Nullable
    protected ModelAssembly activeModelOverride() {
        return this.transientModel;
    }

    protected final void refreshModel() {
        ModelAssembly assembly = activeModelOverride();
        if (assembly == null) {
            var model = this.entity instanceof LocalPlayer ? ClientModelManager.getLocalPlayerModelContext(this.modelId)
                    : ClientModelManager.getModelContext(this.modelId);
            assembly = model.orElse(null);
        }
        boolean fallback = assembly == null;
        if (fallback) assembly = ClientModelManager.getLocalModelContext();
        if (assembly != null && (this.renderShape == null || this.renderShape.isDefault != fallback
                || assembly != this.renderShape.context)) {
            this.renderShape = buildRenderShape(assembly, fallback);
        }
        if (this.renderShape != null) {
            if ((this.renderShape.context != this.modelAssembly || this.renderShape.isDefault != this.loaded) && this.renderShape.isValid()) {
                this.modelAssembly = this.renderShape.context;
                this.loaded = this.renderShape.isDefault;
                onModelLoaded(this.modelAssembly);
                initAnimationControllers(getAnimationProcessor(), this.modelAssembly.getExpressionCache().getEvents());
                return;
            }
            return;
        }
        if (this.modelAssembly != null) {
            clearModel();
        }
    }

    public final ModelWrapper getRenderShape() {
        return this.renderShape;
    }

    public void onModelLoaded(ModelAssembly modelAssembly) {
        this.renderShape.audioProvider = AudioStreamCache.getOrCreateProvider(modelAssembly);
        this.renderLayers = modelAssembly.getExpressionCache().getEvents().get(MolangEventDispatcher.DEFER);
    }

    public void clearModel() {
        this.modelAssembly = null;
        this.renderLayers = null;
        this.renderShape = null;
        this.loaded = false;
        reset();
    }

    @Override
    public void reset() {
        super.reset();
        this.bones = null;
        this.updateTicks = 0;
    }

    public void resetModel() {
        this.modelId = "default";
        this.transientModel = null;
        this.modelInitialized = false;
        clearModel();
    }

    public final String getModelId() {
        return this.modelId;
    }

    public boolean isModelReady() {
        return this.renderShape != null && !this.renderShape.isDefault && this.renderShape.isValid();
    }

    @Override
    public boolean shouldSkipAnimation(AnimationEvent<?> event) {
        return event.isFirstPerson() || OculusCompat.isPBRActive();
    }

    @Override
    @Nullable
    public final IValue resolveExpression(String str) {
        return getModelAssembly().getExpressionCache().getFunctions().get(str);
    }

    @Override
    public Optional<IAudioStreamFactory> getAudioStreamFactory(String str) {
        AudioTrackData trackData;
        if (this.renderShape.audioProvider != null && (trackData = getModelAssembly().getExpressionCache().getSoundEffects().get(str)) != null && trackData.getData() != null && trackData.getCodec() != AudioCodec.UNDEFINED) {
            IAudioStreamProvider streamProvider = this.renderShape.audioProvider;
            return Optional.of(() -> {
                return streamProvider.createAudioStream(trackData);
            });
        }
        return Optional.empty();
    }

    @Override
    public ILogger getLogger() {
        if (AnimationDebugOverlay.isDebugActive()) {
            return ChatLogger.INSTANCE;
        }
        return null;
    }

    public void submitAsyncUpdate(float partialTick) {
        submitAsyncUpdate(partialTick, false);
    }

    public final boolean canReduceWorldPose() {
        var model = getCurrentModel();
        var assembly = this.modelAssembly;
        if (model == null || assembly == null || this.boneLookup != null) return false;
        var bundle = assembly.getAnimationBundle();
        return model.getGeoModel() == bundle.getMainModel() && bundle.canReduceWorldPose();
    }

    public void submitAsyncUpdate(float partialTick, boolean requestReducedPose) {
        boolean reducedPose = requestReducedPose && canReduceWorldPose();
        this.reducedModelFuture = reducedPose;
        UnsafeUtil.getUnsafe().storeFence();
        this.modelFuture = YSMThreadPool.submitCallable(() -> {
            try {
                AnimationEvent<?> event = super.processAnimationImpl(partialTick, true, reducedPose);
                UnsafeUtil.getUnsafe().storeFence();
                return event;
            } catch (Throwable th) {
                UnsafeUtil.getUnsafe().storeFence();
                throw th;
            }
        });
    }

    @Override
    @Nullable
    public AnimationEvent<?> processAnimationImpl(float partialTick, boolean isFirstPerson) {
        RenderSystem.assertOnRenderThread();
        if (isFirstPerson && this.modelFuture != null && !this.reducedModelFuture) {
            return awaitAsyncResult();
        }
        awaitAsyncResult();
        return super.processAnimationImpl(partialTick, isFirstPerson);
    }

    /** World body only. Preview and first-person renderers retain their virtual animation path. */
    @Nullable
    public final AnimationEvent<?> processReducedWorldPose(float partialTick) {
        RenderSystem.assertOnRenderThread();
        boolean usePreparedPose = this.modelFuture != null && this.reducedModelFuture;
        var prepared = awaitAsyncResult();
        return usePreparedPose && prepared != null ? prepared
                : super.processAnimationImpl(partialTick, ModelPreviewRenderer.isFirstPersonOnRenderThread(), true);
    }

    public AnimationEvent<?> awaitAsyncResult() {
        if (this.modelFuture != null) {
            AnimationEvent<?> event = null;
            try {
                event = this.modelFuture.get();
                UnsafeUtil.getUnsafe().loadFence();
            } catch (InterruptedException e) {
            } catch (Throwable th) {
                th.printStackTrace();
            }
            this.modelFuture = null;
            return event;
        }
        return null;
    }

    public boolean supportsAsync() {
        return true;
    }

    public static class ModelWrapper {

        public final ModelAssembly context;

        public final boolean isDefault;

        @Nullable
        public IAudioStreamProvider audioProvider;

        public ModelWrapper(ModelAssembly modelAssembly, boolean isDefault) {
            this.context = modelAssembly;
            this.isDefault = isDefault;
        }

        public boolean isValid() {
            return true;
        }
    }
}