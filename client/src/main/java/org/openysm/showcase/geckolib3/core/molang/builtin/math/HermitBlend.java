package org.openysm.showcase.geckolib3.core.molang.builtin.math;

import org.openysm.showcase.molang.runtime.ExecutionContext;
import org.openysm.showcase.molang.runtime.Function;

public class HermitBlend implements Function {
    @Override
    public Object evaluate(ExecutionContext<?> context, ArgumentCollection arguments) {
        double t = arguments.getAsFloat(context, 0);
        return t * t * (3 - 2 * t);
    }

    @Override
    public boolean validateArgumentSize(int size) {
        return size == 1;
    }
}