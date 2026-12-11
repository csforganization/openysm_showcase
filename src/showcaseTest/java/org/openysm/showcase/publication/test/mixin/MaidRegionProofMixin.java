package org.openysm.showcase.publication.test.mixin;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.chunk.storage.EntityStorage;
import net.minecraft.world.level.chunk.storage.SimpleRegionStorage;
import net.minecraft.world.level.storage.TagValueOutput;
import org.openysm.showcase.publication.test.CfsMaidStorageFixture;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Registered only for the isolated CFS storage probe. Never part of the production mod. */
@Mixin(EntityStorage.class)
abstract class MaidRegionProofMixin {
    @Redirect(method = "lambda$storeEntities$0", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/storage/TagValueOutput;buildResult()Lnet/minecraft/nbt/CompoundTag;"))
    private static CompoundTag markAcceptedEntity(TagValueOutput output, ProblemReporter.ScopedCollector collector,
                                                  ListTag entries, Entity entity) {
        CompoundTag tag = output.buildResult();
        CfsMaidStorageFixture.markWorldRecord(entity, tag);
        return tag;
    }

    @Redirect(method = "lambda$loadEntities$0", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/chunk/storage/SimpleRegionStorage;upgradeChunkTag(Lnet/minecraft/nbt/CompoundTag;I)Lnet/minecraft/nbt/CompoundTag;"))
    private CompoundTag observeWorldRead(SimpleRegionStorage storage, CompoundTag raw, int version) {
        CompoundTag tag = storage.upgradeChunkTag(raw, version);
        CfsMaidStorageFixture.observeWorldRecords(tag);
        return tag;
    }
}
