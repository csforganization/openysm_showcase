package org.openysm.showcase.geckolib3.core.molang.builtin.math;

import org.openysm.showcase.geckolib3.core.molang.context.IContext;
import org.openysm.showcase.geckolib3.core.molang.funciton.ContextFunction;
import org.openysm.showcase.molang.runtime.ExecutionContext;
import net.minecraft.util.RandomSource;

public class DieRollInteger extends ContextFunction<Object> {
    @Override
    public boolean validateArgumentSize(int size) {
        return size == 3;
    }

    @Override
    protected Object eval(ExecutionContext<IContext<Object>> context, ArgumentCollection arguments) {
        int i = Math.round(arguments.getAsFloat(context, 0));
        int first = arguments.getAsInt(context, 1);
        int second = arguments.getAsInt(context, 2);
        long total = 0;
        RandomSource rnd = context.entity().random();
        if (context.restricted()) {
            i = Math.min(Math.max(i, 0), 1_024);
            context.spend(i);
        }
        if (first == second) total = (long) Math.max(i, 0) * first;
        else while (i-- > 0) total += RandomInteger.sample(rnd, first, second);
        if (total >= Integer.MIN_VALUE && total <= Integer.MAX_VALUE) return (int) total;
        return (double) total;
    }
}