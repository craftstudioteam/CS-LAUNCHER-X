# Compatibility Report & Path to a Playable Build

**Status in one sentence:** the APK builds, passes static verification and installs Minecraft correctly (proven on a
desktop host with the same core code). Playing on Android additionally requires three native payloads that are **not
bundled**, and it has **not been run on any device**.

## 1. What is verified, and how

| Area | Evidence level | Notes |
|---|---|---|
| Version manifest, metadata, rules, libraries, assets, checksums, downloads, repair | **Executed against Mojang servers** (host E2E, 1.18.2) + unit tests | Same `:core` code as on Android |
| Launch arguments, classpath, token handling, state machine, milestone detection, crash analysis | **Executed** (host E2E launched to title screen) + unit tests | Android plan variant (LWJGL substitution, GLFW bridge) unit-tested only |
| Renderer selection logic | Unit-tested | Real backends never executed on Android |
| Touch engine, control layouts, editor model, cursor logic, recorder planning | Unit-tested (pure Kotlin) | Android views/services around them compiled only |
| Content managers (mods, packs, shaders, worlds, servers, NBT) | Unit-tested | |
| Android app (UI, services, JNI, native libs) | **Compiled, linted, API-checked, packaged** | Never installed or run |

## 2. Android requirements

| | |
|---|---|
| Android version | 8.0+ (API 26). Target API 34 |
| ABIs in APK | arm64-v8a (primary), armeabi-v7a, x86_64 |
| GPU | OpenGL ES 2.0+ for GL4ES. Vulkan 1.1+ for Zink / ANGLE. The GLES version comes from `ConfigurationInfo`; the Vulkan version and features are **measured** by `libcsvkdriver.so` (instance + device properties, extensions, features) because `PackageManager`'s Vulkan flag often lags behind updated drivers |
| Memory | The memory advisor caps the game heap well below total RAM; low-RAM devices get a smaller cap |
| Recording | MediaProjection: API 26+. Game-audio capture and gallery export: API 29+. Resolution/fps are limited to what the device encoders report |

## 3. Minecraft versions

| Versions | Java | LWJGL | Renderer path on Android (auto) | Status |
|---|---|---|---|---|
| 26.3 and newer (SDL3) | 25 | **3.4.3 + SDL3** | MobileGlues only (OpenGL 3.3+ core over GLES 3.x; Zink/GL4ES are reported as unsupported with the reason) | **Launch path implemented, arm64-v8a only, not yet device-verified.** Round 5: the Java 25 runtime needs `libc++_shared.so`; the APK now ships it (NDK r27d) and preloads it before `libjvm.so`, fixing the "dlopen libjvm.so failed" stop seen on a device. Round 6: the black screen after the loading screen is addressed by writing MobileGlues' `config.json` with shader/program error filtering (required by MobileGlues for 26.3-snapshot-3+); configurable per profile. The launcher's own SDL3 implementation (`cssdl3.c` in `libcsglfw.so`) provides the window, OpenGL context, input, clipboard and display APIs; the LWJGL 3.4.3 component adds shaderc + SPIRV-Cross for the 26.3 shader pipeline. Vanilla uses OpenGL; Vulkan renderer mods (VulkanMod, Fabric) get a Vulkan window surface from Round 14 on (see BUILD_AND_TEST_REPORT, not yet device-verified). On armeabi-v7a/x86_64 these versions are blocked with an explicit message (no LWJGL 3.4 build for those ABIs yet) |
| 26.1 – 26.2 (GLFW) | 25 | 3.4.1 | MobileGlues, then Zink | Launch path implemented (arm64-v8a): LWJGL 3.4.3 component + the GLFW bridge (now including GLFW's IME/preedit functions these versions call). Not yet device-verified |
| 1.17 – 1.21.11 | 16/17/21 | 3.2.x – 3.3.3 | MobileGlues (GL 4.x over GLES 3.x), then Zink, then GL4ES | Launch path implemented. Bundled runtime + LWJGL 3.3.3 + MobileGlues |
| 1.13 – 1.16.5 | 8 | 3.x | GL4ES (GL 2.1 over GLES 2/3), then MobileGlues | Launch path implemented. Bundled runtime + LWJGL + GL4ES |
| ≤ 1.12.2 | 8 | 2.x | — | **Not supported** (blocked with an explicit message; no LWJGL 2 compatibility layer) |
| Fabric / Quilt | as vanilla | — | as vanilla | Installed inside the launcher from the official loader metadata (no installer jar) |
| Forge / NeoForge (MC 1.13+) | as vanilla | as vanilla | as vanilla | **Install implemented, not yet device-verified (Round 13).** The official installer jar (sha1-checked) runs headless (`--installClient`) on the bundled Java inside a separate `:jtask` process, so its processors patch the client exactly as on desktop. The real Forge 1.20.1-47.4.28 installer passed end to end through the launcher's code with a desktop runner (`LoaderLiveTest`), and NeoForge 21.1.228 installed headless on the host. Launch uses the module path from the profile, a client jar named after the Forge version (Forge's `ignoreList`), and `earlyWindowControl=false` in `config/fml.toml`. Running Forge in game on a phone has not been verified |

