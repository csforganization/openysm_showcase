package org.openysm.showcase.publication.test.mixin;

import java.util.Optional;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntitySpawnRequest;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.ValueInput;
import org.openysm.showcase.publication.test.CfsMaidStorageFixture;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Observe the exact NBT input of a successfully decoded region entity, including a passenger. */
@Mixin(EntityType.class)
abstract class MaidRegionReadMixin {
    @Inject(method = "loadStaticEntity(Lnet/minecraft/world/level/storage/ValueInput;Lnet/minecraft/world/level/Level;Lnet/minecraft/world/entity/EntitySpawnRequest;)Ljava/util/Optional;",
            at = @At("RETURN"))
    private static void observeRegionEntity(ValueInput input, Level level, EntitySpawnRequest request,
                                            CallbackInfoReturnable<Optional<Entity>> result) {
        if (request.reason() == EntitySpawnReason.LOAD) {
            result.getReturnValue().ifPresent(entity -> CfsMaidStorageFixture.observeWorldEntity(level, input, entity));
        }
    }
}
