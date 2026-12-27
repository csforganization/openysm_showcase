package org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import org.jetbrains.annotations.Nullable;
import org.openysm.showcase.client.animation.IAnimationPredicate;
import org.openysm.showcase.client.animation.predicate.ArmorPredicate;
import org.openysm.showcase.client.entity.LivingAnimatable;
import org.openysm.showcase.client.event.ClientTickEvent;
import org.openysm.showcase.client.model.ModelAssembly;
import org.openysm.showcase.client.model.processor.ControllerRoots;
import org.openysm.showcase.geckolib3.core.AnimatableEntity;
import org.openysm.showcase.geckolib3.core.builder.Animation;
import org.openysm.showcase.geckolib3.core.builder.ILoopType;
import org.openysm.showcase.geckolib3.core.controller.CompositeAnimationController;
import org.openysm.showcase.geckolib3.core.controller.PredicateBasedController;
import org.openysm.showcase.geckolib3.core.enums.PlayState;
import org.openysm.showcase.geckolib3.core.event.predicate.AnimationEvent;
import org.openysm.showcase.geckolib3.core.molang.context.AnimationContext;
import org.openysm.showcase.geckolib3.core.molang.context.IContext;
import org.openysm.showcase.geckolib3.model.provider.data.EntityModelData;
import org.openysm.showcase.publication.client.ShowcaseMaidClient;
import org.openysm.showcase.publication.client.ShowcaseMaidClient.RenderLook;

import java.util.TreeSet;

/** A render-thread animatable attached to one maid or server-identified remote player. */
public final class ShowcaseMaidAnimatable extends LivingAnimatable<LivingEntity> {
    private static final IAnimationPredicate<ShowcaseMaidAnimatable> STOP = (event, evaluator) -> PlayState.STOP;
    private static final Identifier KITCHEN_SHOVEL = Identifier.fromNamespaceAndPath("kaleidoscope_cookery", "kitchen_shovel");

    private final int clockStart = ClientTickEvent.getTickCount();
    private final MaidAnimationPlayback playback = new MaidAnimationPlayback(this);
    private final MaidGait gait = new MaidGait();
    final MaidSeatSupport seatSupport = new MaidSeatSupport();
    private RenderLook look;
    private boolean begging;
    private boolean sitting;
    private boolean fishing;
    private boolean backpack;
    private String taskId = "";
    private boolean carriedByPlayer;
    private boolean hasJumpClip;
    private int previousSwingTime = -1;

    ShowcaseMaidAnimatable(LivingEntity entity) {
        super(entity, false);
    }

    boolean prepare(RenderLook next) {
        if (look == null || look.assembly() != next.assembly() || !look.model().equals(next.model())) {
            resetModel();
            look = next;
            initTransientWithTexture(next.model(), next.assembly(), next.texture());
        } else {
            if (!look.texture().equals(next.texture())) setCurrentTexture(next.texture());
            look = next;
            refreshModel();
        }
        return isModelReady() && getModelAssembly() == next.assembly()
                && next.texture().equals(getCurrentTextureName()) && getCurrentModel() != null;
    }

    void animate(LivingEntityRenderState state, @Nullable LiequanMaidRenderAccess access, float partialTick) {
        RenderSystem.assertOnRenderThread();
        playback.bind(ShowcaseMaidClient.renderedPlayback(entity, look));
        // The attachment never changes owners. Player bodies keep neutral maid-specific values.
        if (access != null) {
            begging = access.begging(state);
            sitting = access.sitting(state);
            fishing = access.fishing(state);
            backpack = access.hasBackpack(state);
            taskId = access.taskId(state);
            carriedByPlayer = access.carriedByPlayer(state);
        }

        // The entity's age and walkAnimation can stall on a non-ticking client replica.
        // Liequan extracts the rendered stride, including its interpolation fallback.
        int tick = ClientTickEvent.getTickCount() - clockStart;
        float frameTime = partialTick == 1.0f
                ? Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaPartialTick(false) : partialTick;
        EntityModelData data = new EntityModelData();
        data.isSitting = sitting || entity.isPassenger();
        gait.sample(entity, state, tick, data.isSitting || carriedByPlayer || entity.isSleeping() || entity.isDeadOrDying());
        data.isChild = entity.isBaby();
        data.rawHeadPitch = state.xRot;
        data.headPitch = -state.xRot;
        data.rawNetHeadYaw = state.yRot;
        data.netHeadYaw = -state.yRot;
        data.lerpBodyRot = state.bodyRot;
        data.lerpedAge = state.ageInTicks;
        var event = new AnimationEvent<AnimatableEntity<LivingEntity>>(this, state.walkAnimationPos,
                state.walkAnimationSpeed, tick, partialTick, frameTime,
                gait.moving(), false, data);
        var context = new AnimationContext<>(entity, this, event, data);
        context.setLogger(getLogger());
        setCustomAnimations(context, event);
    }

