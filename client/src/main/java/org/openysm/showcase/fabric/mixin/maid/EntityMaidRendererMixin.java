package org.openysm.showcase.fabric.mixin.maid;

import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client.MaidFrame;
import net.minecraft.world.entity.TamableAnimal;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.model.EntityModel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.MobRenderer;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.entity.Mob;
import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client.ShowcaseMaidRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "com.github.tartaricacid.touhoulittlemaid.client.renderer.entity.EntityMaidRenderer", remap = false)
public abstract class EntityMaidRendererMixin
        extends MobRenderer<Mob, LivingEntityRenderState, EntityModel<LivingEntityRenderState>> {
    protected EntityMaidRendererMixin(EntityRendererProvider.Context context, EntityModel<LivingEntityRenderState> model,
                                      float shadowRadius) {
        super(context, model, shadowRadius);
    }

    @Inject(require = 0, method = "extractRenderState(Lcom/github/tartaricacid/touhoulittlemaid/entity/passive/EntityMaid;"
            + "Lcom/github/tartaricacid/touhoulittlemaid/client/renderer/entity/state/EntityMaidRenderState;F)V",
            at = @At("RETURN"))
    private void openysm_showcase$extract(@Coerce TamableAnimal maid, @Coerce LivingEntityRenderState state,
                                           float partialTick, CallbackInfo ci) {
        if (state instanceof MaidFrame frame) frame.openysm_showcase$capture(maid, partialTick);
    }

    // Ordinal 0 handles NONE. Ordinal 1 is the first body dispatch, after the chat bubble.
    @Inject(require = 0, method = "submit(Lcom/github/tartaricacid/touhoulittlemaid/client/renderer/entity/state/EntityMaidRenderState;"
            + "Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;"
            + "Lnet/minecraft/client/renderer/state/level/CameraRenderState;)V",
            at = @At(value = "FIELD", opcode = org.objectweb.asm.Opcodes.GETFIELD, ordinal = 1,
                    target = "Lcom/github/tartaricacid/touhoulittlemaid/client/renderer/entity/state/EntityMaidRenderState;"
                            + "modelType:Lcom/github/tartaricacid/touhoulittlemaid/client/renderer/entity/state/ModelType;"),
            cancellable = true)
    private void openysm_showcase$submitSelectedBody(@Coerce LivingEntityRenderState state, PoseStack poses,
                                                     SubmitNodeCollector collector, CameraRenderState camera,
                                                     CallbackInfo ci) {
        if (!ShowcaseMaidRenderer.submit(this, state, poses, collector, this::setupRotations)) return;
        if (state.leashStates != null) {
            for (var leash : state.leashStates) collector.submitLeash(poses, leash);
        }
        submitNameDisplay(state, poses, collector, camera);
        ci.cancel();
    }
}
