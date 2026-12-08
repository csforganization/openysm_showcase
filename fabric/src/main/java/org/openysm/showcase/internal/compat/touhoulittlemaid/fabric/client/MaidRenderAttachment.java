package org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client;

import org.jetbrains.annotations.Nullable;

/** Client-side storage on the actual maid. No static cache owns the entity or its model. */
public interface MaidRenderAttachment {
    @Nullable ShowcaseMaidAnimatable openysm_showcase$getAnimatable();

    void openysm_showcase$setAnimatable(@Nullable ShowcaseMaidAnimatable animatable);
}
