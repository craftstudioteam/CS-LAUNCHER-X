#!/usr/bin/env bash
# CS Launcher Pro — LWJGL's Vulkan Memory Allocator binding (liblwjgl_vma.so) for Android, from upstream LWJGL sources.
#
#   tools/natives/build_vma.sh <lwjglVersion> <abi> <outDir>      e.g.  build_vma.sh 3.4.3 arm64-v8a /tmp/vma34
#
# Needed by Vulkan renderers such as VulkanMod, which bundle LWJGL's lwjgl-vma Java classes with desktop natives only
# (glibc builds cannot load on Android). LWJGL commits the generated JNI C++ for each release
# (modules/lwjgl/vma/src/generated/c), so the binding is compiled exactly as upstream does, with:
#   * the VMA header of the same LWJGL release (src/main/c/vk_mem_alloc.h) — struct layouts match that release's Java side;
#   * the Vulkan headers of the same release (modules/lwjgl/vulkan/src/main/c);
#   * the NDK's static libc++, so the library has no dependency besides libc/libm/libdl/liblog.
# Upstream: LWJGL (BSD-3-Clause), Vulkan Memory Allocator (MIT). Licences: docs/DEPENDENCIES_AND_LICENSES.md
set -euo pipefail
VER="${1:?lwjgl version}"; ABI="${2:?abi}"; OUT="${3:?out dir}"
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"; ROOT="$(cd "$HERE/../.." && pwd)"
WORK="${CS_NATIVES_WORK:-$ROOT/.natives-work}/vma-$VER"; mkdir -p "$WORK" "$OUT"; OUT="$(cd "$OUT" && pwd)"
NDK="${ANDROID_NDK_HOME:-${ANDROID_NDK_ROOT:-}}"; [ -d "$NDK" ] || { echo "ANDROID_NDK_HOME is not set"; exit 2; }
API=26
case "$ABI" in
  arm64-v8a)   TRIPLE=aarch64-linux-android;    LARCH=arm64 ;;
  armeabi-v7a) TRIPLE=armv7a-linux-androideabi; LARCH=arm32 ;;
  x86_64)      TRIPLE=x86_64-linux-android;     LARCH=x64 ;;
  *) echo "unsupported ABI $ABI"; exit 2 ;;
esac
TC="$NDK/toolchains/llvm/prebuilt/linux-x86_64"; CXX="$TC/bin/${TRIPLE}${API}-clang++"; STRIP="$TC/bin/llvm-strip"

SRC="$WORK/lwjgl3"
if [ ! -f "$SRC/modules/lwjgl/vma/src/generated/c/org_lwjgl_util_vma_Vma.cpp" ]; then
  rm -rf "$SRC"; git init -q "$SRC"
  git -C "$SRC" config core.sparseCheckout true
  printf 'modules/lwjgl/vma/\nmodules/lwjgl/core/src/main/c/\nmodules/lwjgl/vulkan/src/main/c/\nconfig/linux/\n' > "$SRC/.git/info/sparse-checkout"
  git -C "$SRC" fetch -q --depth 1 https://github.com/LWJGL/lwjgl3.git "$VER"; git -C "$SRC" checkout -q FETCH_HEAD
fi
L="$SRC/modules/lwjgl"
JNI_INC="$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")/include"
FLAGS=(-std=c++17 -O2 -fPIC -fvisibility=hidden -pthread -DNDEBUG -DLWJGL_LINUX "-DLWJGL_$LARCH" -D_GNU_SOURCE
       -I"$JNI_INC" -I"$JNI_INC/linux" -I"$L/core/src/main/c" -I"$L/core/src/main/c/linux"
       -I"$L/vma/src/main/c" -I"$L/vulkan/src/main/c" -Wno-unused-command-line-argument -Wno-nullability-completeness)
B="$WORK/build-$ABI"; mkdir -p "$B"
for f in "$L"/vma/src/generated/c/*.cpp; do "$CXX" "${FLAGS[@]}" -c "$f" -o "$B/$(basename "${f%.*}").o"; done
VS="$SRC/config/linux/version.script"; VSARG=(); [ -f "$VS" ] && VSARG=(-Wl,--version-script,"$VS")
"$CXX" -shared -o "$OUT/liblwjgl_vma.so" "$B"/*.o -static-libstdc++ -Wl,--no-undefined "${VSARG[@]}" -Wl,-z,noexecstack -ldl -lm -llog
"$STRIP" --strip-unneeded "$OUT/liblwjgl_vma.so"
echo "built $OUT/liblwjgl_vma.so (LWJGL $VER, $ABI): $(stat -c %s "$OUT/liblwjgl_vma.so") bytes"
