package org.openysm.showcase.geckolib3.geo;

import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.client.renderer.CustomEntityTranslucentRenderType;
import org.openysm.showcase.client.renderer.RenderContext;
import org.openysm.showcase.config.GeneralConfig;
import org.openysm.showcase.geckolib3.geo.render.built.GeoModel;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.resources.Identifier;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.util.ARGB;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/** Computes YSM geometry; Minecraft owns vertex buffers, materials and all GPU submission. */
public final class NativeModelRenderer {
    private static final int ANIM_STRIDE = 12;
    private static final Matrix4f NO_SOFTWARE_PROJECTION = new Matrix4f();
    private static final ThreadLocal<float[]> MATRIX_TRANSFER = ThreadLocal.withInitial(() -> new float[48]);
    private static final AtomicBoolean REPORTED_NATIVE_DRAW = new AtomicBoolean();

    private NativeModelRenderer() {}

    public static void submitMesh(SubmitNodeCollector collector, PoseStack poses, RenderType renderType, Identifier texture,
                                  GeoModel mesh, float[] animation, float[] locatorState, int mask,
                                  int light, int overlay, float red, float green, float blue, float alpha) {
        submitMesh(collector, poses, renderType, texture, mesh, animation, locatorState, mask,
                light, overlay, red, green, blue, alpha, false);
    }

    public static void submitMesh(SubmitNodeCollector collector, PoseStack poses, RenderType renderType, Identifier texture,
                                  GeoModel mesh, float[] animation, float[] locatorState, int mask,
                                  int light, int overlay, float red, float green, float blue, float alpha, boolean hideHead) {
        if (mesh.bakedBones().isEmpty() || animation.length < mesh.bakedBones().size() * (long) ANIM_STRIDE) return;
        // Submission and drawing are distinct phases. Animation is mutated by subsequent
        // submissions, and item layers need the requested locator state immediately.
        fillRequestedLocators(mesh, animation, locatorState);
        float[] frozenAnimation = animation.clone();
        if (hideHead) suppressBranch(frozenAnimation, mesh.firstPersonHead());
        if (mask == LayerTypeConstants.TYPE_LEFT || mask == LayerTypeConstants.TYPE_RIGHT) {
            // Background has its own camera-space submission and can also be nested under an arm.
            suppressBranch(frozenAnimation, mesh.firstPersonBackground());
        }
        boolean useNative = !GeneralConfig.USE_COMPATIBILITY_RENDERER.get();
        if (renderType.isOutline()) {
            // The outline pass does not blend the actual texture colors.
            submit(collector, poses, renderType, mesh, frozenAnimation, mask, light, overlay, red, green, blue, alpha, useNative);
        } else {
            if (mesh.hasSurfaceKind(GeoModel.CULLABLE)) {
                RenderType culled = renderType.hasBlending()
                        ? CustomEntityTranslucentRenderType.culled(texture) : RenderTypes.entityCutoutCull(texture);
                submit(collector, poses, culled, mesh, frozenAnimation, mask | GeoModel.CULLABLE,
                        light, overlay, red, green, blue, alpha, useNative);
            }
            if (mesh.hasSurfaceKind(GeoModel.TWO_SIDED)) {
                submit(collector, poses, renderType, mesh, frozenAnimation, mask | GeoModel.TWO_SIDED,
                        light, overlay, red, green, blue, alpha, useNative);
            }
        }
    }

    private static void suppressBranch(float[] animation, int bone) {
        // Zero scale suppresses this subtree in both backends without touching the model's live pose.
        if (bone >= 0) animation[bone * ANIM_STRIDE + 6] = 0f;
    }

    private static void submit(SubmitNodeCollector collector, PoseStack poses, RenderType material, GeoModel mesh,
                               float[] animation, int mask, int light, int overlay, float red, float green, float blue,
                               float alpha, boolean useNative) {
        boolean clipNearCamera = RenderContext.isFirstPersonBody();
        collector.submitCustomGeometry(poses, material, (pose, consumer) -> {
            VertexConsumer target = clipNearCamera ? new CameraBodyVertices(consumer) : consumer;
            draw(target, pose, mesh, animation, mask, light, overlay, red, green, blue, alpha, useNative);
        });
    }

    private static void draw(VertexConsumer consumer, PoseStack.Pose pose, GeoModel mesh,
                             float[] animation, int mask, int light, int overlay,
                             float red, float green, float blue, float alpha, boolean useNative) {
        if (useNative) {
            float[] matrices = MATRIX_TRANSFER.get();
            pose.pose().get(matrices, 0);
            pose.normal().get(matrices, 16);
            NO_SOFTWARE_PROJECTION.get(matrices, 32);
            if (mesh.renderNative(consumer, matrices, animation, mask, light, overlay, red, green, blue, alpha)) return;
        }
        drawJava(consumer, pose, mesh, animation, mask, light, overlay, red, green, blue, alpha);
    }

