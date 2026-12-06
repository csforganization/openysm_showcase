#!/usr/bin/env bash
# Build the OpenYSM JNI library without Minecraft/Gradle or any prebuilt native.
# Zig ships the target libc, libc++, and macOS system stubs. Only jni.h from
# a local OpenJDK is used; native/include/jni_md.h supplies the target ABI.
set -euo pipefail

readonly zig_version=0.15.2
readonly root="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd -P)"
readonly work_root="$root/build/native-work"
readonly resources="$root/build/native-resources/natives/openysm_showcase"

usage() {
    printf '%s\n' \
        'Usage: bash scripts/build-native.sh [all|linux-x64|windows-x64|macos-x64|macos-arm64|linux-arm64] ...' \
        'Default: all (Windows x64, Linux x64/arm64, macOS x64/arm64).' \
        "Requires Zig $zig_version (override PATH with ZIG=/path/to/zig) and an OpenJDK with jni.h." \
        'Set JAVA_HOME to that JDK, or use javac on PATH.'
}

die() { printf 'build-native: %s\n' "$*" >&2; exit 1; }

if [[ $# == 0 || ( $# == 1 && $1 == all ) ]]; then
    set -- linux-x64 windows-x64 macos-x64 macos-arm64 linux-arm64
elif [[ $# == 1 && ( $1 == -h || $1 == --help ) ]]; then
    usage
    exit 0
fi
declare -a targets=()
for p in "$@"; do
    case "$p" in
        linux-x64|windows-x64|macos-x64|macos-arm64|linux-arm64) ;;
        *) usage >&2; die "unknown platform: $p" ;;
    esac
    case " ${targets[*]-} " in
        *" $p "*) die "duplicate platform: $p" ;;
    esac
    targets+=("$p")
done

zig="$(command -v -- "${ZIG:-zig}")" || die "Zig $zig_version not found; set ZIG=/path/to/zig"
[[ $zig == /* ]] || zig="$PWD/$zig"
actual_version="$("$zig" version)" || die "unable to run $zig"
[[ $actual_version == "$zig_version" ]] || die "expected Zig $zig_version, got $actual_version"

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
        windows-x64)   target=x86_64-windows-gnu;     library=openysm-showcase-core.dll; flags=() ;;
        macos-x64)     target=x86_64-macos.11.0;      library=libopenysm-showcase-core.dylib ;;
        macos-arm64)   target=aarch64-macos.11.0;     library=libopenysm-showcase-core.dylib ;;
    esac
    local cpu=baseline
    case "$1" in
        *-x64) cpu=x86_64 ;; # Zig's macOS "baseline" otherwise enables SSSE3.
    esac
    # Strip toolchain debug tables and local symbols from the distributed library.
    flags+=(-target "$target" "-mcpu=$cpu" -std=c++17 -O3 -g0 -shared -s
            -fvisibility=hidden -fvisibility-inlines-hidden -fno-rtti
            -ffp-contract=off -fno-math-errno -I "$root/native/include" -isystem "$jdk/include")
    case "$1" in
        macos-*) flags+=("-Wl,-install_name,@rpath/$library") ;;
    esac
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
        "$zig" c++ "${flags[@]}" "$root/native/dllmain.cpp" -o "$library"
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
