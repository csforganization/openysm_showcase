package org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client;

import org.joml.Matrix4f;
import org.openysm.showcase.geckolib3.geo.animated.AnimatedGeoModel;
import org.openysm.showcase.geckolib3.geo.render.built.GeoModel;

import java.lang.ref.WeakReference;
import java.util.Arrays;

/** Finds the contact height of the same posed surfaces that the body draw submits. */
final class MaidSeatSupport {
    private static final int ANIMATION_STRIDE = 12;

    private WeakReference<GeoModel> geometry = new WeakReference<>(null);
    private Matrix4f[] transforms;
    private boolean[] visible;
    private float[] previousPose;
    private float supportPlane;
    private float previousOffset;

    float offset(AnimatedGeoModel model) {
        GeoModel mesh = model.getGeoModel();
        float[] pose = model.getMatrixData();
        if (pose.length < (long) mesh.bakedBones().size() * ANIMATION_STRIDE) return 0.0f;
        if (geometry.get() != mesh) {
            geometry = new WeakReference<>(mesh);
            transforms = new Matrix4f[mesh.bakedBones().size()];
            Arrays.setAll(transforms, index -> new Matrix4f());
            visible = new boolean[transforms.length];
            supportPlane = Math.max(0.0f, lowestPoint(mesh, mesh.getBoneTransformData()));
            previousPose = null;
        }
        if (!Arrays.equals(previousPose, pose)) {
            float bottom = lowestPoint(mesh, pose);
            // Keep a model's existing bind-pose clearance and remove only the extra sit gap.
            previousOffset = Float.isFinite(bottom) && Float.isFinite(supportPlane)
                    ? Math.min(0.0f, supportPlane - bottom) : 0.0f;
            if (previousPose == null) previousPose = new float[pose.length];
            System.arraycopy(pose, 0, previousPose, 0, pose.length);
        }
        return previousOffset;
    }

    private float lowestPoint(GeoModel mesh, float[] pose) {
        var bones = mesh.bakedBones();
        float bottom = Float.POSITIVE_INFINITY;
        for (int step = 0; step < bones.size(); step++) {
            int index = mesh.boneAtEvaluationStep(step);
            var bone = bones.get(index);
            int parent = bone.parentIdx;
            int p = index * ANIMATION_STRIDE;
            // Match NativeModelRenderer's pivot, rotation and inherited masking conventions.
            visible[index] = (parent == -1 || visible[parent] && pose[parent * ANIMATION_STRIDE + 10] == 0.0f)
                    && pose[p + 6] != 0.0f && pose[p + 7] != 0.0f && pose[p + 8] != 0.0f;
            if (!visible[index]) continue;
            Matrix4f transform = transforms[index];
            if (parent == -1) transform.identity();
            else transform.set(transforms[parent]);
            transform.translate((bone.pivotX - pose[p + 3]) / 16.0f, (bone.pivotY + pose[p + 4]) / 16.0f,
                            (bone.pivotZ + pose[p + 5]) / 16.0f)
                    .rotateZYX(pose[p + 2], pose[p + 1], pose[p])
                    .scale(pose[p + 6], pose[p + 7], pose[p + 8])
                    .translate(-bone.pivotX / 16.0f, -bone.pivotY / 16.0f, -bone.pivotZ / 16.0f);
            float x = transform.m01(), y = transform.m11(), z = transform.m21(), origin = transform.m31();
            for (var cube : bone.cubes) {
                for (var quad : cube.quads) {
                    float[] vertices = quad.positions;
                    for (int v = 0; v < vertices.length; v += 3) {
                        bottom = Math.min(bottom, x * vertices[v] + y * vertices[v + 1] + z * vertices[v + 2] + origin);
                    }
                }
            }
        }
        return bottom;
    }
}
