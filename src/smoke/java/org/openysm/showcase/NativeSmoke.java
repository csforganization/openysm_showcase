package org.openysm.showcase;

import org.openysm.showcase.client.model.CrowdGeometrySmoke;
import org.openysm.showcase.config.LodStrength;
import org.openysm.showcase.geckolib3.core.util.EulerNlerpScratch;
import org.openysm.showcase.geckolib3.core.util.MathUtil;
import org.openysm.showcase.geckolib3.geo.NativeModelRenderer;
import org.openysm.showcase.geckolib3.geo.render.built.CrowdMeshSimplifier;
import org.openysm.showcase.geckolib3.geo.render.built.GeoBone;
import org.openysm.showcase.geckolib3.geo.render.built.GeoModel;
import org.openysm.showcase.resource.models.GeometryDescription;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.util.LightCoordsUtil;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

/** Runs the production JNI bindings and vertex callback without a window or Minecraft bootstrap. */
public final class NativeSmoke {
    private static final int OVERLAY = 0x00030004;
    private static final int LIGHT = LightCoordsUtil.pack(7, 10);

    public static void main(String[] args) throws ReflectiveOperationException {
        check("windows-x64".equals(NativeRuntime.platform("Windows 11", "amd64")), "Windows mapping");
        check("linux-arm64".equals(NativeRuntime.platform("Linux", "aarch64")), "Linux ARM mapping");
        check("macos-x64".equals(NativeRuntime.platform("Mac OS X", "x86_64")), "Intel Mac mapping");
        check("macos-arm64".equals(NativeRuntime.platform("Mac OS X", "aarch64")), "Apple Silicon mapping");
        check(NativeRuntime.platform("Other", "riscv64") == null, "unsupported platform mapping");

        boolean requireNative = args.length > 0 && args[0].equals("native");
        NativeLibLoader.init();
        check(NativeLibLoader.isLoaded() == requireNative, "unexpected renderer: " + NativeLibLoader.getErrorMessage());
        GeoModel mesh = makeMesh();
        float[] animation = new float[24];
        Arrays.fill(animation, 6, 9, 1f);
        Arrays.fill(animation, 18, 21, 1f);
        animation[3] = -16;
        animation[6] = 2;
        animation[16] = 16;

        PoseStack pose = new PoseStack();
        pose.translate(10, 20, 30);
        float[] matrices = new float[48];
        pose.last().pose().get(matrices, 0);
        pose.last().normal().get(matrices, 16);
        new Matrix4f().get(matrices, 32);

        Recorder java = javaDraw(mesh, pose, animation, 0);
        check(java.out.size() == 8, "Java fallback emits both quads");
        close(java.out.getFirst().x, 11, "translated root");
        close(java.out.get(1).x, 13, "scaled root");
        close(java.out.get(4).y, 21, "inherited and local translation");

        try {
            mesh.buildNativeCache();
            Recorder nativeDraw = new Recorder();
            check(draw(mesh, nativeDraw, matrices, animation, 0) == requireNative, "native cache state");
            if (requireNative) {
                compare(java, nativeDraw);
                for (int mask : new int[]{1, 2}) {
                    Recorder masked = new Recorder();
                    check(draw(mesh, masked, matrices, animation, mask), "masked native draw");
                    compare(javaDraw(mesh, pose, animation, mask), masked);
                    check(masked.out.size() == 4, "one arm quad for mask " + mask);
                    check(masked.out.getFirst().light == (mask == 2 ? LightCoordsUtil.FULL_BRIGHT : LIGHT), "glow lighting");
                }
                for (int pass : new int[]{GeoModel.CULLABLE, GeoModel.TWO_SIDED}) {
                    Recorder selected = new Recorder();
                    check(draw(mesh, selected, matrices, animation, pass), "native material branch");
                    compare(javaDraw(mesh, pose, animation, pass), selected);
                    check(selected.out.size() == 4, "one quad per material branch");
                }
                animation[10] = 1;
                Recorder hidden = new Recorder();
                check(draw(mesh, hidden, matrices, animation, 0), "hidden subtree native draw");
                compare(javaDraw(mesh, pose, animation, 0), hidden);
                check(hidden.out.size() == 4, "hidden subtree mask");
                ByteBuffer truncated = ByteBuffer.allocateDirect(4).order(ByteOrder.nativeOrder());
                truncated.putInt(1).flip();
                check(GeoModel.nInitModelCache(truncated) == 0, "truncated packed geometry rejected");
            }
        } finally {
            mesh.freeNativeCache();
        }
        check(!draw(mesh, new Recorder(), matrices, animation, 0), "released cache falls back");
        mesh.freeNativeCache();
        System.out.println(requireNative ? "OpenYSM JNI smoke: native geometry matches Java" : "OpenYSM JNI smoke: disabled, Java geometry verified");
        rotationBlendGeometry(requireNative);
        reducedGeometry(requireNative);
        adaptiveGeometry(requireNative);
        CrowdGeometrySmoke.run(requireNative);
        if (args.length > 1 && args[1].equals("pressure")) {
            forwardParents(requireNative);
            pressure(requireNative);
        }
    }

