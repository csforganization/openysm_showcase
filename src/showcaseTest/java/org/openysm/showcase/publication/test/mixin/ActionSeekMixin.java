package org.openysm.showcase.publication.test.mixin;

import org.openysm.showcase.client.entity.CustomPlayerEntity;
import org.openysm.showcase.publication.test.WireTap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Observe the elapsed tick offset consumed by the real client animation predicate. */
@Mixin(CustomPlayerEntity.class)
abstract class ActionSeekMixin {
    @Inject(method = "takeInitialActionTicks", at = @At("RETURN"))
    private void showcase$seekOffset(CallbackInfoReturnable<Long> result) {
        CustomPlayerEntity target = (CustomPlayerEntity) (Object) this;
        WireTap.actionSeek(target.getEntity().getUUID(), target.getSelectedModelId(), result.getReturnValue());
    }
}