    @Override
    public void setupAnim(float seekTime, boolean evaluated) {
        super.setupAnim(seekTime, evaluated);
        playback.setup();
    }

    @Override
    public void afterSetupAnim(float seekTime, boolean evaluated) {
        super.afterSetupAnim(seekTime, evaluated);
        playback.flushRoaming();
    }

    public static @Nullable ShowcaseMaidAnimatable forContext(IContext<?> context) {
        return context.geoInstance() instanceof ShowcaseMaidAnimatable maid && context.entity() == maid.getEntity()
                ? maid : null;
    }

    public boolean isHandlingMaidEvent() { return playback.handlingEvent(); }
    public boolean maidBegging() { return begging; }
    public boolean maidSitting() { return sitting; }
    public boolean maidFishing() { return fishing; }
    public boolean maidHasBackpack() { return backpack; }
    public String maidTaskId() { return taskId; }
    public boolean maidMoving() { return gait.moving(); }
    public boolean maidRunning() { return gait.fast(); }
    public boolean maidJumping() { return gait.jumping(); }
    public boolean maidHasGroundGait() { return entity.onGround() || !maidJumping() && !entity.isInWater(); }
    public float maidHorizontalSpeed() { return gait.speed(); }

    public boolean playingMaidAction() {
        var state = ShowcaseMaidClient.renderedPlayback(entity, look);
        long clock = entity.level().getLevelData().getGameTime();
        return state.playing(clock) || state.held(clock);
    }

    public void executeMaidEvent(float[] arguments) {
        executeMaidEvent(arguments, true);
    }

    public void executeMaidEvent(float[] arguments, boolean capture) {
        playback.runEvent(arguments, capture);
    }

    @Override
    public boolean shouldSkipAnimation(AnimationEvent<?> event) {
        // Select the rate-limited controller update path for this synchronous renderer.
        return true;
    }

    @Override
    public TexturedModelWrapper buildRenderShape(ModelAssembly assembly, boolean isDefault) {
        return new TexturedModelWrapper(assembly, isDefault, false, true, 600);
    }

    @Override
    public void registerAnimationControllers() {
        playback.reset();
        previousSwingTime = -1;
        // ModelAssembly fills missing clips from the default rig. Don't replace the current gait
        // with that inherited jump if none of its tracks can drive this model.
        var jump = getAnimation("jump");
        hasJumpClip = jump != null && !jump.isEmpty() && (!jump.isFromPrimaryAssembly
                || jump.boneAnimations.stream().anyMatch(track -> getCurrentModel().bones().containsKey(track.boneId)));
        addParallelControllers("pre_parallel");
        addAuthoredSlots("pre_main");
        addController("main", 0.1f, (event, evaluator) -> movement(event));
        addAuthoredSlots("post_main");
        addAuthoredSlots("pre_hold");
        addController("hold_offhand", 0.1f, (event, evaluator) -> hold(event, InteractionHand.OFF_HAND));
        addController("hold_mainhand", 0.1f, (event, evaluator) -> hold(event, InteractionHand.MAIN_HAND));
        addAuthoredSlots("post_hold");
        addAuthoredSlots("pre_swing");
        addController("swing", 0, (event, evaluator) -> swing(event));
        addAuthoredSlots("post_swing");
        addAuthoredSlots("pre_use");
        addController("use", 0.1f, (event, evaluator) -> use(event));
        addAuthoredSlots("post_use");
        var armor = getModelConfig().getArmor();
        for (EquipmentSlot slot : EquipmentSlot.values()) {
            String name = "armor_" + slot.getName();
            if (hasAuthoring("maid." + name) || hasAuthoring("player." + name)
                    || slot.getType() == EquipmentSlot.Type.HUMANOID_ARMOR
                    && (getAnimation(slot.getName() + ":default") != null || armor != null && armor.hasFilter(slot))) {
                addController(name, 0, new ArmorPredicate<>(slot));
            }
        }
        addAuthoredSlots("vehicle");
        addAnimationController(new PredicateBasedController<>(this, "maid.action", 0, playback::animate));
        addParallelControllers("parallel");
    }

