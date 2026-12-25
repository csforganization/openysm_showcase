package org.openysm.showcase.fabric.mixin.maid;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;

@Pseudo
@Mixin(targets = "com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid", remap = false)
abstract class MaidLibJfInitializationMixin extends TamableAnimal {
    protected MaidLibJfInitializationMixin(EntityType<? extends TamableAnimal> type, Level level) {
        super(type, level);
    }

    // Entity calls this before LivingEntity creates equipment. LibJF's isInvulnerable hook
    // reads armor slots, so use the vanilla initial value only for this data definition.
    // Saved data and later invulnerability checks still go through the normal entity methods.
    @WrapOperation(method = "defineSynchedData", require = 0, at = @At(value = "INVOKE",
            target = "Lcom/github/tartaricacid/touhoulittlemaid/entity/passive/EntityMaid;isInvulnerable()Z"))
    private boolean openysm_showcase$initialInvulnerability(@Coerce TamableAnimal maid, Operation<Boolean> original) {
        return this.equipment != null && original.call(maid);
    }
}