The Java major version is taken from each version's metadata (`javaVersion.majorVersion`). The provisioner installs the
smallest bundled/verified runtime whose major is ≥ the requirement (8, 17, 21 or 25).

## 4. Renderer backends

| ID | Provides | Needs | Licence | Default use |
|---|---|---|---|---|
| `mobileglues` | OpenGL 4.x → GLES 3.x (own EGL wrapper, `EGL_DESKTOP` context) | GLES 3.0+ (3.2 best), bundled `libmobileglues.so` | LGPL-2.1 | auto first choice for 1.17+ |
| `zink` | OpenGL 4.x via Mesa on Vulkan (OSMesa context blitted to the window) | Vulkan 1.1+, `libOSMesa.so` pack (not bundled) | MIT | auto fallback for 1.17+ |
| `gl4es` | OpenGL 2.1 → GLES 2/3 | GLES 2.0+, bundled `libgl4es.so` | MIT | auto first choice for 1.13–1.16.5 |
| `gl4es-angle` | GL4ES on ANGLE (GLES on Vulkan) | Vulkan, `libgl4es.so` + ANGLE libraries (not bundled) | MIT + BSD-3 | manual / fallback, experimental |
| `system-gl` | desktop OpenGL | — | — | desktop host only (reports *Not applicable* on Android) |

A backend is shown as available only when the device reports the capability **and** its libraries are installed and
SHA-256-verified. Otherwise the UI shows the exact reason. An explicit choice is never silently swapped. In auto mode, a backend
that crashed is skipped for the same device/driver/version fingerprint.

## 5. Bundled native components and remaining blockers

Everything needed to start a supported version ships **inside the APK** and is installed automatically on first start /
before the first launch (`AutoProvisioner`). No manual import is needed:

