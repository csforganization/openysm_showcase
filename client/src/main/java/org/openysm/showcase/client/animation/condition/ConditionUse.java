package org.openysm.showcase.client.animation.condition;

import net.minecraft.world.InteractionHand;

public class ConditionUse extends ItemAnimationCondition {
    public ConditionUse(InteractionHand hand) {
        super(hand == InteractionHand.MAIN_HAND ? "use_mainhand" : "use_offhand", "");
    }
}
