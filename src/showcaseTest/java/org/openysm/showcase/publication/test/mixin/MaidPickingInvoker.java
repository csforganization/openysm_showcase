package org.openysm.showcase.publication.test.mixin;

import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(Minecraft.class)
public interface MaidPickingInvoker {
    @Invoker("pick")
    void showcase$pick(float partialTick);
}
