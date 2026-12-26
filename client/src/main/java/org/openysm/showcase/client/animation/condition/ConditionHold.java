package org.openysm.showcase.client.animation.condition;

import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.FishingRodItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.jetbrains.annotations.Nullable;
import org.openysm.showcase.util.ItemTagsConstants;

public class ConditionHold extends ItemAnimationCondition {
    public ConditionHold(InteractionHand hand) {
        super(hand == InteractionHand.MAIN_HAND ? "hold_mainhand" : "hold_offhand",
                hand == InteractionHand.MAIN_HAND ? "hold_mainhand:empty" : "hold_offhand:empty");
    }

    /** Keep the hand overlay and the body controller on the same state-specific clip. */
    public static @Nullable String stateClip(LivingEntity entity, InteractionHand hand, ItemStack stack) {
        if (stack.is(Items.CROSSBOW) && CrossbowItem.isCharged(stack)) {
            return hand == InteractionHand.MAIN_HAND ? "hold_mainhand:charged_crossbow" : "hold_offhand:charged_crossbow";
        }
        if (hand == InteractionHand.MAIN_HAND && entity instanceof Player player && player.fishing != null
                && (stack.getItem() instanceof FishingRodItem || stack.is(ItemTagsConstants.FISHING_RODS))) {
            return "hold_mainhand:fishing";
        }
        return null;
    }

    public String heldClip(LivingEntity entity, InteractionHand hand, ItemStack stack) {
        var state = stateClip(entity, hand, stack);
        return state == null ? doTest(stack) : state;
    }
}
