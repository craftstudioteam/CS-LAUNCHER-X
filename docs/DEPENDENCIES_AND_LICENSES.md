# Dependencies & Licences

## Bundled in the APK

| Dependency | Version | Licence | Used for |
|---|---|---|---|
| Kotlin stdlib | 2.0.20 | Apache-2.0 | language runtime |
| kotlinx-coroutines (core, android) | 1.8.1 | Apache-2.0 | async work, flows |
| kotlinx-serialization-json | 1.7.2 | Apache-2.0 | all JSON (metadata, profiles, layouts, settings) |
| AndroidX Compose BOM (ui, foundation, material3, material-icons-core, animation, runtime) | 2024.09.02 | Apache-2.0 | UI |
| AndroidX activity-compose | 1.9.2 | Apache-2.0 | activities, result APIs |
| AndroidX core-ktx | 1.13.1 | Apache-2.0 | compat helpers, FileProvider |
| AndroidX lifecycle (viewmodel-compose, runtime-compose) | 2.8.6 | Apache-2.0 | ViewModel, lifecycle-aware flows |
| Transitive AndroidX (collection, annotation, savedstate, emoji2, profileinstaller, startup, tracing, …), Guava `listenablefuture`, JetBrains annotations | (resolved by Gradle) | Apache-2.0 | pulled in by the above |
| `libcsglfw.so`, `libcsbridge.so` | this project | project licence | GLFW 3.4 and SDL3 window/input APIs on Android (original implementations), in-process JVM bridge |
| SDL3 public headers (`app/src/main/cpp/third_party/SDL3`) | 3.4.14 | zlib | compile-time only: exact SDL3 types/struct layouts for the launcher's own SDL3 implementation (no SDL code is compiled in) |

