package org.openysm.showcase.internal.compat.carryon;

import org.openysm.showcase.client.animation.molang.CtrlBinding;
import org.openysm.showcase.client.entity.CustomPlayerEntity;
import org.openysm.showcase.geckolib3.core.controller.IAnimationController;
import org.openysm.showcase.internal.compat.carryon.fabric.CarryOnCompatImpl;
import net.minecraft.world.entity.player.Player;

import java.util.Optional;
import java.util.function.BiFunction;

public final class CarryOnCompat {

    private CarryOnCompat() {
    }

    public static boolean isLoaded() {
        return CarryOnCompatImpl.isLoaded();
    }

    public static Optional<BiFunction<String, CustomPlayerEntity, IAnimationController<CustomPlayerEntity>>> getControllerFactory() {
        return CarryOnCompatImpl.getControllerFactory();
    }

    public static boolean isPlayerCarrying(Player player) {
        return CarryOnCompatImpl.isPlayerCarrying(player);
    }

    public static void registerBindings(CtrlBinding binding) {
        CarryOnCompatImpl.registerBindings(binding);
    }
}
