#!/usr/bin/env bash
# Builds Mesa's OSMesa front end with the Zink gallium driver (MIT, https://mesa3d.org) for Android arm64 and packs it
# as the bundled component "osmesa-zink" (lib/libOSMesa.so). The "zink" renderer backend (core/renderer/Renderers.kt)
# loads it through CS_OSMESA_LIB; csglfw.c renders into an OSMesa buffer and blits it to the window on every swap.
# Zink translates desktop OpenGL 4.6 to the phone's Vulkan driver (or the bundled Turnip driver on Adreno).
#
#   tools/natives/build_osmesa.sh [bundle-out]          (default app/src/main/assets/bundled/arm64-v8a)
#
# Mesa 25.0.x is the last series with OSMesa (removed in 25.1), so the version is pinned here on purpose.
# Needs: ANDROID_NDK_HOME (r26+), python3 with meson >= 1.4, mako, pyyaml, packaging; flex, bison, ninja on PATH.
# Env: CS_NATIVES_WORK (default ~/.cache/nw), JOBS (default 2), REV (component revision).
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
OUT=${1:-$ROOT/app/src/main/assets/bundled/arm64-v8a}
WORK=${CS_NATIVES_WORK:-$HOME/.cache/nw}/osmesa
VER=25.0.7
SHA=592272df3cf01e85e7db300c449df5061092574d099da275d19e97ef0510f8a6   # docs.mesa3d.org/relnotes/25.0.7.html
NDK=${ANDROID_NDK_HOME:?set ANDROID_NDK_HOME}
API=26
BIN=$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin
COMPAT=$ROOT/tools/natives/compat/android-cutils     # <cutils/*.h>, <log/log.h> stand-ins over the public NDK
for t in meson ninja flex bison; do command -v "$t" >/dev/null || { echo "missing tool: $t" >&2; exit 1; }; done
mkdir -p "$WORK"; cd "$WORK"

TAR=mesa-$VER.tar.xz
if [ ! -f "$TAR" ]; then curl -fsSLo "$TAR.part" "https://archive.mesa3d.org/$TAR"; mv "$TAR.part" "$TAR"; fi
echo "$SHA  $TAR" | sha256sum -c -
[ -d "mesa-$VER" ] || tar -xf "$TAR"
# Upstream OSMesa links only the software rasterizers. Link the Zink driver too, so GALLIUM_DRIVER=zink makes
# sw_screen_create() (target-helpers/inline_sw_helper.h, already guarded by GALLIUM_ZINK) return a Zink screen.
T=mesa-$VER/src/gallium/targets/osmesa/meson.build
# Zink reads its driconf options (driParseConfigFiles / driQueryOption*), so xmlconfig is linked as well.
grep -q "driver_swrast, driver_zink," "$T" || sed -i 's/driver_swrast, idep_mesautil,/driver_swrast, driver_zink, idep_xmlconfig, idep_mesautil,/' "$T"
grep -q "driver_swrast, driver_zink, idep_xmlconfig," "$T" || { echo "could not link Zink into OSMesa ($T changed upstream?)" >&2; exit 1; }
# ... and declare zink_create_screen() there (upstream only reaches that helper through the DRI targets).
H=mesa-$VER/src/gallium/auxiliary/target-helpers/inline_sw_helper.h
grep -q '"zink/zink_public.h"' "$H" || python3 - "$H" <<'PY'
import sys
p = sys.argv[1]; s = open(p).read()
anchor = '#ifdef GALLIUM_D3D12\n#include "d3d12/d3d12_public.h"\n#endif\n'
assert anchor in s, "inline_sw_helper.h changed upstream"
s = s.replace(anchor, anchor + '\n#ifdef GALLIUM_ZINK\n#include "zink/zink_public.h"\n#endif\n', 1)
open(p, 'w').write(s)
PY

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
c_args = ['-I$COMPAT']
cpp_args = ['-I$COMPAT']
cpp_link_args = ['-static-libstdc++', '-llog']
c_link_args = ['-Wl,-z,max-page-size=16384', '-llog']

[host_machine]
system = 'android'
cpu_family = 'aarch64'
cpu = 'armv8'
endian = 'little'
EOF

BUILD=$WORK/build
if [ ! -f "$BUILD/build.ninja" ]; then
  (cd "mesa-$VER" && meson setup "$BUILD" --wrap-mode=nodownload --cross-file "$WORK/android-aarch64.cross" \
    --buildtype=release -Db_ndebug=true -Dstrip=true \
    -Dplatforms= -Dandroid-libbacktrace=disabled \
    -Dgallium-drivers=zink,softpipe -Dvulkan-drivers= -Dosmesa=true \
    -Degl=disabled -Dgbm=disabled -Dglx=disabled -Dgles1=disabled -Dgles2=disabled -Dopengl=true \
    -Dllvm=disabled -Dzstd=disabled -Dxmlconfig=disabled -Dvalgrind=disabled -Dlibunwind=disabled -Dlmsensors=disabled \
    -Dgallium-va=disabled -Dgallium-vdpau=disabled -Dgallium-xa=disabled -Dgallium-nine=false -Dgallium-opencl=disabled \
    -Dgallium-rusticl=false -Dvideo-codecs= -Dvulkan-layers= -Dtools= -Dbuild-tests=false -Dshader-cache=enabled)
fi
[ "${CONFIGURE_ONLY:-0}" = 1 ] && exit 0
ninja -C "$BUILD" -j"${JOBS:-2}" src/gallium/targets/osmesa/libOSMesa.so

LIB=$(find "$BUILD/src/gallium/targets/osmesa" -maxdepth 1 -name 'libOSMesa.so*' -type f | head -1)
STAGE=${CS_NATIVES_WORK:-$HOME/.cache/nw}/osmesa-stage
rm -rf "$STAGE"; mkdir -p "$STAGE/lib"
"$BIN/llvm-strip" --strip-unneeded -o "$STAGE/lib/libOSMesa.so" "$LIB"
SYMS=$("$BIN/llvm-nm" -D --defined-only "$STAGE/lib/libOSMesa.so")
for sym in OSMesaCreateContextAttribs OSMesaMakeCurrent OSMesaGetProcAddress OSMesaDestroyContext; do
  grep -q " $sym\$" <<<"$SYMS" || { echo "libOSMesa.so does not export $sym" >&2; exit 1; }
done
STRS=$(strings "$STAGE/lib/libOSMesa.so")
grep -q "ZINK: CPU device requested" <<<"$STRS" || { echo "libOSMesa.so was built without Zink" >&2; exit 1; }
grep -qx "libvulkan.so" <<<"$STRS" || { echo "libOSMesa.so does not load the Android Vulkan loader" >&2; exit 1; }
echo "osmesa: $(stat -c %s "$STAGE/lib/libOSMesa.so") bytes"

python3 "$ROOT/tools/natives/make_component.py" --abi arm64-v8a --out "$OUT" --rev "${REV:-1}" \
  --component "osmesa-zink|Mesa OSMesa + Zink (OpenGL 4.6 over Vulkan)|$VER|renderer|MIT|https://archive.mesa3d.org/$TAR|lib:libOSMesa.so|$STAGE"
