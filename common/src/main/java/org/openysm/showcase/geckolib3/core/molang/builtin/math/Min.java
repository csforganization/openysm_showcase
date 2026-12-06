package org.openysm.showcase.geckolib3.core.molang.builtin.math;

import org.openysm.showcase.molang.runtime.ExecutionContext;
import org.openysm.showcase.molang.runtime.Function;

public class Min implements Function {
    @Override
    public Object evaluate(ExecutionContext<?> context, ArgumentCollection arguments) {
        return Math.min(arguments.getAsFloat(context, 0),
                arguments.getAsFloat(context, 1));
    }

    @Override
    public boolean validateArgumentSize(int size) {
        return size == 2;
    }
}