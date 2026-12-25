package org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.TamableAnimal;
import org.jetbrains.annotations.Nullable;
import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.geckolib3.geo.animated.AnimatedGeoModel;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.function.BiFunction;

/** Resolve Liequan render capabilities without a compile-time or class-loading dependency. */
final class LiequanMaidRenderAccess {
    static final String PACKAGE = "com.github.tartaricacid.touhoulittlemaid.";
    private static final String RENDERER_PACKAGE = PACKAGE + "client.renderer.entity.";
    private static final String STATE = RENDERER_PACKAGE + "state.EntityMaidRenderState";
    private static final ClassValue<LiequanMaidRenderAccess> ACCESS = new ClassValue<>() {
        @Override
        protected LiequanMaidRenderAccess computeValue(Class<?> type) {
            if (!type.getName().equals(STATE)) return null;
            try {
                return new LiequanMaidRenderAccess(type);
            } catch (ReflectiveOperationException | LinkageError e) {
                OpenYsmShowcase.LOGGER.warn("Cannot read Liequan maid render state", e);
                return null;
            }
        }
    };

    private final Field sitting;
    private final Field begging;
    private final Field fishing;
    private final Field hasBackpack;
    private final Field taskId;
    private final Field playerVehicle;
    private @Nullable Gear gear;

    private LiequanMaidRenderAccess(Class<?> stateClass) throws ReflectiveOperationException {
        sitting = stateClass.getField("sitting");
        begging = stateClass.getField("begging");
        fishing = stateClass.getField("hasFishingHook");
        hasBackpack = stateClass.getField("hasBackpack");
        taskId = stateClass.getField("taskId");
        playerVehicle = stateClass.getField("playerVehicle");
        try {
            gear = Gear.resolve(stateClass);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            OpenYsmShowcase.LOGGER.warn("Cannot resolve Liequan maid equipment layers", e);
        }
    }

    static @Nullable LiequanMaidRenderAccess get(LivingEntityRenderState state) {
        return ACCESS.get(state.getClass());
    }

    boolean sitting(LivingEntityRenderState state) {
        return booleanField(sitting, state);
    }

    boolean needsSeatContact(TamableAnimal maid, LivingEntityRenderState state) {
        return (sitting(state) || maid.isPassenger()) && !carriedByPlayer(state) && !state.isUpsideDown
                && state.deathTime == 0.0f && !maid.isDeadOrDying() && !state.hasPose(Pose.SLEEPING);
    }

    double riderSeatLift(TamableAnimal maid, Entity vehicle) {
        // Vanilla positions the rider by subtracting its own vehicle attachment from the mount's.
        double lift = maid.getVehicleAttachmentPoint(vehicle).y;
        if (vehicle.getClass().getName().equals(PACKAGE + "entity.item.EntityChair")) {
            // Liequan converts mounted_height to (pixels - 3)/16 and adds 2/16 for its rider anchor.
            // The configured seat plane is therefore one pixel above the native anchor at any height.
            return lift + 1.0 / 16.0;
        }
        return lift;
    }

    boolean begging(LivingEntityRenderState state) {
        return booleanField(begging, state);
    }

    boolean fishing(LivingEntityRenderState state) { return booleanField(fishing, state); }

    boolean hasBackpack(LivingEntityRenderState state) { return booleanField(hasBackpack, state); }

    String taskId(LivingEntityRenderState state) {
        try {
            return taskId.get(state) instanceof String name ? name : "";
        } catch (IllegalAccessException e) {
            return "";
        }
    }

    boolean carriedByPlayer(LivingEntityRenderState state) {
        return booleanField(playerVehicle, state);
    }

    private static boolean booleanField(Field field, LivingEntityRenderState state) {
        try {
            return field.getBoolean(state);
        } catch (IllegalAccessException e) {
            return false;
        }
    }

    void submitGear(Object nativeRenderer, LivingEntityRenderState state, PoseStack poses,
                    SubmitNodeCollector collector, AnimatedGeoModel model) {
        if (gear == null) return;
        // Layers may translate, rotate, or scale the current frame. Keep the body pose intact.
        PoseStack layerPoses = new PoseStack();
        layerPoses.last().set(poses.last());
        try {
            gear.submit(nativeRenderer, state, layerPoses, collector, model);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            gear = null;
            OpenYsmShowcase.LOGGER.warn("Disabled Liequan maid equipment submission after a layer failed", e);
        }
    }

    private record Gear(Method submit) {
        static Gear resolve(Class<?> stateClass) throws ReflectiveOperationException {
            Class<?> rendererType = Class.forName(RENDERER_PACKAGE + "EntityMaidRenderer", false, stateClass.getClassLoader());
            return new Gear(rendererType.getMethod("submitEquipment", stateClass, PoseStack.class,
                    SubmitNodeCollector.class, BiFunction.class));
        }

        void submit(Object renderer, LivingEntityRenderState state, PoseStack poses,
                    SubmitNodeCollector collector, AnimatedGeoModel model) throws ReflectiveOperationException {
            submit.invoke(renderer, state, poses, collector, new LiequanMaidLocators(model, poses));
        }
    }
}
