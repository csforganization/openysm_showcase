package org.openysm.showcase.fabric.mixin.maid.server;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.chunk.storage.EntityStorage;
import org.openysm.showcase.publication.server.MaidRecovery;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(EntityStorage.class)
abstract class MaidRegionMixin {
    @ModifyVariable(method = "lambda$storeEntities$0", at = @At("STORE"), ordinal = 0, require = 0)
    private static CompoundTag openysm$markRevivedMaid(CompoundTag tag, ProblemReporter.ScopedCollector reporter,
                                                        ListTag entries, Entity entity) {
        MaidRecovery.markRegion(entity, tag);
        return tag;
    }
}
