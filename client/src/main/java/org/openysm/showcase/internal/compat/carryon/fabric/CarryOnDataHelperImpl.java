package org.openysm.showcase.internal.compat.carryon.fabric;

import org.openysm.showcase.internal.compat.carryon.CarryOnDataHelper;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;

public final class CarryOnDataHelperImpl {

    private CarryOnDataHelperImpl() {
    }

    public static boolean isPlayerCarrying(LivingEntity livingEntity) {
        return false;
    }

    public static CarryOnDataHelper.CarryType getCarryType(Player player) {
        return CarryOnDataHelper.CarryType.NONE;
    }
}
