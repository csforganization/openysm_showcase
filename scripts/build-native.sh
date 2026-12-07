#!/usr/bin/env bash
# Build the OpenYSM JNI library without Minecraft/Gradle or any prebuilt native.
# Zig supplies desktop sysroots. Android builds use the NDK's Bionic sysroot.
# Only jni.h comes from the local JDK. native/include/jni_md.h supplies the target ABI.
set -euo pipefail

readonly zig_version=0.15.2
readonly android_api=26
readonly ndk_revision=28.2.13676358
readonly root="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd -P)"
readonly work_root="$root/build/native-work"
readonly resources="$root/build/native-resources/natives/openysm_showcase"

usage() {
    printf '%s\n' \
        'Usage: bash scripts/build-native.sh [all|desktop|android-arm64|android-x64|linux-x64|windows-x64|macos-x64|macos-arm64|linux-arm64] ...' \
        'Default: all desktop and Android targets. Use desktop for just the original five targets.' \
        "Desktop builds require Zig $zig_version (ZIG=/path/to/zig)." \
        "Android builds require NDK $ndk_revision (ANDROID_NDK_HOME=/path/to/android-ndk-r28c)." \
        'Set JAVA_HOME to that JDK, or use javac on PATH.'
}

die() { printf 'build-native: %s\n' "$*" >&2; exit 1; }

desktop_targets=(linux-x64 windows-x64 macos-x64 macos-arm64 linux-arm64)
if [[ $# == 0 || ( $# == 1 && $1 == all ) ]]; then
    set -- "${desktop_targets[@]}" android-arm64 android-x64
elif [[ $# == 1 && $1 == desktop ]]; then
    set -- "${desktop_targets[@]}"
elif [[ $# == 1 && ( $1 == -h || $1 == --help ) ]]; then
    usage
    exit 0
fi
declare -a targets=()
for p in "$@"; do
    case "$p" in
        linux-x64|windows-x64|macos-x64|macos-arm64|linux-arm64|android-arm64|android-x64) ;;
        *) usage >&2; die "unknown platform: $p" ;;
    esac
    case " ${targets[*]-} " in
        *" $p "*) die "duplicate platform: $p" ;;
    esac
    targets+=("$p")
done

if [[ " ${targets[*]} " =~ [[:space:]](linux|windows|macos)- ]]; then
    zig="$(command -v -- "${ZIG:-zig}")" || die "Zig $zig_version not found; set ZIG=/path/to/zig"
    [[ $zig == /* ]] || zig="$PWD/$zig"
    actual_version="$("$zig" version)" || die "unable to run $zig"
    [[ $actual_version == "$zig_version" ]] || die "expected Zig $zig_version, got $actual_version"
fi

if [[ " ${targets[*]} " == *" android-"* ]]; then
    ndk="${ANDROID_NDK_HOME:-${ANDROID_NDK_ROOT:-}}"
    sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
    if [[ -z $ndk && -n $sdk ]]; then ndk="$sdk/ndk/$ndk_revision"; fi
    [[ -n $ndk && -r $ndk/source.properties ]] || die "Android build needs NDK $ndk_revision; set ANDROID_NDK_HOME"
    [[ $(awk -F ' = ' '$1 == "Pkg.Revision" {print $2}' "$ndk/source.properties" | tr -d '\r') == "$ndk_revision" ]] \
        || die "expected NDK $ndk_revision (r28c)"
    ndk="$(cd -- "$ndk" && pwd -P)"
    case "$(uname -s)" in
        MINGW*|MSYS*|CYGWIN*) android_compilers=("$ndk"/toolchains/llvm/prebuilt/windows-x86_64/bin/clang++.exe) ;;
        *) android_compilers=("$ndk"/toolchains/llvm/prebuilt/*/bin/clang++) ;;
    esac
    [[ ${#android_compilers[@]} == 1 && -x ${android_compilers[0]} ]] || die "no usable NDK Clang on this host"
    ndk_clang="${android_compilers[0]}"
fi

jdk="${JAVA_HOME:-}"
if [[ -z $jdk && -x /usr/libexec/java_home ]]; then
    jdk="$(/usr/libexec/java_home 2>/dev/null || true)"
fi
if [[ -z $jdk ]] && command -v javac >/dev/null; then
    javac="$(readlink -f -- "$(command -v javac)" 2>/dev/null || true)"
    if [[ -n $javac ]]; then jdk="$(dirname -- "$(dirname -- "$javac")")"; fi
fi
[[ -n $jdk && -r $jdk/include/jni.h ]] || die 'set JAVA_HOME to an OpenJDK with include/jni.h'
jdk="$(cd -- "$jdk" && pwd -P)"

# Keep caches, intermediate files and tools' temporary writes in the workspace.
mkdir -p -- "$work_root/zig-global-cache" "$work_root/zig-local-cache"
stage="$(mktemp -d "$work_root/stage.XXXXXXXX")"
case "$stage" in
    "$work_root"/stage.????????) ;;
    *) die 'unexpected absolute staging path' ;;
esac
cleanup() { rm -rf -- "${stage:?}"; }
trap cleanup EXIT
mkdir -p -- "$stage/tmp"
export ZIG_GLOBAL_CACHE_DIR="$work_root/zig-global-cache"
export ZIG_LOCAL_CACHE_DIR="$work_root/zig-local-cache"
export TMPDIR="$stage/tmp"
export LC_ALL=C TZ=UTC SOURCE_DATE_EPOCH=0

select_target() {
    flags=(-fPIC)
    case "$1" in
        linux-x64)     target=x86_64-linux-gnu.2.28;  library=libopenysm-showcase-core.so ;;
        linux-arm64)   target=aarch64-linux-gnu.2.28; library=libopenysm-showcase-core.so ;;
        android-arm64) target="aarch64-linux-android$android_api"; library=libopenysm-showcase-core.so ;;
        android-x64)   target="x86_64-linux-android$android_api";  library=libopenysm-showcase-core.so ;;
        windows-x64)   target=x86_64-windows-gnu;     library=openysm-showcase-core.dll; flags=() ;;
        macos-x64)     target=x86_64-macos.11.0;      library=libopenysm-showcase-core.dylib ;;
        macos-arm64)   target=aarch64-macos.11.0;     library=libopenysm-showcase-core.dylib ;;
    esac
    local cpu=baseline
    case "$1" in
        *-x64) cpu=x86_64 ;; # Zig's macOS "baseline" otherwise enables SSSE3.
    esac
    # Strip toolchain debug tables and local symbols from the distributed library.
    flags+=(-target "$target" -std=c++17 -O3 -g0 -shared -s
            -fvisibility=hidden -fvisibility-inlines-hidden -fno-rtti
            -ffp-contract=off -fno-math-errno -I "$root/native/include" -isystem "$jdk/include")
    if [[ $1 == android-* ]]; then
        compiler=("$ndk_clang")
        flags+=(-static-libstdc++ -Wl,-z,max-page-size=16384 "-Wl,-soname,$library")
        if [[ $1 == android-x64 ]]; then
            # The NDK enables its newer Android x86-64 baseline even with -march=x86-64.
            flags+=(-march=x86-64 -mno-sse3 -mno-ssse3 -mno-sse4.1 -mno-sse4.2 -mno-popcnt)
        fi
    else
        compiler=("$zig" c++)
        flags+=("-mcpu=$cpu")
        if [[ $1 == macos-* ]]; then flags+=("-Wl,-install_name,@rpath/$library"); fi
    fi
}

