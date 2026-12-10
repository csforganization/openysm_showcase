package org.openysm.showcase.client.animation.molang.functions.ysm;

import org.openysm.showcase.util.InputUtil;
import org.openysm.showcase.client.input.InputStateKey;
import org.openysm.showcase.molang.runtime.ExecutionContext;
import org.openysm.showcase.molang.runtime.Function;
import org.openysm.showcase.geckolib3.core.molang.context.IContext;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public class InputKeyDetectionFunction {

    private static boolean canReadInput(ExecutionContext<?> context) {
        if (!context.restricted()) return true;
        return context.isPublishedRoot() && context.entity() instanceof IContext<?> animation
                && animation.mc().player != null && animation.mc().player == animation.entity()
                && animation.geoInstance().getEntity() == animation.entity();
    }

    public static class Keyboard implements Function {
        @Override
        @Nullable
        public Object evaluate(@NotNull ExecutionContext<?> context, @NotNull Function.ArgumentCollection arguments) {
            if (!canReadInput(context) || !InputUtil.isPlayerReady()) {
                return false;
            }
            for (int i = 0; i < arguments.size(); i++) {
                int keycode = arguments.getAsInt(context, i);
                if (32 <= keycode && keycode <= 348 && InputStateKey.keyStates[keycode]) {
                    return true;
                }
            }
            return false;
        }

        @Override
        public boolean validateArgumentSize(int size) {
            return size >= 1;
        }
    }

    public static class Mouse implements Function {
        @Override
        @Nullable
        public Object evaluate(@NotNull ExecutionContext<?> context, @NotNull Function.ArgumentCollection arguments) {
            if (!canReadInput(context) || !InputUtil.isPlayerReady()) {
                return false;
            }
            int keycode = arguments.getAsInt(context, 0);
            if (0 <= keycode && keycode <= 7) {
                return InputStateKey.mouseStates[keycode];
            }
            return false;
        }

        @Override
        public boolean validateArgumentSize(int size) {
            return size == 1;
        }
    }
}