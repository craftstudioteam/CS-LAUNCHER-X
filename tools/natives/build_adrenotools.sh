#!/usr/bin/env bash
# Builds libadrenotools (BSD-2-Clause, https://github.com/bylaws/libadrenotools) for arm64-v8a and copies the shared
# libraries into app/src/main/jniLibs/arm64-v8a. They must live in the app's nativeLibraryDir (the APK uses legacy
# packaging): adrenotools loads its hook libraries from there when it opens a private copy of the system Vulkan loader
# whose driver lookup is redirected to the bundled Turnip driver.
#
#   tools/natives/build_adrenotools.sh [out-dir]
#
# Env: ANDROID_NDK_HOME (required), CS_NATIVES_WORK (default ~/.cache/nw), ADRENOTOOLS_REV (pinned below).
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
OUT=${1:-$ROOT/app/src/main/jniLibs/arm64-v8a}
WORK=${CS_NATIVES_WORK:-$HOME/.cache/nw}
REV=${ADRENOTOOLS_REV:-8fae8ce254dfc1344527e05301e43f37dea2df80}
NDK=${ANDROID_NDK_HOME:?set ANDROID_NDK_HOME}
SRC=$WORK/libadrenotools
mkdir -p "$WORK"
if [ ! -d "$SRC/.git" ]; then git clone -q https://github.com/bylaws/libadrenotools.git "$SRC"; fi
git -C "$SRC" fetch -q origin || true
git -C "$SRC" checkout -q "$REV"
git -C "$SRC" submodule update -q --init --recursive
BUILD=$WORK/build-adrenotools
rm -rf "$BUILD"
cmake -S "$SRC" -B "$BUILD" -G Ninja \
  -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-29 -DANDROID_STL=c++_static \
  -DCMAKE_BUILD_TYPE=Release -DBUILD_SHARED_LIBS=ON \
  -DCMAKE_SHARED_LINKER_FLAGS="-Wl,-z,max-page-size=16384 -s" >/dev/null
cmake --build "$BUILD" -j"${JOBS:-2}"
mkdir -p "$OUT"
for l in libadrenotools.so libhook_impl.so libmain_hook.so libfile_redirect_hook.so libgsl_alloc_hook.so; do
  f=$(find "$BUILD" -name "$l" -type f | head -1)
  [ -n "$f" ] || { echo "missing $l" >&2; exit 1; }
  cp "$f" "$OUT/$l"
  echo "$l $(stat -c %s "$OUT/$l") $(sha256sum "$OUT/$l" | cut -c1-16)"
done
echo "adrenotools $REV -> $OUT"
