package org.openysm.showcase.client.model;

import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;
import org.openysm.showcase.geckolib3.core.controller.IAnimationController;
import org.openysm.showcase.geckolib3.core.keyframe.bone.BoneKeyFrame;
import org.openysm.showcase.geckolib3.core.keyframe.bone.Vector3v;
import org.openysm.showcase.geckolib3.core.manager.AnimationData;
import org.openysm.showcase.geckolib3.core.molang.util.StringPool;
import org.openysm.showcase.geckolib3.geo.render.built.GeoModel;

import java.util.BitSet;
import java.util.List;
import java.util.function.Predicate;

/** Isolates detached attack geometry from the main model for the owner's first-person view. */
public final class FirstPersonAttackEffects {
    private static final int STRIDE = 12;
    private static final Predicate<List<BoneKeyFrame>> ANY_SCALE_TRACK = frames -> true;
    private static final Predicate<List<BoneKeyFrame>> REVEAL_TRACK = FirstPersonAttackEffects::hasDeclaredScaleReveal;

    private final GeoModel mesh;
    private final Int2IntOpenHashMap effectRoots = new Int2IntOpenHashMap();
    private final BitSet roots = new BitSet();
    private final BitSet texturedRoots = new BitSet();
    private final int[] rootByBone;

    FirstPersonAttackEffects(GeoModel mesh) {
        this.mesh = mesh;
        var bones = mesh.bakedBones();
        rootByBone = new int[bones.size()];
        BitSet geometry = new BitSet();
        BitSet anchored = new BitSet();
        IntOpenHashSet anchorIds = new IntOpenHashSet(mesh.headIds);
        anchorIds.addAll(mesh.leftHandIds);
        anchorIds.addAll(mesh.rightHandIds);
        mesh.extraLeftHandGroups.forEach(anchorIds::addAll);
        mesh.extraRightHandGroups.forEach(anchorIds::addAll);
        effectRoots.defaultReturnValue(-1);
        for (int step = 0; step < bones.size(); step++) {
            int index = mesh.boneAtEvaluationStep(step);
            var bone = bones.get(index);
            int root = bone.parentIdx < 0 ? index : rootByBone[bone.parentIdx];
            rootByBone[index] = root;
            if (bone.parentIdx < 0) roots.set(root);
            if (bone.partMask != 0 || anchorIds.contains(StringPool.computeIfAbsent(bone.name))) anchored.set(root);
            if (!bone.cubes.isEmpty()) {
                geometry.set(root);
                if (!bone.glow) texturedRoots.set(root);
            }
        }
        BitSet body = (BitSet) anchored.clone();
        body.or(texturedRoots);
        if (body.isEmpty()) return;
        int bodyRootCount = body.cardinality();
        geometry.andNot(anchored);
        for (int index = 0; index < bones.size(); index++) {
            int root = rootByBone[index];
            if (!geometry.get(root)) continue;
            // For a textured branch the cue must own the whole branch, with separate body evidence.
            if (texturedRoots.get(root) && (index != root || bodyRootCount < 2)) continue;
            effectRoots.put(StringPool.computeIfAbsent(bones.get(index).name), root);
        }
    }

    public boolean isEmpty() {
        return effectRoots.isEmpty();
    }

    /** Uses the already evaluated controller state and freezes a separate pose for the world submission. */
    public @Nullable float[] isolate(float[] animation, AnimationData data) {
        var bones = mesh.bakedBones();
        if (animation.length < (long) STRIDE * bones.size()) return null;
        BitSet active = new BitSet();
        for (IAnimationController<?> controller : data.getAnimationControllers()) {
            String name = controller.getName();
            if (!isAttackSlot(name, "player.pre_swing") && !isAttackSlot(name, "player.swing")
                    && !isAttackSlot(name, "player.post_swing")) continue;
            controller.forEachTransform(transform -> {
                int root = effectRoots.get(transform.getBoneTarget().boneId);
                if (root < 0 || active.get(root)) return;
                var filter = texturedRoots.get(root) ? REVEAL_TRACK : ANY_SCALE_TRACK;
                if (transform.hasActiveScaleTrack(filter)) active.set(root);
            });
        }
        if (active.isEmpty()) return null;
        for (int i = 0; i < bones.size(); i++) {
            if (active.get(rootByBone[i]) && !bones.get(i).cubes.isEmpty() && visible(bones, animation, i)) {
                float[] isolated = animation.clone();
                for (int root = roots.nextSetBit(0); root >= 0; root = roots.nextSetBit(root + 1)) {
                    if (!active.get(root)) isolated[root * STRIDE + 6] = 0.0f;
                }
                return isolated;
            }
        }
        return null;
    }

    private static boolean hasDeclaredScaleReveal(List<BoneKeyFrame> frames) {
        if (frames.isEmpty()) return false;
        BoneKeyFrame first = frames.getFirst();
        float start = first.getEndTick();
        Vector3f point = new Vector3f();
        // The first key's authored pre value is used before its time, if there is such an interval.
        if (start > 0 && Float.isFinite(start) && isCollapsed(first.declaredPrePoint(), point)
                && isRevealed(first.declaredPostPoint(), point)) return true;
        if (!Float.isFinite(start) || !isCollapsed(first.declaredPostPoint(), point)) return false;
        for (int i = 1; i < frames.size(); i++) {
            BoneKeyFrame frame = frames.get(i);
            float tick = frame.getEndTick();
            if (tick > start && Float.isFinite(tick)
                    && (isRevealed(frame.declaredPrePoint(), point) || isRevealed(frame.declaredPostPoint(), point))) return true;
        }
        return false;
    }

    private static boolean isCollapsed(Vector3v value, Vector3f point) {
        return value.copyConstant(point) && point.x == 0.0f && point.y == 0.0f && point.z == 0.0f;
    }

    private static boolean isRevealed(Vector3v value, Vector3f point) {
        return value.copyConstant(point) && point.isFinite() && point.x != 0.0f && point.y != 0.0f && point.z != 0.0f;
    }

    private static boolean isAttackSlot(String name, String slot) {
        return name.equals(slot) || (name.length() > slot.length() + 1 && name.startsWith(slot)
                && name.charAt(slot.length()) == '_');
    }

    private static boolean visible(List<GeoModel.BakedBone> bones, float[] animation, int bone) {
        for (int index = bone; index >= 0; index = bones.get(index).parentIdx) {
            int base = index * STRIDE;
            if (animation[base + 6] == 0 || animation[base + 7] == 0 || animation[base + 8] == 0
                    || index != bone && animation[base + 10] != 0) return false;
        }
        return true;
    }
}
