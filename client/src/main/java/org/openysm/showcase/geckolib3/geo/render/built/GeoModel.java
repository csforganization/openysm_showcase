package org.openysm.showcase.geckolib3.geo.render.built;

import org.openysm.showcase.NativeLibLoader;
import org.openysm.showcase.OpenYsmShowcase;
import com.mojang.blaze3d.vertex.VertexConsumer;
import org.openysm.showcase.geckolib3.core.molang.util.StringPool;
import org.openysm.showcase.geckolib3.geo.animated.AnimatedGeoModel;
import org.openysm.showcase.resource.models.GeometryDescription;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntList;
import it.unimi.dsi.fastutil.ints.IntLists;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectLists;
import org.jetbrains.annotations.NotNull;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import java.util.function.IntFunction;

/**
 * Bedrock的.geo模型文件
 */
public class GeoModel {

    @NotNull
    public final List<GeoBone> bones;

    @NotNull
    public final IntList leftHandIds;

    @NotNull
    public final IntList rightHandIds;

    @NotNull
    public final IntList elytraIds;

    @NotNull
    public final IntList tacPistolIds;

    @NotNull
    public final IntList tacRifleIds;

    @NotNull
    public final IntList leftWaistIds;

    @NotNull
    public final IntList rightWaistIds;

    @NotNull
    public final IntList leftShoulderIds;

    @NotNull
    public final IntList rightShoulderIds;

    @NotNull
    public final IntList bladeIds;

    @NotNull
    public final IntList sheathIds;

    @NotNull
    public final IntList headIds;

    @NotNull
    public final IntList backpackIds;

    public final boolean hasCustomLeftHand;

    public final boolean hasCustomRightHand;

    public final boolean hasCustomLimbs;

    @NotNull
    private final GeometryDescription properties;

    public final float[] boneTransformData;

    private boolean[] translucentTexture;

    @NotNull
    public final List<IntList> extraLeftHandGroups = new ObjectArrayList<>();

    @NotNull
    public final List<IntList> extraRightHandGroups = new ObjectArrayList<>();

    @NotNull
    public final List<IntList> passengerGroups = new ObjectArrayList<>();

    private List<BakedBone> bakedBones = List.of();
    private int[] evaluationOrder = new int[0];
    private int[] emptyBranches;
    private int surfaceKinds;
    private int firstPersonBackground = -1;
    public static final int CULLABLE = 0x10;
    public static final int TWO_SIDED = 0x20;
    public boolean hasSurfaceKind(int kind) { return (surfaceKinds & kind) != 0; }

    public List<BakedBone> bakedBones() { return bakedBones; }
    public int boneAtEvaluationStep(int step) { return evaluationOrder[step]; }
    public int firstPersonBackground() { return firstPersonBackground; }

    /** Only for a frozen render pose, after any attachment locators have been evaluated. */
    public void maskEmptyBranches(float[] pose) {
        if (emptyBranches != null) for (int i : emptyBranches) pose[i * 12 + 6] = 0;
    }

    // Keep every transform on a path to a surviving surface. Both renderers already skip zero-scale subtrees.
    void indexEmptyBranches() {
        var needed = new BitSet(bakedBones.size());
        for (int step = evaluationOrder.length - 1; step >= 0; step--) {
            int i = evaluationOrder[step];
            var bone = bakedBones.get(i);
            if (!bone.cubes.isEmpty()) needed.set(i);
            if (needed.get(i) && bone.parentIdx >= 0) needed.set(bone.parentIdx);
        }
        var roots = new IntArrayList();
        for (int i = needed.nextClearBit(0); i < bakedBones.size(); i = needed.nextClearBit(i + 1)) {
            int parent = bakedBones.get(i).parentIdx;
            if (parent < 0 || needed.get(parent)) roots.add(i);
        }
        if (!roots.isEmpty()) emptyBranches = roots.toIntArray();
    }

