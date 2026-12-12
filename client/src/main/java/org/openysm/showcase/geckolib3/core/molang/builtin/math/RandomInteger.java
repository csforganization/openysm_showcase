package org.openysm.showcase.geckolib3.core.molang.builtin.math;

import net.minecraft.util.RandomSource;
import org.openysm.showcase.geckolib3.core.molang.context.IContext;
import org.openysm.showcase.geckolib3.core.molang.funciton.ContextFunction;
import org.openysm.showcase.molang.runtime.ExecutionContext;

public class RandomInteger extends ContextFunction<Object> {
    @Override
    public boolean validateArgumentSize(int size) {
        return size == 2;
    }

    @Override
    protected Object eval(ExecutionContext<IContext<Object>> context, ArgumentCollection arguments) {
        int first = arguments.getAsInt(context, 0);
        int second = arguments.getAsInt(context, 1);
        return sample(context.entity().random(), first, second);
    }

    static int sample(RandomSource random, int first, int second) {
        if (first == second) return first;
        int low = Math.min(first, second);
        long span = (long) Math.max(first, second) - low;
        // Keep the existing exclusive upper bound and RNG sequence for ordinary ranges.
        if (span <= Integer.MAX_VALUE) return low + random.nextInt((int) span);
        return (int) (low + (long) (random.nextDouble() * span));
    }
}