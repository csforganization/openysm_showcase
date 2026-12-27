package org.openysm.showcase.client.animation.molang;

import org.openysm.showcase.capability.PlayerCapability;
import org.openysm.showcase.client.entity.PlayerEntityFrameState;
import org.openysm.showcase.client.animation.Priority;
import org.openysm.showcase.internal.compat.immersivemelodies.ImmersiveMelodiesCompat;
import org.openysm.showcase.internal.compat.ironsspellbooks.SpellbooksCompat;
import org.openysm.showcase.geckolib3.core.controller.controllers.PlayerAnimationController;
import org.openysm.showcase.client.animation.molang.functions.ctrl.*;
import org.openysm.showcase.internal.compat.sbackpack.SBackpackCompat;
import org.openysm.showcase.client.entity.CustomPlayerEntity;
import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client.ShowcaseMaidAnimatable;
import org.openysm.showcase.client.animation.molang.functions.ctrl.HandRenderFunction;
import org.openysm.showcase.internal.compat.gun.tacz.TacCompat;
import org.openysm.showcase.internal.compat.bettercombat.BetterCombatCompat;
import org.openysm.showcase.internal.compat.carryon.CarryOnCompat;
import org.openysm.showcase.internal.compat.parcool.ParcoolCompat;
import org.openysm.showcase.internal.compat.slashblade.SlashBladeCompat;
import org.openysm.showcase.internal.compat.swem.SWEMCompat;
import org.openysm.showcase.geckolib3.core.AnimatableEntity;
import org.openysm.showcase.geckolib3.core.enums.AnimationState;
import org.openysm.showcase.geckolib3.core.molang.binding.ContextBinding;
import org.openysm.showcase.geckolib3.core.molang.context.IContext;
import org.openysm.showcase.geckolib3.core.molang.util.StringPool;
import org.openysm.showcase.client.entity.IPreviewAnimatable;
import org.openysm.showcase.geckolib3.core.EntityFrameStateTracker;
import org.openysm.showcase.util.data.LazySupplier;
import org.openysm.showcase.internal.compat.create.CreateCompat;
import it.unimi.dsi.fastutil.objects.ReferenceArrayList;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;

import java.util.function.Predicate;

public class CtrlBinding extends ContextBinding {

    public static final LazySupplier<CtrlBinding> INSTANCE = new LazySupplier<>(CtrlBinding::new);

    private static ReferenceArrayList<AnimationStatePredicate>[] data;

    private CtrlBinding() {
        registerLivingEntityState("death", Priority.HIGHEST, LivingEntity::isDeadOrDying);
        registerLivingEntityState("riptide", Priority.HIGHEST, LivingEntity::isAutoSpinAttack);
        registerLivingEntityState("sleep", Priority.HIGHEST, entity -> entity.getPose() == Pose.SLEEPING);
        registerLivingEntityState("swim", Priority.HIGHEST, Entity::isSwimming);
        registerState("climb", Priority.HIGHEST, ctx -> ctx.entity().getPose() == Pose.SWIMMING && hasStride(ctx));
        registerLivingEntityState("climbing", Priority.HIGHEST, entity -> entity.getPose() == Pose.SWIMMING);
        registerLivingEntityState("ladder_up", Priority.HIGHEST, entity -> entity.onClimbable() && getVerticalVelocity(entity) > 0.0f);
        registerLivingEntityState("ladder_stillness", Priority.HIGHEST, entity -> entity.onClimbable() && getVerticalVelocity(entity) == 0.0f);
        registerLivingEntityState("ladder_down", Priority.HIGHEST, entity -> entity.onClimbable() && getVerticalVelocity(entity) < 0.0f);
        registerState("fly", Priority.HIGH, CtrlBinding::isFlying);
        registerLivingEntityState("elytra_fly", Priority.HIGH, entity -> entity.getPose() == Pose.FALL_FLYING && entity.isFallFlying());
        registerLivingEntityState("swim_stand", Priority.NORMAL, entity -> entity.isInWater() && !entity.onGround());
        registerLivingEntityState("attacked", Priority.NORMAL, entity -> entity.hurtTime > 0);
        registerState("jump", Priority.NORMAL, ctx -> !hasGroundGait(ctx) && !ctx.entity().isInWater());
        registerState("sneak", Priority.NORMAL, ctx -> PlayerEntityFrameState.onGround(ctx) && ctx.entity().getPose() == Pose.CROUCHING && hasStride(ctx));
        registerState("sneaking", Priority.NORMAL, ctx -> PlayerEntityFrameState.onGround(ctx) && ctx.entity().getPose() == Pose.CROUCHING);
        registerState("run", Priority.LOWEST, ctx -> hasGroundGait(ctx) && isRunning(ctx));
        registerState("walk", Priority.LOWEST, ctx -> hasGroundGait(ctx) && isWalking(ctx));
        registerLivingEntityState("idle", Priority.LOWEST, entity -> true);

        var("playing_extra_animation", CtrlBinding::isPlayingExtraAnimation);
        function("hold", HandRenderFunction.createAlways());
        function("swing", HandRenderFunction.createWhenSwinging());
        function("use", HandRenderFunction.createWhenUsing());
        function("armor", Armor.create());
        function("ride", Ride.create());
        CarryOnCompat.registerBindings(this);
        TacCompat.registerControllerFunctions(this);
        SWEMCompat.registerControllerFunctions(this);
        ParcoolCompat.registerBindings(this);
        SlashBladeCompat.registerControllerFunctions(this);
        SBackpackCompat.registerControllerFunctions(this);
        CreateCompat.registerCreateFunctions(this);
        BetterCombatCompat.registerBindings(this);
        ImmersiveMelodiesCompat.registerBindings(this);
        SpellbooksCompat.registerBindings(this);
        constValue("state_continue", 2);
        constValue("state_stop", 3);
        constValue("state_pause", 4);
        constValue("state_bypass", 5);
        constValue("loop", 10);
        constValue("play_once", 11);
        constValue("hold_on_last_frame", 12);
        function("set_animation", new SetAnimation());
        function("set_beginning_transition_length", new SetTransitionSpeed());
        function("reset", new Reset());
        function("indicate_reload", new IndicateReload());
    }

