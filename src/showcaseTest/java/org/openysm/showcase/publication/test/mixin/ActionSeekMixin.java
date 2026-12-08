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
    @Inject(method = "takeIncomingAction", at = @At("RETURN"))
    private void showcase$seekOffset(CallbackInfoReturnable<org.openysm.showcase.publication.LookProtocol.Playback> result) {
        CustomPlayerEntity target = (CustomPlayerEntity) (Object) this;
        var action = result.getReturnValue();
        if (action == null) return;
        long clock = target.getEntity().level().getLevelData().getGameTime();
        long elapsed = org.openysm.showcase.client.animation.molang.ShowcaseStateValues.selectedSeek(action, clock);
        WireTap.actionSeek(target.getEntity().getUUID(), action.action(), Math.max(0, elapsed));
    }
}
