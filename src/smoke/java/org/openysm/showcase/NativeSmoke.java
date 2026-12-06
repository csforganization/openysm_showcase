package org.openysm.showcase;

import org.openysm.showcase.geckolib3.geo.NativeModelRenderer;
import org.openysm.showcase.geckolib3.geo.render.built.GeoBone;
import org.openysm.showcase.geckolib3.geo.render.built.GeoModel;
import org.openysm.showcase.resource.models.GeometryDescription;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.util.LightCoordsUtil;
import org.joml.Matrix4f;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Runs the production JNI bindings and vertex callback without a window or Minecraft bootstrap. */
public final class NativeSmoke {
    private static final int OVERLAY = 0x00030004;
    private static final int LIGHT = LightCoordsUtil.pack(7, 10);

    public static void main(String[] args) throws ReflectiveOperationException {
        check("windows-x64".equals(NativeLibLoader.platform("Windows 11", "amd64")), "Windows mapping");
        check("linux-arm64".equals(NativeLibLoader.platform("Linux", "aarch64")), "Linux ARM mapping");
        check("macos-x64".equals(NativeLibLoader.platform("Mac OS X", "x86_64")), "Intel Mac mapping");
        check("macos-arm64".equals(NativeLibLoader.platform("Mac OS X", "aarch64")), "Apple Silicon mapping");
        check(NativeLibLoader.platform("Other", "riscv64") == null, "unsupported platform mapping");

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
    }

    private static GeoModel makeMesh() {
        String[][] locators = new String[35][];
        Arrays.setAll(locators, i -> new String[0]);
        GeoModel mesh = new GeoModel(new GeoBone[0], locators, new boolean[3],
                new GeometryDescription("geometry.native_smoke", 16, 16, 1, 1, new double[3]), new boolean[1]);
        mesh.setBakedBones(List.of(square(-1, 1, false), square(0, 2, true)));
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