    private static void rotationBlendGeometry(boolean requireNative) throws ReflectiveOperationException {
        // Use a long child attachment so a small change in the parent angles cannot
        // conceal a discontinuity at the +/-90-degree pitch crossing.
        var mesh = makeMesh();
        var pose = new PoseStack();
        var rest = new Vector3f(.15f, -.2f, .25f);
        var start = new Vector3f();
        var rotation = new Vector3f();
        var scratch = new EulerNlerpScratch();
        var animation = new float[24];
        Arrays.fill(animation, 6, 9, 1f);
        Arrays.fill(animation, 18, 21, 1f);
        animation[15] = -48f;
        var matrices = new float[48];
        pose.last().pose().get(matrices, 0);
        pose.last().normal().get(matrices, 16);
        new Matrix4f().get(matrices, 32);
        try {
            for (float degrees : new float[]{-90f, -35f, 90f}) {
                float yaw = (float) Math.toRadians(degrees);
                for (int frame = -16; frame <= 16; frame++) {
                    // Vary both endpoints and alias the output with the end pose, as in the controller.
                    float sample = yaw + frame * 5e-8f;
                    start.set(.35f, sample - 4e-7f, .7f).sub(rest);
                    rotation.set(.45f, sample + 4e-7f, .8f).sub(rest);
                    var reference = new Quaternionf().rotateZYX(.7f, sample - 4e-7f, .35f)
                            .nlerp(new Quaternionf().rotateZYX(.8f, sample + 4e-7f, .45f), .5f);
                    var expectedPose = new PoseStack();
                    expectedPose.mulPose(reference);
                    animation[0] = animation[1] = animation[2] = 0f;
                    var expected = javaDraw(mesh, expectedPose, animation, 0);
                    MathUtil.nlerpEulerAngles(.5f, start, rotation, rest, rotation);
                    rotation.add(rest);
                    animation[0] = rotation.x;
                    animation[1] = rotation.y;
                    animation[2] = rotation.z;
                    compare(expected, javaDraw(mesh, pose, animation, 0));
                    if (requireNative) {
                        var nativeDraw = new Recorder();
                        check(draw(mesh, nativeDraw, matrices, animation, 0), "blended native attachment draw");
                        compare(expected, nativeDraw);
                    }
                }
            }
        } finally {
            mesh.freeNativeCache();
        }
        System.out.printf("Rotation blend geometry (%s): 99 frames near and away from pitch singularities.%n",
                requireNative ? "JNI and Java" : "Java");
    }

