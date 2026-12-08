package org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client;

import org.joml.Matrix4f;
import org.openysm.showcase.geckolib3.geo.animated.AnimatedGeoModel;
import org.openysm.showcase.geckolib3.geo.render.built.GeoModel;
import org.openysm.showcase.geckolib3.util.RenderUtils;

import java.lang.ref.WeakReference;
import java.util.List;
import java.util.Locale;

/** Aligns a posed model's seat contact with the renderer's native rider or floor origin. */
final class MaidSeatSupport {
    private static final int ANIMATION_STRIDE = 12;

    private WeakReference<GeoModel> geometry = new WeakReference<>(null);
    private final Matrix4f transform = new Matrix4f();
    private Contact first;
    private Contact second;

    float verticalOffset(AnimatedGeoModel model) {
        GeoModel mesh = model.getGeoModel();
        if (geometry.get() != mesh) {
            geometry = new WeakReference<>(mesh);
            resolveContacts(mesh.bakedBones());
        }
        if (first == null) return 0.0f;
        float height = height(model, first);
        if (second != null) height = (height + height(model, second)) * 0.5f;
        return Float.isFinite(height) ? -height : 0.0f;
    }

    private void resolveContacts(List<GeoModel.BakedBone> bones) {
        first = null;
        second = null;
        int pelvis = -1, leftLeg = -1, rightLeg = -1;
        for (int i = 0; i < bones.size(); i++) {
            String name = bones.get(i).name;
            if (name.equals("SeatLocator")) {
                first = contact(bones, i, false, null);
                return;
            }
            switch (name.toLowerCase(Locale.ROOT).replace("_", "").replace("-", "").replace(" ", "")) {
                case "hip", "hips", "pelvis" -> pelvis = uniqueIndex(pelvis, i);
                case "leftleg", "legleft", "legl", "leftthigh", "thighleft", "thighl", "leftupperleg", "upperlegleft" ->
                        leftLeg = uniqueIndex(leftLeg, i);
                case "rightleg", "legright", "legr", "rightthigh", "thighright", "thighr", "rightupperleg", "upperlegright" ->
                        rightLeg = uniqueIndex(rightLeg, i);
            }
        }
        if (pelvis >= 0) {
            Bounds body = cubeAtPivot(bones.get(pelvis));
            if (body != null) {
                first = contact(bones, pelvis, true, body);
                return;
            }
        }
        if (leftLeg < 0 || rightLeg < 0) return;
        var left = bones.get(leftLeg);
        var right = bones.get(rightLeg);
        if (left.parentIdx != right.parentIdx || left.pivotX == right.pivotX) return;
        Bounds leftThigh = cubeAtPivot(left);
        Bounds rightThigh = cubeAtPivot(right);
        if (leftThigh != null && rightThigh != null) {
            first = contact(bones, leftLeg, false, leftThigh);
            second = contact(bones, rightLeg, false, rightThigh);
        }
    }

    private static int uniqueIndex(int old, int index) {
        return old == -1 ? index : -2;
    }

    /** Only consider geometry on the named bone that crosses its joint in X and Z. */
    private static Bounds cubeAtPivot(GeoModel.BakedBone bone) {
        float x = bone.pivotX / 16, y = bone.pivotY / 16, z = bone.pivotZ / 16;
        float nearest = Float.POSITIVE_INFINITY;
        Bounds best = null;
        for (var cube : bone.cubes) {
            float minX = Float.POSITIVE_INFINITY, minY = minX, minZ = minX;
            float maxX = Float.NEGATIVE_INFINITY, maxY = maxX, maxZ = maxX;
            for (var quad : cube.quads) {
                float[] vertices = quad.positions;
                for (int i = 0; i < vertices.length; i += 3) {
                    minX = Math.min(minX, vertices[i]);
                    minY = Math.min(minY, vertices[i + 1]);
                    minZ = Math.min(minZ, vertices[i + 2]);
                    maxX = Math.max(maxX, vertices[i]);
                    maxY = Math.max(maxY, vertices[i + 1]);
                    maxZ = Math.max(maxZ, vertices[i + 2]);
                }
            }
            float distance = Math.max(0.0f, Math.max(minY - y, y - maxY));
            if (x >= minX && x <= maxX && z >= minZ && z <= maxZ && maxZ > minZ
                    && distance <= maxY - minY && distance < nearest) {
                best = new Bounds((minX + maxX) * 0.5f, minY, minZ, maxZ);
                nearest = distance;
            }
        }
        return best;
    }

    private static Contact contact(List<GeoModel.BakedBone> bones, int index, boolean pelvis, Bounds cube) {
        int depth = 0;
        for (int parent = index; parent >= 0; parent = bones.get(parent).parentIdx) depth++;
        int[] chain = new int[depth];
        for (int parent = index; parent >= 0; parent = bones.get(parent).parentIdx) chain[--depth] = parent;
        var bone = bones.get(index);
        float x = bone.pivotX / 16, y = bone.pivotY / 16, z = bone.pivotZ / 16;
        if (cube == null) return new Contact(chain, x, y, z, z, true);
        if (!pelvis) return new Contact(chain, x, y, cube.minZ, cube.maxZ, false);
        float centerZ = (cube.minZ + cube.maxZ) * 0.5f;
        return new Contact(chain, cube.centerX, cube.bottomY, centerZ, centerZ, false);
    }

    private float height(AnimatedGeoModel model, Contact point) {
        transform.identity();
        var bones = model.getGeoModel().topLevelBones();
        var pose = model.getMatrixData();
        for (int step = 0; step < point.chain.length; step++) {
            int index = point.chain[step];
            int offset = index * ANIMATION_STRIDE;
            // Locators are intentionally geometry-free. Only use inferred support if its bones are drawn.
            if (!point.locator && (pose[offset + 6] == 0 || pose[offset + 7] == 0 || pose[offset + 8] == 0
                    || step < point.chain.length - 1 && pose[offset + 10] != 0)) return Float.NaN;
            RenderUtils.prepMatrixForBone(bones.get(index), transform, pose, offset);
        }
        // For upper legs, use the underside of the cross-section at the hip joint after rotation.
        return transform.m01() * point.x + transform.m11() * point.y + transform.m31()
                + Math.min(transform.m21() * point.minZ, transform.m21() * point.maxZ);
    }

    private record Bounds(float centerX, float bottomY, float minZ, float maxZ) {}

    private record Contact(int[] chain, float x, float y, float minZ, float maxZ, boolean locator) {}
}
