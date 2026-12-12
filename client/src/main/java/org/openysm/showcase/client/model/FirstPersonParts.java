package org.openysm.showcase.client.model;

import it.unimi.dsi.fastutil.ints.IntList;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import net.minecraft.world.InteractionHand;
import org.jetbrains.annotations.Nullable;
import org.openysm.showcase.geckolib3.core.builder.Animation;
import org.openysm.showcase.geckolib3.core.keyframe.bone.BoneKeyFrame;
import org.openysm.showcase.geckolib3.core.processor.FirstPersonVisibility;
import org.openysm.showcase.geckolib3.geo.render.built.GeoModel;

import java.util.BitSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Extracts independent attack effects without drawing the body or its held props in first person. */
public final class FirstPersonParts {
    private static final int ANIMATION_STRIDE = 12;
    private static final int CACHED_SELECTIONS = 12;
    private final GeoModel source;
    private final BitSet skeleton = new BitSet();
    private final IntOpenHashSet nonDrawingBones = new IntOpenHashSet();
    private final Map<Integer, Integer> boneIndices = new HashMap<>();
    private final Map<String, ItemBinding> openedByAction = new HashMap<>();
    private final Map<String, ItemBinding> centeredByUse = new HashMap<>();
    private final LinkedHashMap<BitSet, GeoModel> selectedMeshes = new LinkedHashMap<>(16, 0.75f, true);