    private static void reducedGeometry(boolean requireNative) throws ReflectiveOperationException {
        var root = square(-1, 1, false);
        var child = square(0, 2, true);
        for (int i = 0; i < 32; i++) {
            var detail = square(-1, 1, false).cubes.getFirst();
            var points = detail.quads.getFirst().positions;
            for (int axis = 0; axis < points.length; axis++) points[axis] *= .1f;
            root.cubes.add(detail);
        }
        var translucent = square(-1, 1, false).cubes.getFirst();
        translucent.quads.getFirst().isTranslucent = true;
        root.cubes.add(translucent);
        // Most detail belongs to one bone; just dropping whole bones cannot optimize this model safely.
        GeoModel full = makeMesh(List.of(root, child));
        GeoModel reduced = CrowdMeshSimplifier.simplify(full, LodStrength.QUALITY);
        check(reduced != full && full.bakedBones().getFirst().cubes.size() == 34,
                "far mesh does not mutate the original");
        check(reduced.bakedBones().getFirst().cubes.equals(List.of(root.cubes.getFirst(), translucent))
                        && reduced.bakedBones().get(1).parentIdx == 0 && reduced.bakedBones().get(1).glow,
                "far mesh preserves authored material, order, hierarchy and glow");
        var small = makeMesh();
        for (var strength : LodStrength.values()) {
            check(CrowdMeshSimplifier.simplify(small, strength) == small, "small meshes reuse their original geometry");
        }
        float[] animation = new float[24];
        Arrays.fill(animation, 6, 9, 1f);
        Arrays.fill(animation, 18, 21, 1f);
        animation[3] = -16;
        animation[16] = 16;
        PoseStack pose = new PoseStack();
        pose.translate(3, 2, 1);
        float[] matrices = new float[48];
        pose.last().pose().get(matrices, 0);
        pose.last().normal().get(matrices, 16);
        new Matrix4f().get(matrices, 32);
        Recorder near = javaDraw(full, pose, animation, 0);
        Recorder far = javaDraw(reduced, pose, animation, 0);
        check(near.out.size() == 140 && far.out.size() == 12, "far mesh emits fewer vertices");
        Recorder expected = new Recorder();
        expected.out.addAll(near.out.subList(0, 4));
        expected.out.addAll(near.out.subList(132, 140));
        compare(expected, far);
        compare(near, javaDraw(full, pose, animation, 0));
        if (requireNative) {
            try {
                for (GeoModel mesh : List.of(full, reduced)) {
                    mesh.buildNativeCache();
                    for (int mask : new int[]{0, GeoModel.CULLABLE, GeoModel.TWO_SIDED}) {
                        Recorder nativeDraw = new Recorder();
                        check(draw(mesh, nativeDraw, matrices, animation, mask), "native subset draw");
                        compare(javaDraw(mesh, pose, animation, mask), nativeDraw);
                    }
                }
            } finally {
                reduced.freeNativeCache();
                full.freeNativeCache();
            }
        }
        System.out.printf("Crowd geometry smoke (%s): %d -> %d vertices, retained surfaces unchanged.%n",
                requireNative ? "JNI and Java" : "Java", near.out.size(), far.out.size());
    }

    private static void adaptiveGeometry(boolean requireNative) throws ReflectiveOperationException {
        var bones = new java.util.ArrayList<GeoModel.BakedBone>();
        // Every bone has just one cube: the old same-bone detail test cannot reduce this rig.
        for (int i = 0; i < 220; i++) {
            var bone = square(i == 0 ? -1 : 0, i % 2 + 1, i % 5 == 0);
            float scale = (i + 1) * .01f;
            float[] points = bone.cubes.getFirst().quads.getFirst().positions;
            for (int j = 0; j < points.length; j++) points[j] *= scale;
            bones.add(bone);
        }
        var full = makeMesh(bones);
        var pose = new PoseStack();
        float[] matrices = new float[48], live = new float[12 * bones.size()];
        pose.last().pose().get(matrices, 0);
        pose.last().normal().get(matrices, 16);
        new Matrix4f().get(matrices, 32);
        for (int i = 0; i < bones.size(); i++) Arrays.fill(live, 12 * i + 6, 12 * i + 9, 1);
        live[3] = -16;
        int count = Integer.MAX_VALUE;
        for (var tier : LodStrength.values()) {
            var mesh = CrowdMeshSimplifier.simplify(full, tier);
            float[] frozen = live.clone();
            mesh.maskEmptyBranches(frozen);
            check(frozen[6] == 1 && live[18] == 1, "an empty ancestor or the live pose was hidden");
            check((frozen[18] == 0) == (tier != LodStrength.QUALITY), "empty child branches skipped");
            var expected = javaDraw(mesh, pose, live, 0);
            compare(expected, javaDraw(mesh, pose, frozen, 0));
            check(!expected.out.isEmpty() && expected.out.size() < count, "strictly decreasing visible geometry: " + tier);
            count = expected.out.size();
            if (requireNative) {
                var actual = new Recorder();
                check(draw(mesh, actual, matrices, frozen, 0), "adaptive native draw");
                compare(expected, actual);
            }
            mesh.freeNativeCache();
        }
        check(javaDraw(full, pose, live, 0).out.size() == 880, "full geometry after returning from Extreme");
        System.out.println("Five adaptive meshes: empty branch masks, retained ancestors and full-detail return passed.");
    }

