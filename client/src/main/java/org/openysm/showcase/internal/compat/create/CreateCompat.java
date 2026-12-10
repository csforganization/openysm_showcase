package org.openysm.showcase.internal.compat.create;

import org.openysm.showcase.client.animation.molang.CtrlBinding;
import org.openysm.showcase.internal.compat.create.fabric.CreateCompatImpl;
import net.minecraft.world.entity.player.Player;

public final class CreateCompat {

    private CreateCompat() {
    }

    public static boolean isLoaded() {
        return CreateCompatImpl.isLoaded();
    }

    public static boolean isPlayerOnCreateContraption(Player player) {
        return CreateCompatImpl.isPlayerOnCreateContraption(player);
    }

    public static void registerCreateFunctions(CtrlBinding binding) {
        CreateCompatImpl.registerCreateFunctions(binding);
    }
}
