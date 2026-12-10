package org.openysm.showcase.internal.compat.bettercombat.fabric;

import org.openysm.showcase.client.animation.molang.CtrlBinding;
import org.openysm.showcase.geckolib3.core.molang.util.StringPool;

public final class BetterCombatCompatImpl {

    private BetterCombatCompatImpl() {
    }

    public static boolean isLoaded() {
        return false;
    }

    public static void registerBindings(CtrlBinding binding) {
        binding.clientPlayerEntityVar("bcombat_attack_animation", ctx -> StringPool.EMPTY);
    }
}
