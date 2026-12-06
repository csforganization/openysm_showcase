/*
 * SPDX-License-Identifier: MIT
 * Copyright (c) 2026 OpenYSM
 * Vendored from https://github.com/OpenYSMDev/openysm.cpp at
 * 3e86bb01b370ecf225d8d89442e6089840f999c5 (dllmain.cpp).
 * Port: baseline SIMD, checked JNI transfers, and bounded model decoding.
 */
#if defined(__x86_64__) || defined(_M_X64)
#  if defined(__SSE3__) || defined(__SSSE3__) || defined(__SSE4_1__) || \
      defined(__SSE4_2__) || defined(__AVX__) || defined(__FMA__) || \
      defined(__BMI__) || defined(__BMI2__) || defined(__POPCNT__) || defined(__LZCNT__)
#    error "Build openysm-showcase-core for the x86-64 baseline (SSE2), without host CPU flags"
#  endif
#  include <emmintrin.h>
#elif defined(__aarch64__) || defined(_M_ARM64)
#  include "include/neon_sse.h"
#else
#  error "openysm-showcase-core requires x86-64 SSE2 or AArch64 NEON"
#endif

#include <algorithm>
#include <cmath>
#include <cstddef>
#include <cstdint>
#include <cstring>
#include <limits>
#include <memory>
#include <new>
#include <vector>

// Select the target ABI even when jni.h came from a JDK for the build host.
#include "include/jni_md.h"
#include <jni.h>

#define MADD_PS(a, b, c) _mm_add_ps(_mm_mul_ps((a), (b)), (c))

namespace {
static_assert(sizeof(jint) == 4 && sizeof(jfloat) == 4 && sizeof(jlong) == 8);
static_assert(sizeof(std::size_t) == 8 && sizeof(void *) == sizeof(jlong));

constexpr std::size_t kJniSizeLimit = std::numeric_limits<jint>::max();
constexpr std::size_t kAnimationStride = 12;
constexpr std::size_t kMatrixTransferFloats = 48; // pose[16], normal[9], padding, projection[16] at 32
constexpr std::size_t kFloatsPerVertex = 12;
constexpr std::size_t kIntsPerVertex = 2;
constexpr std::size_t kVerticesPerQuad = 4;
constexpr jint kGlowLight = (15 << 4) | (15 << 20);

jclass g_NativeModelRendererClass = nullptr;
jmethodID g_submitVerticesID = nullptr;
jmethodID g_isReadOnlyID = nullptr;

struct FastQuad {
    bool cullable;
    __m128 x, y, z;
    __m128 u, v;
    float nx, ny, nz;
};

struct NativeBone {
    int parentIdx;
    int partMask;
    bool glow;
    float pivotX, pivotY, pivotZ;
    int quadStart;
    int quadCount;
    int subtreeCount;
    float aabbMin[3];
    float aabbMax[3];
};

struct alignas(16) PrecomputedBoneMats {
    alignas(16) float gb[16];
    __m128 gn_c0, gn_c1, gn_c2;
    jint currentLight;
};

enum Uninitialized { UNINITIALIZED };

struct alignas(16) Mat4 {
    float m[16];

    Mat4() {
        std::memset(m, 0, sizeof(m));
        m[0] = m[5] = m[10] = m[15] = 1.0f;
    }

    explicit Mat4(Uninitialized) {}
    explicit Mat4(const float *data) { std::memcpy(m, data, sizeof(m)); }

    void mul(const Mat4 &right) {
        const __m128 l0 = _mm_load_ps(&m[0]);
        const __m128 l1 = _mm_load_ps(&m[4]);
        const __m128 l2 = _mm_load_ps(&m[8]);
        const __m128 l3 = _mm_load_ps(&m[12]);

        auto mac = [&](const float *r_col) {
            const __m128 v = _mm_load_ps(r_col);
            __m128 res = _mm_mul_ps(l0, _mm_shuffle_ps(v, v, _MM_SHUFFLE(0, 0, 0, 0)));
            res = MADD_PS(l1, _mm_shuffle_ps(v, v, _MM_SHUFFLE(1, 1, 1, 1)), res);
            res = MADD_PS(l2, _mm_shuffle_ps(v, v, _MM_SHUFFLE(2, 2, 2, 2)), res);
            return MADD_PS(l3, _mm_shuffle_ps(v, v, _MM_SHUFFLE(3, 3, 3, 3)), res);
        };

        const __m128 r0 = mac(&right.m[0]);
        const __m128 r1 = mac(&right.m[4]);
        const __m128 r2 = mac(&right.m[8]);
        const __m128 r3 = mac(&right.m[12]);

        _mm_store_ps(&m[0], r0);
        _mm_store_ps(&m[4], r1);
        _mm_store_ps(&m[8], r2);
        _mm_store_ps(&m[12], r3);
    }