    public void setBakedBones(List<BakedBone> bones) {
        if (!bakedBones.isEmpty()) throw new IllegalStateException("Geometry is already baked");
        int size = bones.size();
        byte[] state = new byte[size];
        int[] chain = new int[size], order = new int[size];
        int count = 0;
        for (int i = 0; i < size; i++) {
            int current = i, depth = 0;
            while (current != -1) {
                if (current < 0 || current >= size || state[current] == 1) {
                    throw new IllegalArgumentException("Invalid OpenYSM bone hierarchy");
                }
                if (state[current] == 2) break;
                state[current] = 1;
                chain[depth++] = current;
                current = bones.get(current).parentIdx;
            }
            while (depth > 0) {
                int bone = chain[--depth];
                state[bone] = 2;
                order[count++] = bone;
            }
        }
        for (int index : order) {
            BakedBone bone = bones.get(index);
            if ("Background".equals(bone.name)) firstPersonBackground = index;
            if (bone.partMask == 0 && bone.parentIdx >= 0) bone.partMask = bones.get(bone.parentIdx).partMask;
            for (BakedCube cube : bone.cubes) {
                if (!cube.quads.isEmpty()) surfaceKinds |= cube.cullable ? CULLABLE : TWO_SIDED;
            }
        }
        evaluationOrder = order;
        bakedBones = List.copyOf(bones);
    }

    /** Creates a render-only mesh with the original bone indices and selected surfaces. */
    public GeoModel geometrySubset(BitSet selection) {
        return geometrySubset(index -> selection.get(index) || bakedBones.get(index).cubes.isEmpty()
                ? null : List.of());
    }

    /** A null selection shares the baked bone; an empty list keeps only its transform. */
    GeoModel geometrySubset(IntFunction<List<BakedCube>> surfaces) {
        String[][] noLocators = new String[35][];
        Arrays.fill(noLocators, new String[0]);
        var mesh = new GeoModel(bones.toArray(GeoBone[]::new), noLocators, new boolean[3], properties, translucentTexture);
        var selected = new ArrayList<BakedBone>(bakedBones.size());
        for (int i = 0; i < bakedBones.size(); i++) {
            var bone = bakedBones.get(i);
            List<BakedCube> cubes = surfaces.apply(i);
            if (cubes == null) {
                selected.add(bone);
            } else {
                var transform = new BakedBone();
                transform.name = bone.name;
                transform.parentIdx = bone.parentIdx;
                transform.pivotX = bone.pivotX;
                transform.pivotY = bone.pivotY;
                transform.pivotZ = bone.pivotZ;
                transform.rotX = bone.rotX;
                transform.rotY = bone.rotY;
                transform.rotZ = bone.rotZ;
                transform.partMask = bone.partMask;
                transform.glow = bone.glow;
                transform.cubes = cubes;
                selected.add(transform);
            }
        }
        // The source already validated the hierarchy and resolved inherited masks. Reusing its
        // order avoids touching shared baked bones when the subset is prepared on a worker.
        mesh.evaluationOrder = evaluationOrder;
        mesh.firstPersonBackground = firstPersonBackground;
        mesh.bakedBones = List.copyOf(selected);
        for (BakedBone bone : mesh.bakedBones) {
            for (BakedCube cube : bone.cubes) {
                if (!cube.quads.isEmpty()) mesh.surfaceKinds |= cube.cullable ? CULLABLE : TWO_SIDED;
            }
        }
        return mesh;
    }

    public static class BakedBone {
        public String name;
        public boolean glow;
        public int parentIdx = -1;
        public float pivotX, pivotY, pivotZ;
        public float rotX, rotY, rotZ;
        public List<BakedCube> cubes = new ObjectArrayList<>();
        public int partMask;
    }

    public static class BakedCube {
        public boolean cullable = false;
        //        public float pivotX, pivotY, pivotZ;
//        public float rotX, rotY, rotZ;
        public List<BakedQuad> quads = new ObjectArrayList<>();
    }

    public static class BakedQuad {
        public final float[] positions = new float[12];
        public final float[] uvs = new float[8];
        public final float[] normal = new float[3];
        public boolean isTranslucent;
    }

