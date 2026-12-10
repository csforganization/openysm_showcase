package org.openysm.showcase.client.animation.molang.functions.ysm;

import org.openysm.showcase.capability.PlayerCapability;
import org.openysm.showcase.client.entity.CustomPlayerEntity;
import org.openysm.showcase.geckolib3.core.AnimatableEntity;
import org.openysm.showcase.geckolib3.core.molang.context.IContext;
import org.openysm.showcase.geckolib3.core.molang.funciton.entity.LivingEntityFunction;
import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client.ShowcaseMaidAnimatable;
import org.openysm.showcase.molang.runtime.ExecutionContext;
import org.openysm.showcase.molang.runtime.PublishedExecution;
import org.openysm.showcase.internal.api.network.fabric.client.YSMChannelClientImpl;
import org.openysm.showcase.network.message.C2SSyncAnimationExpressionPacket;
import org.openysm.showcase.publication.client.ShowcaseClient;
import it.unimi.dsi.fastutil.floats.FloatArrayList;
import net.minecraft.world.entity.LivingEntity;
import org.openysm.showcase.publication.LookProtocol;
import org.openysm.showcase.publication.client.ShowcaseMaidClient;
import net.minecraft.client.player.LocalPlayer;

public class Sync extends LivingEntityFunction {
    private static final int MAX_ARGS = 16;

    @Override
    public Object eval(ExecutionContext<IContext<LivingEntity>> context, ArgumentCollection arguments) {
        if (!context.entity().isClientSide()) return null;
        AnimatableEntity<?> animatableEntity = context.entity().geoInstance();
        if (animatableEntity instanceof ShowcaseMaidAnimatable maid) {
            if (context.entity().entity() != maid.getEntity() || maid.isHandlingMaidEvent()
                    || !ShowcaseMaidClient.canEditCosmetics(maid)) return null;
            if (context.restricted() && (!context.isPublishedRoot()
                    || context.claimEffect(PublishedExecution.Effect.SYNC, 1) == 0)) return null;
            float[] values = collectArgs(context, arguments).toFloatArray();
            if (!LookProtocol.validArguments(values)) return null;
            if (ShowcaseMaidClient.shouldSendCosmetics(maid)) ShowcaseMaidClient.sendEvent(maid, values);
            else if (!context.restricted()) maid.executeMaidEvent(values);
            return null;
        }
        if (context.restricted()) return null;
        if (animatableEntity instanceof PlayerCapability player) {
            if (!(context.entity().entity() instanceof LocalPlayer) || !(player.getEntity() instanceof LocalPlayer)) return null;
            var values = collectArgs(context, arguments);
            if (ShowcaseClient.isLocalOverride()) {
                if (!ShowcaseClient.sendAnimationEvent(values.toFloatArray())) player.executeAnimationExpression(values);
                return null;
            }
            if (YSMChannelClientImpl.isClientConnected()) {
                YSMChannelClientImpl.sendToServer(new C2SSyncAnimationExpressionPacket(values));
                return null;
            }
        }
        if (animatableEntity instanceof CustomPlayerEntity) {
            ((CustomPlayerEntity) animatableEntity).executeAnimationExpression(collectArgs(context, arguments));
            return null;
        }
        return null;
    }

    private static FloatArrayList collectArgs(ExecutionContext<IContext<LivingEntity>> context, ArgumentCollection arguments) {
        FloatArrayList floatArrayList = new FloatArrayList(arguments.size());
        for (int i = 0; i < arguments.size(); i++) {
            floatArrayList.add(arguments.getAsFloat(context, i));
        }
        return floatArrayList;
    }

    @Override
    public boolean validateArgumentSize(int size) {
        return size <= MAX_ARGS;
    }
}