    private static void forwardParents(boolean requireNative) throws ReflectiveOperationException {
        var child = square(2, 0, false);
        var unrelated = square(-1, 2, true);
        var parent = square(-1, 1, false);
        GeoModel mesh = makeMesh(List.of(child, unrelated, parent));
        float[] animation = new float[36];
        Arrays.fill(animation, 6, 9, 1f);
        Arrays.fill(animation, 18, 21, 1f);
        Arrays.fill(animation, 30, 33, 1f);
        animation[3] = -16;
        animation[16] = 16;
        animation[29] = 16;
        PoseStack pose = new PoseStack();
        float[] matrices = new float[48];
        pose.last().pose().get(matrices, 0);
        pose.last().normal().get(matrices, 16);
        new Matrix4f().get(matrices, 32);
        try {
            Recorder all = javaDraw(mesh, pose, animation, 0);
            check(all.out.size() == 12, "forward parents emit all quads");
            close(all.out.getFirst().x, 1, "child remains first in authored order");
            close(all.out.getFirst().z, 1, "child uses its later parent's transform");
            if (requireNative) {
                Recorder actual = new Recorder();
                check(draw(mesh, actual, matrices, animation, 0), "forward parent native draw");
                compare(all, actual);
            }
            Recorder arm = javaDraw(mesh, pose, animation, 1);
            check(arm.out.size() == 8, "forward child inherits its arm mask");
            if (requireNative) {
                Recorder actual = new Recorder();
                check(draw(mesh, actual, matrices, animation, 1), "inherited native arm mask");
                compare(arm, actual);
            }
        } finally {
            mesh.freeNativeCache();
        }
    }

    private static void pressure(boolean requireNative) throws ReflectiveOperationException {
        final int boneCount = 2048;
        final int cubesPerBone = 8;
        final int facesPerCube = 6;
        final int facesPerBone = cubesPerBone * facesPerCube;
        final int draws = 24;
        var bones = new ArrayList<GeoModel.BakedBone>(boneCount);
        for (int i = 0; i < boneCount; i++) {
            GeoModel.BakedBone bone = square(i % 32 == 0 ? -1 : i - 1, 1 + i % 3, i % 7 == 0);
            GeoModel.BakedCube cube = bone.cubes.getFirst();
            for (int face = 1; face < facesPerCube; face++) cube.quads.add(cube.quads.getFirst());
            for (int part = 1; part < cubesPerBone; part++) bone.cubes.add(cube);
            bones.add(bone);
        }
        float[] animation = new float[boneCount * 12];
        PoseStack pose = new PoseStack();
        pose.translate(0.25, -1.5, 2.0);
        float[] matrices = new float[48];
        pose.last().pose().get(matrices, 0);
        pose.last().normal().get(matrices, 16);
        new Matrix4f().get(matrices, 32);
        var random = new Random(4602);
        long vertices = 0;
        long start = System.nanoTime();
        GeoModel mesh = makeMesh(bones);
        try {
            for (int i = 0; i < draws; i++) {
                for (int bone = 0; bone < boneCount; bone++) {
                    int offset = 12 * bone;
                    for (int axis = 0; axis < 3; axis++) {
                        animation[offset + axis] = random.nextFloat(-0.2f, 0.2f);
                        animation[offset + 3 + axis] = random.nextFloat(-1.0f, 1.0f);
                        animation[offset + 6 + axis] = random.nextFloat(0.94f, 1.06f);
                    }
                    animation[offset + 10] = i > 0 && i % 3 == 0 && bone % 32 == 3 ? 1 : 0;
                }
                int mask = switch (i % 4) {
                    case 1 -> 1 | GeoModel.CULLABLE;
                    case 2 -> 2 | GeoModel.TWO_SIDED;
                    default -> 0;
                };
                Recorder expected = javaDraw(mesh, pose, animation, mask);
                check(!expected.out.isEmpty(), "pressure draw emits vertices");
                if (i == 0) check(expected.out.size() == 4 * boneCount * facesPerBone, "full draw face count");
                if (requireNative) {
                    Recorder actual = new Recorder();
                    check(draw(mesh, actual, matrices, animation, mask), "large native draw");
                    compare(expected, actual);
                }
                vertices += expected.out.size();
            }
        } finally {
            mesh.freeNativeCache();
        }
        check(!draw(mesh, new Recorder(), matrices, animation, 0), "large native cache released");
        System.out.printf("Renderer pressure passed (%s): %d bones, %d faces, %d draws, %d vertices checked, %.2f s%n",
                requireNative ? "JNI and Java" : "Java", boneCount, boneCount * facesPerBone, draws, vertices,
                (System.nanoTime() - start) / 1e9);
    }

