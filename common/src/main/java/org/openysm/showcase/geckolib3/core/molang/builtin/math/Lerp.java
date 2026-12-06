package org.openysm.showcase.geckolib3.core.molang.builtin.math;

import org.openysm.showcase.geckolib3.util.Interpolations;
import org.openysm.showcase.molang.runtime.ExecutionContext;
import org.openysm.showcase.molang.runtime.Function;

public class Lerp implements Function {
    @Override
    public Object evaluate(ExecutionContext<?> context, ArgumentCollection arguments) {
        return Interpolations.lerp(arguments.getAsFloat(context, 0),
                arguments.getAsFloat(context, 1),
                arguments.getAsFloat(context, 2));
    }

    @Override
    public boolean validateArgumentSize(int size) {
        return size == 3;
    }
}