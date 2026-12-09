#!/usr/bin/env bash
# CS Launcher Pro — the "android-extras" component: Android (bionic) natives that Java libraries used by mods expect
# but whose upstream jars only carry desktop (glibc) builds.
#
#   tools/natives/build_extras.sh <abi> <bundleOutDir>        e.g.  build_extras.sh arm64-v8a app/src/main/assets/bundled/arm64-v8a
#
# Layout of the pack (lib/ is never put on the linker path as a whole; the launcher picks one sub-directory):
#   lib/jna/<nativeVersion>/libjnidispatch.so    JNA's dispatch library, from JNA's own Android AAR on Maven Central
#                                                (net.java.dev.jna:jna:<v>@aar, jni/<abi>/libjnidispatch.so). JNA checks
#                                                major == and minor >= of its expected native version, so one build per
#                                                native major covers every JNA release of that major.
#   lib/vma/<lwjglVersion>/liblwjgl_vma.so       LWJGL's Vulkan Memory Allocator binding, built from the LWJGL release of
#                                                exactly that version (build_vma.sh) for Vulkan renderer mods (VulkanMod).
# Licences: JNA Apache-2.0 OR LGPL-2.1+, LWJGL BSD-3-Clause, VMA MIT (docs/DEPENDENCIES_AND_LICENSES.md).
set -euo pipefail
ABI="${1:?abi}"; OUT="${2:?bundle out dir}"
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"; ROOT="$(cd "$HERE/../.." && pwd)"
WORK="${CS_NATIVES_WORK:-$ROOT/.natives-work}/extras-$ABI"; STAGE="$WORK/stage"
rm -rf "$STAGE"; mkdir -p "$STAGE/lib/jna" "$STAGE/lib/vma" "$WORK/aar"

# JNA release -> its VERSION_NATIVE (com/sun/jna/Version.class). The newest JNA of each native major is used.
JNA_RELEASES="4.5.2:5.2.2 5.13.0:6.1.6 5.18.1:7.0.4"
VMA_VERSIONS="${CS_VMA_VERSIONS:-3.3.2 3.3.3 3.4.1 3.4.3}"
MAVEN="https://repo1.maven.org/maven2/net/java/dev/jna/jna"

for pair in $JNA_RELEASES; do
  v="${pair%%:*}"; native="${pair##*:}"
  aar="$WORK/aar/jna-$v.aar"
  if [ ! -s "$aar" ]; then
    curl -fsSL --retry 3 -o "$aar.part" "$MAVEN/$v/jna-$v.aar"; mv "$aar.part" "$aar"
  fi
  want="$(curl -fsSL --retry 3 "$MAVEN/$v/jna-$v.aar.sha1" | tr -d ' \n' | cut -c1-40)"
  have="$(sha1sum "$aar" | cut -d' ' -f1)"
  [ "$want" = "$have" ] || { echo "jna-$v.aar: SHA-1 $have does not match Maven Central ($want)"; exit 3; }
  mkdir -p "$STAGE/lib/jna/$native"
  unzip -p "$aar" "jni/$ABI/libjnidispatch.so" > "$STAGE/lib/jna/$native/libjnidispatch.so"
  [ -s "$STAGE/lib/jna/$native/libjnidispatch.so" ] || { echo "jna-$v.aar has no jni/$ABI/libjnidispatch.so"; exit 3; }
  echo "jna $v -> lib/jna/$native ($(stat -c %s "$STAGE/lib/jna/$native/libjnidispatch.so") bytes)"
done

for v in $VMA_VERSIONS; do
  "$HERE/build_vma.sh" "$v" "$ABI" "$WORK/vma-$v"
  mkdir -p "$STAGE/lib/vma/$v"; cp "$WORK/vma-$v/liblwjgl_vma.so" "$STAGE/lib/vma/$v/"
done

JNA_LIST="$(for p in $JNA_RELEASES; do printf 'jna-native:%s,' "${p##*:}"; done)"
VMA_LIST="$(for v in $VMA_VERSIONS; do printf 'lwjgl-vma:%s,' "$v"; done)"
python3 "$HERE/make_component.py" --abi "$ABI" --out "$OUT" --rev "${CS_EXTRAS_REV:-1}" \
  --component "android-extras|Android extras (JNA dispatch, LWJGL VMA)|1.0|extras|Apache-2.0 OR LGPL-2.1+ (JNA); BSD-3-Clause (LWJGL); MIT (VMA)|JNA AARs from Maven Central; LWJGL $VMA_VERSIONS sources (tools/natives/build_vma.sh)|${JNA_LIST}${VMA_LIST%,}|$STAGE"
