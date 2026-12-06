/* SPDX-License-Identifier: MIT
 * Target ABI definitions for the toolchain's OpenJDK jni.h, not a copy of it.
 * Supported targets are LP64 Unix (x86_64/AArch64) and LLP64 Windows (x86_64).
 * On Windows x64 the default ABI also implements JNICALL (there is no x86
 * stdcall distinction); this header intentionally does not support Win32 x86.
 */
#ifndef _JAVASOFT_JNI_MD_H_
#define _JAVASOFT_JNI_MD_H_

#if defined(_WIN32)
#  if !defined(_WIN64) || !(defined(__x86_64__) || defined(_M_X64))
#    error "openysm-showcase-core targets the Windows x64 JNI ABI only"
#  endif
#  define JNIEXPORT __declspec(dllexport)
#  define JNIIMPORT __declspec(dllimport)
   typedef long long jlong;
#elif defined(__LP64__) || defined(_LP64)
#  define JNIEXPORT __attribute__((visibility("default")))
#  define JNIIMPORT __attribute__((visibility("default")))
   typedef long jlong;
#else
#  error "openysm-showcase-core targets 64-bit JNI only"
#endif

#define JNICALL
typedef int jint;
typedef signed char jbyte;

#endif