| OpenJDK 8/17/21/25 for Android (AngelAuraMC builds) | rolling `download_jre*` tags, pinned by SHA-256 (`AutoProvisioner.pinnedDownload`) | GPLv2 + Classpath Exception | game Java runtime. Java 21 and 25 are inside the APK (arm64-v8a); Java 8 and 17 are downloaded from the same pinned archives the first time a Minecraft version needs them |
| OpenJDK `unpack200` (`libunpack200.so`, arm64-v8a) | OpenJDK 8 (`jdk/src/share/native/com/sun/java/util/jar/pack`), Android build taken unmodified from CS Launcher Plus; SHA-256 in `app/src/main/jniLibs/README.md` | GPLv2 + Classpath Exception (`assets/licenses/OpenJDK-GPL-2.0-with-Classpath-Exception.txt`) | expands the Pack200 (`.pack`) class libraries of imported Java 8 runtimes into the `.jar` files the JVM reads |
| LWJGL | 3.3.3 (built from source) | BSD-3-Clause | game bindings |
| libffi | 3.4.6 | MIT | statically linked into `liblwjgl.so` |
| FreeType | 2.13.2 | FTL (BSD-style) | `libfreetype.so` for lwjgl-freetype |
| OpenAL Soft | 1.24.3 in `lwjgl34-android` (Minecraft 26.x; adds ALC_SOFT_system_events, which 26.3+ calls), 1.23.1 in `lwjgl3-android` (Minecraft ≤ 1.21); unmodified, built by `tools/natives34/build.sh` / `tools/natives/build_natives.sh` | LGPL-2.0+ (shared library, replaceable) | game audio |
| GL4ES | pinned commit | MIT | GL 2.1 → GLES renderer |
| MobileGlues | pinned commit 97558a6915 **with our patches** (`tools/natives/patches/mobileglues/`, applied by `build_natives.sh`; the patch files are the source of our changes) | LGPL-2.1 (shared library, replaceable) | GL 4.x → GLES 3 renderer. Patch 0001: the `uniform` keyword is only rewritten as a whole token, which fixes Minecraft 26.3 terrain/core shaders failing with `'_uniform' : undeclared identifier`; the shader cache key changes so broken cached shaders are not reused |
| LWJGL (26.x component, arm64-v8a) | 3.4.3 (natives built from source, jars from Maven Central, SHA-1 checked) | BSD-3-Clause | game bindings for Minecraft 26.x |
| libffi (26.x component) | 3.8.0 | MIT | statically linked into the 3.4.3 `liblwjgl.so` |
| FreeType (26.x component) | VER-2-14-3 | FTL (BSD-style) | `libfreetype.so` for lwjgl-freetype 3.4.3 |
| shaderc + glslang + SPIRV-Tools + SPIRV-Headers | shaderc v2026.2 (dependencies at the revisions in its `DEPS`) | Apache-2.0; glslang BSD-3-Clause/MIT-style; SPIRV-Headers MIT | `libshaderc.so`: GLSL → SPIR-V for Minecraft 26.3's shader pipeline (also exports glslang's and SPIRV-Tools' C APIs, as upstream LWJGL does) |
| JNA dispatch library (`libjnidispatch.so`, android-extras component) | native 5.2.2 / 6.1.6 / 7.0.4, taken unmodified from the official JNA 4.5.2 / 5.13.0 / 5.18.1 Android AARs on Maven Central (SHA-1 checked) | Apache-2.0 OR LGPL-2.1+ (dual licence; used under Apache-2.0) | Android (bionic) native for the JNA that mods such as VulkanMod bundle; the jar build only has glibc natives |
| LWJGL VMA binding (`liblwjgl_vma.so`, android-extras component) | for LWJGL 3.3.2 / 3.3.3 / 3.4.1 / 3.4.3, built from the LWJGL sources of each version with the NDK | LWJGL BSD-3-Clause; Vulkan Memory Allocator (AMD) MIT | Vulkan memory allocator natives for VulkanMod (its jar only carries Linux x64 natives) |
| `libcsvulkan.so`, `libcsvkdriver.so` | own code | project licence | Vulkan loader shim (forwards to the system loader or to the bundled Turnip driver and reports an un-rotated surface so Vulkan renderers draw upright) and the driver probe used for the Vulkan settings and launch checks |
| Mesa Turnip (`libvulkan_freedreno.so`, `turnip` component, arm64-v8a) | Mesa 26.2.6, unmodified, built by `tools/natives/build_turnip.sh` (tarball SHA-256 pinned) | MIT (some shared utility sources BSL-1.0 / Apache-2.0 / SGI-B-2.0; the KGSL UAPI header is GPL-2.0 WITH Linux-syscall-note) — texts in `assets/licenses/Mesa-Turnip-licenses.txt` | open-source Vulkan 1.3 driver for Adreno 6xx/7xx, used when the phone's driver lacks what Minecraft 26.2+ or VulkanMod need |
| CSGE (`libcsge.so`, `csge` component, arm64-v8a) | CSGE 1.0.0 from CS Launcher Plus (JoooaoooDVD/CSL2 @ 498b515), unmodified | LGPL-2.1 (based on MobileGlues 2.0.0, © 2025-2026 MobileGL-Dev) — `assets/licenses/CSGE-README.txt`, `assets/licenses/LGPL-2.1.txt` | alternative GL 4.x → GLES 3 renderer ("CSGE"); its own `MG_DIR_PATH` (`renderer/csge`) so it never shares MobileGlues' shader cache; replaceable shared library |
| LTW (`libltw.so`, `ltw` component, arm64-v8a) | LTW from the CS Launcher Plus release APK (`lib/arm64-v8a/libltw.so`, SHA-256 `b8301f2d…3989e53`), unmodified; byte-identical to the MojoLauncher/LTW CI artifact `output-aar` @ 3f1f4df | LGPL-3.0 (© 2025 artDev, SerpentSpirale, CADIndie) — `assets/licenses/LTW-README.txt`, `assets/licenses/LGPL-3.0.txt`, `assets/licenses/GPL-3.0.txt` | "LTW" renderer: thin GL 3.x/4.x core → GLES 3 wrapper for Minecraft 1.17+; partial EGL front end (csglfw takes the other EGL calls from the system libEGL); replaceable shared library |
| Krypton Wrapper / NG-GL4ES (`libng_gl4es.so`, `krypton` component, arm64-v8a) | release 0.4.5: `lib/arm64-v8a/libng_gl4es.so` from BZLZHH/NGG-FCLRendererPlugin `Krypton_Wrapper_0.4.5.apk` (SHA-256 `17c2a727…f6ca`), unmodified; source BZLZHH/NG-GL4ES @ 6e153a1 | MIT (© 2016-2018 Sebastien Chevalier, © 2013-2016 Ryan Hileman, © 2025-2026 BZLZHH) — `assets/licenses/Krypton-Wrapper-MIT.txt`; bundles SPIRV-Cross (Apache-2.0), glslang (BSD/MIT family), cJSON (MIT) | "Krypton Wrapper" renderer: GL4ES fork with GLSL translation for Minecraft 1.13 – 26.2 (incl. 1.17+); plain GLES 3 context on the system EGL |
| ANGLE (`libEGL_angle.so`, `libGLESv2_angle.so`, `angle` component, arm64-v8a) | ANGLE 2.1.1 (git e8e258c38c46) as packaged by AngelAuraMC (`org.angelauramc.angle`), unmodified | BSD-3-Clause — `assets/licenses/ANGLE-BSD-3-Clause.txt` | OpenGL ES over Vulkan, used by the "GL4ES on ANGLE" renderer for Minecraft ≤ 1.16 on phones with a broken GLES driver |
| Mesa OSMesa + Zink (`libOSMesa.so`, `osmesa-zink` component, arm64-v8a) | Mesa 25.0.7 (last release with OSMesa; tarball SHA-256 pinned), built by `tools/natives/build_osmesa.sh`. Build-only changes: OSMesa is linked with the Zink driver and xmlconfig (two meson/include edits applied by the script), small stand-in headers in `tools/natives/compat/android-cutils/` | MIT (same Mesa tree as Turnip — texts in `assets/licenses/Mesa-Turnip-licenses.txt`) | the "Zink (Mesa, Vulkan)" renderer: OpenGL 4.6 core over the phone's Vulkan driver, rendered off-screen and blitted to the window |
| libadrenotools + liblinkernsbypass (`libadrenotools.so`, `libhook_impl.so`, `libmain_hook.so`, `libfile_redirect_hook.so`, `libgsl_alloc_hook.so`) | commit 8fae8ce (linkernsbypass aa39759), built by `tools/natives/build_adrenotools.sh` | BSD-2-Clause (texts in `assets/licenses/`) | opens a private copy of the system Vulkan loader whose driver is the bundled Turnip build |
| libcs_e4mc (`libcs_e4mc.so`, arm64-v8a) | CS Engine release `cs-engine-latest`, unmodified (SHA-256 in `app/src/main/jniLibs/README.md`) | MIT (`assets/licenses/cs_e4mc-MIT.txt`) | e4mc tunnel for CS Friends world hosting — same library as CS Launcher Plus |
| CS Engine (`libcs_engine.so` arm64-v8a + `assets/horizon/*`) | CS Engine release `cs-engine-latest` (build pinned in `assets/horizon/BUILD.json`, SHA-256 checked against `SHA256SUMS.txt` by `tools/fetch_cs_engine.sh`), unmodified | MIT, © 2026 Ludovic Marie and the Horizon contributors (`assets/horizon/LICENSE.txt`; bundled third-party notices in `assets/horizon/THIRD_PARTY_NOTICES.md`, shown in Settings → About) | native Minecraft 26.3 engine for CS Engine profiles — same engine as CS Launcher Plus |
| ASM + ASM Tree (inside `cs-host-agent.jar`, relocated to `pro.cslauncher.hostagent.shaded.asm`) | 9.11.1 (Maven Central) | BSD-3-Clause (text in `assets/licenses/ASM-BSD-3-Clause.txt`) | the host agent's bytecode patch that lifts the LAN player limit |
| SPIRV-Cross | vulkan-sdk-1.4.341.0 | Apache-2.0 | `libspirv-cross.so`: SPIR-V → GLSL for Minecraft 26.3 |
| XZ for Java | 1.10 | 0BSD | `.tar.xz` runtime extraction |
| Material Symbols Rounded (icon path data in `ui/theme/SimpleIconData.kt`) | weight 400, 24 px, from google/material-design-icons (master, 2026-11) | Apache-2.0 (licence text shipped in `assets/licenses/Material-Symbols-Apache-2.0.txt`) | the simple line icons used throughout the launcher UI |
| LLVM libc++ (`libc++_shared.so`, arm64-v8a) | Android NDK r27d (27.3.13750724), unmodified | Apache-2.0 WITH LLVM-exception | C++ runtime required by the Java 25 runtime (built with NDK r27d); see `app/src/main/jniLibs/README.md` |

