package org.openysm.showcase.client.model;

import it.unimi.dsi.fastutil.ints.IntList;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import net.minecraft.world.InteractionHand;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;
import org.openysm.showcase.geckolib3.core.builder.Animation;
import org.openysm.showcase.geckolib3.core.keyframe.bone.BoneKeyFrame;
import org.openysm.showcase.geckolib3.core.processor.FirstPersonVisibility;
import org.openysm.showcase.geckolib3.geo.render.built.GeoModel;

import java.util.BitSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Binds legacy YSM item/action slots to their own first-person geometry, never the avatar mesh. */
public final class FirstPersonParts {
    private static final int ANIMATION_STRIDE = 12;
    private static final int CACHED_SELECTIONS = 12;
    private static final byte EFFECT = 3;
    private static final byte EXCLUDED = 4;
    private final GeoModel source;
    private final BitSet skeleton = new BitSet();
    private final Map<String, ItemBinding> openedByAction = new HashMap<>();
    private final LinkedHashMap<BitSet, GeoModel> selectedMeshes = new LinkedHashMap<>(16, 0.75f, true);

    FirstPersonParts(GeoModel source, Map<String, Animation> animations) {
        this.source = source;
        var bones = source.bakedBones();
        var indices = new HashMap<String, Integer>();
        var byId = new HashMap<Integer, Integer>();
        for (int i = 0; i < bones.size(); i++) {
            indices.put(bones.get(i).name, i);
            byId.put(source.topLevelBones().get(i).getBoneId(), i);
        }
        var anchors = new IntOpenHashSet(source.headIds);
        anchors.addAll(source.rightHandIds);
        anchors.addAll(source.leftHandIds);
        source.extraLeftHandGroups.forEach(anchors::addAll);
        source.extraRightHandGroups.forEach(anchors::addAll);
        boolean[] subtreeGeometry = new boolean[bones.size()];
        for (int step = bones.size() - 1; step >= 0; step--) {
            int i = source.boneAtEvaluationStep(step);
            var bone = bones.get(i);
            subtreeGeometry[i] |= !bone.cubes.isEmpty();
            if (bone.parentIdx >= 0) subtreeGeometry[bone.parentIdx] |= subtreeGeometry[i];
            if (skeleton.get(i) || anchors.contains(source.topLevelBones().get(i).getBoneId())
                    || bone.name.equals("RightArm") || bone.name.equals("LeftArm")) {
                skeleton.set(i);
                if (bone.parentIdx >= 0) skeleton.set(bone.parentIdx);
            }
        }
        // A face/hood branch must not become an attack effect when the author swaps it during a swing.
        int head = source.headIds.isEmpty() ? -1 : byId.getOrDefault(source.headIds.getInt(source.headIds.size() - 1), -1);
        BitSet excludedSubtrees = new BitSet();
        for (int step = 0; step < bones.size(); step++) {
            int i = source.boneAtEvaluationStep(step);
            var bone = bones.get(i);
            if (i == head || bone.name.equals("AllHead") || bone.partMask == 3
                    || bone.parentIdx >= 0 && excludedSubtrees.get(bone.parentIdx)) excludedSubtrees.set(i);
        }
        skeleton.or(excludedSubtrees);
        animations.forEach((name, clip) -> {
            InteractionHand hand = hand(name);
            if (hand == null || clip.boneAnimations.isEmpty()) return;
            IntList path = hand == InteractionHand.MAIN_HAND ? source.rightHandIds : source.leftHandIds;
            if (path.isEmpty()) return;
            int locator = byId.getOrDefault(path.getInt(path.size() - 1), -1);
            if (locator < 0) return;
            ItemBinding binding = boundItemBranch(clip, indices, bones, subtreeGeometry, path, locator, hand);
            if (binding != null) openedByAction.put(name, binding);
        });
    }

    private static boolean selector(String name, String prefix) {
        if (!name.startsWith(prefix) || name.length() <= prefix.length() + 1) return false;
        char separator = name.charAt(prefix.length());
        return separator == ':' || separator == '$' || separator == '#';
    }

    private static @Nullable InteractionHand hand(String name) {
        if (selector(name, "hold_mainhand") && !name.equals("hold_mainhand:empty")
                || selector(name, "use_mainhand") || selector(name, "swing")) return InteractionHand.MAIN_HAND;
        if (selector(name, "hold_offhand") && !name.equals("hold_offhand:empty")
                || selector(name, "use_offhand") || selector(name, "swing_offhand")) return InteractionHand.OFF_HAND;
        return null;
    }

