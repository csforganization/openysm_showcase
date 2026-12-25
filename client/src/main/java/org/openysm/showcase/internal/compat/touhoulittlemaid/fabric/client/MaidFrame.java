package org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client;

import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.world.entity.TamableAnimal;
import org.jetbrains.annotations.Nullable;

/** Only retain an entity identity in the extracted frame. A recycled network id must never inherit a look. */
public interface MaidFrame {
    void openysm_showcase$capture(TamableAnimal maid, float partialTick);
    @Nullable TamableAnimal openysm_showcase$resolve();
    float openysm_showcase$partialTick();

    static @Nullable TamableAnimal entity(LivingEntityRenderState state) {
        return state instanceof MaidFrame frame ? frame.openysm_showcase$resolve() : null;
    }
}
