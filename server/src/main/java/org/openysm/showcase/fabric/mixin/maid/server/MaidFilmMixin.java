package org.openysm.showcase.fabric.mixin.maid.server;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.MaidDeathFilm;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Coerce;

@Pseudo
@Mixin(targets = "com.github.tartaricacid.touhoulittlemaid.item.ItemFilm", remap = false)
abstract class MaidFilmMixin {
    @Inject(method = "maidToFilm(Lcom/github/tartaricacid/touhoulittlemaid/entity/passive/EntityMaid;)Lnet/minecraft/world/item/ItemStack;", require = 0, at = @At("RETURN"))
    private static void openysm$markDeathFilm(@Coerce Entity maid, CallbackInfoReturnable<ItemStack> result) {
        MaidDeathFilm.mark(maid, result.getReturnValue());
    }

    // Both the shrine and the altar reach this method before consuming the film.
    @Inject(method = "spawnFromFilm(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/server/level/ServerLevel;"
            + "Lnet/minecraft/core/BlockPos;)Lcom/github/tartaricacid/touhoulittlemaid/entity/passive/EntityMaid;",
            at = @At("RETURN"), require = 0)
    private static void openysm$reviveFromFilm(ItemStack film, ServerLevel level, BlockPos pos,
                                                CallbackInfoReturnable<?> result) {
        if (result.getReturnValue() instanceof Entity maid) MaidDeathFilm.revived(maid, film);
    }
}
