package org.openysm.showcase.client.animation.molang.functions.ysm;

import org.openysm.showcase.geckolib3.core.controller.AnimationControllerContext;
import org.openysm.showcase.geckolib3.core.molang.context.IContext;
import org.openysm.showcase.geckolib3.core.molang.funciton.ContextFunction;
import org.openysm.showcase.geckolib3.core.molang.util.StringPool;
import org.openysm.showcase.molang.runtime.ExecutionContext;
import org.openysm.showcase.molang.runtime.PublishedExecution;

public class Defer extends ContextFunction<Object> {
    @Override
    public Object eval(ExecutionContext<IContext<Object>> context, ArgumentCollection arguments) {
        AnimationControllerContext animationControllerContext;
        int i;
        if (context.restricted() && (!context.isPublishedRoot() || arguments.size() == 0 || arguments.size() > 17)) {
            return null;
        }
        if (context.entity().isClientSide() && (animationControllerContext = context.entity().animationControllerContext()) != null
                && (i = arguments.getStringId(context, 0)) != StringPool.EMPTY_ID
                && context.claimEffect(PublishedExecution.Effect.DEFER, 1) > 0) {
            animationControllerContext.captureArguments(context, i, arguments, 1);
            return null;
        }
        return null;
    }
}