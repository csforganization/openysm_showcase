package org.openysm.showcase.client.model;

import it.unimi.dsi.fastutil.ints.IntList;
import net.minecraft.world.InteractionHand;
import org.jetbrains.annotations.Nullable;
import org.openysm.showcase.geckolib3.core.builder.Animation;
import org.openysm.showcase.geckolib3.geo.render.built.GeoBone;
import org.openysm.showcase.geckolib3.geo.render.built.GeoModel;
import org.openysm.showcase.resource.YSMClientMapper;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.HashSet;
import java.util.Set;

/** The unambiguous replacement geometry next to a model's authored held-item locator. */
public final class FirstPersonHeldItems {
    private static final int STRIDE = 12;
    private final @Nullable Binding mainHand;
    private final @Nullable Binding offHand;

    FirstPersonHeldItems(GeoModel source, Map<String, Animation> animations) {
        mainHand = binding(source, source.rightHandIds, animations, "hold_mainhand");
        offHand = binding(source, source.leftHandIds, animations, "hold_offhand");
    }

    public @Nullable Binding get(InteractionHand hand) {
        return hand == InteractionHand.MAIN_HAND ? mainHand : offHand;
    }

    void freeNativeCaches() {
        if (mainHand != null) mainHand.mesh.freeNativeCache();
        if (offHand != null) offHand.mesh.freeNativeCache();
    }

    private static @Nullable Binding binding(GeoModel source, IntList handPath, Map<String, Animation> animations,
                                             String holdSlot) {
        if (handPath.size() < 2) return null;
        int locator = -1;
        int locatorId = handPath.getInt(handPath.size() - 1);
        var bones = source.bakedBones();
        var unbaked = source.topLevelBones();
        for (int i = 0; i < bones.size(); i++) {
            if (unbaked.get(i).getBoneId() == locatorId) {
                locator = i;
                break;
            }
        }
        if (locator < 0 || !bones.get(locator).cubes.isEmpty()) return null;
        int parent = bones.get(locator).parentIdx;
        if (parent < 0) return null;
        // Geometry on the grip itself belongs to the hand. Only an isolated sibling is an item candidate.
        int[] firstUnderGrip = new int[bones.size()];
        Arrays.fill(firstUnderGrip, -1);
        int replacement = -1;
        for (int step = 0; step < bones.size(); step++) {
            int i = source.boneAtEvaluationStep(step);
            var bone = bones.get(i);
            if (bone.parentIdx == parent) firstUnderGrip[i] = i;
            else if (bone.parentIdx >= 0) firstUnderGrip[i] = firstUnderGrip[bone.parentIdx];
            int branch = firstUnderGrip[i];
            if (branch < 0 || branch == locator || bone.cubes.isEmpty()) continue;
            if (replacement >= 0 && replacement != branch) return null;
            replacement = branch;
        }
        if (replacement < 0) return null;
        Set<String> weaponBones = new HashSet<>();
        for (int i = 0; i < bones.size(); i++) {
            if (firstUnderGrip[i] == replacement) weaponBones.add(bones.get(i).name);
        }
        Set<String> matchingHolds = new HashSet<>();
        String locatorName = bones.get(locator).name;
        animations.forEach((name, animation) -> {
            if (name.length() <= holdSlot.length() + 1 || !name.startsWith(holdSlot)
                    || ":#$".indexOf(name.charAt(holdSlot.length())) < 0) return;
            boolean drivesLocator = false;
            boolean drivesWeapon = false;
            for (var track : animation.boneAnimations) {
                if (track.boneName.equals(locatorName) && !track.scaleKeyFrames.isEmpty()) drivesLocator = true;
                if (weaponBones.contains(track.boneName) && (!track.scaleKeyFrames.isEmpty()
                        || !track.rotationKeyFrames.isEmpty() || !track.positionKeyFrames.isEmpty())) drivesWeapon = true;
            }
            // An item-specific hold binds both the locator and the proposed replacement.
            if (drivesLocator && drivesWeapon) matchingHolds.add(name);
        });
        if (matchingHolds.isEmpty()) return null;
        int[] ancestors = new int[handPath.size() - 1];
        int ancestor = parent;
        for (int i = 0; i < ancestors.length; i++) {
            if (ancestor < 0) return null;
            ancestors[i] = ancestor;
            ancestor = bones.get(ancestor).parentIdx;
        }
        if (ancestor >= 0) return null;

        int[] remapped = new int[bones.size()];
        List<Integer> indices = new ArrayList<>();
        List<GeoModel.BakedBone> baked = new ArrayList<>();
        List<GeoBone> geometry = new ArrayList<>();
        Map<String, String> parents = new LinkedHashMap<>();
        for (int step = 0; step < bones.size(); step++) {
            int i = source.boneAtEvaluationStep(step);
            if (firstUnderGrip[i] != replacement) continue;
            remapped[i] = indices.size();
            indices.add(i);
            var original = unbaked.get(i);
            var originalBaked = bones.get(i);
            var copy = new GeoBone(original.getName(), original.isHidden(), original.cubesAreHidden(), original.childBonesAreHiddenToo(),
                    original.getPivotX(), original.getPivotY(), original.getPivotZ(), original.getRotX(), original.getRotY(), original.getRotZ());
            copy.parentIdx = i == replacement ? -1 : remapped[originalBaked.parentIdx];
            copy.parentName = i == replacement ? "" : bones.get(originalBaked.parentIdx).name;
            geometry.add(copy);
            parents.put(copy.getName(), copy.parentName);
            var bone = new GeoModel.BakedBone();
            bone.name = originalBaked.name;
            bone.glow = originalBaked.glow;
            bone.pivotX = originalBaked.pivotX;
            bone.pivotY = originalBaked.pivotY;
            bone.pivotZ = originalBaked.pivotZ;
            bone.rotX = originalBaked.rotX;
            bone.rotY = originalBaked.rotY;
            bone.rotZ = originalBaked.rotZ;
            bone.parentIdx = copy.parentIdx;
            bone.cubes = originalBaked.cubes;
            baked.add(bone);
        }
        var mesh = YSMClientMapper.buildMesh(geometry.toArray(GeoBone[]::new), parents, source.getProperties(), new boolean[0]);
        mesh.setBakedBones(baked);
        var grip = bones.get(locator);
        float x = grip.pivotX / 16f, y = grip.pivotY / 16f, z = grip.pivotZ / 16f;
        float reach = 0f;
        for (var bone : baked) for (var cube : bone.cubes) for (var face : cube.quads) {
            for (int vertex = 0; vertex < face.positions.length; vertex += 3) {
                reach = Math.max(reach, Math.abs(face.positions[vertex] - x));
                reach = Math.max(reach, Math.abs(face.positions[vertex + 1] - y));
                reach = Math.max(reach, Math.abs(face.positions[vertex + 2] - z));
            }
        }
        // The body mesh may make a weapon several blocks long. Fit its grip-relative extent to the hand pass.
        float displayScale = reach > 1f ? 1f / reach : 1f;
        return new Binding(mesh, indices.stream().mapToInt(Integer::intValue).toArray(), locator,
                ancestors, Set.copyOf(matchingHolds), x, y, z, displayScale);
    }