    // The lock also protects the scratch data the C++ cache uses during a draw.
    private long nativeModelHandle;
    private boolean nativeCacheAttempted;

    public static native long nInitModelCache(ByteBuffer buffer);

    public static native void nDestroyModelCache(long handle);

    public static native void nComputeModelVertices(
            long handle,
            Object vertexConsumer,
            float[] matrixArray,
            float[] animArray,
            int renderPartMask,
            int packedLight,
            int packedOverlay,
            float r, float g, float b, float a
    );

    public static native long nBuildGpuMesh(ByteBuffer buffer, int[] outMeta);

    public static native ByteBuffer nGetGpuMeshVertexBuffer(long pointer);

    public static native ByteBuffer nGetGpuMeshIndexBuffer(long pointer);

    public static native void nReleaseGpuMeshScratch(long pointer);

    public static native void nFreeGpuMesh(long pointer);

    public static native void nComputeBoneMatrices(long pointer, float[] rootPose, float[] rootNormal, float[] anim, int packedLight, ByteBuffer outBoneBuffer);

    public static native void nComputeBoneMatricesLocal(long handle, float[] animArray, int packedLight, ByteBuffer outBoneBuffer);

    public long packedNativeCacheBytes() {
        long totalCubes = 0;
        long totalQuads = 0;

        for (BakedBone bone : bakedBones) {
            totalCubes += bone.cubes.size();
            for (BakedCube cube : bone.cubes) {
                totalQuads += cube.quads.size();
            }
        }

        // openysm.cpp 3e86bb01: no per-quad translucency byte (92 bytes per quad).
        return 4L + 25L * bakedBones.size() + 5L * totalCubes + 92L * totalQuads;
    }

    public synchronized void buildNativeCache() {
        if (!NativeLibLoader.isLoaded() || nativeCacheAttempted || bakedBones.isEmpty()) return;
        nativeCacheAttempted = true;
        long packedSize = packedNativeCacheBytes();
        if (packedSize > 128L * 1024 * 1024 || bakedBones.size() > 16384) {
            OpenYsmShowcase.LOGGER.warn("Model exceeds the SIMD cache limits; using Java rendering");
            return;
        }
        ByteBuffer buffer = ByteBuffer.allocateDirect((int) packedSize).order(ByteOrder.nativeOrder());

        buffer.putInt(bakedBones.size());
        for (BakedBone bone : bakedBones) {
            buffer.putInt(bone.parentIdx);
            buffer.putInt(bone.partMask);
            buffer.put((byte) (bone.glow ? 1 : 0));
            buffer.putFloat(bone.pivotX);
            buffer.putFloat(bone.pivotY);
            buffer.putFloat(bone.pivotZ);

            buffer.putInt(bone.cubes.size());
            for (BakedCube cube : bone.cubes) {
                // The port uses this flag to select a Blaze3D material, not for CPU culling.
                buffer.put((byte) (cube.cullable ? 1 : 0));
                buffer.putInt(cube.quads.size());
                for (BakedQuad quad : cube.quads) {
                    for (float position : quad.positions) {
                        buffer.putFloat(position);
                    }
                    for (float uv : quad.uvs) {
                        buffer.putFloat(uv);
                    }
                    // 3 floats *4=12
                    buffer.putFloat(quad.normal[0]);
                    buffer.putFloat(quad.normal[1]);
                    buffer.putFloat(quad.normal[2]);
                }
            }
        }

        buffer.flip();
        try {
            this.nativeModelHandle = nInitModelCache(buffer);
        } catch (IllegalArgumentException | LinkageError e) {
            OpenYsmShowcase.LOGGER.warn("Cannot initialize SIMD cache; using Java rendering", e);
        }
    }

