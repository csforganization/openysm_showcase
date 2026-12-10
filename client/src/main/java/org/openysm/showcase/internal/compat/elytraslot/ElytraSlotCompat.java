package org.openysm.showcase.internal.compat.elytraslot;

import org.openysm.showcase.internal.compat.elytraslot.fabric.ElytraSlotCompatImpl;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;

public final class ElytraSlotCompat {

    private ElytraSlotCompat() {
    }

    public static boolean isLoaded() {
        return ElytraSlotCompatImpl.isLoaded();
    }

    public static ItemStack getElytraItem(LivingEntity livingEntity) {
        return ElytraSlotCompatImpl.getElytraItem(livingEntity);
    }
}
