package org.openysm.showcase.client.model;

import org.openysm.showcase.client.animation.condition.ConditionManager;
import org.openysm.showcase.client.animation.condition.ArmorConditions;
import org.openysm.showcase.geckolib3.geo.render.built.GeoModel;
import org.openysm.showcase.geckolib3.core.controller.controllers.FirstPersonArmAnimationController;
import org.openysm.showcase.geckolib3.core.controller.controllers.PlayerAnimationController;
import org.openysm.showcase.geckolib3.core.builder.AnimationController;
import org.openysm.showcase.internal.compat.touhoulittlemaid.TouhouLittleMaidCompat;
import org.openysm.showcase.client.entity.CustomPlayerEntity;
import org.openysm.showcase.client.entity.PlayerGeoEntity;
import org.openysm.showcase.geckolib3.core.builder.Animation;
import org.openysm.showcase.util.data.OrderedStringMap;
import org.openysm.showcase.geckolib3.geo.LayerTypeConstants;
import org.openysm.showcase.geckolib3.core.molang.util.StringPool;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.objects.Object2ReferenceMap;
import net.minecraft.client.renderer.texture.AbstractTexture;

import java.util.List;
import java.util.function.Consumer;

public class PlayerModelBundle {

    private final GeoModel mainModel;

    private final GeoModel armModel;

    private final CrowdGeometry crowdGeometry;
    private final boolean canReduceWorldPose;

    private final Int2IntOpenHashMap dedicatedArmParts = new Int2IntOpenHashMap();
    private int animatedArmParts;
    private FirstPersonParts firstPersonParts;

    private final Object2ReferenceMap<String, Animation> mainAnimations;

    private final Object2ReferenceMap<String, Animation> armAnimations;

    private final ConditionManager conditionManager;

    private final ArmorConditions modelProcessor;

    private final Object2ReferenceMap<String, AnimationController> animationEntries;

    private final OrderedStringMap<String, ? extends AbstractTexture> textures;

    private final String defaultTextureName;

    private final AbstractTexture defaultTexture;

    private final Consumer<CustomPlayerEntity> playerControllerInstaller;

    private final Consumer<PlayerGeoEntity> armControllerInstaller;

    private final Object maidControllerInstaller;

    public PlayerModelBundle(GeoModel mainModel,
                             GeoModel armModel,
                             Object2ReferenceMap<String, Animation> mainAnimations,
                             Object2ReferenceMap<String, Animation> armAnimations,
                             List<Animation> authoredArmAnimations,
                             ConditionManager conditionManager,
                             ArmorConditions modelProcessor,
                             Object2ReferenceMap<String, AnimationController> animationEntries,
                             OrderedStringMap<String, ? extends AbstractTexture> textures,
                             String defaultTextureName, AbstractTexture defaultTexture, ModelResourceBundle modelResourceBundle) {
        this.mainModel = mainModel;
        this.armModel = armModel;
        this.crowdGeometry = new CrowdGeometry(mainModel);
        if (armModel != mainModel) indexDedicatedArmParts(authoredArmAnimations);
        this.mainAnimations = mainAnimations;
        this.armAnimations = armAnimations;
        this.canReduceWorldPose = canReduceWorldPose(mainModel, mainAnimations.values());
        this.conditionManager = conditionManager;
        this.animationEntries = animationEntries;
        this.modelProcessor = modelProcessor;
        this.textures = textures;
        this.defaultTextureName = defaultTextureName;
        this.defaultTexture = defaultTexture;
        this.playerControllerInstaller = PlayerAnimationController.buildControllers(this, modelResourceBundle);
        this.armControllerInstaller = FirstPersonArmAnimationController.buildControllers(this, modelResourceBundle);
        this.maidControllerInstaller = TouhouLittleMaidCompat.buildControllers(this, modelResourceBundle);
    }

