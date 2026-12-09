#!/usr/bin/env bash
# Puts the CS Engine (Horizon, MIT) into the app at build time, the same way CS Launcher Plus does:
#   app/src/main/jniLibs/<abi>/libcs_engine.so      from libcs_engine-<abi>.so
#   app/src/main/assets/horizon/{engine-data.zip,BUILD.json,LICENSE.txt,THIRD_PARTY_NOTICES.md,cs-native-mods.json}
# Source: the JoooaoooDVD/cs-engine GitHub release (default tag cs-engine-latest). Every file is checked against the
# release's SHA256SUMS.txt, and the library must export every JNI method HorizonNative.java declares (an engine that
# changed its bindings fails here instead of crashing on a phone).
#
# Without network the build continues without the engine (the CS Engine option is then hidden in the app), unless
# CS_ENGINE_REQUIRED=1 (CI release builds), which makes any problem fatal.
#
# Pinned source + file digests live in tools/cs_engine.lock.json; update that file deliberately.
# Usage: tools/fetch_cs_engine.sh      env: CS_ENGINE_REQUIRED, GH_TOKEN (optional, rate limits)
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
LOCK="$ROOT/tools/cs_engine.lock.json"
REPO="$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["repository"])' "$LOCK")"
TAG="$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["tag"])' "$LOCK")"
REQUIRED="${CS_ENGINE_REQUIRED:-0}"
ABIS=(arm64-v8a)
ASSETS="$ROOT/app/src/main/assets/horizon"
JNILIBS="$ROOT/app/src/main/jniLibs"
WORK="$ROOT/.cs-engine-dl"
BINDING="$ROOT/app/src/main/java/com/craftstudio/cslauncher/engine/horizon/HorizonNative.java"

fail() {
  if [ "$REQUIRED" = "1" ]; then echo "::error::CS Engine: $*" >&2; exit 1; fi
  echo "WARNING: CS Engine not bundled: $*" >&2
  echo "         The app builds without it (the CS Engine profile type is hidden)." >&2
  exit 0
}

mkdir -p "$WORK"
BASE="https://github.com/$REPO/releases/download/$TAG"
AUTH=()
[ -n "${GH_TOKEN:-}" ] && AUTH=(-H "Authorization: Bearer $GH_TOKEN")

get() {  # name → $WORK/name (kept when it already matches SHA256SUMS)
  local name="$1" want=""
  want="$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["files"].get(sys.argv[2], ""))' "$LOCK" "$name")"
  if [ -n "$want" ] && [ -f "$WORK/$name" ] && [ "$(sha256sum "$WORK/$name" | cut -d' ' -f1)" = "$want" ]; then return 0; fi
  # github.com/.../releases/download sometimes answers 5xx for minutes: retry it, then try the API asset endpoint.
  local attempt
  for attempt in 1 2 3; do
    if curl -fsSL --retry 4 --retry-delay 3 --retry-all-errors --connect-timeout 20 "${AUTH[@]}" -o "$WORK/$name.part" "$BASE/$name"; then
      mv "$WORK/$name.part" "$WORK/$name"; return 0
    fi
    local id
    id="$(asset_id "$name")"
    if [ -n "$id" ] && curl -fsSL --retry 4 --retry-delay 3 --retry-all-errors --connect-timeout 20 "${AUTH[@]}" \
         -H "Accept: application/octet-stream" -o "$WORK/$name.part" "https://api.github.com/repos/$REPO/releases/assets/$id"; then
      mv "$WORK/$name.part" "$WORK/$name"; return 0
    fi
    echo "  $name: download attempt $attempt failed, waiting" >&2
    sleep $((attempt * 10))
  done
  rm -f "$WORK/$name.part"
  return 1
}

RELEASE_JSON=""
asset_id() {  # release asset name → numeric id via the API (empty when the API is unreachable)
  if [ -z "$RELEASE_JSON" ]; then
    RELEASE_JSON="$(curl -fsSL --retry 3 --retry-delay 3 --retry-all-errors "${AUTH[@]}" "https://api.github.com/repos/$REPO/releases/tags/$TAG" 2>/dev/null || true)"
  fi
  [ -n "$RELEASE_JSON" ] || return 0
  printf '%s' "$RELEASE_JSON" | python3 -c 'import sys,json
n=sys.argv[1]
try:
    print(next((str(a["id"]) for a in json.load(sys.stdin).get("assets",[]) if a["name"]==n),""))
except Exception:
    print("")' "$1"
}

