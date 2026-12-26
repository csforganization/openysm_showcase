package org.openysm.showcase.fabric.mixin.maid.server;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.storage.ValueInput;
import org.openysm.showcase.publication.server.MaidRecovery;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid", remap = false)
abstract class MaidRegionReadMixin {
    @Inject(method = "readAdditionalSaveData", at = @At("RETURN"), require = 0)
    private void openysm$readRecoveryCandidate(ValueInput input, CallbackInfo ci) {
        MaidRecovery.readCandidate((Entity) (Object) this, input);
    }
}