    public record Binding(GeoModel mesh, int[] sourceBones, int locator, int[] ancestors, Set<String> matchingHolds,
                          float gripX, float gripY, float gripZ, float displayScale) {
        public @Nullable float[] select(float[] animation, String hold) {
            if (!matchingHolds.contains(hold)) return null;
            int offset = locator * STRIDE;
            // A collapsed locator hides the vanilla stack while the item branch is independently visible.
            if (animation[offset + 6] != 0f || animation[offset + 7] != 0f || animation[offset + 8] != 0f) return null;
            for (int ancestor : ancestors) {
                int base = ancestor * STRIDE;
                if (animation[base + 6] == 0f || animation[base + 7] == 0f || animation[base + 8] == 0f
                        || animation[base + 10] != 0f) return null;
            }
            float[] pose = new float[sourceBones.length * STRIDE];
            boolean[] drawn = new boolean[sourceBones.length];
            boolean hasVisibleGeometry = false;
            for (int i = 0; i < sourceBones.length; i++) {
                int destination = i * STRIDE;
                System.arraycopy(animation, sourceBones[i] * STRIDE, pose, destination, STRIDE);
                var bone = mesh.bakedBones().get(i);
                int parent = bone.parentIdx;
                drawn[i] = (parent < 0 || drawn[parent] && pose[parent * STRIDE + 10] == 0f)
                        && pose[destination + 6] != 0f && pose[destination + 7] != 0f && pose[destination + 8] != 0f;
                hasVisibleGeometry |= drawn[i] && !bone.cubes.isEmpty();
            }
            return hasVisibleGeometry ? pose : null;
        }
    }
}