    // The animation's local matrix is rotation * diagonal scale. Its
    // inverse-transpose therefore has each column divided by its squared
    // length. Hierarchical multiplication then handles parent nonuniform scales.
    Mat4 normalMatrix4x4() const {
        Mat4 res;
        for (int i : {0, 4, 8}) {
            const float lengthSquared = m[i] * m[i] + m[i + 1] * m[i + 1] + m[i + 2] * m[i + 2];
            const float inv = lengthSquared > 0.0f ? 1.0f / lengthSquared : 0.0f;
            res.m[i] = m[i] * inv;
            res.m[i + 1] = m[i + 1] * inv;
            res.m[i + 2] = m[i + 2] * inv;
        }
        return res;
    }
};

Mat4 rootNormalMatrix(const float *normal) {
    Mat4 res;
    for (int col = 0; col < 3; ++col) {
        std::memcpy(&res.m[col * 4], normal + col * 3, 3 * sizeof(float));
    }
    return res;
}

Mat4 localMatrix(const NativeBone &bone, const float *anim) {
    const float px = bone.pivotX * 0.0625f, py = bone.pivotY * 0.0625f, pz = bone.pivotZ * 0.0625f;
    const float dx = px - anim[3] * 0.0625f;
    const float dy = py + anim[4] * 0.0625f;
    const float dz = pz + anim[5] * 0.0625f;
    const float sx = std::sin(anim[0]), cx = std::cos(anim[0]);
    const float sy = std::sin(anim[1]), cy = std::cos(anim[1]);
    const float sz = std::sin(anim[2]), cz = std::cos(anim[2]);
    const float animSx = anim[6], animSy = anim[7], animSz = anim[8];

    Mat4 localMat(UNINITIALIZED);
    localMat.m[0] = (cz * cy) * animSx;
    localMat.m[1] = (sz * cy) * animSx;
    localMat.m[2] = (-sy) * animSx;
    localMat.m[3] = 0.0f;
    localMat.m[4] = (cz * sy * sx - sz * cx) * animSy;
    localMat.m[5] = (sz * sy * sx + cz * cx) * animSy;
    localMat.m[6] = (cy * sx) * animSy;
    localMat.m[7] = 0.0f;
    localMat.m[8] = (cz * sy * cx + sz * sx) * animSz;
    localMat.m[9] = (sz * sy * cx - cz * sx) * animSz;
    localMat.m[10] = (cy * cx) * animSz;
    localMat.m[11] = 0.0f;
    localMat.m[12] = dx - (localMat.m[0] * px + localMat.m[4] * py + localMat.m[8] * pz);
    localMat.m[13] = dy - (localMat.m[1] * px + localMat.m[5] * py + localMat.m[9] * pz);
    localMat.m[14] = dz - (localMat.m[2] * px + localMat.m[6] * py + localMat.m[10] * pz);
    localMat.m[15] = 1.0f;
    return localMat;
}

bool hasZeroScale(const float *anim) {
    return anim[6] == 0.0f || anim[7] == 0.0f || anim[8] == 0.0f;
}

struct NativeModel {
    std::vector<NativeBone> bones;
    std::vector<FastQuad> fastQuads;
    std::vector<int> evalOrder;
};

struct VertexScratch {
    bool inUse = false;
    std::vector<jfloat> animation;
    std::vector<Mat4> globalTransforms;
    std::vector<Mat4> globalNormals;
    std::vector<PrecomputedBoneMats> precompMats;
    std::vector<int> visibleBones;
    std::vector<jfloat> fData;
    std::vector<jint> iData;
};

struct ScratchUse {
    bool &flag;
    explicit ScratchUse(bool &inUse) : flag(inUse) { flag = true; }
    ~ScratchUse() { flag = false; }
    ScratchUse(const ScratchUse &) = delete;
    ScratchUse &operator=(const ScratchUse &) = delete;
};

struct GpuVertex {
    float pos[3];
    float uv[2];
    uint32_t normal;
    uint16_t boneId;
    uint8_t partMask;
    uint8_t flags;
    uint32_t pad;
};

static_assert(sizeof(GpuVertex) == 32 && offsetof(GpuVertex, normal) == 20 &&
              offsetof(GpuVertex, boneId) == 24 && offsetof(GpuVertex, flags) == 27);

struct BoneDataOut {
    float transform[16];
    float normal[16];
    int32_t packedLight;
    int32_t isHidden;
    int32_t pad[2];
};

static_assert(sizeof(BoneDataOut) == 144 && offsetof(BoneDataOut, normal) == 64 &&
              offsetof(BoneDataOut, packedLight) == 128 && offsetof(BoneDataOut, isHidden) == 132);

struct NativeGpuMesh {
    std::vector<NativeBone> bones;
    std::vector<int> evalOrder;
    std::unique_ptr<GpuVertex[]> vertexData;
    std::unique_ptr<uint32_t[]> indexData;
    int vertexCount = 0;
    int indexCount = 0;
    int partMask1Start = 0, partMask1Count = 0;
    int partMask2Start = 0, partMask2Count = 0;
    int partMask3Start = 0, partMask3Count = 0;
    std::vector<Mat4> globalTransforms;
    std::vector<Mat4> globalNormals;
    std::vector<uint8_t> hiddenInherited;
};

uint32_t packNormal_2_10_10_10_REV(float x, float y, float z) {
    auto pack = [](float v) -> uint32_t {
        if (!std::isfinite(v)) return 0;
        const auto i = std::lround(std::clamp(v, -512.0f / 511.0f, 1.0f) * 511.0f);
        return static_cast<uint32_t>(i) & 0x3ff;
    };
    return pack(x) | (pack(y) << 10) | (pack(z) << 20);
}

struct InvalidModel {};

class ModelReader {
    const uint8_t *data;
    std::size_t remaining;

public:
    ModelReader(JNIEnv *env, jobject buffer) {
        if (!buffer) throw InvalidModel{};
        const jlong capacity = env->GetDirectBufferCapacity(buffer);
        if (capacity < static_cast<jlong>(sizeof(jint)) || capacity > static_cast<jlong>(kJniSizeLimit)) {
            throw InvalidModel{};
        }
        data = static_cast<const uint8_t *>(env->GetDirectBufferAddress(buffer));
        if (!data) throw InvalidModel{};
        remaining = static_cast<std::size_t>(capacity);
    }

    template <class T>
    T read() {
        if (remaining < sizeof(T)) throw InvalidModel{};
        T v;
        // Serialized fields (including floats) are not necessarily aligned.
        std::memcpy(&v, data, sizeof(T));
        data += sizeof(T);
        remaining -= sizeof(T);
        return v;
    }

