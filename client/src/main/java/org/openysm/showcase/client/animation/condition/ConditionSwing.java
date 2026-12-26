package org.openysm.showcase.client.animation.condition;

import net.minecraft.world.InteractionHand;

public class ConditionSwing extends ItemAnimationCondition {
    public ConditionSwing(InteractionHand hand) {
        super(hand == InteractionHand.MAIN_HAND ? "swing" : "swing_offhand", "");
    }
}