    FirstPersonParts(GeoModel source, Map<String, Animation> animations) {
        this.source = source;
        var bones = source.bakedBones();
        var indices = new HashMap<String, Integer>();
        for (int i = 0; i < bones.size(); i++) {
            indices.put(bones.get(i).name, i);
            boneIndices.put(source.topLevelBones().get(i).getBoneId(), i);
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
            if (!subtreeGeometry[i]) nonDrawingBones.add(source.topLevelBones().get(i).getBoneId());
            if (bone.parentIdx >= 0) subtreeGeometry[bone.parentIdx] |= subtreeGeometry[i];
            if (skeleton.get(i) || anchors.contains(source.topLevelBones().get(i).getBoneId())
                    || switch (bone.name) {
                        case "RightArm", "LeftArm", "RightForeArm", "LeftForeArm", "RightHand", "LeftHand" -> true;
                        default -> false;
                    }) {
                skeleton.set(i);
                if (bone.parentIdx >= 0) skeleton.set(bone.parentIdx);
            }
        }
        // A face/hood branch must not become an attack effect when the author swaps it during a swing.
        int head = source.headIds.isEmpty() ? -1 : boneIndices.getOrDefault(source.headIds.getInt(source.headIds.size() - 1), -1);
        BitSet excludedSubtrees = new BitSet();
        for (int step = 0; step < bones.size(); step++) {
            int i = source.boneAtEvaluationStep(step);
            var bone = bones.get(i);
            if (i == head || bone.name.equals("AllHead") || bone.partMask == 3
                    || bone.parentIdx >= 0 && excludedSubtrees.get(bone.parentIdx)) excludedSubtrees.set(i);
        }
        skeleton.or(excludedSubtrees);
        int bothArms = sharedArmParent(indices, bones);
        animations.forEach((name, clip) -> {
            InteractionHand hand = hand(name);
            if (hand == null || clip.boneAnimations.isEmpty()) return;
            IntList path = gripPath(hand);
            int locator = gripIndex(path);
            if (locator < 0) return;
            int sharedFrame = name.startsWith("use_") ? bothArms : -1;
            ItemBinding binding = boundItemBranch(clip, bones, subtreeGeometry, path, locator, hand, -1);
            if (binding != null) openedByAction.put(name, binding);
            if (sharedFrame >= 0) {
                ItemBinding centered = boundItemBranch(clip, bones, subtreeGeometry, path, locator, hand, sharedFrame);
                if (centered != null) centeredByUse.put(name, centered);
            }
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

    private IntList gripPath(InteractionHand hand) {
        return hand == InteractionHand.MAIN_HAND ? source.rightHandIds : source.leftHandIds;
    }

    private int gripIndex(IntList path) {
        return path.isEmpty() ? -1 : boneIndices.getOrDefault(path.getInt(path.size() - 1), -1);
    }

    private static int sharedArmParent(Map<String, Integer> names, List<GeoModel.BakedBone> bones) {
        Integer left = names.get("LeftArm"), right = names.get("RightArm");
        if (left == null || right == null) return -1;
        int parent = bones.get(left).parentIdx;
        return parent >= 0 && bones.get(right).parentIdx == parent && bones.get(parent).cubes.isEmpty() ? parent : -1;
    }

    private @Nullable ItemBinding boundItemBranch(Animation animation, List<GeoModel.BakedBone> bones,
                                                    boolean[] subtreeGeometry, IntList path, int locator,
                                                    InteractionHand hand, int sharedFrame) {
        var candidates = new BitSet(bones.size());
        var keyed = new BitSet(bones.size());
        var collapsed = new BitSet(bones.size());
        boolean centered = sharedFrame >= 0;
        IntList otherPath = centered ? gripPath(hand == InteractionHand.MAIN_HAND ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND)
                : IntList.of();
        int otherLocator = gripIndex(otherPath);
        boolean controlsGrip = false, controlsOtherGrip = false;
        for (var track : animation.boneAnimations) {
            int index = boneIndices.getOrDefault(track.boneId, -1);
            if (index < 0) continue;
            keyed.set(index);
            var frames = track.scaleKeyFrames;
            if (frames.isEmpty()) continue;
            if (frames.stream().anyMatch(FirstPersonParts::mayHideGrip)) {
                controlsGrip |= isGripTrack(track.boneId, index, locator, path);
                controlsOtherGrip |= isGripTrack(track.boneId, index, otherLocator, otherPath);
            }
            if (frames.stream().allMatch(frame -> frame.zeroAxes() == 7)) {
                collapsed.set(index);
                continue;
            }
            if (skeleton.get(index) || !subtreeGeometry[index]) continue;
            if (centered ? inSeparateArmBranch(index, sharedFrame, bones) : sharesHandFrame(index, locator, path, hand, bones)) {
                candidates.set(index);
            }
        }
        // A centered use must hide both grips and displace the same stack's resting prop.
        if (!controlsGrip || candidates.isEmpty() || centered && (!controlsOtherGrip || collapsed.isEmpty())) return null;
        BitSet roots = new BitSet(bones.size());
        for (int i = candidates.nextSetBit(0); i >= 0; i = candidates.nextSetBit(i + 1)) {
            boolean hasSelectedAncestor = false;
            for (int parent = bones.get(i).parentIdx; parent >= 0; parent = bones.get(parent).parentIdx) {
                if (candidates.get(parent)) { hasSelectedAncestor = true; break; }
            }
            if (!hasSelectedAncestor) roots.set(i);
        }
        BitSet mesh = new BitSet(bones.size());
        for (int step = 0; step < bones.size(); step++) {
            int i = source.boneAtEvaluationStep(step);
            int parent = bones.get(i).parentIdx;
            if (!skeleton.get(i) && (roots.get(i) || parent >= 0 && mesh.get(parent))) mesh.set(i);
        }
        keyed.and(mesh);
        return new ItemBinding(mesh, keyed, locator, roots, centered ? collapsed : null);
    }

    private boolean isGripTrack(int id, int index, int locator, IntList path) {
        // A locator-only parent may hide the stack. A body collapse is not a replacement signal.
        return index == locator || isNonDrawingBone(id) && path.contains(id);
    }

    private boolean inSeparateArmBranch(int index, int sharedFrame, List<GeoModel.BakedBone> bones) {
        for (int parent = bones.get(index).parentIdx; parent >= 0; parent = bones.get(parent).parentIdx) {
            if (parent == sharedFrame) return true;
            if (skeleton.get(parent)) break;
        }
        return false;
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

    private static boolean mayHideGrip(BoneKeyFrame frame) {
        // Treat dynamic scale tracks as possibly hiding the corresponding world-space stack.
        return frame.zeroAxes() == 7 || frame.constantPoint() == null;
    }

    /** A locator-only scale can hide the world stack without scaling authored surfaces. */
    private boolean isNonDrawingBone(int boneId) {
        return nonDrawingBones.contains(boneId);
    }

    /** A delegated action must control both the grip and a matching held branch. */
    public boolean drivesBoundItem(Animation clip, @Nullable String heldAction, InteractionHand hand) {
        var binding = openedByAction.get(heldAction);
        if (binding == null) return false;
        var path = gripPath(hand);
        boolean grip = false, item = false;
        for (var track : clip.boneAnimations) {
            if (track.scaleKeyFrames.isEmpty()) continue;
            int index = boneIndices.getOrDefault(track.boneId, -1);
            if (index < 0) continue;
            if (binding.roots().get(index)) item = true;
            if (isGripTrack(track.boneId, index, binding.locator(), path)
                    && track.scaleKeyFrames.stream().anyMatch(FirstPersonParts::mayHideGrip)) grip = true;
            if (grip && item) return true;
        }
        return false;
    }

    public boolean hasBinding(String action) {
        return openedByAction.containsKey(action);
    }

    private @Nullable ItemBinding binding(@Nullable String action, @Nullable String hold) {
        var centered = centeredByUse.get(action);
        var resting = centered == null ? null : openedByAction.get(hold);
        if (resting != null && centered.replacedRoots().intersects(resting.roots())) return centered;
        return openedByAction.get(action);
    }

    public @Nullable GeoModel selectEffects(float[] pose, FirstPersonVisibility visibility) {
        // Ownership follows the evaluated clip through its ending transition, even if the held
        // stack was released, removed, or is no longer drawing in the hand. That fade-out is not FX.
        BitSet itemTracks = new BitSet();
        var main = openedByAction.get(visibility.activeHold(InteractionHand.MAIN_HAND));
        var off = openedByAction.get(visibility.activeHold(InteractionHand.OFF_HAND));
        if (main != null && off != null && main.mesh().intersects(off.mesh())) {
            // A shared held prop is not an independent effect, even if only a child is animated by the swing.
            itemTracks.or(main.mesh());
            itemTracks.or(off.mesh());
        }
        for (var hand : InteractionHand.values()) {
            String hold = visibility.activeHold(hand);
            reserveItemTracks(itemTracks, hold, false, null);
            reserveItemTracks(itemTracks, visibility.activeUse(hand), true, hold);
            reserveItemTracks(itemTracks, visibility.activeSwing(hand), true, null);
        }
        var bones = source.bakedBones();
        boolean[] rawVisible = new boolean[bones.size()];
        boolean[] effectBranch = new boolean[bones.size()];
        BitSet effects = new BitSet();
        for (int step = 0; step < bones.size(); step++) {
            int i = source.boneAtEvaluationStep(step);
            var bone = bones.get(i);
            int parent = bone.parentIdx;
            int offset = i * ANIMATION_STRIDE;
            rawVisible[i] = (parent < 0 || rawVisible[parent] && pose[parent * ANIMATION_STRIDE + 10] == 0)
                    && visibleScale(pose, offset);
            if (skeleton.get(i) || itemTracks.get(i)) continue;
            effectBranch[i] = parent >= 0 && effectBranch[parent]
                    || visibility.attackChanges(i) && visibility.hiddenBeforeAttack(i);
            if (effectBranch[i] && rawVisible[i] && pose[offset + 9] == 0 && !bone.cubes.isEmpty()) effects.set(i);
        }
        return mesh(effects);
    }

    private void reserveItemTracks(BitSet tracks, @Nullable String clip, boolean attack, @Nullable String hold) {
        var binding = binding(clip, hold);
        if (binding == null) return;
        // A bound attack clip also drives FX under the weapon. Its grip-bound root proves
        // item ownership; only non-attack hold tracks establish it for individual children.
        if (attack) tracks.or(binding.roots());
        else tracks.or(binding.keyed());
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

    private record ItemBinding(BitSet mesh, BitSet keyed, int locator, BitSet roots,
                              @Nullable BitSet replacedRoots) {}

}
