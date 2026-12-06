package org.openysm.showcase.internal.compat.bettercombat;

import org.openysm.showcase.client.animation.molang.CtrlBinding;
import org.openysm.showcase.internal.compat.bettercombat.fabric.BetterCombatCompatImpl;

public final class BetterCombatCompat {

    private BetterCombatCompat() {
    }

    public static boolean isLoaded() {
        return BetterCombatCompatImpl.isLoaded();
    }

    public static void registerBindings(CtrlBinding binding) {
        BetterCombatCompatImpl.registerBindings(binding);
    }
}