    private @Nullable ItemBinding boundItemBranch(Animation animation, Map<String, Integer> indices,
                                                    List<GeoModel.BakedBone> bones, boolean[] subtreeGeometry,
                                                    IntList locatorPath, int locator, InteractionHand hand) {
        var candidates = new BitSet(bones.size());
        var keyed = new BitSet(bones.size());
        List<BoneKeyFrame> locatorScale = List.of();
        for (var track : animation.boneAnimations) {
            Integer index = indices.get(track.boneName);
            if (index == null) continue;
            keyed.set(index);
            if (index == locator) locatorScale = track.scaleKeyFrames;
            if (!skeleton.get(index) && subtreeGeometry[index]
                    && track.scaleKeyFrames.stream().anyMatch(frame -> frame.zeroAxes() != 7)
                    && sharesHandFrame(index, locator, locatorPath, hand, bones)) candidates.set(index);
        }
        if (candidates.isEmpty() || locatorScale.stream().noneMatch(frame -> frame.zeroAxes() == 7)) return null;
        int root = -1;
        for (int i = candidates.nextSetBit(0); i >= 0; i = candidates.nextSetBit(i + 1)) {
            boolean hasSelectedAncestor = false;
            for (int parent = bones.get(i).parentIdx; parent >= 0; parent = bones.get(parent).parentIdx) {
                if (candidates.get(parent)) { hasSelectedAncestor = true; break; }
            }
            if (hasSelectedAncestor) continue;
            if (root >= 0) return null; // Multiple unrelated branches in the hand frame are ambiguous.
            root = i;
        }
        BitSet mesh = new BitSet(bones.size());
        for (int step = 0; step < bones.size(); step++) {
            int i = source.boneAtEvaluationStep(step);
            int parent = bones.get(i).parentIdx;
            if (!skeleton.get(i) && (i == root || parent >= 0 && mesh.get(parent))) mesh.set(i);
        }
        var stableScales = new HashMap<Integer, Vector3f>();
        if (locatorScale.stream().allMatch(frame -> frame.zeroAxes() == 7)) {
            for (var track : animation.boneAnimations) {
                Integer index = indices.get(track.boneName);
                if (index == null || !mesh.get(index)) continue;
                var fixed = constantScale(track.scaleKeyFrames);
                if (fixed != null) stableScales.put(index, fixed);
            }
        }
        keyed.and(mesh);
        return new ItemBinding(mesh, keyed, locator, root, stableScales);
    }

    private boolean sharesHandFrame(int index, int locator, IntList path, InteractionHand hand, List<GeoModel.BakedBone> bones) {
        int terminalParent = bones.get(locator).parentIdx;
        if (terminalParent >= 0 && bones.get(index).parentIdx == terminalParent) return true;
        int armPart = hand == InteractionHand.MAIN_HAND ? 2 : 1;
        for (int parent = bones.get(index).parentIdx; parent >= 0; parent = bones.get(parent).parentIdx) {
            if (bones.get(parent).partMask == armPart && path.contains(source.topLevelBones().get(parent).getBoneId())) return true;
        }
        return false;
    }

    private static @Nullable Vector3f constantScale(List<BoneKeyFrame> frames) {
        Vector3f value = null;
        for (var frame : frames) {
            var point = frame.constantPoint();
            if (point == null || !point.isFinite() || value != null && !value.equals(point)) return null;
            value = point;
        }
        return value;
    }

    public boolean hasBinding(String action) {
        return openedByAction.containsKey(action);
    }

