package org.openysm.showcase.fabric.mixin.maid.server;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.MaidDeathFilm;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.util.List;

@Mixin(targets = "com.github.tartaricacid.touhoulittlemaid.crafting.AltarRecipe", remap = false)
abstract class MaidAltarMixin {
    @Redirect(method = "rebornMaid", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerLevel;addFreshEntity(Lnet/minecraft/world/entity/Entity;)Z"))
    private boolean openysm$reviveAtAltar(ServerLevel level, Entity entity,
            ServerLevel unusedLevel, BlockPos pos, List<ItemStack> inputs) {
        boolean added = level.addFreshEntity(entity);
        if (added) MaidDeathFilm.revived(entity, inputs);
        return added;
    }
}