    private static boolean canReduceWorldPose(GeoModel main, Iterable<Animation> animations) {
        var targets = new IntOpenHashSet();
        for (var bone : main.topLevelBones()) targets.add(bone.getBoneId());
        // Match the runtime's target lookup: a stock/inherited animation cannot run an absent bone's expression.
        for (Animation animation : animations) {
            for (var track : animation.boneAnimations) {
                if (targets.contains(track.boneId) && !track.canSkipEvaluation()) return false;
            }
        }
        return true;
    }

    public boolean canReduceWorldPose() {
        return this.canReduceWorldPose;
    }

    public GeoModel getMainModel() {
        return this.mainModel;
    }

    /** For the world body only; gameplay and animation always use the original model. */
    public GeoModel requestCrowdMesh() {
        return crowdGeometry.request();
    }

    public synchronized FirstPersonParts firstPersonParts() {
        if (firstPersonParts == null) firstPersonParts = new FirstPersonParts(mainModel, mainAnimations);
        return firstPersonParts;
    }

    public synchronized void freeNativeCaches() {
        crowdGeometry.close();
        if (firstPersonParts != null) firstPersonParts.freeNativeCaches();
        mainModel.freeNativeCache();
        armModel.freeNativeCache();
    }

    public GeoModel getArmModel() {
        return this.armModel;
    }

    public int getAnimatedArmParts() {
        return animatedArmParts;
    }

    public int getDedicatedArmParts(int boneId) {
        return dedicatedArmParts.get(boneId);
    }

    private void indexDedicatedArmParts(List<Animation> authoredArmAnimations) {
        var targets = new IntOpenHashSet();
        for (var animation : authoredArmAnimations) {
            for (var track : animation.boneAnimations) {
                if (!track.scaleKeyFrames.isEmpty() || !track.rotationKeyFrames.isEmpty() || !track.positionKeyFrames.isEmpty()) {
                    targets.add(StringPool.computeIfAbsent(track.boneName));
                }
            }
        }
        if (targets.isEmpty()) return;
        var baked = armModel.bakedBones();
        var bones = armModel.topLevelBones();
        int[] parts = new int[baked.size()];
        for (int step = baked.size() - 1; step >= 0; step--) {
            int index = armModel.boneAtEvaluationStep(step);
            var bone = baked.get(index);
            if ((bone.partMask == LayerTypeConstants.TYPE_LEFT || bone.partMask == LayerTypeConstants.TYPE_RIGHT)
                    && !bone.cubes.isEmpty()) parts[index] |= bone.partMask;
            if (parts[index] == 0) continue;
            int boneId = bones.get(index).getBoneId();
            if (targets.contains(boneId)) {
                dedicatedArmParts.put(boneId, parts[index]);
                animatedArmParts |= parts[index];
            }
            if (bone.parentIdx >= 0) parts[bone.parentIdx] |= parts[index];
        }
    }

    public Object2ReferenceMap<String, Animation> getMainAnimations() {
        return this.mainAnimations;
    }

    public Object2ReferenceMap<String, Animation> getArmAnimations() {
        return this.armAnimations;
    }

    public ConditionManager getConditionManager() {
        return this.conditionManager;
    }

    public ArmorConditions getModelProcessor() {
        return this.modelProcessor;
    }

    public Object2ReferenceMap<String, AnimationController> getAnimationEntries() { // 动画控制器
        return this.animationEntries;
    }

    public OrderedStringMap<String, ? extends AbstractTexture> getTextures() {
        return this.textures;
    }

    public String getDefaultTextureName() {
        return this.defaultTextureName;
    }

    public AbstractTexture getDefaultTexture() {
        return this.defaultTexture;
    }

    public Consumer<CustomPlayerEntity> getPlayerControllerInstaller() {
        return this.playerControllerInstaller;
    }

    public Consumer<PlayerGeoEntity> getArmControllerInstaller() {
        return this.armControllerInstaller;
    }

    public Object getMaidControllerInstaller() {
        return this.maidControllerInstaller;
    }
}