    private void addAuthoredSlots(String slot) {
        for (String name : authoredSlots(slot)) addController(name, 0, STOP);
    }

    private void addParallelControllers(String slot) {
        var slots = authoredSlots(slot);
        for (int i = 0; i < 8; i++) {
            var clip = getAnimation(slot + i);
            if (clip != null && !clip.isEmpty()) slots.add(slot + "_" + i);
        }
        for (String name : slots) {
            String suffix = name.substring(slot.length());
            String clip = suffix.isEmpty() ? slot : slot + suffix.substring(1);
            addController(name, 0, (event, evaluator) -> play(event, clip));
        }
    }

    private TreeSet<String> authoredSlots(String slot) {
        var names = new TreeSet<String>();
        getModelAssembly().getAnimationBundle().getAnimationEntries().keySet().forEach(key -> {
            if (key.startsWith("maid.")) addSlotName(names, slot, key.substring("maid.".length()));
            if (key.startsWith("player.")) addSlotName(names, slot, key.substring("player.".length()));
        });
        getModelAssembly().getExpressionCache().getEvents().keySet().forEach(key -> {
            if (key.startsWith("maid_ctrl_")) addSlotName(names, slot, key.substring("maid_ctrl_".length()));
            if (key.startsWith("player_ctrl_")) addSlotName(names, slot, key.substring("player_ctrl_".length()));
        });
        return names;
    }

    private static void addSlotName(TreeSet<String> names, String slot, String name) {
        if (name.equals(slot) || name.startsWith(slot + "_")) names.add(name);
    }

    private void addController(String slot, float transition, IAnimationPredicate<ShowcaseMaidAnimatable> predicate) {
        String maidKey = "maid." + slot;
        String playerKey = "player." + slot;
        String key = hasAuthoring(maidKey) ? maidKey : playerKey;
        // Resolve namespace priority first: only the chosen controller's parent can own this slot.
        if (ControllerRoots.isDeclaredChild(key, getModelAssembly().getAnimationBundle().getAnimationEntries())) return;
        addAnimationController(new CompositeAnimationController<>(this, key, transition, predicate));
    }

    private boolean hasAuthoring(String key) {
        return getAnimationEntries(key) != null || getAnimationExpressions(key.replace(".", "_ctrl_")) != null;
    }

    private PlayState movement(AnimationEvent<ShowcaseMaidAnimatable> event) {
        if (entity.isDeadOrDying()) return play(event, "death", "idle");
        if (entity.isSleeping()) return play(event, "sleep", "sit", "idle");
        if (carriedByPlayer) return play(event, "carryon:princess", "sit", "idle");
        if (event.getModelData().isSitting) return play(event, "sit", "idle");
        if (entity.isSwimming()) return play(event, "swim", "walk", "idle");
        if (entity.isFallFlying()) return play(event, "elytra_fly", "fly", "idle");
        if (maidJumping() && hasJumpClip) return IAnimationPredicate.predicate(event, "jump");
        if (event.isMoving()) {
            boolean run = gait.fast() && getAnimation("run") != null;
            String clip = run ? "run" : "walk";
            if (getAnimation(clip) != null) {
                event.getController().setPlaybackRate(gait.playbackRate(run));
                return IAnimationPredicate.predicate(event, clip);
            }
        } else if (begging) {
            return play(event, "beg", "idle");
        }
        return play(event, "idle");
    }