echo "CS Engine: $REPO@$TAG"
rm -f "$WORK/SHA256SUMS.txt"
get SHA256SUMS.txt || fail "cannot download SHA256SUMS.txt from $BASE"
for f in BUILD.json engine-data.zip LICENSE.txt THIRD_PARTY_NOTICES.md; do
  get "$f" || fail "cannot download $f"
done
get cs-native-mods.json || fail "cannot download pinned native mod registry"

verify() {
  local name="$1" want
  want="$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["files"].get(sys.argv[2], ""))' "$LOCK" "$name")"
  [ -n "$want" ] || fail "$name is not pinned in cs_engine.lock.json"
  [ "$(sha256sum "$WORK/$name" | cut -d' ' -f1)" = "$want" ] || fail "pinned checksum mismatch for $name"
}
for f in SHA256SUMS.txt BUILD.json engine-data.zip LICENSE.txt THIRD_PARTY_NOTICES.md cs-native-mods.json; do verify "$f"; done
python3 - "$WORK/BUILD.json" "$LOCK" <<'PYCODE' || fail "engine build identity mismatch"
import json,sys
build,lock = (json.load(open(p)) for p in sys.argv[1:])
assert build['commit'] == lock['commit']
assert build.get('cs_engine_version') == lock['engine_version']
assert build['engine'] == 'cs-engine' and build['minecraft'] == '26.3'
for name, digest in build['files'].items():
    if name in lock['files']: assert lock['files'][name] == digest, name
print('Verified Horizon/Rust source commit:', build['commit'])
PYCODE
get libcs_e4mc-arm64-v8a.so || fail "cannot download e4mc bridge"
verify libcs_e4mc-arm64-v8a.so

BUNDLED=()
for abi in "${ABIS[@]}"; do
  lib="libcs_engine-$abi.so"
  if ! awk -v n="$lib" '$2==n || $2=="*"n {f=1} END {exit !f}' "$WORK/SHA256SUMS.txt"; then
    echo "  $abi: not published in this release"
    rm -f "$JNILIBS/$abi/libcs_engine.so"
    continue
  fi
  get "$lib" || fail "cannot download $lib"
  verify "$lib"
  python3 "$ROOT/tools/check_cs_engine_exports.py" "$WORK/$lib" "$BINDING" || fail "$lib has an invalid ABI or missing JNI exports"
  mkdir -p "$JNILIBS/$abi"
  cp -f "$WORK/$lib" "$JNILIBS/$abi/libcs_engine.so"
  BUNDLED+=("$abi")
  echo "  $abi: libcs_engine.so $(du -h "$WORK/$lib" | cut -f1), JNI exports verified"
done
[ "${#BUNDLED[@]}" -gt 0 ] || fail "no engine library for ${ABIS[*]}"
[[ " ${BUNDLED[*]} " == *" arm64-v8a "* ]] || fail "no arm64-v8a engine library"

# Remove only stale build outputs, never any user's profile/game data.
rm -f "$ROOT/app/src/main/assets/prepare-kit.zip" "$JNILIBS/arm64-v8a/libstarling_java.so" "$JNILIBS/arm64-v8a/libstarling_javac.so"
for abi in armeabi-v7a x86 x86_64; do rm -f "$JNILIBS/$abi/libcs_engine.so"; done
cp -f "$WORK/libcs_e4mc-arm64-v8a.so" "$JNILIBS/arm64-v8a/libcs_e4mc.so"
mkdir -p "$ASSETS"
for f in BUILD.json engine-data.zip LICENSE.txt THIRD_PARTY_NOTICES.md; do cp -f "$WORK/$f" "$ASSETS/$f"; done
if [ -f "$WORK/cs-native-mods.json" ]; then cp -f "$WORK/cs-native-mods.json" "$ASSETS/cs-native-mods.json"; else rm -f "$ASSETS/cs-native-mods.json"; fi
python3 - "$ASSETS/BUILD.json" <<'EOF'
import json, sys
b = json.load(open(sys.argv[1]))
print("CS Engine bundled: %s %s (Minecraft %s, commit %s, run %s)" % (b.get("name"), b.get("version"), b.get("minecraft"), str(b.get("commit"))[:7], b.get("run")))
EOF
