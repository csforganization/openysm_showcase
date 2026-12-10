package org.openysm.showcase.access;

import org.openysm.showcase.mixin.client.EntityRenderDispatcherMixin;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.world.entity.Entity;
import org.jetbrains.annotations.Nullable;

public interface IEntityRenderDispatcher {

    @Nullable
    Entity openysm_showcase$getEntityForState(EntityRenderState state);

}