    private PlayState hold(AnimationEvent<ShowcaseMaidAnimatable> event, InteractionHand hand) {
        if (entity.isDeadOrDying() || entity.isSleeping()) return PlayState.STOP;
        var conditions = hand == InteractionHand.MAIN_HAND ? getModelConfig().getHoldMainhand() : getModelConfig().getHoldOffhand();
        var stack = entity.getItemInHand(hand);
        String clip = conditions.doTest(stack);
        if (hand == InteractionHand.MAIN_HAND && "cooking".equals(taskId) && "hold_mainhand:shovel".equals(clip)
                && usePlainSpatulaHold(getModelId(), BuiltInRegistries.ITEM.getKey(stack.getItem()), getAnimation(clip))) {
            // The default shovel draw hides the grip for 0.75 s, longer than a short stir.
            // Switch to its neutral track immediately, leaving the actual stack and swing intact.
            return play(event, "hold_mainhand:empty");
        }
        return play(event, clip);
    }

    static boolean usePlainSpatulaHold(String model, Identifier item, @Nullable Animation draw) {
        // Other models can inherit the default draw or supply their own under the same name.
        return "default".equals(model) && KITCHEN_SHOVEL.equals(item) && draw != null && draw.isFromPrimaryAssembly;
    }

    private PlayState swing(AnimationEvent<ShowcaseMaidAnimatable> event) {
        if (entity.isDeadOrDying() || entity.isSleeping()) {
            previousSwingTime = -1;
            return PlayState.STOP;
        }
        if (!entity.swinging) {
            previousSwingTime = -1;
            // Let the one-shot finish after the vanilla swing flag clears.
            return PlayState.CONTINUE;
        }
        if (previousSwingTime < 0 || entity.swingTime < previousSwingTime) event.getController().stopTransition();
        previousSwingTime = entity.swingTime;
        InteractionHand hand = entity.swingingArm == InteractionHand.OFF_HAND ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
        var conditions = hand == InteractionHand.MAIN_HAND ? getModelConfig().getSwingMainhand() : getModelConfig().getSwingOffhand();
        String clip = conditions.doTest(entity, hand);
        if (clip.isEmpty()) clip = hand == InteractionHand.MAIN_HAND ? "swing_hand" : "swing_offhand";
        return IAnimationPredicate.playAnimationWithValid(event, clip, ILoopType.EDefaultLoopTypes.PLAY_ONCE,
                getModelAssembly().getModelData().getFormatVersion());
    }

    private PlayState use(AnimationEvent<ShowcaseMaidAnimatable> event) {
        if (!entity.isUsingItem() || entity.isDeadOrDying() || entity.isSleeping()) return PlayState.STOP;
        InteractionHand hand = entity.getUsedItemHand();
        var conditions = hand == InteractionHand.MAIN_HAND ? getModelConfig().getUseMainhand() : getModelConfig().getUseOffhand();
        String clip = conditions.doTest(entity, hand);
        if (clip.isEmpty()) clip = hand == InteractionHand.MAIN_HAND ? "use_mainhand" : "use_offhand";
        if (getAnimation(clip) == null) return PlayState.STOP;
        if (entity.getTicksUsingItem() == 1 && getPositionTracker().markProcessed(2)) event.getController().stopTransition();
        return IAnimationPredicate.playAnimationWithValid(event, clip, ILoopType.EDefaultLoopTypes.LOOP,
                getModelAssembly().getModelData().getFormatVersion());
    }

    private PlayState play(AnimationEvent<ShowcaseMaidAnimatable> event, String... names) {
        for (String name : names) {
            if (!name.isEmpty() && getAnimation(name) != null) return IAnimationPredicate.predicate(event, name);
        }
        return PlayState.STOP;
    }
}
