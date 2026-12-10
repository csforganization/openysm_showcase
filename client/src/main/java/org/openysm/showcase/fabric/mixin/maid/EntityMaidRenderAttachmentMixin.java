package org.openysm.showcase.fabric.mixin.maid;

import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client.MaidRenderAttachment;
import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client.ShowcaseMaidAnimatable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;

@Pseudo
@Mixin(targets = "com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid", remap = false)
public abstract class EntityMaidRenderAttachmentMixin implements MaidRenderAttachment {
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
