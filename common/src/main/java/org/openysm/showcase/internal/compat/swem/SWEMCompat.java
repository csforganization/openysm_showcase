package org.openysm.showcase.internal.compat.swem;

import org.openysm.showcase.client.animation.molang.CtrlBinding;
import org.openysm.showcase.internal.compat.swem.fabric.SWEMCompatImpl;
import net.minecraft.world.entity.LivingEntity;

public final class SWEMCompat {

    private SWEMCompat() {
    }

    public static boolean isLoaded() {
        return SWEMCompatImpl.isLoaded();
    }

    public static String getHorseGaitName(LivingEntity livingEntity) {
        return SWEMCompatImpl.getHorseGaitName(livingEntity);
    }

    public static void registerControllerFunctions(CtrlBinding ctrlBinding) {
        SWEMCompatImpl.registerControllerFunctions(ctrlBinding);
    }
}
