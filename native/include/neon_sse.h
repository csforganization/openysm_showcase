#ifndef YSM_NEON_SSE_H
#define YSM_NEON_SSE_H

/*
 * AArch64 subset of the sse2neon adapter used by upstream OpenYSM at
 * 3e86bb01b370ecf225d8d89442e6089840f999c5. Only the single-precision
 * operations used by dllmain.cpp are needed. Adapted from sse2neon.
 *
 * Copyright (c) 2015-2026 SSE2NEON Contributors.
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in
 * all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 */

#include <arm_neon.h>

using __m128 = float32x4_t;

#define _MM_SHUFFLE(w, z, y, x) (((w) << 6) | ((z) << 4) | ((y) << 2) | (x))

template <int imm>
static inline __m128 ysm_shuffle_ps(__m128 a, __m128 b) {
    return __builtin_shufflevector(a, b, imm & 3, (imm >> 2) & 3,
                                   4 + ((imm >> 4) & 3), 4 + ((imm >> 6) & 3));
}
#define _mm_shuffle_ps(a, b, imm) ysm_shuffle_ps<(imm)>((a), (b))

static inline __m128 _mm_load_ps(const float *p) { return vld1q_f32(p); }
static inline void _mm_store_ps(float *p, __m128 a) { vst1q_f32(p, a); }
static inline void _mm_storeu_ps(float *p, __m128 a) { vst1q_f32(p, a); }
static inline __m128 _mm_set1_ps(float a) { return vdupq_n_f32(a); }
static inline __m128 _mm_setr_ps(float x, float y, float z, float w) {
    return (float32x4_t){x, y, z, w};
}
static inline float _mm_cvtss_f32(__m128 a) { return vgetq_lane_f32(a, 0); }
static inline __m128 _mm_add_ps(__m128 a, __m128 b) { return vaddq_f32(a, b); }
static inline __m128 _mm_sub_ps(__m128 a, __m128 b) { return vsubq_f32(a, b); }
static inline __m128 _mm_mul_ps(__m128 a, __m128 b) { return vmulq_f32(a, b); }
static inline __m128 _mm_min_ps(__m128 a, __m128 b) { return vbslq_f32(vcltq_f32(a, b), a, b); }
static inline __m128 _mm_max_ps(__m128 a, __m128 b) { return vbslq_f32(vcgtq_f32(a, b), a, b); }

static inline __m128 _mm_rsqrt_ps(__m128 a) {
    // Callers clamp a to a positive minimum. Retain the estimate for infinity
    // (0.0f); refinement would multiply infinity by zero.
    const __m128 e = vrsqrteq_f32(a);
    const __m128 refined = vmulq_f32(e, vrsqrtsq_f32(vmulq_f32(a, e), e));
    return vbslq_f32(vceqq_f32(e, vdupq_n_f32(0.0f)), e, refined);
}

#endif
