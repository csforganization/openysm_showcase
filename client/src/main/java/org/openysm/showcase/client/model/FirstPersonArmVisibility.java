package org.openysm.showcase.client.model;

import org.openysm.showcase.geckolib3.geo.render.built.GeoModel;
import org.openysm.showcase.geckolib3.geo.render.built.GeoModel.BakedBone;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;

/** Visibility of body surfaces reused by a separately exported first-person arm mesh. */
final class FirstPersonArmVisibility {
    private static final int STRIDE = 12;
    private final ArrayList<Link> links = new ArrayList<>();

    FirstPersonArmVisibility(PlayerModelBundle bundle) {
        var arms = bundle.getArmModel();
        var body = bundle.getMainModel();
        var targets = surfaces(arms);
        if (targets.isEmpty()) return;
        var sources = surfaces(body);
        var controlled = new BitSet();
        var armScales = new HashSet<Integer>();
        for (var clip : bundle.getArmAnimations().values()) {
            for (var track : clip.boneAnimations) if (!track.scaleKeyFrames.isEmpty()) armScales.add(track.boneId);
        }
        // A first-person scale on a group also owns its descendants. Don't propagate this rule
        // through the arm skeleton: its own size animation isn't a choice of clothing.
        for (int step = 0; step < arms.bakedBones().size(); step++) {
            int i = arms.boneAtEvaluationStep(step);
            var bone = arms.bakedBones().get(i);
            if (!limb(bone) && (armScales.contains(arms.topLevelBones().get(i).getBoneId())
                    || bone.parentIdx >= 0 && controlled.get(bone.parentIdx))) controlled.set(i);
        }
        // Also prevent an inherited hide from collapsing a protected child or a grip.
        var grips = new HashSet<>(arms.leftHandIds);
        grips.addAll(arms.rightHandIds);
        for (int step = arms.bakedBones().size() - 1; step >= 0; step--) {
            int i = arms.boneAtEvaluationStep(step);
            var bone = arms.bakedBones().get(i);
            if (limb(bone) || bone.partMask == 3 || bone.name.endsWith("Locator")
                    || grips.contains(arms.topLevelBones().get(i).getBoneId())) controlled.set(i);
            if (controlled.get(i) && bone.parentIdx >= 0) controlled.set(bone.parentIdx);
        }
        targets.forEach((surface, target) -> {
            int source = sources.getOrDefault(surface, -1);
            if (source < 0 || target < 0 || controlled.get(target)) return;
            links.add(new Link(source, target));
        });
    }

    // Exports can renumber bones, mirror UVs and translate each arm as a whole. Match the actual
    // ordered vertices in shoulder space, on the same side. Repeated surfaces are ambiguous.
    private static Map<Surface, Integer> surfaces(GeoModel model) {
        var bones = model.bakedBones();
        var result = new HashMap<Surface, Integer>();
        var shoulders = new BakedBone[bones.size()];
        for (int step = 0; step < bones.size(); step++) {
            int i = model.boneAtEvaluationStep(step);
            var bone = bones.get(i);
            if (bone.name.equals("RightArm") || bone.name.equals("LeftArm")) {
                shoulders[i] = bone;
                continue;
            }
            if (bone.parentIdx < 0 || bone.partMask == 3) continue;
            var shoulder = shoulders[i] = shoulders[bone.parentIdx];
            if (shoulder == null || bone.cubes.isEmpty() || limb(bone)) continue;
            int size = 0;
            for (var cube : bone.cubes) size += cube.quads.size() * 12;
            if (size == 0) continue;
            int[] vertices = new int[size];
            int index = 0;
            for (var cube : bone.cubes) for (var quad : cube.quads) {
                for (int j = 0; j < 12; j += 3) {
                    vertices[index++] = coordinate(quad.positions[j], shoulder.pivotX);
                    vertices[index++] = coordinate(quad.positions[j + 1], shoulder.pivotY);
                    vertices[index++] = coordinate(quad.positions[j + 2], shoulder.pivotZ);
                }
            }
            result.merge(new Surface(bone.partMask, vertices), i, (a, b) -> -1);
        }
        return result;
    }

    private static int coordinate(float position, float pivot) {
        return Math.round((position * 16 - pivot) * 256);
    }

    private static boolean limb(BakedBone bone) {
        return switch (bone.name) {
            case "RightArm", "LeftArm", "RightForeArm", "LeftForeArm", "RightHand", "LeftHand" -> true;
            default -> false;
        };
    }

    private record Surface(int side, int[] vertices) {
        @Override public int hashCode() { return side * 31 + Arrays.hashCode(vertices); }
        @Override public boolean equals(Object o) {
            return o instanceof Surface other && side == other.side && Arrays.equals(vertices, other.vertices);
        }
    }

    private record Link(int source, int target) {}

    float[] apply(GeoModel body, float[] pose, float[] arms) {
        float[] result = arms;
        for (var link : links) {
            for (int i = link.source; i >= 0; i = body.bakedBones().get(i).parentIdx) {
                if (limb(body.bakedBones().get(i))) break;
                int offset = i * STRIDE;
                if (pose[offset + 6] == 0 || pose[offset + 7] == 0 || pose[offset + 8] == 0
                        || i != link.source && pose[offset + 10] != 0) {
                    if (result == arms) result = arms.clone();
                    result[link.target * STRIDE + 6] = 0;
                    break;
                }
            }
        }
        return result;
    }
}
