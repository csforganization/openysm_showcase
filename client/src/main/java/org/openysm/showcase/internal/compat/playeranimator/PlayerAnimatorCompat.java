package org.openysm.showcase.internal.compat.playeranimator;

import org.openysm.showcase.internal.compat.playeranimator.fabric.PlayerAnimatorCompatImpl;
import net.minecraft.client.player.AbstractClientPlayer;

public final class PlayerAnimatorCompat {

    private PlayerAnimatorCompat() {
    }

    public static boolean isLoaded() {
        return PlayerAnimatorCompatImpl.isLoaded();
    }

    public static boolean isPlayerAnimated(AbstractClientPlayer abstractClientPlayer) {
        return PlayerAnimatorCompatImpl.isPlayerAnimated(abstractClientPlayer);
    }
}
