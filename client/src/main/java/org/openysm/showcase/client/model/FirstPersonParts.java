package org.openysm.showcase.client.model;

import it.unimi.dsi.fastutil.ints.IntList;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import net.minecraft.world.InteractionHand;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;
import org.openysm.showcase.geckolib3.core.builder.Animation;
import org.openysm.showcase.geckolib3.core.keyframe.bone.BoneKeyFrame;
import org.openysm.showcase.geckolib3.core.processor.FirstPersonVisibility;
import org.openysm.showcase.geckolib3.geo.LayerTypeConstants;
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
        List<BoneKeyFrame> locatorScale = List.of();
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
            if (index == locator) locatorScale = frames;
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
        var stableScales = new HashMap<Integer, Vector3f>();
        if (!centered && !locatorScale.isEmpty()
                && locatorScale.stream().allMatch(frame -> frame.zeroAxes() == 7)) {
            for (var track : animation.boneAnimations) {
                int index = boneIndices.getOrDefault(track.boneId, -1);
                if (index < 0 || !mesh.get(index)) continue;
                var fixed = constantScale(track.scaleKeyFrames);
                if (fixed != null) stableScales.put(index, fixed);
            }
        }
        keyed.and(mesh);
        return new ItemBinding(mesh, keyed, locator, roots, stableScales, collapsed);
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
        // Dynamic tracks are candidates only; replacing the stack still requires the evaluated
        // grip to be hidden in this frame. No author expression is evaluated here.
        return frame.zeroAxes() == 7 || frame.constantPoint() == null;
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

    /** A locator-only scale can hide the vanilla prop without scaling any authored surfaces. */
    public boolean isNonDrawingBone(int boneId) {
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

    /** Match the evaluated segment, not its suffix. The item selector still has to bind the same prop. */
    public boolean matchesAction(String expected, @Nullable String active, @Nullable String hold, boolean otherGripHidden) {
        if (expected.equals(active)) return true;
        if (active == null || expected.isEmpty() || hand(expected) != hand(active)) return false;
        var requested = binding(expected, hold, otherGripHidden);
        var playing = binding(active, hold, otherGripHidden);
        return requested != null && playing != null && requested.locator() == playing.locator()
                && requested.roots().equals(playing.roots())
                && expected.startsWith("hold_") == active.startsWith("hold_")
                && expected.startsWith("use_") == active.startsWith("use_");
    }

    public boolean hasBinding(String action) {
        return openedByAction.containsKey(action);
    }

    /** Prefer a swing prop only when the authored clip explicitly replaces the whole resting prop. */
    public boolean swingReplacesHold(String swing, String hold, float[] pose) {
        var attack = openedByAction.get(swing);
        var resting = openedByAction.get(hold);
        if (attack == null || resting == null || attack.mesh().intersects(resting.mesh())) return false;
        for (int root = resting.roots().nextSetBit(0); root >= 0; root = resting.roots().nextSetBit(root + 1)) {
            if (!attack.replacedRoots().get(root) || visibleScale(pose, root * ANIMATION_STRIDE)) return false;
        }
        for (int root = attack.roots().nextSetBit(0); root >= 0; root = attack.roots().nextSetBit(root + 1)) {
            if (visibleScale(pose, root * ANIMATION_STRIDE)) return true;
        }
        return false;
    }

    public boolean hasUseBinding(String action, @Nullable String hold, boolean otherGripHidden) {
        return binding(action, hold, otherGripHidden) != null;
    }

    private @Nullable ItemBinding binding(@Nullable String action, @Nullable String hold, boolean otherGripHidden) {
        var centered = otherGripHidden ? centeredByUse.get(action) : null;
        var resting = centered == null ? null : openedByAction.get(hold);
        if (resting != null && centered.replacedRoots().intersects(resting.roots())) return centered;
        return openedByAction.get(action);
    }

    private @Nullable ItemBinding binding(@Nullable ItemAction action, boolean otherGripHidden) {
        return action == null ? null : binding(action.clip(), action.matchedHold(), otherGripHidden);
    }

    /** A hold may still be evaluated during a transition without belonging to the current stack. */
    public record ItemAction(String clip, @Nullable String matchedHold) {}

    public Selection select(float[] pose, FirstPersonVisibility visibility, @Nullable ItemAction mainAction, @Nullable ItemAction offAction,
                            boolean mainGripHidden, boolean offGripHidden) {
        var main = binding(mainAction, offGripHidden);
        var off = binding(offAction, mainGripHidden);
        boolean shared = main != null && off != null && main.mesh().intersects(off.mesh());
        boolean continueMain = !shared && pausedHold(main, mainAction == null ? null : mainAction.clip(), visibility, InteractionHand.MAIN_HAND);
        boolean continueOff = !shared && pausedHold(off, offAction == null ? null : offAction.clip(), visibility, InteractionHand.OFF_HAND);
        boolean drawMain = !shared && main != null && (mainGripHidden || continueMain);
        boolean drawOff = !shared && off != null && (offGripHidden || continueOff);
        float[] itemPose = continueMain || continueOff ? pose.clone() : pose;
        if (continueMain) restoreScales(itemPose, main, visibility);
        if (continueOff) restoreScales(itemPose, off, visibility);

        // Ownership follows the evaluated clip through its ending transition, even if the held
        // stack was released, removed, or is no longer drawing in the hand. That fade-out is not FX.
        BitSet itemTracks = new BitSet();
        reserveItemTracks(itemTracks, visibility, InteractionHand.MAIN_HAND, mainAction, main, off);
        reserveItemTracks(itemTracks, visibility, InteractionHand.OFF_HAND, offAction, off, main);
        var bones = source.bakedBones();
        boolean[] rawVisible = new boolean[bones.size()];
        boolean[] itemVisible = itemPose == pose ? rawVisible : new boolean[bones.size()];
        byte[] role = new byte[bones.size()];
        BitSet effects = new BitSet(), mainItem = new BitSet(), offItem = new BitSet();
        for (int step = 0; step < bones.size(); step++) {
            int i = source.boneAtEvaluationStep(step);
            var bone = bones.get(i);
            int parent = bone.parentIdx;
            int offset = i * ANIMATION_STRIDE;
            rawVisible[i] = (parent < 0 || rawVisible[parent] && pose[parent * ANIMATION_STRIDE + 10] == 0)
                    && visibleScale(pose, offset);
            if (itemPose != pose) {
                itemVisible[i] = (parent < 0 || itemVisible[parent] && itemPose[parent * ANIMATION_STRIDE + 10] == 0)
                        && visibleScale(itemPose, offset);
            }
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
        return new Selection(new Effects(effects, main, off), mesh(mainItem), mesh(offItem), itemPose,
                drawMain && (mainGripHidden || !mainItem.isEmpty()), drawOff && (offGripHidden || !offItem.isEmpty()),
                continueMain, continueOff);
    }

    private void reserveItemTracks(BitSet tracks, FirstPersonVisibility visibility, InteractionHand hand,
                                   @Nullable ItemAction action, @Nullable ItemBinding selected, @Nullable ItemBinding opposite) {
        String hold = visibility.activeHold(hand);
        var resting = openedByAction.get(hold);
        if (resting != null) {
            tracks.or(resting.keyed());
            // When a shared prop is handed over, the outgoing hold still contributes to the pose.
            // Keep just the overlapping subtree together until that hold actually finishes.
            if (selected == null && opposite != null && resting.mesh().intersects(opposite.mesh())) {
                var overlap = (BitSet) resting.mesh().clone();
                overlap.and(opposite.mesh());
                tracks.or(overlap);
            }
        }
        if (selected != null) tracks.or(selected.roots());
        String use = visibility.activeUse(hand);
        // Keep the branch that actually won for this use. At either end of a switch, the
        // current hold can already be a different stack, even while Minecraft draws the old one.
        if (use == null || action != null && use.equals(action.clip())) {
            boolean centered = use != null && selected != null && selected == centeredByUse.get(use);
            visibility.setCenteredUse(hand, centered ? use : null);
        } else {
            var ending = visibility.wasCenteredUse(hand, use) ? centeredByUse.get(use) : openedByAction.get(use);
            if (ending != null) tracks.or(ending.roots());
        }
        var swing = openedByAction.get(visibility.activeSwing(hand));
        if (swing != null) tracks.or(swing.roots());
    }

    private static boolean pausedHold(@Nullable ItemBinding binding, @Nullable String action, FirstPersonVisibility visibility,
                                      InteractionHand hand) {
        if (binding == null || binding.stableScales().isEmpty() || action == null
                || !action.equals(visibility.activeHold(hand)) || !visibility.holdPaused(hand)
                || visibility.attackChanges(binding.locator())) return false;
        for (int root = binding.roots().nextSetBit(0); root >= 0; root = binding.roots().nextSetBit(root + 1)) {
            var fixed = binding.stableScales().get(root);
            if (!visibility.attackChanges(root) && fixed != null
                    && validScale(fixed.x) && validScale(fixed.y) && validScale(fixed.z)) return true;
        }
        return false;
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

    private record ItemBinding(BitSet mesh, BitSet keyed, int locator, BitSet roots, Map<Integer, Vector3f> stableScales,
                              BitSet replacedRoots) {}

    /** Per-frame partition. Unroutable hand effects stay in the world pass. */
    public final class Effects {
        private final BitSet remaining;
        private final ItemBinding main, off;

        private Effects(BitSet effects, ItemBinding main, ItemBinding off) {
            this.remaining = effects;
            this.main = main;
            this.off = off;
        }

        public boolean isEmpty() {
            return remaining.isEmpty();
        }

        public @Nullable GeoModel takeItem(InteractionHand hand) {
            var binding = hand == InteractionHand.MAIN_HAND ? main : off;
            if (binding == null || !remaining.intersects(binding.mesh())) return null;
            BitSet selected = (BitSet) remaining.clone();
            selected.and(binding.mesh());
            remaining.andNot(selected);
            return mesh(selected);
        }

        public @Nullable GeoModel takeArm(InteractionHand hand) {
            // Only descendants of a known arm follow it. Never infer ownership from the swing
            // controller: the same clip can also open an independent shockwave or ground effect.
            int mask = hand == InteractionHand.MAIN_HAND ? LayerTypeConstants.TYPE_RIGHT : LayerTypeConstants.TYPE_LEFT;
            BitSet selected = new BitSet();
            for (int i = remaining.nextSetBit(0); i >= 0; i = remaining.nextSetBit(i + 1)) {
                if (source.bakedBones().get(i).partMask == mask
                        && (main == null || !main.mesh().get(i)) && (off == null || !off.mesh().get(i))) selected.set(i);
            }
            remaining.andNot(selected);
            return mesh(selected);
        }

        public @Nullable GeoModel world() {
            return mesh((BitSet) remaining.clone()); // A cached mesh key must never be mutated.
        }
    }

    public record Selection(Effects effects, @Nullable GeoModel mainItem, @Nullable GeoModel offItem,
                            float[] itemPose, boolean mainBound, boolean offBound, boolean mainPaused, boolean offPaused) {}
}