    int readCount(std::size_t minRecordBytes) {
        const jint count = read<jint>();
        if (count < 0 || static_cast<std::size_t>(count) > remaining / minRecordBytes) throw InvalidModel{};
        return count;
    }
};

struct alignas(16) QuadValues {
    alignas(16) float x[4], y[4], z[4], u[4], v[4];
    float nx, ny, nz;
};

void buildEvalOrder(std::vector<NativeBone> &bones, std::vector<int> &order) {
    // Preserve upstream root/child order without recursively traversing a model's hierarchy.
    std::vector<int> firstChild(bones.size(), -1), nextSibling(bones.size(), -1);
    int firstRoot = -1;
    for (int i = static_cast<int>(bones.size()); i-- > 0;) {
        const int parent = bones[i].parentIdx;
        int &head = parent == -1 ? firstRoot : firstChild[parent];
        nextSibling[i] = head;
        head = i;
    }

    struct Frame { int bone; std::size_t start; };
    std::vector<Frame> stack;
    order.reserve(bones.size());
    int i = firstRoot;
    while (i != -1 || !stack.empty()) {
        if (i != -1) {
            stack.push_back({i, order.size()});
            order.push_back(i);
            i = firstChild[i];
        } else {
            const Frame frame = stack.back();
            stack.pop_back();
            bones[frame.bone].subtreeCount = static_cast<int>(order.size() - frame.start - 1);
            i = nextSibling[frame.bone];
        }
    }
    // With one parent per bone, any cycle is disconnected from the roots.
    if (order.size() != bones.size()) throw InvalidModel{};
}

template <class AcceptQuad>
void readModel(ModelReader &reader, std::vector<NativeBone> &bones, std::vector<int> &order,
               std::size_t maxBones, std::size_t maxQuads, AcceptQuad acceptQuad) {
    constexpr std::size_t kBoneHeaderBytes = 25, kCubeHeaderBytes = 5, kQuadBytes = 92;
    const int boneCount = reader.readCount(kBoneHeaderBytes);
    if (static_cast<std::size_t>(boneCount) > maxBones) throw InvalidModel{};
    bones.resize(boneCount);
    std::size_t nextQuad = 0;
    for (int i = 0; i < boneCount; ++i) {
        NativeBone &bone = bones[i];
        bone.parentIdx = reader.read<jint>();
        if (bone.parentIdx < -1 || bone.parentIdx >= boneCount || bone.parentIdx == i) throw InvalidModel{};
        bone.partMask = reader.read<jint>();
        bone.glow = reader.read<uint8_t>() != 0;
        bone.pivotX = reader.read<float>();
        bone.pivotY = reader.read<float>();
        bone.pivotZ = reader.read<float>();
        bone.quadStart = static_cast<int>(nextQuad);

        const int cubeCount = reader.readCount(kCubeHeaderBytes);
        for (int c = 0; c < cubeCount; ++c) {
            const bool cullable = reader.read<uint8_t>() != 0;
            const int quadCount = reader.readCount(kQuadBytes);
            if (static_cast<std::size_t>(quadCount) > maxQuads - nextQuad) throw InvalidModel{};
            nextQuad += quadCount;
            for (int q = 0; q < quadCount; ++q) {
                QuadValues quad;
                for (int v = 0; v < 4; ++v) {
                    quad.x[v] = reader.read<float>();
                    quad.y[v] = reader.read<float>();
                    quad.z[v] = reader.read<float>();
                }
                for (int v = 0; v < 4; ++v) {
                    quad.u[v] = reader.read<float>();
                    quad.v[v] = reader.read<float>();
                }
                quad.nx = reader.read<float>();
                quad.ny = reader.read<float>();
                quad.nz = reader.read<float>();
                acceptQuad(i, bone.partMask, cullable, quad);
            }
        }
        bone.quadCount = static_cast<int>(nextQuad) - bone.quadStart;
    }
    buildEvalOrder(bones, order);
}

void buildBounds(NativeBone &bone, const std::vector<FastQuad> &quads) {
    if (bone.quadCount == 0) {
        bone.aabbMin[0] = bone.aabbMin[1] = bone.aabbMin[2] = 0.0f;
        bone.aabbMax[0] = bone.aabbMax[1] = bone.aabbMax[2] = 0.0f;
        return;
    }
    constexpr float inf = std::numeric_limits<float>::infinity();
    __m128 vminX = _mm_set1_ps(inf), vmaxX = _mm_set1_ps(-inf);
    __m128 vminY = vminX, vmaxY = vmaxX, vminZ = vminX, vmaxZ = vmaxX;
    for (int q = bone.quadStart; q < bone.quadStart + bone.quadCount; ++q) {
        const FastQuad &fq = quads[q];
        vminX = _mm_min_ps(vminX, fq.x);
        vmaxX = _mm_max_ps(vmaxX, fq.x);
        vminY = _mm_min_ps(vminY, fq.y);
        vmaxY = _mm_max_ps(vmaxY, fq.y);
        vminZ = _mm_min_ps(vminZ, fq.z);
        vmaxZ = _mm_max_ps(vmaxZ, fq.z);
    }
    auto hmin = [](__m128 v) {
        v = _mm_min_ps(v, _mm_shuffle_ps(v, v, _MM_SHUFFLE(2, 3, 0, 1)));
        return _mm_cvtss_f32(_mm_min_ps(v, _mm_shuffle_ps(v, v, _MM_SHUFFLE(1, 0, 3, 2))));
    };
    auto hmax = [](__m128 v) {
        v = _mm_max_ps(v, _mm_shuffle_ps(v, v, _MM_SHUFFLE(2, 3, 0, 1)));
        return _mm_cvtss_f32(_mm_max_ps(v, _mm_shuffle_ps(v, v, _MM_SHUFFLE(1, 0, 3, 2))));
    };
    bone.aabbMin[0] = hmin(vminX);
    bone.aabbMax[0] = hmax(vmaxX);
    bone.aabbMin[1] = hmin(vminY);
    bone.aabbMax[1] = hmax(vmaxY);
    bone.aabbMin[2] = hmin(vminZ);
    bone.aabbMax[2] = hmax(vmaxZ);
}

// No pinned/critical heap arrays: copy just the needed region to native storage.
bool copyFloats(JNIEnv *env, jfloatArray array, jfloat *dst, jsize count) {
    if (!array || env->GetArrayLength(array) < count) return false;
    if (count == 0) return true;
    env->GetFloatArrayRegion(array, 0, count, dst);
    return !env->ExceptionCheck();
}

bool copyAnimation(JNIEnv *env, jfloatArray array, std::size_t bones, std::vector<jfloat> &dst) {
    if (!array || bones > kJniSizeLimit / kAnimationStride) return false;
    const auto count = static_cast<jsize>(bones * kAnimationStride);
    if (env->GetArrayLength(array) < count) return false;
    if (dst.size() < static_cast<std::size_t>(count)) dst.resize(count);
    if (count == 0) return true;
    env->GetFloatArrayRegion(array, 0, count, dst.data());
    return !env->ExceptionCheck();
}

void throwOutOfMemory(JNIEnv *env) {
    if (env->ExceptionCheck()) return;
    const jclass oom = env->FindClass("java/lang/OutOfMemoryError");
    if (oom) {
        env->ThrowNew(oom, "openysm-showcase-core native render allocation failed");
        env->DeleteLocalRef(oom);
    }
}

bool outsideFrustum(const NativeBone &bone, const Mat4 &global, const float frustum[6][4]) {
    const float *M = global.m;
    const float cx = (bone.aabbMax[0] + bone.aabbMin[0]) * 0.5f;
    const float cy = (bone.aabbMax[1] + bone.aabbMin[1]) * 0.5f;
    const float cz = (bone.aabbMax[2] + bone.aabbMin[2]) * 0.5f;
    const float ex = (bone.aabbMax[0] - bone.aabbMin[0]) * 0.5f;
    const float ey = (bone.aabbMax[1] - bone.aabbMin[1]) * 0.5f;
    const float ez = (bone.aabbMax[2] - bone.aabbMin[2]) * 0.5f;
    float wMin[3], wMax[3];
    for (int row = 0; row < 3; ++row) {
        const float m0 = M[row], m1 = M[4 + row], m2 = M[8 + row], m3 = M[12 + row];
        const float wc = m0 * cx + m1 * cy + m2 * cz + m3;
        const float we = std::fabs(m0) * ex + std::fabs(m1) * ey + std::fabs(m2) * ez;
        wMin[row] = wc - we;
        wMax[row] = wc + we;
    }
    for (int p = 0; p < 6; ++p) {
        const float a = frustum[p][0], b = frustum[p][1], c = frustum[p][2], d = frustum[p][3];
        const float px = (a >= 0.0f) ? wMax[0] : wMin[0];
        const float py = (b >= 0.0f) ? wMax[1] : wMin[1];
        const float pz = (c >= 0.0f) ? wMax[2] : wMin[2];
        if (a * px + b * py + c * pz + d < 0.0f) return true;
    }
    return false;
}

uint8_t *writableBoneBuffer(JNIEnv *env, jobject buffer, std::size_t boneCount) {
    if (!buffer || boneCount > kJniSizeLimit / sizeof(BoneDataOut)) return nullptr;
    const jlong capacity = env->GetDirectBufferCapacity(buffer);
    if (capacity < static_cast<jlong>(boneCount * sizeof(BoneDataOut))) return nullptr;
    auto *out = static_cast<uint8_t *>(env->GetDirectBufferAddress(buffer));
    if (!out || reinterpret_cast<std::uintptr_t>(out) % alignof(BoneDataOut) != 0) return nullptr;
    // A read-only direct buffer can refer to an OS read-only mapping.
    const jboolean readOnly = env->CallBooleanMethod(buffer, g_isReadOnlyID);
    return env->ExceptionCheck() || readOnly ? nullptr : out;
}

void computeBoneMatrices(NativeGpuMesh &mesh, const float *anim, jint packedLight, uint8_t *outRaw,
                         const Mat4 *rootPose = nullptr, const Mat4 *rootNormal = nullptr) {
    std::fill(mesh.hiddenInherited.begin(), mesh.hiddenInherited.end(), 0);
    for (const int bIdx : mesh.evalOrder) {
        const NativeBone &bone = mesh.bones[bIdx];
        const float *params = anim + static_cast<std::size_t>(bIdx) * kAnimationStride;
        const Mat4 localMat = localMatrix(bone, params);
        const Mat4 localNormal = localMat.normalMatrix4x4();
        const bool inheritedHidden = bone.parentIdx != -1 && mesh.hiddenInherited[bone.parentIdx] != 0;
        const bool selfHidden = inheritedHidden || hasZeroScale(params);

        Mat4 &global = mesh.globalTransforms[bIdx];
        Mat4 &normal = mesh.globalNormals[bIdx];
        if (bone.parentIdx != -1) {
            global = mesh.globalTransforms[bone.parentIdx];
            global.mul(localMat);
            normal = mesh.globalNormals[bone.parentIdx];
            normal.mul(localNormal);
        } else if (rootPose) {
            global = *rootPose;
            global.mul(localMat);
            normal = *rootNormal;
            normal.mul(localNormal);
        } else {
            global = localMat;
            normal = localNormal;
        }

        BoneDataOut out{};
        std::memcpy(out.transform, global.m, sizeof(out.transform));
        std::memcpy(out.normal, normal.m, sizeof(out.normal));
        out.packedLight = bone.glow ? kGlowLight : packedLight;
        out.isHidden = selfHidden ? 1 : 0;
        std::memcpy(outRaw + static_cast<std::size_t>(bIdx) * sizeof(out), &out, sizeof(out));
        mesh.hiddenInherited[bIdx] = (selfHidden || params[10] != 0.0f) ? 1 : 0;
    }
}
} // namespace

