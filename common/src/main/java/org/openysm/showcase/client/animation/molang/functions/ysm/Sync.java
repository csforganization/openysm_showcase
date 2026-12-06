package org.openysm.showcase.client.animation.molang.functions.ysm;

import org.openysm.showcase.capability.PlayerCapability;
import org.openysm.showcase.client.entity.CustomPlayerEntity;
import org.openysm.showcase.geckolib3.core.AnimatableEntity;
import org.openysm.showcase.geckolib3.core.molang.context.IContext;
import org.openysm.showcase.geckolib3.core.molang.funciton.entity.AbstractClientPlayerFunction;
import org.openysm.showcase.molang.runtime.ExecutionContext;
import org.openysm.showcase.network.NetworkHandler;
import org.openysm.showcase.network.message.C2SSyncAnimationExpressionPacket;
import org.openysm.showcase.publication.client.ShowcaseClient;
import it.unimi.dsi.fastutil.floats.FloatArrayList;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.LocalPlayer;

public class Sync extends AbstractClientPlayerFunction {
    private static final int MAX_ARGS = 16;

    @Override
    public Object eval(ExecutionContext<IContext<AbstractClientPlayer>> context, ArgumentCollection arguments) {
        if (context.restricted() || !context.entity().isClientSide()) {
            return null;
        }
        AnimatableEntity<?> animatableEntity = context.entity().geoInstance();
        if (animatableEntity instanceof PlayerCapability player) {
            if (!(context.entity().entity() instanceof LocalPlayer) || !(player.getEntity() instanceof LocalPlayer)) return null;
            var values = collectArgs(context, arguments);
            if (ShowcaseClient.isLocalOverride()) {
                if (!ShowcaseClient.sendAnimationEvent(values.toFloatArray())) player.executeAnimationExpression(values);
                return null;
            }
            if (NetworkHandler.isClientConnected()) {
                NetworkHandler.sendToServer(new C2SSyncAnimationExpressionPacket(values));
                return null;
            }
        }
        if (animatableEntity instanceof CustomPlayerEntity) {
            ((CustomPlayerEntity) animatableEntity).executeAnimationExpression(collectArgs(context, arguments));
            return null;
        }
        return null;
    }

    private static FloatArrayList collectArgs(ExecutionContext<IContext<AbstractClientPlayer>> context, ArgumentCollection arguments) {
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