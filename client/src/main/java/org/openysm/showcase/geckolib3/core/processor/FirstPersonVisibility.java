package org.openysm.showcase.geckolib3.core.processor;

import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import org.openysm.showcase.client.animation.condition.ConditionManager;
import org.openysm.showcase.client.model.FirstPersonParts;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;
import org.openysm.showcase.geckolib3.core.controller.IAnimationController;
import org.openysm.showcase.geckolib3.core.util.TransitionVector3f;
import org.openysm.showcase.geckolib3.geo.render.built.GeoModel;

import java.util.Arrays;
import java.util.BitSet;

/** Records the visibility contributed by item actions while the normal pose is evaluated. */
public final class FirstPersonVisibility {
    public static final int MAIN = 1;
    public static final int OFF = 2;
    private static final int ATTACK = 4;

    private final FirstPersonParts parts;
    private final Int2IntOpenHashMap boneIndices;
    private final Vector3f[] heldScales;
    private final byte[] contributions;
    private final BitSet delegatedScales = new BitSet();
    private final BitSet mixedScales = new BitSet();
    private int slot;
    private int pausedHolds;
    private final String[] activeItemAnimations = new String[6];
    // The use controller can be fading while the hold controller already evaluates a different stack.
    private final String[] centeredUses = new String[2];

    FirstPersonVisibility(GeoModel mesh, FirstPersonParts parts) {
        this.parts = parts;
        int size = mesh.topLevelBones().size();
        boneIndices = new Int2IntOpenHashMap(size);
        boneIndices.defaultReturnValue(-1);
        heldScales = new Vector3f[size];
        contributions = new byte[size];
        for (int i = 0; i < size; i++) {
            boneIndices.put(mesh.topLevelBones().get(i).getBoneId(), i);
            heldScales[i] = new Vector3f();
        }
    }

    void begin() {
        Arrays.fill(contributions, (byte) 0);
        Arrays.fill(activeItemAnimations, null);
        pausedHolds = 0;
        for (int i = 0; i < heldScales.length; i++) {
            heldScales[i].set(1);
        }
    }

    void controller(IAnimationController<?> controller, LivingEntity player, ConditionManager items) {
        String name = controller.getName();
        InteractionHand swingHand = player.swingingArm;
        InteractionHand useHand = player.getUsedItemHand();
        int selector = switch (name) {
            case "player.hold_mainhand" -> 0;
            case "player.hold_offhand" -> 1;
            case "player.use" -> useHand == InteractionHand.OFF_HAND ? 3 : 2;
            case "player.swing" -> swingHand == InteractionHand.OFF_HAND ? 5 : 4;
            default -> -1;
        };
        if (selector >= 0) {
            var clip = controller.selectedClip();
            if (clip != null) {
                activeItemAnimations[selector] = clip.animationName;
                if (selector < 2 && controller.isPosePaused()) pausedHolds |= 1 << selector;
            }
        }
        if (name.startsWith("player.pre_swing_") || name.startsWith("player.post_swing_")) {
            slot = ATTACK | bit(swingHand);
        } else if (name.startsWith("player.pre_use_") || name.startsWith("player.post_use_")) {
            slot = ATTACK | bit(useHand);
        } else slot = switch (name) {
            case "player.hold_mainhand" -> MAIN;
            case "player.hold_offhand" -> OFF;
            case "player.swing", "player.pre_swing", "player.post_swing" -> ATTACK | bit(swingHand);
            case "player.use", "player.pre_use", "player.post_use", "player.fire" -> ATTACK | bit(useHand);
            default -> 0;
        };
        // Some authors signal a combo from the item action and play its geometry in a
        // parallel controller. Don't classify parallel idle/costume tracks as attacks.
        delegatedScales.clear();
        if (slot == 0 && name.startsWith("player.parallel_")) {
            String swing = delegatedHold(player, items, swingHand, false);
            String use = delegatedHold(player, items, useHand, true);
            if (swing != null || use != null) {
                mixedScales.clear();
                controller.forEachSelectedClip(clip -> {
                    boolean attack = swing != null && parts.drivesBoundItem(clip, swing, swingHand)
                            || use != null && parts.drivesBoundItem(clip, use, useHand);
                    BitSet scales = attack ? delegatedScales : mixedScales;
                    for (var track : clip.boneAnimations) {
                        int index = boneIndices.get(track.boneId);
                        if (index >= 0 && !track.scaleKeyFrames.isEmpty()) scales.set(index);
                    }
                });
                // The animation engine already blended these sources. Treat a scale shared
                // with an unrelated slot as part of the baseline rather than guessing its origin.
                delegatedScales.andNot(mixedScales);
            }
        }
    }

    private @Nullable String delegatedHold(LivingEntity player, ConditionManager items, InteractionHand hand, boolean use) {
        if (hand == null) return null;
        boolean main = hand == InteractionHand.MAIN_HAND;
        String hold = activeHold(hand);
        if (hold == null || !parts.hasBinding(hold)) return null;
        var stack = player.getItemInHand(hand);
        if (!matchesHold(hand, (main ? items.getHoldMainhand() : items.getHoldOffhand()).heldClip(player, hand, stack))) return null;
        String action = use ? activeUse(hand) : activeSwing(hand);
        if (action == null) return null;
        String expected = use ? (main ? items.getUseMainhand() : items.getUseOffhand()).doTest(stack)
                : (main ? items.getSwingMainhand() : items.getSwingOffhand()).doTest(stack);
        return parts.matchesAction(expected, action, hold, false) ? hold : null;
    }

    void scale(int boneId, TransitionVector3f value) {
        int index = boneIndices.get(boneId);
        if (index < 0) return;
        int contribution = delegatedScales.get(index) ? ATTACK : slot;
        if ((contribution & ATTACK) == 0) value.applyLinearBlendTo(heldScales[index]);
        contributions[index] |= (byte) contribution;
    }

    public boolean matchesHold(InteractionHand hand, String expected) {
        String active = activeHold(hand);
        // A paused controller can still belong to the stack that was just put away.
        return holdPaused(hand) ? expected.equals(active) : parts.matchesAction(expected, active, null, false);
    }

    public String activeHold(InteractionHand hand) {
        return activeItemAnimations[hand == InteractionHand.MAIN_HAND ? 0 : 1];
    }

    public String activeUse(InteractionHand hand) {
        return activeItemAnimations[hand == InteractionHand.MAIN_HAND ? 2 : 3];
    }

    public void setCenteredUse(InteractionHand hand, @Nullable String clip) {
        centeredUses[hand == InteractionHand.MAIN_HAND ? 0 : 1] = clip;
    }

    public boolean wasCenteredUse(InteractionHand hand, String clip) {
        return clip.equals(centeredUses[hand == InteractionHand.MAIN_HAND ? 0 : 1]);
    }

    public boolean holdPaused(InteractionHand hand) {
        return (pausedHolds & bit(hand)) != 0;
    }

    public boolean hiddenBeforeAttack(int index) {
        return collapsed(heldScales[index]);
    }

    public boolean attackChanges(int index) {
        return (contributions[index] & ATTACK) != 0;
    }

    public String activeSwing(InteractionHand hand) {
        return activeItemAnimations[hand == InteractionHand.MAIN_HAND ? 4 : 5];
    }

    private static int bit(InteractionHand hand) {
        return hand == InteractionHand.MAIN_HAND ? MAIN : hand == InteractionHand.OFF_HAND ? OFF : 0;
    }

    private static boolean collapsed(Vector3f scale) {
        return scale.x == 0 || scale.y == 0 || scale.z == 0;
    }
}
