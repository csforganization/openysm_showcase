package org.openysm.showcase.fabric.mixin.maid;

import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.TamableAnimal;
import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client.MaidFrame;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;

import java.util.UUID;

@Pseudo
@Mixin(targets = "com.github.tartaricacid.touhoulittlemaid.client.renderer.entity.state.EntityMaidRenderState", remap = false)
abstract class MaidFrameMixin implements MaidFrame {
    @Unique private int openysm_showcase$id;
    @Unique private UUID openysm_showcase$uuid;
    @Unique private float openysm_showcase$partial;

    @Override
    public void openysm_showcase$capture(TamableAnimal maid, float tick) {
        openysm_showcase$id = maid.getId();
        openysm_showcase$uuid = maid.getUUID();
        openysm_showcase$partial = tick;
    }

    @Override
    public TamableAnimal openysm_showcase$resolve() {
        var level = Minecraft.getInstance().level;
        return level != null && level.getEntity(openysm_showcase$id) instanceof TamableAnimal maid
                && maid.getUUID().equals(openysm_showcase$uuid) ? maid : null;
    }

    @Override
    public float openysm_showcase$partialTick() {
        return openysm_showcase$partial;
    }
}
