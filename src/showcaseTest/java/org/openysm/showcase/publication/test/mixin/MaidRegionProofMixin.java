package org.openysm.showcase.publication.test.mixin;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.chunk.storage.EntityStorage;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.storage.TagValueOutput;
import org.openysm.showcase.publication.test.CfsMaidStorageFixture;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.util.List;
import java.util.stream.Stream;

/** Registered only for the isolated CFS storage probe. Never part of the production mod. */
@Mixin(EntityStorage.class)
abstract class MaidRegionProofMixin {
    @Shadow @Final private ServerLevel level;

    @Redirect(method = "lambda$storeEntities$0", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/storage/TagValueOutput;buildResult()Lnet/minecraft/nbt/CompoundTag;"))
    private static CompoundTag markAcceptedEntity(TagValueOutput output, ProblemReporter.ScopedCollector collector,
                                                  ListTag entries, Entity entity) {
        CompoundTag tag = output.buildResult();
        CfsMaidStorageFixture.markWorldRecord(entity, tag);
        return tag;
    }

    @Redirect(method = "lambda$loadEntities$0", at = @At(value = "INVOKE",
            target = "Ljava/util/stream/Stream;toList()Ljava/util/List;"))
    private List<Entity> decodeRegionEntities(Stream<Entity> entities) {
        return CfsMaidStorageFixture.decodeWorldRecords(level, entities);
    }
}
