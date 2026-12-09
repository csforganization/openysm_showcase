package org.openysm.showcase.geckolib3.core.processor;

import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import net.minecraft.world.InteractionHand;
import org.joml.Vector3f;
import org.openysm.showcase.geckolib3.core.controller.IAnimationController;
import org.openysm.showcase.geckolib3.core.util.TransitionVector3f;
import org.openysm.showcase.geckolib3.geo.render.built.GeoModel;

import java.util.Arrays;

/** Records the visibility contributed by item actions while the normal pose is evaluated. */
public final class FirstPersonVisibility {
    public static final int MAIN = 1;
    public static final int OFF = 2;
    private static final int ATTACK = 4;

    private final Int2IntOpenHashMap boneIndices;
    private final Vector3f[] heldScales;
    private final byte[] contributions;
    private int slot;
    private int pausedHolds;
    private final String[] activeItemAnimations = new String[6];

    FirstPersonVisibility(GeoModel mesh) {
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

    void controller(IAnimationController<?> controller, InteractionHand swingHand, InteractionHand useHand) {
        String name = controller.getName();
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
    }

    void scale(int boneId, TransitionVector3f value) {
        int index = boneIndices.get(boneId);
        if (index < 0) return;
        if ((slot & ATTACK) == 0) value.applyLinearBlendTo(heldScales[index]);
        contributions[index] |= (byte) slot;
    }

    public String activeHold(InteractionHand hand) {
        return activeItemAnimations[hand == InteractionHand.MAIN_HAND ? 0 : 1];
    }

    public String activeUse(InteractionHand hand) {
        return activeItemAnimations[hand == InteractionHand.MAIN_HAND ? 2 : 3];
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