    /** Returns false before emitting any vertices when there is no usable cache. */
    public synchronized boolean renderNative(VertexConsumer consumer, float[] matrices, float[] animation,
                                             int mask, int light, int overlay, float red, float green,
                                             float blue, float alpha) {
        if (animation.length < bakedBones.size() * 12L) return false;
        buildNativeCache();
        if (nativeModelHandle == 0) return false;
        nComputeModelVertices(nativeModelHandle, consumer, matrices, animation, mask, light, overlay,
                red, green, blue, alpha);
        return true;
    }

    public synchronized void freeNativeCache() {
        nativeCacheAttempted = true; // A queued draw after eviction uses the Java snapshot.
        if (nativeModelHandle != 0) {
            long handle = nativeModelHandle;
            nativeModelHandle = 0;
            nDestroyModelCache(handle);
        }
    }

    public GeoModel(GeoBone[] geoBones, String[][] strArr, boolean[] zArr, @NotNull GeometryDescription properties, boolean[] zArr2) {
        this.bones = ObjectLists.unmodifiable(ObjectArrayList.wrap(geoBones));
        this.leftHandIds = resolveBoneIds(strArr[0]);
        this.rightHandIds = resolveBoneIds(strArr[1]);
        this.elytraIds = resolveBoneIds(strArr[2]);
        this.tacPistolIds = resolveBoneIds(strArr[3]);
        this.tacRifleIds = resolveBoneIds(strArr[4]);
        this.leftWaistIds = resolveBoneIds(strArr[5]);
        this.rightWaistIds = resolveBoneIds(strArr[6]);
        this.leftShoulderIds = resolveBoneIds(strArr[7]);
        this.rightShoulderIds = resolveBoneIds(strArr[8]);
        this.bladeIds = resolveBoneIds(strArr[9]);
        this.sheathIds = resolveBoneIds(strArr[10]);
        this.headIds = resolveBoneIds(strArr[11]);
        this.backpackIds = resolveBoneIds(strArr[12]);
        for (int i = 13; i <= 19; i++) {
            String[] strArr2 = strArr[i];
            if (strArr2.length > 0) {
                this.extraLeftHandGroups.add(resolveBoneIds(strArr2));
            }
        }
        for (int i = 20; i <= 26; i++) {
            String[] strArr3 = strArr[i];
            if (strArr3.length > 0) {
                this.extraRightHandGroups.add(resolveBoneIds(strArr3));
            }
        }
        for (int i = 27; i <= 34; i++) {
            String[] strArr4 = strArr[i];
            if (strArr4.length > 0) {
                this.passengerGroups.add(resolveBoneIds(strArr4));
            }
        }
        this.hasCustomLeftHand = zArr[0]; // has left hand?
        this.hasCustomRightHand = zArr[1]; // has right hand?
        this.hasCustomLimbs = zArr[2]; // has background
        this.translucentTexture = zArr2;
        this.properties = properties;
        this.boneTransformData = new AnimatedGeoModel(this).getMatrixData();
    }

    private static IntList resolveBoneIds(String[] strArr) {
        IntArrayList intArrayList = new IntArrayList(strArr.length);
        for (String str : strArr) {
            intArrayList.add(StringPool.computeIfAbsent(str));
        }
        return IntLists.unmodifiable(intArrayList);
    }

    @NotNull
    public List<GeoBone> topLevelBones() {
        return this.bones;
    }

    public float[] getBoneTransformData() {
        return this.boneTransformData;
    }

    @NotNull
    public GeometryDescription getProperties() {
        return this.properties;
    }

    public boolean isTranslucentTexture(int i) {
        if (i < 0 || i >= this.translucentTexture.length) {
            return false;
        }
        return this.translucentTexture[i];
    }

    public void setTranslucentTexture(int i, boolean translucent) {
        ensureTranslucentTextureCapacity(i);
        this.translucentTexture[i] = translucent;
    }

    private void ensureTranslucentTextureCapacity(int maxIndex) {
        if (maxIndex >= this.translucentTexture.length) {
            boolean[] expanded = new boolean[maxIndex + 1];
            System.arraycopy(this.translucentTexture, 0, expanded, 0, this.translucentTexture.length);
            this.translucentTexture = expanded;
        }
    }
}
