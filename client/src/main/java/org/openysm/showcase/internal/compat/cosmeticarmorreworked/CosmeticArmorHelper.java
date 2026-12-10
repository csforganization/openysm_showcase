package org.openysm.showcase.internal.compat.cosmeticarmorreworked;

import org.openysm.showcase.internal.compat.cosmeticarmorreworked.fabric.CosmeticArmorHelperImpl;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;

public final class CosmeticArmorHelper {

    private CosmeticArmorHelper() {
    }

    public static ItemStack getArmorItem(LivingEntity entity, EquipmentSlot slot) {
        return CosmeticArmorHelperImpl.getArmorItem(entity, slot);
    }

    public static ItemStack getElytraItem(LivingEntity livingEntity) {
        return CosmeticArmorHelperImpl.getElytraItem(livingEntity);
    }
}