    public Selection select(float[] pose, FirstPersonVisibility visibility, @Nullable String mainAction, @Nullable String offAction,
                            boolean mainGripHidden, boolean offGripHidden) {
        var main = openedByAction.get(mainAction);
        var off = openedByAction.get(offAction);
        boolean shared = main != null && off != null && main.mesh().intersects(off.mesh());
        boolean continueMain = !shared && pausedHold(main, mainAction, visibility, InteractionHand.MAIN_HAND);
        boolean continueOff = !shared && pausedHold(off, offAction, visibility, InteractionHand.OFF_HAND);
        boolean drawMain = !shared && main != null && (mainGripHidden || continueMain);
        boolean drawOff = !shared && off != null && (offGripHidden || continueOff);
        float[] itemPose = continueMain || continueOff ? pose.clone() : pose;
        if (continueMain) restoreScales(itemPose, main, visibility);
        if (continueOff) restoreScales(itemPose, off, visibility);

        // Ownership follows the evaluated clip through its ending transition, even if the held
        // stack was released, removed, or is no longer drawing in the hand. That fade-out is not FX.
        BitSet itemTracks = new BitSet();
        for (var hand : InteractionHand.values()) {
            reserveItemTracks(itemTracks, visibility.activeHold(hand), false);
            reserveItemTracks(itemTracks, visibility.activeUse(hand), true);
            reserveItemTracks(itemTracks, visibility.activeSwing(hand), true);
        }
        var bones = source.bakedBones();
        boolean[] rawVisible = new boolean[bones.size()];
        boolean[] itemVisible = new boolean[bones.size()];
        byte[] role = new byte[bones.size()];
        BitSet effects = new BitSet(), mainItem = new BitSet(), offItem = new BitSet();
        for (int step = 0; step < bones.size(); step++) {
            int i = source.boneAtEvaluationStep(step);
            var bone = bones.get(i);
            int parent = bone.parentIdx;
            int offset = i * ANIMATION_STRIDE;
            rawVisible[i] = (parent < 0 || rawVisible[parent] && pose[parent * ANIMATION_STRIDE + 10] == 0)
                    && visibleScale(pose, offset);
            itemVisible[i] = (parent < 0 || itemVisible[parent] && itemPose[parent * ANIMATION_STRIDE + 10] == 0)
                    && visibleScale(itemPose, offset);
            if (skeleton.get(i)) continue;
            boolean inMain = main != null && main.mesh().get(i);
            boolean inOff = off != null && off.mesh().get(i);
            byte parentRole = parent < 0 ? 0 : role[parent];
            if (shared && (inMain || inOff)) {
                role[i] = EXCLUDED;
            } else if (!itemTracks.get(i) && (parentRole == EFFECT || visibility.attackChanges(i) && visibility.hiddenBeforeAttack(i))) {
                role[i] = EFFECT;
            } else if (inMain) {
                role[i] = drawMain ? FirstPersonVisibility.MAIN : EXCLUDED;
            } else if (inOff) {
                role[i] = drawOff ? FirstPersonVisibility.OFF : EXCLUDED;
            }
            if (pose[offset + 9] != 0 || bone.cubes.isEmpty()) continue;
            if (role[i] == EFFECT && rawVisible[i]) effects.set(i);
            if (itemVisible[i]) {
                if (role[i] == FirstPersonVisibility.MAIN) mainItem.set(i);
                else if (role[i] == FirstPersonVisibility.OFF) offItem.set(i);
            }
        }
        return new Selection(mesh(effects), mesh(mainItem), mesh(offItem), itemPose,
                drawMain, drawOff, continueMain, continueOff);
    }

    private void reserveItemTracks(BitSet tracks, @Nullable String clip, boolean attack) {
        var binding = openedByAction.get(clip);
        if (binding == null) return;
        // A bound attack clip also drives FX under the weapon. Its grip-bound root proves
        // item ownership; only non-attack hold tracks establish it for individual children.
        if (attack) tracks.set(binding.root());
        else tracks.or(binding.keyed());
    }

    private static boolean pausedHold(@Nullable ItemBinding binding, @Nullable String action, FirstPersonVisibility visibility,
                                      InteractionHand hand) {
        if (binding == null || action == null || !action.equals(visibility.activeHold(hand)) || !visibility.holdPaused(hand)
                || visibility.attackChanges(binding.locator()) || visibility.attackChanges(binding.root())) return false;
        var fixed = binding.stableScales().get(binding.root());
        return fixed != null && validScale(fixed.x) && validScale(fixed.y) && validScale(fixed.z);
    }

    private static void restoreScales(float[] pose, ItemBinding binding, FirstPersonVisibility visibility) {
        // During the gap between clip end and the vanilla swing/use end, the hold controller is
        // paused. Restore only its static item scales to the viewmodel. Never reuse a previous pose,
        // touch the live world pose, overwrite an attack track, or clear a scripted hide flag.
        binding.stableScales().forEach((bone, scale) -> {
            if (visibility.attackChanges(bone)) return;
            int offset = bone * ANIMATION_STRIDE + 6;
            pose[offset] = scale.x;
            pose[offset + 1] = scale.y;
            pose[offset + 2] = scale.z;
        });
    }

    private static boolean visibleScale(float[] pose, int offset) {
        return validScale(pose[offset + 6]) && validScale(pose[offset + 7]) && validScale(pose[offset + 8]);
    }

    private static boolean validScale(float scale) {
        return scale != 0f && Float.isFinite(scale);
    }

    private synchronized @Nullable GeoModel mesh(BitSet selection) {
        if (selection.isEmpty()) return null;
        var mesh = selectedMeshes.computeIfAbsent(selection, source::geometrySubset);
        if (selectedMeshes.size() > CACHED_SELECTIONS) {
            var iterator = selectedMeshes.entrySet().iterator();
            var eldest = iterator.next();
            iterator.remove();
            eldest.getValue().freeNativeCache();
        }
        return mesh;
    }

    synchronized void freeNativeCaches() {
        selectedMeshes.values().forEach(GeoModel::freeNativeCache);
        selectedMeshes.clear();
    }

    private record ItemBinding(BitSet mesh, BitSet keyed, int locator, int root, Map<Integer, Vector3f> stableScales) {}

    public record Selection(@Nullable GeoModel effects, @Nullable GeoModel mainItem, @Nullable GeoModel offItem,
                            float[] itemPose, boolean mainBound, boolean offBound, boolean mainPaused, boolean offPaused) {}
}