    private static boolean isPlayingExtraAnimation(IContext<Object> context) {
        AnimatableEntity<?> animatableEntity = context.geoInstance();
        if (animatableEntity instanceof ShowcaseMaidAnimatable maid) return maid.playingMaidAction();
        if (!(animatableEntity instanceof CustomPlayerEntity customPlayerEntity)) {
            return false;
        }
        return customPlayerEntity.isModelSwitching() && customPlayerEntity.getAnimationState(PlayerAnimationController.CAP_CONTROLLER_KEY) != AnimationState.IDLE;
    }

    @SuppressWarnings("unchecked")
    private void registerState(String name, int priority, Predicate<IContext<LivingEntity>> predicate) {
        if (data == null) {
            data = new ReferenceArrayList[Priority.LOWEST + 1];
            for (int i = 0; i < data.length; i++) {
                data[i] = new ReferenceArrayList<>(6);
            }
        }
        data[priority].add(new AnimationStatePredicate(name, priority, predicate));
        livingEntityVar(name, ctx -> evaluateState(name, ctx));
    }

    private void registerLivingEntityState(String name, int priority, EntityCondition predicate) {
        registerState(name, priority, predicate);
    }

    private static boolean evaluateState(String name, IContext<LivingEntity> context) {
        LivingEntity livingEntity = context.entity();
        EntityFrameStateTracker<?> positionTracker = context.geoInstance().getPositionTracker();
        if (positionTracker.getCachedModelId() != null) {
            return name.equals(positionTracker.getCachedModelId());
        }
        if (context.geoInstance() instanceof IPreviewAnimatable) {
            positionTracker.setCachedModelId(StringPool.EMPTY);
            return false;
        }
        if ((livingEntity instanceof Player) && ParcoolCompat.isPlayerParcooling((Player) livingEntity)) {
            positionTracker.setCachedModelId(StringPool.EMPTY);
            return false;
        }
        Entity vehicle = livingEntity.getVehicle();
        if (vehicle != null && vehicle.isAlive()) {
            positionTracker.setCachedModelId(StringPool.EMPTY);
            return false;
        }
        for (int i = 0; i <= 4; i++) {
            for (AnimationStatePredicate animationStatePredicate : data[i]) {
                if (animationStatePredicate.predicate().test(context)) {
                    positionTracker.setCachedModelId(animationStatePredicate.name());
                    return animationStatePredicate.name().equals(name);
                }
            }
        }
        positionTracker.setCachedModelId(StringPool.EMPTY);
        return false;
    }

    private static boolean hasGroundGait(IContext<LivingEntity> context) {
        var maid = ShowcaseMaidAnimatable.forContext(context);
        return maid != null ? maid.maidHasGroundGait() : PlayerEntityFrameState.onGround(context);
    }

    private static boolean isRunning(IContext<LivingEntity> context) {
        var maid = ShowcaseMaidAnimatable.forContext(context);
        return maid != null ? maid.maidRunning() : PlayerEntityFrameState.sprinting(context.entity(), context.animationEvent());
    }

    private static boolean isWalking(IContext<LivingEntity> context) {
        var maid = ShowcaseMaidAnimatable.forContext(context);
        return maid != null ? maid.maidMoving() : hasStride(context);
    }

    private static boolean hasStride(IContext<LivingEntity> context) {
        LivingEntity entity = context.entity();
        // Use the same interpolated step as player.main, even if the render clock has advanced.
        if (entity instanceof RemotePlayer && context.geoInstance() instanceof PlayerCapability cap && cap.getEntity() == entity) {
            return Math.abs(context.animationEvent().getLimbSwingAmount()) > PlayerEntityFrameState.MIN_STRIDE;
        }
        float partialTick = Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaPartialTick(false);
        return Math.abs(entity.walkAnimation.speed(partialTick)) > PlayerEntityFrameState.MIN_STRIDE;
    }

    private static float getVerticalVelocity(LivingEntity livingEntity) {
        return 20.0f * ((float) (livingEntity.position().y - livingEntity.yo));
    }

    private static boolean isFlying(IContext<LivingEntity> context) {
        AnimatableEntity<?> animatableEntity = context.geoInstance();
        if (animatableEntity instanceof PlayerCapability cap) {
            if (!cap.isLocalPlayerModel()) {
                return cap.getPositionTracker().isFlying();
            }
        }
        Entity entity = context.entity();
        if (entity instanceof Player) {
            return ((Player) entity).getAbilities().flying;
        }
        return false;
    }

    private record AnimationStatePredicate(String name, int priority, Predicate<IContext<LivingEntity>> predicate) {
    }

    private interface EntityCondition extends Predicate<IContext<LivingEntity>> {
        boolean check(LivingEntity entity);

        @Override
        default boolean test(IContext<LivingEntity> context) {
            return check(context.entity());
        }
    }
}