    private static void drawJava(VertexConsumer consumer, PoseStack.Pose pose, GeoModel mesh,
                                 float[] animation, int mask, int light, int overlay,
                                 float red, float green, float blue, float alpha) {
        List<GeoModel.BakedBone> bones = mesh.bakedBones();
        Matrix4f[] transforms = new Matrix4f[bones.size()];
        boolean[] visible = new boolean[bones.size()];
        Matrix4f root = new Matrix4f(), global = new Matrix4f();
        Matrix3f normal = new Matrix3f();
        Vector3f vertex = new Vector3f(), direction = new Vector3f();
        for (int step = 0; step < bones.size(); step++) {
            boneTransform(mesh.boneAtEvaluationStep(step), bones, animation, transforms, visible, root, null);
        }
        int part = mask & 0xf, surfaceKind = mask & 0x30;
        int color = ARGB.colorFromFloat(alpha, red, green, blue);
        for (int i = 0; i < bones.size(); i++) {
            GeoModel.BakedBone bone = bones.get(i);
            if (!visible[i] || (part != 0 && bone.partMask != part && bone.partMask != 3)) continue;
            global.set(pose.pose()).mul(transforms[i]);
            transforms[i].normal(normal);
            normal.mulLocal(pose.normal());
            int packedLight = bone.glow ? LightCoordsUtil.FULL_BRIGHT : light;
            for (GeoModel.BakedCube cube : bone.cubes) {
                if (surfaceKind != 0 && surfaceKind != (cube.cullable ? GeoModel.CULLABLE : GeoModel.TWO_SIDED)) continue;
                for (GeoModel.BakedQuad quad : cube.quads) {
                    direction.set(quad.normal[0], quad.normal[1], quad.normal[2]).mul(normal).normalize();
                    for (int corner = 0; corner < 4; corner++) {
                        int p = corner * 3, uv = corner * 2;
                        vertex.set(quad.positions[p], quad.positions[p + 1], quad.positions[p + 2]).mulPosition(global);
                        consumer.addVertex(vertex.x, vertex.y, vertex.z, color,
                                quad.uvs[uv], quad.uvs[uv + 1], overlay, packedLight,
                                direction.x, direction.y, direction.z);
                    }
                }
            }
        }
    }

    private static void fillRequestedLocators(GeoModel mesh, float[] animation, float[] state) {
        if (state == null) return;
        List<GeoModel.BakedBone> bones = mesh.bakedBones();
        boolean requested = false;
        for (int i = 0; i < bones.size(); i++) {
            if (animation[i * ANIM_STRIDE + 11] == 1.0f) { requested = true; break; }
        }
        if (!requested) return;
        Matrix4f[] transforms = new Matrix4f[bones.size()];
        boolean[] visible = new boolean[bones.size()];
        Matrix4f root = new Matrix4f();
        for (int step = 0; step < bones.size(); step++) {
            boneTransform(mesh.boneAtEvaluationStep(step), bones, animation, transforms, visible, root, state);
        }
    }

    private static Matrix4f boneTransform(int i, List<GeoModel.BakedBone> bones, float[] animation,
                                          Matrix4f[] transforms, boolean[] visible, Matrix4f root, float[] locators) {
        GeoModel.BakedBone bone = bones.get(i);
        int parent = bone.parentIdx, p = i * ANIM_STRIDE;
        Matrix4f parentMatrix = parent == -1 ? root : transforms[parent];
        boolean draw = (parent == -1 || visible[parent] && animation[parent * ANIM_STRIDE + 10] == 0.0f)
                && animation[p + 6] != 0f && animation[p + 7] != 0f && animation[p + 8] != 0f;
        Matrix4f local = new Matrix4f(parentMatrix)
                .translate((bone.pivotX - animation[p + 3]) / 16f, (bone.pivotY + animation[p + 4]) / 16f,
                        (bone.pivotZ + animation[p + 5]) / 16f)
                .rotateZYX(animation[p + 2], animation[p + 1], animation[p])
                .scale(animation[p + 6], animation[p + 7], animation[p + 8]);
        int offset = i * 4;
        if (draw && locators != null && animation[p + 11] == 1.0f && offset + 2 < locators.length) {
            locators[offset] = -local.m30() * 16;
            locators[offset + 1] = local.m31() * 16;
            locators[offset + 2] = local.m32() * 16;
        }
        visible[i] = draw;
        return transforms[i] = local.translate(-bone.pivotX / 16f, -bone.pivotY / 16f, -bone.pivotZ / 16f);
    }

    /** JNI ABI: native output buffers are borrowed only for the duration of this call. */
    @SuppressWarnings("unused")
    public static void submitVertices(Object target, int count, ByteBuffer floats, ByteBuffer lights, int overlay,
                                      float red, float green, float blue, float alpha) {
        if (count == 0) return;
        VertexConsumer consumer = (VertexConsumer) target;
        FloatBuffer vertices = floats.order(ByteOrder.nativeOrder()).asFloatBuffer();
        IntBuffer lighting = lights.order(ByteOrder.nativeOrder()).asIntBuffer();
        int color = ARGB.colorFromFloat(alpha, red, green, blue);
        for (int n = 0, offset = 0; n < count; n++, offset += 8) {
            consumer.addVertex(vertices.get(offset), vertices.get(offset + 1), vertices.get(offset + 2), color,
                    vertices.get(offset + 3), vertices.get(offset + 4), overlay, lighting.get(n),
                    vertices.get(offset + 5), vertices.get(offset + 6), vertices.get(offset + 7));
        }
        if (REPORTED_NATIVE_DRAW.compareAndSet(false, true)) {
            OpenYsmShowcase.LOGGER.info("OpenYSM SIMD first geometry submission: {} vertices", count);
        }
    }
}