All Kotlin and C sources of the launcher itself were written for this project; no launcher code was copied from other launchers.
The third-party natives are unmodified upstream sources built by `tools/natives/build_natives.sh` and `tools/natives34/build.sh` (GL4ES is only switched from
a static to a shared library in its `Android.mk`). Source URLs and pinned versions are in that script and in each component's
`cs-component.json` (`license`, `source`). LGPL/GPL obligations: the corresponding source is the pinned upstream revision;
the libraries are separate shared objects that can be replaced.

## Build-time only

| Tool | Licence |
|---|---|
| Android Gradle Plugin 8.5.2, Android SDK/NDK/build-tools | Android SDK licence (accepted by `setup_toolchain.sh`) |
| Gradle 8.7 | Apache-2.0 |
| Temurin JDK 17 | GPLv2 + Classpath Exception |
| JUnit 4.13.2 (tests) | EPL-1.0 |

## Downloaded at runtime (not redistributed)

| What | From | Terms |
|---|---|---|
| Minecraft client JAR, libraries, assets | Mojang (`piston-meta`, `piston-data`, `libraries.minecraft.net`, `resources.download.minecraft.net`) | Minecraft EULA. Users must own Minecraft Java Edition for online play |
| Fabric / Quilt loader metadata & libraries | `meta.fabricmc.net`, `meta.quiltmc.org`, their Maven repos | Apache-2.0 |
| Mods, modpacks, resource packs, shaders | Modrinth API (no key), CurseForge API (user-supplied key) | per-project licences, shown on the project page |
| OptiFine | The user downloads the official jar from `optifine.net` themselves (in-app browser on the official page, or file import). The launcher patches it locally with its own GDIFF implementation and never redistributes or mirrors OptiFine | OptiFine terms (no redistribution) |

