package org.openysm.showcase.internal.compat.carryon;

import org.openysm.showcase.internal.compat.carryon.fabric.CarryOnDataHelperImpl;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;

public final class CarryOnDataHelper {

    public enum CarryType {
        ENTITY,
        BLOCK,
        PLAYER,
        NONE
    }

    private CarryOnDataHelper() {
    }

    public static boolean isPlayerCarrying(LivingEntity livingEntity) {
        return CarryOnDataHelperImpl.isPlayerCarrying(livingEntity);
    }

    public static CarryType getCarryType(Player player) {
        return CarryOnDataHelperImpl.getCarryType(player);
    }
}
