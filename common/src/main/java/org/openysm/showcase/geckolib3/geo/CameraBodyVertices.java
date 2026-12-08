package org.openysm.showcase.geckolib3.geo;

import com.mojang.blaze3d.vertex.VertexConsumer;
import org.joml.Intersectionf;
import org.joml.Vector3f;

/** Prevents the camera from entering an animated face of its own world avatar. */
final class CameraBodyVertices implements VertexConsumer {
    private static final float EYE_CLEARANCE = 0.35f;
    private static final Vector3f CAMERA = new Vector3f();

    private final VertexConsumer target;
    private final Vector3f[] positions = {new Vector3f(), new Vector3f(), new Vector3f(), new Vector3f()};
    private final Vector3f[] normals = {new Vector3f(), new Vector3f(), new Vector3f(), new Vector3f()};
    private final float[] textureU = new float[4];
    private final float[] textureV = new float[4];
    private final Vector3f closest = new Vector3f();
    private int corner;

    CameraBodyVertices(VertexConsumer target) {
        this.target = target;
    }

    @Override
    public void addVertex(float x, float y, float z, int color, float u, float v,
                          int overlay, int light, float normalX, float normalY, float normalZ) {
        positions[corner].set(x, y, z);
        normals[corner].set(normalX, normalY, normalZ);
        textureU[corner] = u;
        textureV[corner] = v;
        if (++corner < 4) return;
        corner = 0;
        if (touchesCamera(positions[0], positions[1], positions[2])
                || touchesCamera(positions[0], positions[2], positions[3])) return;
        // The authored quad shares its color, overlay and packed light in both backends.
        for (int i = 0; i < 4; i++) {
            var pos = positions[i];
            var normal = normals[i];
            target.addVertex(pos.x, pos.y, pos.z, color, textureU[i], textureV[i], overlay, light,
                    normal.x, normal.y, normal.z);
        }
    }

    private boolean touchesCamera(Vector3f a, Vector3f b, Vector3f c) {
        if (outside(a.x, b.x, c.x) || outside(a.y, b.y, c.y) || outside(a.z, b.z, c.z)) return false;
        Intersectionf.findClosestPointOnTriangle(a, b, c, CAMERA, closest);
        return closest.lengthSquared() < EYE_CLEARANCE * EYE_CLEARANCE;
    }

    private static boolean outside(float a, float b, float c) {
        return Math.min(a, Math.min(b, c)) > EYE_CLEARANCE || Math.max(a, Math.max(b, c)) < -EYE_CLEARANCE;
    }

    // OpenYSM submits complete vertices through addVertex above, four at a time.
    @Override public VertexConsumer addVertex(float x, float y, float z) { throw incomplete(); }
    @Override public VertexConsumer setColor(int red, int green, int blue, int alpha) { throw incomplete(); }
    @Override public VertexConsumer setColor(int color) { throw incomplete(); }
    @Override public VertexConsumer setUv(float u, float v) { throw incomplete(); }
    @Override public VertexConsumer setUv1(int u, int v) { throw incomplete(); }
    @Override public VertexConsumer setUv2(int u, int v) { throw incomplete(); }
    @Override public VertexConsumer setNormal(float x, float y, float z) { throw incomplete(); }
    @Override public VertexConsumer setLineWidth(float width) { throw incomplete(); }

    private static UnsupportedOperationException incomplete() {
        return new UnsupportedOperationException("Camera body clipping requires a complete model vertex");
    }
}