| Component | Source | Built by | ABIs |
|---|---|---|---|
| Java 8 / 17 / 21 / 25 for Android | AngelAuraMC `angelauramc-openjdk-build` releases, pinned by SHA-256 | prebuilt (GPLv2+CE) | bundled for arm64-v8a; other ABIs download the same verified archives on demand |
| `unpack200` (`libunpack200.so`) | OpenJDK 8 `jdk/src/share/native/com/sun/java/util/jar/pack`, Android build shipped by CS Launcher Plus, unmodified | prebuilt (GPLv2+CE) | arm64-v8a |
| LWJGL 3.3.3 (jars incl. glfw/jemalloc; natives for core, opengl, stb, tinyfd, freetype, openal; GLFW is the launcher's own `libcsglfw.so`, the system allocator replaces jemalloc) | LWJGL 3.3.3 sources, libffi 3.4.6, FreeType 2.13.2, OpenAL Soft 1.23.1 | `tools/natives/build_natives.sh` in CI (NDK 26, API 26) | arm64-v8a, armeabi-v7a, x86_64 |
| LWJGL 3.4.3 for Minecraft 26.x (natives for core, opengl, stb, tinyfd, freetype, openal, shaderc, spirv-cross; jars incl. sdl, glfw, shaderc, spvc, vulkan, vma; SDL3 and GLFW are the launcher's own `libcsglfw.so`) | LWJGL 3.4.3 sources, libffi 3.8.0, FreeType 2.14.3, OpenAL Soft 1.23.1, shaderc v2026.2, SPIRV-Cross 1.4.341.0 | `tools/natives34/build.sh` in CI; every symbol the 3.4.3 jars bind is checked (`verify_exports.py`) | arm64-v8a |
| GL4ES | ptitSeb/gl4es (pinned commit) | same | same |
| MobileGlues | MobileGL-Dev/MobileGlues (pinned commit) | same | same |

The bundle lives in `assets/bundled/<abi>/index.json` plus SHA-256-verified archives. The runtime is extracted with the
xz-capable safe tar extractor; components are installed as component packs (format below) and upgraded when the bundled
version changes. The game JVM runs in-process (`dlopen(libjvm.so)`), with the linker path, `JAVA_HOME`, DNS
(`ext.net.resolvPath`), time zone and LWJGL library names set up by `AndroidRuntimeEnv`.

Imported Java 8 runtimes whose class libraries are Pack200-compressed (`lib/rt.jar.pack`, …) are expanded on install by
the bundled OpenJDK `unpack200` (`Pack200.unpack`, run from the APK's native library directory). The AngelAuraMC Android
builds are already expanded, so this only affects runtimes imported from Settings → Runtimes; a runtime without `.pack`
files is left untouched, and a failed expansion is logged without aborting the install.

### Native libraries of CS Launcher Plus (CSL2) and their Pro equivalent

Every `.so` CSL2 ships was checked against what Pro bundles or builds:

| CSL2 library | What it provides there | CS Launcher Pro |
|---|---|---|
| `libgl4es_114.so` | GL4ES ("Holy GL4ES" build), GL 2.1 → GLES | `gl4es` component (`libgl4es.so`), plus `gl4es-angle` and `krypton` |
| `libcsge.so` | CSGE, the CS build of MobileGlues 2.0.0 | `csge` component, unmodified, with its own shader-cache directory |
| `libfreetype.so` | FreeType for `lwjgl-freetype` | built from source in the LWJGL 3.3.3 / 3.4.3 components |
| `libjnidispatch.so` | JNA native dispatch for mods | `android-extras` component (JNA 5.2.2 / 6.1.6 / 7.0.4) |
| `libdiscord_partner_sdk.so` | Discord Rich Presence | Discord Social SDK AAR (`libs/discord_partner_sdk.aar`) + `libcsdiscord.so` |
| `libc++_shared.so` | C++ runtime for the Java 25 build | `jniLibs/arm64-v8a` (NDK r27d), preloaded before `libjvm.so` |
| `libcs_e4mc.so` | e4mc world tunnel (from the CS Engine release) | `jniLibs/arm64-v8a`, same library; `libcsrelay.so` (CS Relay) is built from source and is the primary tunnel |
| `libunpack200.so` | expands Java 8 `.pack` class libraries | **added**: `jniLibs/arm64-v8a` + `Pack200.unpack` on runtime install |
| `libdev_xhyrom_e4mc_shadow_netty_quiche.so` | QUIC for the *Java* e4mc client (netty-incubator-codec-quic) | not needed: Pro's e4mc tunnel is the native `libcs_e4mc.so`, no Java QUIC stack |
| `libVkLayer_khronos_timeline_semaphore.so` | Khronos timeline-semaphore emulation layer for Vulkan | not shipped: CSL2 never enables it either, and Android's Vulkan loader only discovers layers for debuggable apps, so it cannot be activated from a release APK. Pro's Zink path reports the driver's real capabilities (`VulkanReport`) instead |
| `libtwitchsdk.so` (armeabi-v7a only) | 5 KB stub, referenced nowhere in CSL2 | not shipped (no feature behind it) |

The CI workflow builds these natives from source on every change to `tools/natives/` and refuses to produce an APK if
any bundle file is missing.

### B4 — Device validation (not performed)
No emulator is possible without KVM, and no physical device was attached. On-device validation is needed for:
* EGL surface creation, the frame loop, and input latency.
* The touch overlay, the editor, and gamepads.
* Recording with audio.
* Keystore.
* A live Microsoft sign-in.

### B5 — Microsoft sign-in client ID (user/publisher action)
Microsoft authentication uses the OAuth device-code flow and needs an Azure application (client) ID with Xbox Live permissions.
No ID is embedded. Enter it under *Settings → Accounts*. Offline profiles stay available and are clearly labelled as offline.

### B6 — CurseForge API key (optional)
CurseForge search requires a key from the CurseForge console. It is entered by the user and stored encrypted, and nothing is
embedded. Modrinth needs no key.

## 6. Component pack format (`cs-component.json`, formatVersion 1)

```json
{
  "formatVersion": 1,
  "id": "lwjgl-3.3.3-arm64",
  "name": "LWJGL 3.3.3 for Android",
  "version": "3.3.3",
  "kind": "lwjgl",
  "abi": "arm64-v8a",
  "license": "BSD-3-Clause (LWJGL), LGPL-2.0 (OpenAL Soft)",
  "source": "https://github.com/LWJGL/lwjgl3 @ <commit>, built with NDK r26d",
  "provides": ["lwjgl:3.3.3"],
  "classpathJars": ["jars/lwjgl.jar", "jars/lwjgl-glfw.jar", "jars/lwjgl-opengl.jar", "jars/lwjgl-openal.jar", "jars/lwjgl-stb.jar", "jars/lwjgl-tinyfd.jar", "jars/lwjgl-jemalloc.jar"],
  "libraryDir": "lib",
  "files": [ { "path": "lib/liblwjgl.so", "sha256": "<hex>", "size": 123456 } ]
}
```

The pack is a zip containing this manifest and every listed file. Import is done through *Settings → Runtimes & components*.
The pack is rejected if the ABI does not match, if any file is missing, unlisted or fails its hash, or if any path escapes the pack
directory. Licences are shown in the UI.

## 7. OptiFine and modpacks

* **OptiFine:** any OptiFine jar from optifine.net whose Minecraft version the launcher can install. The newest builds are previews for 26.2/26.1.2; 1.21.11 HD U J9 is stable. **There is no OptiFine for 26.3.** OptiFine runs through `launchwrapper` on the version's Java runtime. Only the 1.21.11 HD U J9 patch output was verified byte-for-byte; running OptiFine in-game on a device has not been verified.
* **Modpacks:** Modrinth `.mrpack` packs for vanilla, Fabric, Quilt, Forge and NeoForge (the pack's loader version is normalised to the Maven version, e.g. `47.2.0` → `1.20.1-47.2.0`). CurseForge modpack zips are not installed automatically.

## 8. Known limitations (by design)
* There is no LWJGL 2 support, so Forge for Minecraft 1.12.2 and older is not offered (see §3).
* Offline profiles cannot join online-mode servers. The UI never presents them as a multiplayer solution.
* There is no "RAM cleaner" or "overclock" feature. Performance presets only change real settings: render scale, renderer
  options, memory within safe limits, and frame-rate limit.

## Vulkan (Round 14 fix 2)

| What renders with Vulkan | Needs (checked against the probe at launch) | How it is launched |
|---|---|---|
| Minecraft 26.2+ own renderer (profile Graphics API = Vulkan) | Vulkan 1.2 device; `VK_KHR_dynamic_rendering`, `VK_KHR_push_descriptor`, `VK_KHR_synchronization2`, `VK_EXT_vertex_attribute_divisor`, `VK_KHR_swapchain`; features multiDrawIndirect, drawIndirectFirstInstance, samplerAnisotropy, shaderDrawParameters, timelineSemaphore, hostQueryReset, synchronization2, dynamicRendering, vertexAttributeInstanceRateDivisor (from Mojang's `VulkanFeatureSets`) | `--graphicsBackend vulkan` (only when the client jar's `Main` accepts it), `-Dorg.lwjgl.vulkan.libname=libcsvulkan.so`, VMA from android-extras for the LWJGL component version. If the drivers cannot run it the game starts with OpenGL and the launcher says why |
| VulkanMod and forks (any profile) | Vulkan 1.2 device + `VK_KHR_swapchain`; builds for 1.21.11+ also `VK_KHR_dynamic_rendering` | as before (mod's LWJGL modules, matching VMA). With Automatic driver the launch is blocked with the missing items if no driver qualifies; choosing a driver explicitly launches anyway |

Drivers: **System** = the phone's vendor driver. **Mesa Turnip 26.2.6** (bundled component `turnip`, arm64-v8a, offered on Qualcomm Adreno GPUs only) is loaded through libadrenotools into a private copy of the system loader (`CS_VK_DRIVER=turnip`, `CS_TURNIP_DIR`). Turnip reports Vulkan 1.3 with every extension above on Adreno 6xx/7xx, so Adreno 619 phones whose vendor driver is 512.5xx (Vulkan 1.1.128, no dynamic rendering / synchronization2) can run Vulkan with it. The Turnip probe runs only on request or when a profile may use Vulkan, behind a crash marker. Recording is unavailable while Vulkan renders (the recorder blits from OpenGL).

