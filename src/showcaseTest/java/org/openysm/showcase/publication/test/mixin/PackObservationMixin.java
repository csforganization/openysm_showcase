package org.openysm.showcase.publication.test.mixin;

import org.openysm.showcase.publication.LookPackage;
import org.openysm.showcase.publication.test.WireTap;
import org.openysm.showcase.resource.pojo.RawYsmModel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.nio.file.Path;

@Mixin(LookPackage.class)
abstract class PackObservationMixin {
    @Inject(method = "pack(Lorg/openysm/showcase/resource/pojo/RawYsmModel;Ljava/nio/file/Path;II)Lorg/openysm/showcase/publication/LookPackage$Descriptor;",
            at = @At("HEAD"))
    private static void countPack(RawYsmModel model, Path target, int maxPacked, int maxUnpacked,
                                  CallbackInfoReturnable<LookPackage.Descriptor> callback) {
        WireTap.PACK_CALLS.incrementAndGet();
    }
}