    private static GeoModel makeMesh() {
        return makeMesh(List.of(square(-1, 1, false), square(0, 2, true)));
    }

    private static GeoModel makeMesh(List<GeoModel.BakedBone> bones) {
        String[][] locators = new String[35][];
        Arrays.setAll(locators, i -> new String[0]);
        GeoModel mesh = new GeoModel(new GeoBone[0], locators, new boolean[3],
                new GeometryDescription("geometry.native_smoke", 16, 16, 1, 1, new double[3]), new boolean[1]);
        mesh.setBakedBones(bones);
        return mesh;
    }

    private static GeoModel.BakedBone square(int parent, int part, boolean glow) {
        GeoModel.BakedBone bone = new GeoModel.BakedBone();
        bone.parentIdx = parent;
        bone.partMask = part;
        bone.glow = glow;
        GeoModel.BakedCube cube = new GeoModel.BakedCube();
        cube.cullable = part == 1;
        GeoModel.BakedQuad quad = new GeoModel.BakedQuad();
        float[] pos = {0, 0, 0, 1, 0, 0, 1, 1, 0, 0, 1, 0};
        float[] uv = {0, 0, 1, 0, 1, 1, 0, 1};
        System.arraycopy(pos, 0, quad.positions, 0, pos.length);
        System.arraycopy(uv, 0, quad.uvs, 0, uv.length);
        quad.normal[0] = quad.normal[1] = (float) (1 / Math.sqrt(2));
        cube.quads.add(quad);
        bone.cubes.add(cube);
        return bone;
    }

    private static boolean draw(GeoModel mesh, Recorder out, float[] matrices, float[] animation, int mask) {
        return mesh.renderNative(out, matrices, animation, mask, LIGHT, OVERLAY, .25f, .5f, .75f, 1f);
    }

    private static Recorder javaDraw(GeoModel mesh, PoseStack pose, float[] animation, int mask) throws ReflectiveOperationException {
        var draw = NativeModelRenderer.class.getDeclaredMethod("drawJava", VertexConsumer.class, PoseStack.Pose.class,
                GeoModel.class, float[].class, int.class, int.class, int.class, float.class, float.class, float.class, float.class);
        draw.setAccessible(true);
        Recorder recorder = new Recorder();
        draw.invoke(null, recorder, pose.last(), mesh, animation, mask, LIGHT, OVERLAY, .25f, .5f, .75f, 1f);
        return recorder;
    }

    private static void compare(Recorder java, Recorder nativeDraw) {
        check(java.out.size() == nativeDraw.out.size(), "vertex count");
        for (int i = 0; i < java.out.size(); i++) {
            Point a = java.out.get(i), b = nativeDraw.out.get(i);
            close(a.x, b.x, "x"); close(a.y, b.y, "y"); close(a.z, b.z, "z");
            close(a.u, b.u, "u"); close(a.v, b.v, "v");
            close(a.nx, b.nx, "normal x"); close(a.ny, b.ny, "normal y"); close(a.nz, b.nz, "normal z");
            check(a.color == b.color && a.light == b.light && a.overlay == b.overlay, "color/light/overlay");
        }
    }

    private static void close(float a, float b, String label) {
        check(Math.abs(a - b) < .002f, label + " mismatch: " + a + " vs " + b);
    }

    private static void check(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
    }

    private static final class Point {
        float x, y, z, u, v, nx, ny, nz;
        int color, light, overlay;
    }

    private static final class Recorder implements VertexConsumer {
        final List<Point> out = new ArrayList<>();
        Point p;
        @Override public VertexConsumer addVertex(float x, float y, float z) {
            p = new Point(); p.x = x; p.y = y; p.z = z; out.add(p); return this;
        }
        @Override public VertexConsumer setColor(int r, int g, int b, int a) { return setColor((a << 24) | (r << 16) | (g << 8) | b); }
        @Override public VertexConsumer setColor(int color) { p.color = color; return this; }
        @Override public VertexConsumer setUv(float u, float v) { p.u = u; p.v = v; return this; }
        @Override public VertexConsumer setUv1(int u, int v) { p.overlay = (u & 0xffff) | (v << 16); return this; }
        @Override public VertexConsumer setUv2(int u, int v) { p.light = (u & 0xffff) | (v << 16); return this; }
        @Override public VertexConsumer setNormal(float x, float y, float z) { p.nx = x; p.ny = y; p.nz = z; return this; }
        @Override public VertexConsumer setLineWidth(float width) { return this; }
    }
}
