#!/usr/bin/env bash
# Builds Mesa's Turnip Vulkan driver (MIT, https://mesa3d.org) for Android arm64 / KGSL (the Adreno kernel driver every
# Qualcomm phone ships) and packs it as the bundled component "turnip" (lib/libvulkan_freedreno.so).
#
# At run time libcsvkdriver.so opens a private copy of the system Vulkan loader through libadrenotools
# (tools/natives/build_adrenotools.sh) and redirects its driver lookup to this library, so games get Vulkan 1.3 with
# dynamic rendering, synchronization2 and the other features Minecraft 26.2+ and VulkanMod need even on Adreno 6xx
# phones whose vendor driver stops at Vulkan 1.1.
#
#   tools/natives/build_turnip.sh [bundle-out]          (default app/src/main/assets/bundled/arm64-v8a)
#
# Needs: ANDROID_NDK_HOME (r26+), python3 with meson >= 1.4, mako, pyyaml, packaging; flex, bison and a host
# glslangValidator (Debian/Ubuntu: apt-get install flex bison glslang-tools; pip install meson mako pyyaml packaging),
# ninja on PATH (the SDK's cmake/3.22.1/bin has one).
# Env: CS_NATIVES_WORK (default ~/.cache/nw), MESA_VERSION / MESA_SHA256 (pinned below), JOBS (default 2), REV (component revision).
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
OUT=${1:-$ROOT/app/src/main/assets/bundled/arm64-v8a}
WORK=${CS_NATIVES_WORK:-$HOME/.cache/nw}/mesa
VER=${MESA_VERSION:-26.2.6}
SHA=${MESA_SHA256:-b9436b3e1a8be76fbd4823dc884f90596ab7c6ac5e1867a305e66ffccfb31a92}
NDK=${ANDROID_NDK_HOME:?set ANDROID_NDK_HOME}
API=29                                   # KGSL + AHardwareBuffer paths used by Turnip; adrenotools also needs 29+
BIN=$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin
for t in meson ninja flex bison glslangValidator; do command -v "$t" >/dev/null || { echo "missing tool: $t" >&2; exit 1; }; done
mkdir -p "$WORK"; cd "$WORK"

TAR=mesa-$VER.tar.xz
if [ ! -f "$TAR" ]; then curl -fsSLo "$TAR.part" "https://archive.mesa3d.org/$TAR"; mv "$TAR.part" "$TAR"; fi
echo "$SHA  $TAR" | sha256sum -c -
[ -d "mesa-$VER" ] || tar -xf "$TAR"

cat > android-aarch64.cross <<EOF
[binaries]
ar = '$BIN/llvm-ar'
c = ['$BIN/aarch64-linux-android$API-clang']
cpp = ['$BIN/aarch64-linux-android$API-clang++']
c_ld = 'lld'
cpp_ld = 'lld'
strip = '$BIN/llvm-strip'
pkg-config = ['/bin/false']

[built-in options]
cpp_link_args = ['-static-libstdc++']
c_link_args = ['-Wl,-z,max-page-size=16384']

[host_machine]
system = 'android'
cpu_family = 'aarch64'
cpu = 'armv8'
endian = 'little'
EOF

BUILD=$WORK/build
if [ ! -f "$BUILD/build.ninja" ]; then
  (cd "mesa-$VER" && meson setup "$BUILD" --cross-file "$WORK/android-aarch64.cross" \
    --buildtype=release -Db_ndebug=true -Dstrip=true \
    -Dplatforms=android -Dplatform-sdk-version=$API -Dandroid-stub=true -Dandroid-libbacktrace=disabled -Dandroid-strict=false \
    -Dgallium-drivers= -Dvulkan-drivers=freedreno -Dfreedreno-kmds=kgsl \
    -Degl=disabled -Dgles1=disabled -Dgles2=disabled -Dopengl=false -Dglx=disabled \
    -Dllvm=disabled -Dzstd=disabled -Dxmlconfig=disabled -Dvalgrind=disabled -Dlibunwind=disabled \
    -Dvulkan-layers= -Dtools= -Dbuild-tests=false)
fi
ninja -C "$BUILD" -j"${JOBS:-2}" src/freedreno/vulkan/libvulkan_freedreno.so

STAGE=${CS_NATIVES_WORK:-$HOME/.cache/nw}/turnip-stage
rm -rf "$STAGE"; mkdir -p "$STAGE/lib"
"$BIN/llvm-strip" --strip-unneeded -o "$STAGE/lib/libvulkan_freedreno.so" "$BUILD/src/freedreno/vulkan/libvulkan_freedreno.so"
"$BIN/llvm-nm" -D --defined-only "$STAGE/lib/libvulkan_freedreno.so" | grep -q ' HMI$' || { echo "libvulkan_freedreno.so does not export HMI (hw_module_t)" >&2; exit 1; }
echo "turnip: $(stat -c %s "$STAGE/lib/libvulkan_freedreno.so") bytes"

python3 "$ROOT/tools/natives/make_component.py" --abi arm64-v8a --out "$OUT" --rev "${REV:-1}" \
  --component "turnip|Mesa Turnip (Adreno Vulkan driver)|$VER|driver|MIT|https://archive.mesa3d.org/$TAR|vulkan-driver:turnip|$STAGE"