## Optional user-imported native payloads (see `COMPATIBILITY.md`)

| Payload | Typical licence | Obligation if *you* redistribute it |
|---|---|---|
| OpenJDK built for Android | GPLv2 + Classpath Exception | provide the corresponding source |
| LWJGL 3 | BSD-3-Clause | keep the notice |
| OpenAL Soft | LGPL-2.0+ | allow relinking, provide the source |
| GL4ES | MIT | keep the notice |
| Mesa (OSMesa, Zink) | MIT | keep the notice |
| ANGLE | BSD-3-Clause | keep the notice |

Component packs carry `license` and `source` fields, and the app shows them before activation.

## Policy compliance notes
* No Microsoft, Xbox, CurseForge or other private credentials are embedded. Client IDs and keys are provided by the user or publisher.
* Offline profiles generate the standard offline UUID. They are labelled as offline and are not presented as a way to play online.
* "Minecraft" is a trademark of Mojang Synergies AB. This project is not affiliated with Mojang or Microsoft.

## Discord Social SDK
Discord's proprietary Social SDK (`app/libs/discord_partner_sdk.aar`, the same file the CSL2 launcher ships, which bundles
`libdiscord_partner_sdk.so` for arm64-v8a, armeabi-v7a and x86_64) is used under the Discord Developer Terms of Service
and Developer Policy. The SDK's C header (`app/src/main/cpp/discord/cdiscord.h`) comes from the same SDK. The launcher's
bridge (`csdiscord.c`) and all presence logic are original. The SDK's own microphone/Bluetooth permissions, its
authentication activity and its foreground service are removed in the manifest because only Rich Presence is used.
Presence pictures come from the public CSL2 asset repository `JoooaoooDVD/cslauncher-assets`; generated profile and
server icons are uploaded to the CSL2 Supabase storage bucket `presence-icons` with its public (anon) key.

## Launcher sounds and pointer

* `res/raw/vo_*.mp3` (29 clips, English voice guide): generated voice, created by Craft Studio with Google AI Studio
  from the launcher's own scripts. They are not human recordings. They are played by `app/audio/VoiceGuide.kt`
  (Settings → Appearance → Voice guide: Off / First time only / Every time).
* Virtual mouse pointer: the classic desktop arrow (white body, black border), drawn as a vector in
  `GameCursorPainter.kt`. Its behaviour (shown only with the virtual mouse on, touchpad sliding with a touch slop, tap =
  click with a ~2-frame release, hold = drag) was modelled on Zalith Launcher 2's virtual mouse after reading its
  behaviour. No Zalith code or images are used.
