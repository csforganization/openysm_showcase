package org.openysm.showcase.fabric.mixin.maid.server;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.MaidDeathFilm;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Coerce;

@Mixin(targets = "com.github.tartaricacid.touhoulittlemaid.item.ItemFilm", remap = false)
abstract class MaidFilmMixin {
    @Inject(method = "maidToFilm", at = @At("RETURN"))
    private static void openysm$markDeathFilm(@Coerce Entity maid, CallbackInfoReturnable<ItemStack> result) {
        MaidDeathFilm.mark(maid, result.getReturnValue());
    }

    @Redirect(method = "filmToMaid", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/Level;addFreshEntity(Lnet/minecraft/world/entity/Entity;)Z"))
    private static boolean openysm$reviveFromFilm(Level level, Entity entity,
            ItemStack film, Level unusedLevel, BlockPos position, Player player) {
        boolean added = level.addFreshEntity(entity);
        if (added) MaidDeathFilm.revived(entity, film);
        return added;
    }
}
