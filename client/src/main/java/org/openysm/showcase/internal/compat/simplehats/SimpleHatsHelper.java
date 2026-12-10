package org.openysm.showcase.internal.compat.simplehats;

import org.openysm.showcase.internal.compat.simplehats.fabric.SimpleHatsHelperImpl;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;

public final class SimpleHatsHelper {

    private SimpleHatsHelper() {
    }

    public static boolean isLoaded() {
        return SimpleHatsHelperImpl.isLoaded();
    }

    public static ItemStack getHatItem(LivingEntity livingEntity) {
        return SimpleHatsHelperImpl.getHatItem(livingEntity);
    }
}
