package org.openysm.showcase.internal.compat.parcool.fabric;

import org.openysm.showcase.client.animation.molang.CtrlBinding;
import org.openysm.showcase.client.entity.CustomPlayerEntity;
import org.openysm.showcase.geckolib3.core.controller.IAnimationController;
import org.openysm.showcase.geckolib3.core.molang.util.StringPool;
import net.minecraft.world.entity.player.Player;
import org.apache.commons.lang3.tuple.Pair;

import java.util.Optional;
import java.util.function.BiFunction;

public final class ParcoolCompatImpl {

    private ParcoolCompatImpl() {
    }

    public static boolean isLoaded() {
        return false;
    }

    public static Optional<Pair<String, String>> getInCompatibleInfo() {
        return Optional.empty();
    }

    public static Optional<BiFunction<String, CustomPlayerEntity, IAnimationController<CustomPlayerEntity>>> getControllerFactory() {
        return Optional.empty();
    }

    public static boolean isPlayerParcooling(Player player) {
        return false;
    }

    public static String getActionName(Player player) {
        return "";
    }

    public static void registerBindings(CtrlBinding binding) {
        binding.livingEntityVar("parcool_state", interfaceC0807x6b368640 -> StringPool.EMPTY);
    }
}