# Use the baseline CPU of each target, never the host CPU. Keep the dylib/DLL
# link name independent of the checkout path by linking to a relative name.
# Build all requested targets successfully before updating packaged resources.
for p in "$@"; do
    select_target "$p"
    mkdir -p -- "$stage/$p"
    printf 'Building %s (%s)\n' "$p" "$target"
    (
        cd -- "$stage/$p"
        "${compiler[@]}" "${flags[@]}" "$root/native/dllmain.cpp" -o "$library"
        [[ -s $library ]] || die "compiler did not produce $library for $p"
    )
done

for p in "$@"; do
    select_target "$p"
    mkdir -p -- "$resources/$p"
    source_path="$stage/$p/$library"
    target_path="$resources/$p/$library"
    [[ $(cd -- "$(dirname -- "$source_path")" && pwd -P) == "$stage/$p" ]] || die "unexpected staging directory: $p"
    [[ $(cd -- "$(dirname -- "$target_path")" && pwd -P) == "$resources/$p" ]] || die "unexpected output directory: $p"
    mv -f -- "${source_path:?}" "${target_path:?}"
    printf '%s\n' "$target_path"
done

if [[ " ${targets[*]} " == *" android-"* ]]; then
    native_notices="$root/build/native-resources/licenses"
    mkdir -p -- "$native_notices"
    cp -- "$ndk/NOTICE.toolchain" "$native_notices/Android-NDK-LLVM-NOTICE.txt"
fi