extern "C" {
JNIEXPORT jint JNICALL Java_org_openysm_showcase_NativeLibLoader_nativeAbiVersion(JNIEnv *, jclass) {
    return 2;
}

// Java owns the handles and must not free a cache or GPU buffer while it is in use.
JNIEXPORT jlong JNICALL Java_org_openysm_showcase_geckolib3_geo_render_built_GeoModel_nInitModelCache(
    JNIEnv *env, jclass, jobject buffer) try {
    ModelReader reader(env, buffer);
    auto model = std::make_unique<NativeModel>();
    constexpr auto kMaxQuads = kJniSizeLimit / (kVerticesPerQuad * kFloatsPerVertex * sizeof(jfloat));
    readModel(reader, model->bones, model->evalOrder, kJniSizeLimit / kAnimationStride, kMaxQuads,
              [&](int, int, bool cullable, const QuadValues &quad) {
                  FastQuad fq;
                  fq.cullable = cullable;
                  fq.x = _mm_load_ps(quad.x);
                  fq.y = _mm_load_ps(quad.y);
                  fq.z = _mm_load_ps(quad.z);
                  fq.u = _mm_load_ps(quad.u);
                  fq.v = _mm_load_ps(quad.v);
                  fq.nx = quad.nx;
                  fq.ny = quad.ny;
                  fq.nz = quad.nz;
                  model->fastQuads.push_back(fq);
              });
    for (auto &bone : model->bones) buildBounds(bone, model->fastQuads);
    return reinterpret_cast<jlong>(model.release());
} catch (const InvalidModel &) {
    return 0;
} catch (const std::bad_alloc &) {
    return 0;
}

JNIEXPORT void JNICALL Java_org_openysm_showcase_geckolib3_geo_render_built_GeoModel_nDestroyModelCache(
    JNIEnv *, jclass, jlong handle) {
    delete reinterpret_cast<NativeModel *>(handle);
}

JNIEXPORT void JNICALL Java_org_openysm_showcase_geckolib3_geo_render_built_GeoModel_nComputeModelVertices(
    JNIEnv *env, jclass, jlong handle, jobject vertexConsumer,
    jfloatArray matrixArray, jfloatArray animArray,
    jint renderPartMask, jint packedLight, jint packedOverlay,
    jfloat r, jfloat g, jfloat b, jfloat a) try {
    const auto *model = reinterpret_cast<const NativeModel *>(handle);
    if (!model || model->fastQuads.empty() || !vertexConsumer || !g_submitVerticesID) return;
    const __m128 rgba = _mm_setr_ps(r, g, b, a);

    jfloat matrices[kMatrixTransferFloats];
    if (!copyFloats(env, matrixArray, matrices, kMatrixTransferFloats)) return;
    static thread_local VertexScratch threadScratch;
    // The callback owns the direct-buffer views only until it returns. If it
    // re-enters JNI, give the inner render different storage.
    std::unique_ptr<VertexScratch> nested;
    if (threadScratch.inUse) nested = std::make_unique<VertexScratch>();
    VertexScratch &scratch = nested ? *nested : threadScratch;
    const ScratchUse use(scratch.inUse);
    const std::size_t boneCount = model->bones.size();
    if (!copyAnimation(env, animArray, boneCount, scratch.animation)) return;
    if (scratch.globalTransforms.size() < boneCount) scratch.globalTransforms.resize(boneCount);
    if (scratch.globalNormals.size() < boneCount) scratch.globalNormals.resize(boneCount);
    if (scratch.precompMats.size() < boneCount) scratch.precompMats.resize(boneCount);
    scratch.visibleBones.clear();
    scratch.visibleBones.reserve(boneCount);

    const Mat4 rootPoseMat(matrices);
    const Mat4 rootNormalMat = rootNormalMatrix(matrices + 16);
    const Mat4 projMat(matrices + 32);
    // Port callers opt into backend culling via the pass bits, while keeping
    // the renderer's original JNI descriptor and low bits for arm masks.
    const int surfacePass = renderPartMask & 0x30;
    const int part = renderPartMask & 0xf;
    const bool cullingEnabled = surfacePass == 0 && std::fabs(projMat.m[11]) > 1e-3f;
    float frustum[6][4];
    if (cullingEnabled) {
        const float *M = projMat.m;
        for (int j = 0; j < 4; ++j) {
            const float r0 = M[j * 4], r1 = M[j * 4 + 1], r2 = M[j * 4 + 2], r3 = M[j * 4 + 3];
            frustum[0][j] = r3 + r0;
            frustum[1][j] = r3 - r0;
            frustum[2][j] = r3 + r1;
            frustum[3][j] = r3 - r1;
            frustum[4][j] = r3 + r2;
            frustum[5][j] = r3 - r2;
        }
    }

    for (std::size_t k = 0; k < boneCount;) {
        const int bIdx = model->evalOrder[k];
        const NativeBone &bone = model->bones[bIdx];
        const float *params = scratch.animation.data() + static_cast<std::size_t>(bIdx) * kAnimationStride;
        if (hasZeroScale(params)) {
            k += bone.subtreeCount + 1;
            continue;
        }
        const Mat4 localMat = localMatrix(bone, params);
        Mat4 &globalMat = scratch.globalTransforms[bIdx];
        globalMat = (bone.parentIdx != -1) ? scratch.globalTransforms[bone.parentIdx] : rootPoseMat;
        globalMat.mul(localMat);
        Mat4 &globalNormalMat = scratch.globalNormals[bIdx];
        globalNormalMat = (bone.parentIdx != -1) ? scratch.globalNormals[bone.parentIdx] : rootNormalMat;
        globalNormalMat.mul(localMat.normalMatrix4x4());

        if (!(cullingEnabled && bone.quadCount > 0 && outsideFrustum(bone, globalMat, frustum))) {
            auto &precomp = scratch.precompMats[bIdx];
            std::memcpy(precomp.gb, globalMat.m, sizeof(precomp.gb));
            precomp.gn_c0 = _mm_load_ps(&globalNormalMat.m[0]);
            precomp.gn_c1 = _mm_load_ps(&globalNormalMat.m[4]);
            precomp.gn_c2 = _mm_load_ps(&globalNormalMat.m[8]);
            precomp.currentLight = bone.glow ? kGlowLight : packedLight;
            scratch.visibleBones.push_back(bIdx);
        }
        k += params[10] != 0.0f ? bone.subtreeCount + 1 : 1;
    }

    const auto matchesPart = [&](const NativeBone &bone) {
        return part == 0 || bone.partMask == part || bone.partMask == 3;
    };
    std::size_t maxVertices = 0;
    for (int bIdx : scratch.visibleBones) {
        const NativeBone &bone = model->bones[bIdx];
        if (matchesPart(bone)) maxVertices += static_cast<std::size_t>(bone.quadCount) * kVerticesPerQuad;
    }
    if (maxVertices == 0) return;

    // The normal's four-wide store at float 9 spans float 12. Make the
    // trailing float part of the vector's size (but never expose it to Java).
    const auto maxFloats = maxVertices * kFloatsPerVertex + 1;
    const auto maxInts = maxVertices * kIntsPerVertex;
    if (scratch.fData.size() < maxFloats) scratch.fData.resize(maxFloats);
    if (scratch.iData.size() < maxInts) scratch.iData.resize(maxInts);
    float *fPtr = scratch.fData.data();
    jint *iPtr = scratch.iData.data();
    jint actualVertices = 0;

    const __m128 p00 = _mm_set1_ps(projMat.m[0]), p01 = _mm_set1_ps(projMat.m[4]);
    const __m128 p02 = _mm_set1_ps(projMat.m[8]), p03 = _mm_set1_ps(projMat.m[12]);
    const __m128 p10 = _mm_set1_ps(projMat.m[1]), p11 = _mm_set1_ps(projMat.m[5]);
    const __m128 p12 = _mm_set1_ps(projMat.m[9]), p13 = _mm_set1_ps(projMat.m[13]);
    const __m128 p30 = _mm_set1_ps(projMat.m[3]), p31 = _mm_set1_ps(projMat.m[7]);
    const __m128 p32 = _mm_set1_ps(projMat.m[11]), p33 = _mm_set1_ps(projMat.m[15]);

    for (int bIdx : scratch.visibleBones) {
        const NativeBone &bone = model->bones[bIdx];
        if (bone.quadCount == 0 || !matchesPart(bone)) continue;
        const auto &pMat = scratch.precompMats[bIdx];
        const __m128 gb0 = _mm_set1_ps(pMat.gb[0]), gb1 = _mm_set1_ps(pMat.gb[1]), gb2 = _mm_set1_ps(pMat.gb[2]);
        const __m128 gb4 = _mm_set1_ps(pMat.gb[4]), gb5 = _mm_set1_ps(pMat.gb[5]), gb6 = _mm_set1_ps(pMat.gb[6]);
        const __m128 gb8 = _mm_set1_ps(pMat.gb[8]), gb9 = _mm_set1_ps(pMat.gb[9]), gb10 = _mm_set1_ps(pMat.gb[10]);
        const __m128 gb12 = _mm_set1_ps(pMat.gb[12]), gb13 = _mm_set1_ps(pMat.gb[13]), gb14 = _mm_set1_ps(pMat.gb[14]);

        for (int q = 0; q < bone.quadCount; ++q) {
            const FastQuad &fq = model->fastQuads[bone.quadStart + q];
            if (surfacePass != 0 && surfacePass != (fq.cullable ? 0x10 : 0x20)) continue;
            const __m128 gX = MADD_PS(gb0, fq.x, MADD_PS(gb4, fq.y, MADD_PS(gb8, fq.z, gb12)));
            const __m128 gY = MADD_PS(gb1, fq.x, MADD_PS(gb5, fq.y, MADD_PS(gb9, fq.z, gb13)));
            const __m128 gZ = MADD_PS(gb2, fq.x, MADD_PS(gb6, fq.y, MADD_PS(gb10, fq.z, gb14)));

            if (fq.cullable && cullingEnabled) {
                const __m128 pX = MADD_PS(p00, gX, MADD_PS(p01, gY, MADD_PS(p02, gZ, p03)));
                const __m128 pY = MADD_PS(p10, gX, MADD_PS(p11, gY, MADD_PS(p12, gZ, p13)));
                const __m128 pW = MADD_PS(p30, gX, MADD_PS(p31, gY, MADD_PS(p32, gZ, p33)));
                const __m128 pY_120 = _mm_shuffle_ps(pY, pY, _MM_SHUFFLE(3, 0, 2, 1));
                const __m128 pW_201 = _mm_shuffle_ps(pW, pW, _MM_SHUFFLE(3, 1, 0, 2));
                const __m128 pY_201 = _mm_shuffle_ps(pY, pY, _MM_SHUFFLE(3, 1, 0, 2));
                const __m128 pW_120 = _mm_shuffle_ps(pW, pW, _MM_SHUFFLE(3, 0, 2, 1));
                const __m128 sub = _mm_sub_ps(_mm_mul_ps(pY_120, pW_201), _mm_mul_ps(pY_201, pW_120));
                const __m128 mx = _mm_mul_ps(pX, sub);
                const __m128 mx1 = _mm_shuffle_ps(mx, mx, _MM_SHUFFLE(1, 1, 1, 1));
                const __m128 mx2 = _mm_shuffle_ps(mx, mx, _MM_SHUFFLE(2, 2, 2, 2));
                const __m128 sum = _mm_add_ps(mx, _mm_add_ps(mx1, mx2));
                if (_mm_cvtss_f32(sum) <= 0.0f) continue;
            }

            __m128 n_res = MADD_PS(pMat.gn_c0, _mm_set1_ps(fq.nx),
                                   MADD_PS(pMat.gn_c1, _mm_set1_ps(fq.ny), _mm_mul_ps(pMat.gn_c2, _mm_set1_ps(fq.nz))));
            const __m128 dp = _mm_mul_ps(n_res, n_res);
            __m128 sum = _mm_add_ps(dp, _mm_shuffle_ps(dp, dp, _MM_SHUFFLE(2, 3, 0, 1)));
            sum = _mm_add_ps(sum, _mm_shuffle_ps(sum, sum, _MM_SHUFFLE(1, 0, 3, 2)));
            n_res = _mm_mul_ps(n_res, _mm_rsqrt_ps(_mm_max_ps(sum, _mm_set1_ps(1e-8f))));

            alignas(16) float fx[4], fy[4], fz[4], fu[4], fv[4];
            _mm_store_ps(fx, gX);
            _mm_store_ps(fy, gY);
            _mm_store_ps(fz, gZ);
            _mm_store_ps(fu, fq.u);
            _mm_store_ps(fv, fq.v);

            for (int v = 0; v < 4; ++v) {
                fPtr[0] = fx[v];
                fPtr[1] = fy[v];
                fPtr[2] = fz[v];
                _mm_storeu_ps(fPtr + 3, rgba);
                fPtr[7] = fu[v];
                fPtr[8] = fv[v];
                _mm_storeu_ps(fPtr + 9, n_res);
                fPtr += kFloatsPerVertex;
                iPtr[0] = packedOverlay;
                iPtr[1] = pMat.currentLight;
                iPtr += kIntsPerVertex;
            }
            actualVertices += kVerticesPerQuad;
        }
    }

    if (actualVertices == 0) return;
    const jobject fBuf = env->NewDirectByteBuffer(scratch.fData.data(),
                                                   static_cast<jlong>(actualVertices * kFloatsPerVertex * sizeof(jfloat)));
    if (!fBuf) return;
    const jobject iBuf = env->NewDirectByteBuffer(scratch.iData.data(),
                                                   static_cast<jlong>(actualVertices * kIntsPerVertex * sizeof(jint)));
    if (iBuf) {
        env->CallStaticVoidMethod(g_NativeModelRendererClass, g_submitVerticesID, vertexConsumer, actualVertices, fBuf, iBuf);
        env->DeleteLocalRef(iBuf);
    }
    env->DeleteLocalRef(fBuf);
} catch (const std::bad_alloc &) {
    throwOutOfMemory(env);
}

// Retain the old mesh/bone data ABI. These methods produce data only; they
// don't create a GPU buffer, issue a draw, or link against an OpenGL library.
JNIEXPORT jlong JNICALL Java_org_openysm_showcase_geckolib3_geo_render_built_GeoModel_nBuildGpuMesh(
    JNIEnv *env, jclass, jobject buffer, jintArray outMeta) try {
    if (!outMeta || env->GetArrayLength(outMeta) < 9) return 0;
    ModelReader reader(env, buffer);
    auto mesh = std::make_unique<NativeGpuMesh>();

    struct QuadRecord { uint32_t vertexOffset; uint8_t partMask; };
    std::vector<QuadRecord> quadRecords;
    std::vector<GpuVertex> tmpVerts;
    constexpr auto kMaxBones = static_cast<std::size_t>(std::numeric_limits<uint16_t>::max()) + 1;
    constexpr auto kMaxQuads = std::min(kJniSizeLimit / (kVerticesPerQuad * sizeof(GpuVertex)),
                                        kJniSizeLimit / (6 * sizeof(uint32_t)));
    readModel(reader, mesh->bones, mesh->evalOrder, kMaxBones, kMaxQuads,
              [&](int bone, int partMask, bool cullable, const QuadValues &quad) {
                  const auto vOff = static_cast<uint32_t>(tmpVerts.size());
                  const auto packedNorm = packNormal_2_10_10_10_REV(quad.nx, quad.ny, quad.nz);
                  for (int v = 0; v < 4; ++v) {
                      GpuVertex gv{};
                      gv.pos[0] = quad.x[v];
                      gv.pos[1] = quad.y[v];
                      gv.pos[2] = quad.z[v];
                      gv.uv[0] = quad.u[v];
                      gv.uv[1] = quad.v[v];
                      gv.normal = packedNorm;
                      gv.boneId = static_cast<uint16_t>(bone);
                      gv.partMask = static_cast<uint8_t>(partMask);
                      gv.flags = cullable ? 1 : 0;
                      tmpVerts.push_back(gv);
                  }
                  quadRecords.push_back({vOff, static_cast<uint8_t>(partMask)});
              });
    mesh->globalTransforms.resize(mesh->bones.size());
    mesh->globalNormals.resize(mesh->bones.size());
    mesh->hiddenInherited.resize(mesh->bones.size());
    std::stable_sort(quadRecords.begin(), quadRecords.end(),
                     [](const QuadRecord &lhs, const QuadRecord &rhs) { return lhs.partMask < rhs.partMask; });

    mesh->vertexCount = static_cast<int>(tmpVerts.size());
    mesh->vertexData.reset(new GpuVertex[mesh->vertexCount]);
    if (!tmpVerts.empty()) {
        std::memcpy(mesh->vertexData.get(), tmpVerts.data(), tmpVerts.size() * sizeof(GpuVertex));
    }
    mesh->indexCount = static_cast<int>(quadRecords.size()) * 6;
    mesh->indexData.reset(new uint32_t[mesh->indexCount]);

    int currentPartMask = -1;
    int rangeStart = 0;
    auto closeRange = [&](int endIdx) {
        const int count = endIdx - rangeStart;
        switch (currentPartMask) {
            case 1: mesh->partMask1Start = rangeStart; mesh->partMask1Count = count; break;
            case 2: mesh->partMask2Start = rangeStart; mesh->partMask2Count = count; break;
            case 3: mesh->partMask3Start = rangeStart; mesh->partMask3Count = count; break;
            default: break;
        }
    };
    int idxOffset = 0;
    for (const QuadRecord &rec : quadRecords) {
        if (rec.partMask != currentPartMask) {
            closeRange(idxOffset);
            currentPartMask = rec.partMask;
            rangeStart = idxOffset;
        }
        const uint32_t v = rec.vertexOffset;
        mesh->indexData[idxOffset + 0] = v + 0;
        mesh->indexData[idxOffset + 1] = v + 1;
        mesh->indexData[idxOffset + 2] = v + 2;
        mesh->indexData[idxOffset + 3] = v + 0;
        mesh->indexData[idxOffset + 4] = v + 2;
        mesh->indexData[idxOffset + 5] = v + 3;
        idxOffset += 6;
    }
    closeRange(idxOffset);

    const jint vals[9] = {
        mesh->vertexCount, mesh->indexCount, static_cast<jint>(mesh->bones.size()),
        mesh->partMask1Start, mesh->partMask1Count,
        mesh->partMask2Start, mesh->partMask2Count,
        mesh->partMask3Start, mesh->partMask3Count,
    };
    env->SetIntArrayRegion(outMeta, 0, 9, vals);
    if (env->ExceptionCheck()) return 0;
    return reinterpret_cast<jlong>(mesh.release());
} catch (const InvalidModel &) {
    return 0;
} catch (const std::bad_alloc &) {
    return 0;
}

JNIEXPORT jobject JNICALL Java_org_openysm_showcase_geckolib3_geo_render_built_GeoModel_nGetGpuMeshVertexBuffer(
    JNIEnv *env, jclass, jlong handle) {
    const auto *mesh = reinterpret_cast<const NativeGpuMesh *>(handle);
    if (!mesh || !mesh->vertexData) return nullptr;
    return env->NewDirectByteBuffer(mesh->vertexData.get(), static_cast<jlong>(mesh->vertexCount * sizeof(GpuVertex)));
}

JNIEXPORT jobject JNICALL Java_org_openysm_showcase_geckolib3_geo_render_built_GeoModel_nGetGpuMeshIndexBuffer(
    JNIEnv *env, jclass, jlong handle) {
    const auto *mesh = reinterpret_cast<const NativeGpuMesh *>(handle);
    if (!mesh || !mesh->indexData) return nullptr;
    return env->NewDirectByteBuffer(mesh->indexData.get(), static_cast<jlong>(mesh->indexCount * sizeof(uint32_t)));
}

JNIEXPORT void JNICALL Java_org_openysm_showcase_geckolib3_geo_render_built_GeoModel_nReleaseGpuMeshScratch(
    JNIEnv *, jclass, jlong handle) {
    auto *mesh = reinterpret_cast<NativeGpuMesh *>(handle);
    if (!mesh) return;
    mesh->vertexData.reset();
    mesh->indexData.reset();
}

JNIEXPORT void JNICALL Java_org_openysm_showcase_geckolib3_geo_render_built_GeoModel_nFreeGpuMesh(
    JNIEnv *, jclass, jlong handle) {
    delete reinterpret_cast<NativeGpuMesh *>(handle);
}

JNIEXPORT void JNICALL Java_org_openysm_showcase_geckolib3_geo_render_built_GeoModel_nComputeBoneMatrices(
    JNIEnv *env, jclass, jlong handle, jfloatArray rootPoseArr, jfloatArray rootNormalArr,
    jfloatArray animArray, jint packedLight, jobject outBoneBuffer) try {
    auto *mesh = reinterpret_cast<NativeGpuMesh *>(handle);
    if (!mesh || mesh->bones.empty()) return;
    auto *out = writableBoneBuffer(env, outBoneBuffer, mesh->bones.size());
    if (!out) return;
    float rootPose[16], rootNormal[9];
    if (!copyFloats(env, rootPoseArr, rootPose, 16) || !copyFloats(env, rootNormalArr, rootNormal, 9)) return;
    static thread_local std::vector<jfloat> anim;
    if (!copyAnimation(env, animArray, mesh->bones.size(), anim)) return;
    const Mat4 pose(rootPose), normal = rootNormalMatrix(rootNormal);
    computeBoneMatrices(*mesh, anim.data(), packedLight, out, &pose, &normal);
} catch (const std::bad_alloc &) {
    throwOutOfMemory(env);
}

JNIEXPORT void JNICALL Java_org_openysm_showcase_geckolib3_geo_render_built_GeoModel_nComputeBoneMatricesLocal(
    JNIEnv *env, jclass, jlong handle, jfloatArray animArray, jint packedLight, jobject outBoneBuffer) try {
    auto *mesh = reinterpret_cast<NativeGpuMesh *>(handle);
    if (!mesh || mesh->bones.empty()) return;
    auto *out = writableBoneBuffer(env, outBoneBuffer, mesh->bones.size());
    if (!out) return;
    static thread_local std::vector<jfloat> anim;
    if (!copyAnimation(env, animArray, mesh->bones.size(), anim)) return;
    computeBoneMatrices(*mesh, anim.data(), packedLight, out);
} catch (const std::bad_alloc &) {
    throwOutOfMemory(env);
}

static JNINativeMethod gMethods[] = {
    {const_cast<char *>("nInitModelCache"), const_cast<char *>("(Ljava/nio/ByteBuffer;)J"),
     reinterpret_cast<void *>(Java_org_openysm_showcase_geckolib3_geo_render_built_GeoModel_nInitModelCache)},
    {const_cast<char *>("nDestroyModelCache"), const_cast<char *>("(J)V"),
     reinterpret_cast<void *>(Java_org_openysm_showcase_geckolib3_geo_render_built_GeoModel_nDestroyModelCache)},
    {const_cast<char *>("nComputeModelVertices"), const_cast<char *>("(JLjava/lang/Object;[F[FIIIFFFF)V"),
     reinterpret_cast<void *>(Java_org_openysm_showcase_geckolib3_geo_render_built_GeoModel_nComputeModelVertices)},
    {const_cast<char *>("nBuildGpuMesh"), const_cast<char *>("(Ljava/nio/ByteBuffer;[I)J"),
     reinterpret_cast<void *>(Java_org_openysm_showcase_geckolib3_geo_render_built_GeoModel_nBuildGpuMesh)},
    {const_cast<char *>("nGetGpuMeshVertexBuffer"), const_cast<char *>("(J)Ljava/nio/ByteBuffer;"),
     reinterpret_cast<void *>(Java_org_openysm_showcase_geckolib3_geo_render_built_GeoModel_nGetGpuMeshVertexBuffer)},
    {const_cast<char *>("nGetGpuMeshIndexBuffer"), const_cast<char *>("(J)Ljava/nio/ByteBuffer;"),
     reinterpret_cast<void *>(Java_org_openysm_showcase_geckolib3_geo_render_built_GeoModel_nGetGpuMeshIndexBuffer)},
    {const_cast<char *>("nReleaseGpuMeshScratch"), const_cast<char *>("(J)V"),
     reinterpret_cast<void *>(Java_org_openysm_showcase_geckolib3_geo_render_built_GeoModel_nReleaseGpuMeshScratch)},
    {const_cast<char *>("nFreeGpuMesh"), const_cast<char *>("(J)V"),
     reinterpret_cast<void *>(Java_org_openysm_showcase_geckolib3_geo_render_built_GeoModel_nFreeGpuMesh)},
    {const_cast<char *>("nComputeBoneMatrices"), const_cast<char *>("(J[F[F[FILjava/nio/ByteBuffer;)V"),
     reinterpret_cast<void *>(Java_org_openysm_showcase_geckolib3_geo_render_built_GeoModel_nComputeBoneMatrices)},
    {const_cast<char *>("nComputeBoneMatricesLocal"), const_cast<char *>("(J[FILjava/nio/ByteBuffer;)V"),
     reinterpret_cast<void *>(Java_org_openysm_showcase_geckolib3_geo_render_built_GeoModel_nComputeBoneMatricesLocal)},
};
static_assert(sizeof(gMethods) / sizeof(gMethods[0]) == 10, "GeoModel JNI ABI changed");

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *) {
    JNIEnv *env = nullptr;
    if (vm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) != JNI_OK) return JNI_ERR;

    const jclass model = env->FindClass("org/openysm/showcase/geckolib3/geo/render/built/GeoModel");
    if (!model) return JNI_ERR;
    const jclass renderer = env->FindClass("org/openysm/showcase/geckolib3/geo/NativeModelRenderer");
    if (!renderer) return JNI_ERR;
    const jmethodID submit = env->GetStaticMethodID(renderer, "submitVertices",
                                                     "(Ljava/lang/Object;ILjava/nio/ByteBuffer;Ljava/nio/ByteBuffer;)V");
    if (!submit) return JNI_ERR;
    const jclass byteBuffer = env->FindClass("java/nio/ByteBuffer");
    if (!byteBuffer) return JNI_ERR;
    const jmethodID isReadOnly = env->GetMethodID(byteBuffer, "isReadOnly", "()Z");
    if (!isReadOnly) return JNI_ERR;

    const auto globalRenderer = static_cast<jclass>(env->NewGlobalRef(renderer));
    if (!globalRenderer) return JNI_ERR;
    if (env->RegisterNatives(model, gMethods, sizeof(gMethods) / sizeof(gMethods[0])) != JNI_OK) {
        env->DeleteGlobalRef(globalRenderer);
        return JNI_ERR;
    }
    g_NativeModelRendererClass = globalRenderer;
    g_submitVerticesID = submit;
    g_isReadOnlyID = isReadOnly;
    return JNI_VERSION_1_6;
}

JNIEXPORT void JNICALL JNI_OnUnload(JavaVM *vm, void *) {
    JNIEnv *env = nullptr;
    if (g_NativeModelRendererClass && vm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) == JNI_OK) {
        env->DeleteGlobalRef(g_NativeModelRendererClass);
    }
    g_NativeModelRendererClass = nullptr;
    g_submitVerticesID = nullptr;
    g_isReadOnlyID = nullptr;
}
} // extern "C"
