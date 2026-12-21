package org.openysm.showcase.mixin.client;

import net.minecraft.client.player.RemotePlayer;
import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client.MaidRenderAttachment;
import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client.ShowcaseMaidAnimatable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/** Storage only: a remote player is not a Carpet target without the server's marker. */
@Mixin(RemotePlayer.class)
public abstract class RemotePlayerRenderAttachmentMixin implements MaidRenderAttachment {
    @Unique private ShowcaseMaidAnimatable openysm_showcase$animatable;

    @Override
    public ShowcaseMaidAnimatable openysm_showcase$getAnimatable() {
        return openysm_showcase$animatable;
    }

    @Override
    public void openysm_showcase$setAnimatable(ShowcaseMaidAnimatable animatable) {
        openysm_showcase$animatable = animatable;
    }
}
