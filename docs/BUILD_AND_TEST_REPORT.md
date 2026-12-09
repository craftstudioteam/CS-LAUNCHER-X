# Build & Test Report — CS Launcher Pro 1.0.0

Everything in this report was produced on the build host described below. Nothing is estimated or copied from elsewhere.
Raw evidence for the host end-to-end run is in `docs/evidence/`.

## Build host

| | |
|---|---|
| OS / CPU / RAM | Debian 13 x86_64, 2 vCPU, ~2 GB RAM + 3 GB swap file (added for the APK build) |
| Virtualisation | **No `/dev/kvm`** → no Android emulator possible |
| Toolchain | Temurin JDK 17.0.x, Gradle 8.7, AGP 8.5.2, Kotlin 2.0.20, Android SDK 34, build-tools 34.0.0, NDK 26.3.11579264, CMake 3.22.1 (installed by `tools/setup_toolchain.sh`) |
| Date | 2026-10-25 |

## Summary

| Check | Command | Result |
|---|---|---|
| Core unit tests | `./gradlew :core:test` | **93 tests, 0 failures, 0 errors, 0 skipped** (13 classes) |
| Host end-to-end (real Mojang install + launch of 1.18.2) | `./gradlew :core:hostE2E` (see below) | **PASSED**: install, targeted repair, launch to title screen, crash = none |
| Native libraries | CMake via `:app:assembleDebug` | `libcsglfw.so` + `libcsbridge.so` built for arm64-v8a, armeabi-v7a, x86_64 with `-Wall -Wextra`: 0 warnings |
| GLFW API coverage | `llvm-readelf --dyn-syms` | 124 exported `glfw*` functions per ABI; 0 functions missing vs. the GLFW calls bound by LWJGL 3.2.2 / 3.3.3 |
| JNI contract | dexdump + readelf | all 14 `external fun` in `NativeBridge` have exported `Java_…` symbols; all 7 native→Kotlin callbacks exist and survive R8 |
| Android API level (minSdk 26) | `./gradlew :app:checkAndroidApi` | 767 class files (`:core` + `:app`), **0 incompatible references** |
| Debug APK | `./gradlew :app:assembleDebug` | **BUILD SUCCESSFUL**: `app-debug.apk`, 9,970,441 bytes, signed with the debug key, verified by `apksigner verify` |
| Release APK (R8 minify + resource shrink) | `./gradlew :app:assembleRelease` | **BUILD SUCCESSFUL**: `app-release-unsigned.apk`, 1,553,034 bytes (unsigned; no release key exists) |
| Android Lint | `./gradlew :app:lintDebug` | **0 errors**; 14 warnings (listed below) |
| Kotlin compiler warnings (`:app`) | | 0 |
| **On-device run** | — | **NOT PERFORMED.** No device or emulator was available. The APK was never installed. |

Archived artefact: `release-artifacts/CSLauncherPro-1.0.0-debug.apk`
SHA-256 `3c0513b7a9b577c57003bf94066e7de6e74ef6f8dc4b54b57e8247d81da3934b`.

`aapt2 dump badging`: package `pro.cslauncher.app`, versionCode 1, versionName 1.0.0, sdkVersion 26, targetSdkVersion 34,
native-code `arm64-v8a armeabi-v7a x86_64`, launchable activity `pro.cslauncher.app.ui.MainActivity`, label "CS Launcher Pro".

## Core unit tests (93)

| Test class | Tests | Covers |
|---|---|---|
| MetadataTest | 9 | modern + legacy version JSON, manifest filtering, malformed-metadata rejection, OS/arch/feature rules, inherited (loader) profile merge, Maven coordinates, asset-index validation, desktop natives excluded on Android |
| DownloadAndInstallTest | 11 | checksum mismatch leaves no file, skip-when-valid, retries, HTTP Range resume, 404 permanence + empty-file rejection, dedup, storage pre-check, batch progress, full install + verify + targeted repair, failure stage in report, corrupt metadata re-download |
| SafeArchiveTest | 5 | path traversal / absolute paths, writes through symlinks, zip-bomb limit, duplicates, tar extraction with strip |
| LaunchTest | 9 | desktop plan from metadata, Android plan (LWJGL substitution + GLFW bridge), legacy args + token placeholder, JVM-arg normaliser/validation, launch locks, preflight corrective actions, state machine + failure stage, startup milestones from real log lines |
| RuntimeProfileAccountTest | 8 | runtime selection policy, verified runtime install from zip, profile lifecycle + migration, memory advisor never uses all RAM, JVM-arg validation, settings corruption recovery, offline accounts + secrets never in metadata, redactor |
| RendererSelectionTest | 5 | no fake support, backend configuration, auto picks Zink for 1.17+ / GL4ES for older, explicit choice honoured or rejected (never swapped), memory + crash-loop protection |
| ControlsTest | 20 | hold/toggle/double-tap/repeat buttons, joystick deadzone + hysteresis, camera tap/long-press break, simultaneous joystick+button+camera, hotbar swipe, menu-mode pointing, touchpad/dynamic cursor, modifier controls + mode switch, shared-key ref counting, safe-area geometry, gamepad, Android key map, editor undo/redo + coalescing, default layouts validate + round-trip, invalid imports rejected |
| ControlLayoutStoreTest | 2 | default always available + overridable, import never overwrites + rejects invalid files |
| CrashAnalyzerTest | 6 | classification of known failures, actionable details, newest crash report + hs_err collection, exit-code fallback, confidence ordering + redaction, repair engine refuses destructive actions |
| RealLogTest | 4 | Log4j XML flattening, real 1.18.2 start reaches READY without false crash, benign startup errors ignored, fatal markers still detected |
| RecordingPlannerTest | 3 | aligned sizes never upscaled, step-down to encoder limits/fps, bitrate/HEVC/audio rules |
| ContentTest | 10 | mod inspection (all formats), mod toggle/compat/trash, worlds list/rename/backup/restore/in-use, safe world import, resource + shader packs, NBT round-trip, servers.dat round-trip with backup, server address parsing, version predicates, options.txt preserves unknown lines |
| StorageTest | 1 | clears only regenerable data and keeps recent sessions |

## Host end-to-end run

Command (after `:core:printTestClasspath`):
```
DISPLAY=:99 LIBGL_ALWAYS_SOFTWARE=1 java -Xmx256m -cp "<core test classpath>" pro.cslauncher.core.e2e.HostE2EKt \
    1.18.2 ~/.cache/cs-e2e docs/evidence launch 768 45
```
The same `:core` code that the Android app uses performed these steps against Mojang's real servers. Only the platform layer differed: Linux, Xvfb, and Mesa llvmpipe.

* Manifest: 920 versions loaded.
* Install of 1.18.2: 3,099 files in 12 s. A second install skipped every file.
* A deliberately corrupted library JAR was detected and re-downloaded by targeted repair.
* Launch: state transitions `VALIDATING → PREPARING_RUNTIME → PREPARING_RENDERER → INITIALIZING_GAME → LOADING_GAME → RUNNING → EXITED`.
  * Milestones `JVM_STARTED, MAIN_ENTERED, GAME_INIT, RENDER_INIT, READY`; time to READY 16 s.
  * Crash analysis: none. The process was stopped by the launcher after the screenshot.
* Evidence:
  * Title-screen screenshot `docs/evidence/host-e2e-1.18.2-title.png`.
  * Logs `host-e2e-1.18.2-{install,launch,game}.log`.

This proves that the metadata, rules, download, verification, argument, state-machine and crash-analysis code works. It does **not** prove that the game runs on Android (see `COMPATIBILITY.md`).

## Defects found and fixed during this build phase

| Found by | Defect | Fix |
|---|---|---|
| New API-level checker | `:core` used `Files.readString/writeString` (absent from Android), `Stream.toList()` (API 34), `InputStream.nullInputStream()` (API 33). These compile against JDK 17 but would throw `NoSuchMethodError` on most devices | Replaced with `FsUtil.readText/writeText`, `Collectors.toList()`, an empty `ByteArrayInputStream`. Checker added as `:app:checkAndroidApi`, wired into `check` |
| CMake link | `libcsbridge` could not link `cs_host_log_line` / `cs_host_jvm_exit` (hidden by `-fvisibility=hidden`) | Exported with `CS_EXPORT`; verified with `-Wl,--no-undefined` |
| Lint `RestrictedApi` (7) | `super.dispatchKeyEvent` on androidx `ComponentActivity` | Key handling moved to public `onKeyDown/onKeyUp/onKeyMultiple`; IME text commits are now also forwarded as GLFW char events |
| Lint `StateFlowValueCalledInComposition` (2) | control editor read settings without observing them | `collectAsState()` |
| Lint `NewApi` | `windowLayoutInDisplayCutoutMode` in base theme (API 27) | moved to `values-v27` |
| OOM kill | Gradle daemon (1.5 GB RSS) killed by the kernel on the 2 GB host | 3 GB swap file, `-Xmx1100m`, test JVM 384 MB, `--max-workers=1` |

## Remaining lint warnings (intentional or informational)

* `GradleDependency` ×5: newer AndroidX/Compose versions exist. The pinned versions are what was built and checked.
* `DiscouragedApi`/`LockedOrientationActivity` ×4: the launcher is portrait (per spec), and the game and control editor are landscape.
* `StaticFieldLeak` ×2: the `Services` singleton holds the **Application** context only.
* `UsableSpace` ×2: the recorder checks free space with `usableSpace` before recording.
* `DataExtractionRules` ×1: `allowBackup="false"` is set deliberately, so tokens and worlds are never backed up to the cloud.

## Round 2 (after the first on-device test)

Device feedback: install worked; Play was blocked by *"Game directory not writable: getFileStore"*; opening the control editor crashed.

| Fix / feature | Verification |
|---|---|
| Free-space check no longer uses `Files.getFileStore` (throws on Android) → `File.usableSpace`; `check_android_api.py` now flags `getFileStore` | `:app:checkAndroidApi`: 831 classes, 0 incompatible references |
| Editor crash: geometry is clamped when a control is larger than the area (first 1×1 layout pass) and the editor canvas waits for a real size | unit tests + compile; device re-test pending |
| Pojav-style editor: tap = properties, drag = move, corner handle = resize, ⚙ menu (add button/joystick/touchpad, modes, undo/redo, grid snap, layouts, import/export, reset) | compiles; device re-test pending |
| In-game control editing (translucent overlay in the game process; layout reapplied live) | compiles; device re-test pending |
| Bundled Java 8/17/21/25 (arm64) + LWJGL 3.3.3, GL4ES, MobileGlues (3 ABIs), installed automatically | CI natives job; `RealBundleTest` installs the real archives; APK contents checked in CI |
| LWJGL Android natives cross-check | all 4,252 `native` methods of the official lwjgl/opengl/stb/tinyfd 3.3.3 jars resolve to exports of the built `.so` files |
| MobileGlues build | `libmobileglues.so` exports `glXGetProcAddress(ARB)`, EGL entry points, 3,060 GL functions; depends only on system libs |
| Minecraft 26.x (LWJGL 3.4.3 + SDL3) | blocked before launch with an explicit reason (`LwjglCompat`), unit-tested |
| Crash report from the previous run shown in *Logs & diagnostics* and included in shared reports | compile |

Core unit tests: 102 + the opt-in real-bundle test, all passing.

## Round 3 (1.21.x crash report, Minecraft 26.3 request)

Device feedback: 1.21.x crashed at launch (ICU `PatternSyntaxException` in the argument placeholder regex); 26.3 was blocked.

| Fix / feature | Verification |
|---|---|
| Placeholder regex escapes `}` (ICU rejects it); `tools/check_regex_icu.py` lints every regex literal; wired into `checkAndroidApi` | CI run 40192786231 green (commit `3209b48`) |
| LWJGL 3.4.3 Android build for Minecraft 26.x (`tools/natives34/build.sh`): LWJGL natives (libffi 3.8.0), FreeType 2.14.3, OpenAL Soft, shaderc v2026.2, SPIRV-Cross 1.4.341.0; bundled as component `lwjgl34-android` next to the 3.3.3 one | `verify_exports.py`: 5,032 symbols that the 3.4.3 jars bind (JNI methods + dynamically resolved functions incl. glslang/SPIRV-Tools C APIs) resolve, 0 problems (local arm64 build; repeated in CI run 40196553754, `natives34` job) |
| SDL3 implementation for 26.3+ (`cssdl3.c`, inside `libcsglfw.so`): window, shared EGL surface, GL context (real version reported), GetProcAddress identical to LWJGL's GL provider, keyboard/text/mouse/relative mode/wheel, displays, clipboard, URLs, message boxes, surfaces; the remaining 830 LWJGL-bound SDL functions fail cleanly via generated stubs | host test `tools/natives34/hosttest`: 70/70 scenario checks (Minecraft's startup sequence, input, rotation/resume surface rebuild, shutdown); LWJGL's real `org.lwjgl.sdl` bindings load the bridge (48 function classes) and round-trip an event; struct layouts identical to LWJGL 3.4.3's; every Minecraft-referenced SDL function is implemented, none is a stub |
| GLFW IME/preedit functions (used by 26.1/26.2) | compiled into all 3 ABIs; exports checked in the APK |
| LWJGL component chosen per game (3.2/3.3 → 3.3.3, 3.4.x → 3.4.3); SDL/shaderc/spvc library paths; Vulkan deliberately unavailable (Minecraft falls back to OpenGL); Zink/GL4ES reported unsupported for SDL3 versions, MobileGlues selected | 4 new unit tests; `:core:test` 106/106 |
| `libshaderc.so`/`libspirv-cross.so` linked `-Bsymbolic` so they never bind to the glslang/SPIRV-Cross copies inside MobileGlues | `DT_FLAGS SYMBOLIC` present |

### APK for Round 3

CI run 40196553754: `natives` and `natives34` passed (export verification 5,032 symbols / 0 problems, SDL3 host test 70/70, stub freshness). The `build` job did not start; GitHub reported failed account payments or a spending limit. The APK was assembled outside CI from that run's artifacts using the workflow's steps. All gates passed: `:core:test` 106/106, `RealBundleTest`, `checkRegexIcu`, `checkAndroidApi`, `lintDebug`, `assembleDebug` and the APK content checks. It is published as GitHub Release `v1.0.0-round3`: 168,820,064 bytes, SHA-256 `fa4be06de77eeba12ecaa64257977f1673c25c962a2b7044b6cb3db43c9012f8`, commit `8662fa8`.

## Round 4 (device report: 1.21.11 and 26.3 stop at launch)

Device feedback:

* 1.21.11 stopped right after `Entering net.minecraft.client.main.Main.main` with `Pointer tag for 0x70ebff82c0 was truncated`.
* After one failed 26.3 launch, every 26.3 launch was blocked with "No compatible renderer", even though MobileGlues was reported as "Ready".

| Fix | Verification |
|---|---|
| Android 11+ heap pointer tagging aborts the process when desktop native code (HotSpot/LWJGL) frees a pointer whose top-byte tag was stripped. The manifest now sets `android:allowNativeHeapPointerTagging="false"`. As a runtime fallback, `libcsbridge` calls `mallopt(M_BIONIC_SET_HEAP_TAGGING_LEVEL, NONE)` on arm64 before loading libjvm. | `aapt2 dump xmltree` shows the attribute in the APK manifest. `libcsbridge.so` (arm64) imports `mallopt@LIBC_O`. |
| The crash analyser classifies `Pointer tag … was truncated` as its own kind ("Android heap pointer tagging abort"). The process abort is titled "Game crashed" instead of "Game was stopped". | New `CrashAnalyzerTest` case. |
| A failure counts against the renderer only when the top diagnosis is graphics-related (or nothing matched). If every compatible renderer is remembered as failed, automatic mode retries the preferred one with an explicit reason instead of blocking. The failure memory moved to `renderer-failures-v2.txt`, so entries written under the old policy are ignored. | New `RendererSelectionTest.sdlGameWhoseOnlyRendererFailedIsRetriedNotBlocked`. |
| Logs screen: picker for the 10 most recent sessions, so the log of an earlier launch stays reachable. The shared report includes the session record (version, renderer, stage, exit code, message, crash line). | Compiles; lint passes. |

Gates (local, same steps as the CI `build` job): `:core:test` 107/107, `RealBundleTest`, `checkRegexIcu`, `checkAndroidApi`, `lintDebug`, `assembleDebug`.

## Round 5 (26.3 libjvm load failure, OptiFine, modpacks, landscape pixel UI)

Device feedback: Minecraft 26.3 stopped while loading `libjvm.so` from the Java 25 runtime, because `libc++_shared.so` was not found.

| Change | Verification |
|---|---|
| The Java 25 runtime links against `libc++_shared.so`, which its archive does not contain. The APK now ships `lib/arm64-v8a/libc++_shared.so`, taken unmodified from NDK r27d (the toolchain the runtime was built with). `AndroidRuntimeEnv` preloads it before `libjvm.so`. | `ProvisioningTest` asserts the preload order. `tools/check_bundle_needed.py` resolves every `DT_NEEDED` of all 169 shared libraries in the APK + bundle. The packaged (debug-stripped) copy exports the same 2,498 dynamic symbols as the source copy. |
| OptiFine: a headless installer (`content/OptiFine.kt`) re-implements OptiFine's own patcher (GDIFF + MD5 checks) and writes the same library/version layout as the official installer. The jar comes from optifine.net, through an in-app WebView of the official page (downloads accepted only from optifine.net, with the page's cookies) or through file import. It is never redistributed. | `OptiFineTest` (8 tests). Against the real `OptiFine_1.21.11_HD_U_J9.jar`, the output is byte-identical to the official `optifine.Patcher` for all 4,603 entries. |
| Modpacks: a `.mrpack` reader/installer (`content/Modpack.kt`) with path-traversal protection, a download-host allow-list, sha1+sha512 verification and overrides. Packs come from the Modrinth browser or a file import, and each one becomes a new isolated profile (vanilla + Fabric/Quilt + files). Forge/NeoForge packs are refused with a clear message. | `ModpackTest` (8 tests, real local HTTP server). |
| Catalog installs: `content/ContentInstall.kt` installs a file with its required dependencies (resolved transitively, each shared one only once). It skips dependencies that are already installed or were added manually, replaces the old file when another version of the same project is installed, and keeps a per-game-dir index used for the "Installed" badges. | `ContentInstallTest` (5 tests, real local HTTP server). |
| Browser: Mods / Modpacks / Resource packs / Shaders. Results are filtered automatically for the selected profile's version and loader, with infinite scroll, project icons (memory + disk cache) and Installed badges. A vanilla profile gets a "Create Fabric profile" shortcut. Content lists show icons embedded in mods and packs, and world `icon.png`. | Compiles; lint passes. |
| UI: landscape (`sensorLandscape`) with a left navigation rail. The default theme is a new Pixel theme with original 12×12 icons (`tools/ui/pixel_icons.py`), bevelled press-down buttons with haptics, pixel toggle/slider/tabs/text field/progress/dialog, and the Monocraft font (OFL-1.1). The background is an animated parallax pixel landscape coloured by time of day, throttled to ~20 fps and running only while resumed. Screens use staggered entrances, slide transitions and pop-in dialogs; reduced motion disables all animation. Settings v1→v2 migration switches existing users to the Pixel theme once. | `PixelIconDataTest` (3), the `RuntimeProfileAccountTest` migration test, and JVM-rendered landscape screenshots (Paparazzi, `./gradlew :app:recordPaparazziDebug -Ppaparazzi`, images in `app/src/test/snapshots/images/`). |

Gates (local): `:core:test` 129/129 (0 skipped; includes `RealBundleTest` and the real-jar OptiFine comparison), `:app:testDebugUnitTest` 3/3, `checkRegexIcu`, `checkAndroidApi`, `lintDebug` (0 errors), `assembleDebug`, and the APK native-dependency check.

## Round 6 (mouse pointer, virtual-mouse switch, in-game menu, 26.3 black screen)

Device feedback: the pointer sometimes showed and sometimes did not; the user wanted an on/off switch for the virtual mouse and controls, a live log and quick actions inside the game; 26.3 showed the loading screen and then turned black.

| Change | Verification |
|---|---|
| Pointer state: the touch engine assumed the game had captured the mouse at start, but the game window starts with a free pointer (title screen) and only reports changes. Both sides now start "free". The native GLFW and SDL3 windows report the current cursor mode as soon as the game window exists, and the overlay/gamepad follow it. Pointer visibility now follows one rule: never while the game captures the mouse; always with a real mouse; otherwise according to the touch mode. | `InGameControlsTest.titleScreenStartsWithAFreePointerAndDirectTouch` and `virtualMouseSwitchAndPointerVisibility`. Host SDL3 test: new check that the free pointer is reported at window creation (72/72 checks). |
| Virtual mouse on/off: Settings › Cursor, the control editor menu ("Mouse & touch"), the in-game menu, and a new bindable action "Virtual mouse" (the inventory layout now has a Mouse button). On = touchpad-style relative pointer in menus; off = direct touch, optionally showing the pointer at the finger. The change applies live. | `switchingToVirtualMouseLiveMakesMenuTouchesRelative`, `menusAlwaysOfferTheGameMenuAndTheMouseSwitch` (serialised as `"virtual_mouse"`). |
| In-game menu (pixel side panel). It opens from a tab at the top edge, from any ☰ button (now also in the inventory and chat layouts), or from the bindable action. Tabs: **Quick** (mouse on/off, hide controls, keyboard, edit controls, screenshot, chat, F3, F5, record/pause, FPS read-out, quit with save, force stop), **Tune** (pointer, camera and on-screen control opacity/size, layout switch; applied live and saved), **Log** (live tail of the game log or the MobileGlues `latest.log`, problems-only filter, follow/pause, copy), **Info** (FPS from the native swap counter, game memory, device memory, battery temperature, renderer, Java, render resolution). Polling only runs while its tab is visible. | Compiles; lint passes. Paparazzi screenshots `gameMenuQuick`, `gameMenuControls`. `newTouchSettingsHaveSafeDefaultsAndOldFilesStillLoad` covers settings saved by the game process and reloaded by the launcher. |
| 26.3 black screen: MobileGlues needs "ignore shader/program errors" for 26.3-snapshot-3+ (MobileGlues release notes; other launchers set the same). The launcher never wrote MobileGlues' `config.json`, so error filtering was off. MobileGlues now gets a generated `config.json` in its directory: automatic mode uses partial error filtering for SDL3-era versions (26.3+) and keeps the previous behaviour for older versions. New per-profile renderer options (profile editor): error filter, reported GL version, shader cache, direct state access (experimental). | `mobileGluesConfigEnablesErrorFilteringFor263`. The written config is also echoed into the game log. **Not device-verified.** |
| Pixel font: Material3 `Text` does not read the theme typography, so plain texts (e.g. the home Performance panel) used the system font. The Pixel theme now provides Monocraft as the default text style. | Home screenshot. |

Gates (local): `:core:test` 135/135, `:app:testDebugUnitTest` 3/3, `lintDebug`, `assembleDebug`, host SDL3 test 72/72, and Paparazzi screenshots (6).

## Round 7 (phone-perfect pixel UI, game menu, download visuals, clean recording)

Device feedback (screenshot of the Profiles screen on a 2400x1080 phone): the status bar was visible, the navigation rail overflowed, header buttons were huge and cards looked sparse. The user wanted every component to be right on a phone, a better in-game menu, better download animations, and recordings without the on-screen controls.

| Change | Verification |
|---|---|
| **Real-screen screenshot harness.** `RealScreensTest` renders the real `LauncherApp` (seeded profiles, accounts, jobs, manifest) at the user's phone size (2400x1080 @ 480 dpi = 800x360 dp) and on a small phone (1440x640 @ 320 dpi = 720x320 dp). The earlier mock screenshots had missed the phone problems. | 17 real-screen PNGs plus 8 kit/game-menu PNGs (`app/src/test/snapshots/images/`), all reviewed. |
| **Launcher UI**: immersive full screen (Settings › Appearance › Full screen; on by default). A 64 dp navigation rail whose items adapt to the height, with a badge for running downloads. Compact headers (36 dp actions), a smaller pixel kit (buttons 40 dp/12 sp, tabs 34 dp). Dialogs are bounded to the screen and scroll. Adaptive card grids on Profiles, Browse, Content and Downloads. A two-pane Settings screen with category icons (no Material widgets left). Logs use pixel tabs and an inset log box. Status badges wrap instead of being cut off. | Screenshots `home`, `profiles`, `newProfileDialog`, `editProfile`, `browse`, `downloads`, `contentMods`, `settings`, `logs`, `accounts`, `optifine`, plus `small*`. |
| **Downloads**: a new animation. Grass blocks drop with a spring bounce into a sunken track and a minecart carries the cargo (diamonds while running, emeralds when done, empty when failed). Unknown progress ping-pongs, finished jobs sparkle, failures tint red. Cards show files, size, failures, rate and ETA. There is a summary header with Clear and a minecart empty state. Animation runs only while a job is active and is disabled with reduced motion. | Screenshots `downloads`, `smallDownloads`. |
| **In-game menu**: the panel width adapts to the screen (62 %, at least 300 dp) and respects cut-outs. The header shows live FPS (colour-coded), game RAM and REC chips, plus a Resume button. A labelled icon tab rail. The Quick tab is grouped (Game, Controls with a layout switcher, Capture & info) with equal-width tiles. The Info tab uses stat cards. A note shows whether the current recording is clean. | Screenshots `gameMenuQuick`, `gameMenuControls`, `gameMenuLog`, `gameMenuInfo`. |
| **Control editor**: all Material widgets were replaced by the pixel kit. The toolbar has menu, undo, layout/mode and save. The editor menu has two columns (mode, add, edit / mouse & touch, layout files). The properties dialog has two columns (behaviour / look) with square colour swatches. The key picker has 4–6 keys per row by width. The layout manager uses pixel cards. Control labels use Monocraft. | Compiles; lint. Not rendered (activity-private composables). |
| **Clean recording** (Settings › Recording › Clean video, on by default). New `record_gl.c`: before each game `eglSwapBuffers` (GLFW and SDL3 paths), the presented back buffer is copied with `glBlitFramebuffer` into an EGL window surface made from the encoder's input `Surface`. The copy uses draw = encoder and read = game, is capped at the recording frame rate, uses swap interval 0, and restores the GL state. The touch controls, game menu and REC indicator are Android views composited above the game, so they are not in the video. The EGL config now prefers `EGL_RECORDABLE_ANDROID`. `RecorderService` uses the target instead of a VirtualDisplay (MediaProjection is still used for game audio). Pause or resume swaps the target, and stop detaches it before end-of-stream. If the renderer cannot do it (GLES 2 context, OSMesa, blit/swap error) or no frame arrives within 2.5 s, it switches to screen capture and tells the user that controls will be visible. | NDK `clang -Wall -Wextra` clean; native build in `assembleDebug`. The host SDL3 test confirms the hook runs once per game-window frame. **Not device-verified.** |

Gates (local): `:core:test` 135/135, `:app:testDebugUnitTest` 3/3, `lintDebug` 0 errors (17 warnings, informational), `assembleDebug`, bundle check (every DT_NEEDED resolves), host SDL3 test 73/73, Paparazzi 25 screenshots (17 real screens + 8 kit/game menu). The optional OptiFine reference-patcher test now skips itself when its fixture jars are absent.

## Not verified (requires hardware)

* Compose UI on a real device (layouts were checked with JVM-rendered screenshots only), WebView behaviour on optifine.net, and live Modrinth installs.
* The touch overlay, control editor gestures, physical keyboard/mouse/gamepad.
* The EGL surface path in `libcsglfw` (GLFW and SDL3), the in-process JVM via `libcsbridge`, and any renderer backend.
* Minecraft 26.x on a device (the SDL3 bridge is host-tested against mock EGL only).
* Recording (clean GL-blit mode and the MediaProjection fallback), audio playback capture, and gallery export.
* Android Keystore encryption, live Microsoft sign-in, and in-app Modrinth/CurseForge requests.

## Follow-up (2026-10-27): Android instance storage check and account setup copy

The attached Downloads screenshot exposed a regression in the instance-install preflight: it called `java.nio.file.Files.getFileStore`, which is present in Android's API surface but throws at runtime, leaving every new vanilla/Fabric instance marked failed with the raw `getFileStore` error. The check now uses the existing Android-safe `FsUtil.usableSpace` helper. Added unit coverage for an existing instance path and a not-yet-created child path. This change must be verified by the GitHub Actions build and, ideally, a real Android profile install; the historical build results above do not verify this follow-up.

Microsoft account sign-in remains the OAuth device-code → Xbox Live → XSTS → Minecraft Services flow and requires the publisher's own public client ID approved/configured for Minecraft services. Ely.by uses its separate documented Yggdrasil login and pinned authlib-injector at game launch. Account screen copy now explains which credentials are ever transmitted and where tokens are stored, includes Ely.by registration, and Microsoft `slow_down` responses now increase the polling interval as required. Live provider sign-in has not been tested on device.

## Round 8 (whole UI rebuilt as light iOS-style glassmorphism, animation everywhere)

Request: delete the whole UI and build an entirely new glassmorphism design with animation on every element. Owner's choices: light / iOS-style glass (white frosted cards on a soft pastel gradient), keep the Monocraft pixel font, build the same way as before (local build + GitHub release).

| Change | Verification |
|---|---|
| **New design system** (`ui/theme/Theme.kt`, `Glass.kt`, `Icons.kt`). The old pixel kit (`Pixel.kt`: bevelled buttons, inset panels, pixel scene, multi-theme switch) is deleted. `CsPalette` is a single light-glass palette (ink text, indigo→violet accent, success/danger/warning/info), with an opaque variant for *Reduce transparency*. Kit: `Modifier.glass` (frosted fill, white rim, soft coloured shadow), `pressable` (spring press-scale + haptic), `staggerIn`, `floating`; `GlassBackdrop` (drifting pastel blobs + floating pixels, paused when hidden); `GlassCard`, `IconChip` (12 gradient tints), `ArtSlot`, `GlassButton` (glass/primary/success/danger/selected), `GlassIconButton`, `GlassTile` (label is measured and shrinks to fit), `GlassSegmented` (sliding white pill), `GlassSwitch`, `GlassSlider`, `GlassTextField` (focus glow, optional password masking), `GlassProgress` (gradient + shimmer / indeterminate sweep), `GlassBadge`, `GlassDialog` (pop-in, icon chip, button row), `GradientText`. Monocraft regular + bold everywhere. | Compiles; lint 0 errors; `GlassScreenshotTest.kitSheet`, `dialog`, `iconSheet`. |
| **Every launcher screen rewritten** on the kit: navigation rail with a sliding gradient indicator and download badge; Home (hero profile card, breathing gradient Play button, animated job card, failure card, per-instance list with Play/Install and live progress, quick-action tiles, performance card); Profiles (card grid, animated icon picker, version list with animated gradient selection); New-profile dialog; Edit profile; Browse (segmented kinds, search with icon, info chips, project dialog); Content; Downloads (progress orb with percentage, flowing gradient bar, rate/ETA, retry for instance installs, floating empty state); Settings (iOS-style category list with chips, cross-fading pages, renderer status cards); Accounts (Microsoft / Ely.by / local sections); Logs; OptiFine. Glass toast with spring slide-in. | 17 real-screen screenshots (`RealScreensTest`, phone 800×360 dp and small phone 720×320 dp), all reviewed. |
| **In-game menu**: floating glass panel (rounded 28 dp, strong frost) over a light scrim; header chips for colour-coded FPS, RAM and REC; tab rail with spring-animated gradient selection; gradient quick tiles (active states use tint + rim); layout switcher as a segmented control; light live-log view (errors red, warnings amber); stat cards in Info; glass confirm dialogs. | `gameMenuQuick`, `gameMenuControls`, `gameMenuLog`, `gameMenuInfo`. |
| **Control editor**: glass toolbar pills (menu, undo, layout · mode with animated "unsaved", save), glass empty state with "Add controls", animated message toast, selection glow + handle on the canvas, glass dialogs with icon chips, segmented mode switcher, round animated colour swatches, glass layout cards. | Compiles; lint. (Activity-private composables are not rendered by Paparazzi.) |
| **Merged with the 2026-10-27 upstream work** (Ely.by accounts, queued instance installs, instance retry, startup screen, notification → Downloads, new-profile validation, Settings General/Memory/Rendering/Launch). Every upstream UI addition was ported into the glass design rather than dropped. | Merge commit; core tests include the new Ely/FsUtil/Microsoft tests. |
| **Nested-scroll fix**: `GlassSegmented` inside an already horizontally scrolling row crashed ("measured with infinite width"); it now takes `scrollable = false` there. | Found by the Browse screenshot; fixed and re-rendered. |

Gates (local, same toolchain as CI): `assembleDebug`, `lintDebug` 0 errors (22 warnings, informational), `:core:test` 143/143, `:app:testDebugUnitTest` 3/3, bundle check (169 libs, every DT_NEEDED resolves), host SDL3 test 73/73, Paparazzi 24 screenshots (17 real screens + 7 kit/game menu). GitHub Actions could not be used: jobs are refused for billing reasons (see `docs/CI_BUILD.md`). The new UI has not been checked on a physical phone.

## Round 9 (new layout, dark monochrome glass, download popup, lag fixes)

Request (owner, Hinglish): the launcher lags; Round 8 changed the look but kept every position, so change the design *and* the layout completely; mobile-friendly; not colourful; better glassmorphism; no separate Downloads page, use a popup that keeps running. Owner's choices: landscape, dark monochrome glass with one accent, navigation left to us, the lag is UI lag.

| Change | Verification |
|---|---|
| **Lag causes removed.** (1) The animated backdrop redrew five full-screen radial gradients and twelve squares every frame; it is now a static gradient cached with `drawWithCache`. (2) Every card, button and chip drew a coloured shadow; now only popups and the dock (elevation ≥ 12 dp) draw a shadow. (3) Endless animations (floating chips, breathing/sweeping Play button, progress shimmer, bobbing download glyphs, pulsing splash) are gone; the only loop left is the indeterminate progress sweep while work is running, read in the draw phase. (4) `InstallManager` publishes a new job map for every finished file and the whole launcher collected it at the top level, so a 4,000-file install recomposed the app thousands of times. The UI now reads `LauncherViewModel.uiJobs` (`sample(250 ms)`), the shell no longer collects jobs, the installed-marker disk check runs only when a job *status* changes, and the install notification is updated at most every 400 ms. | Compiles; lint 0 errors; behaviour unchanged in tests. Frame timing on a phone not measured here. |
| **New layout.** Left navigation rail removed. Floating glass dock at the bottom centre (Home / Instances / Browse / Settings) with a sliding selection pill; account bubble bottom-left; download widget bottom-right. Home: horizontal carousel of instance cards (art, state, live progress, Play/Install per card, "New instance" card) plus a quick-action/device/recent column. Instances: master–detail. Browse: filter sidebar (kind, target instance, source) with search and results on the right. Settings: scrolling category pills above a centred page. In-game menu: centred floating panel with top tabs. | 17 `RealScreensTest` screenshots at 800×360 dp and 720×320 dp, reviewed. A small-phone overlap on the instance card (Install button over the progress bar) was found and fixed. |
| **Downloads page replaced by a live popup.** `DownloadWidget` (idle bubble → live pill with ring, name, percent; count badge; finished/failed dot) and `DownloadPopup` (in-window panel scaling out of the bottom-right corner with active jobs, other batches, finished jobs, cancel, retry for instance installs, clear). It is part of the window, so it keeps updating and the app stays usable. The install notification and `EXTRA_OPEN_DOWNLOADS` (including `onNewIntent`) open it. The "Downloads" startup-screen option was removed (an old saved value falls back to Home). | `downloadsPopup`, `smallDownloadsPopup` screenshots. |
| **Dark monochrome glass kit** (same API as Round 8): near-black background, smoky white-tint surfaces with a top-lit 1 dp rim, white text in three strengths, one mint accent, red/amber only for problems; neutral chips with white glyphs; accent switch/slider/progress; recessed text fields; dark scrims. Solid pixel silhouettes that turn into grey squares as one-colour glyphs (chest, world, image, painting, head, grass) use related outline glyphs in glyph mode. The "Animated background" switch was removed because there is no animated background any more. | `kitSheet`, `iconSheet`, `dialog`, game-menu screenshots. |

Gates (local): `assembleDebug`, `lintDebug` 0 errors (22 warnings, informational), `:core:test` 143/143, `:app:testDebugUnitTest` 3/3, bundle check (169 libs, every DT_NEEDED resolves), host SDL3 test 73/73 and LWJGL SDL bindings OK, Paparazzi 24 screenshots (17 real screens + 7 kit/game menu). GitHub Actions is still refused for billing reasons. Not yet checked on a physical phone.

## Round 10 (simple icons, system font, account pages, mobile animations)

Request (owner, Hinglish): make every icon very simple, drop the Minecraft font for a simple font, make the animations better and fully mobile-friendly, and give every account type (Microsoft, Ely.by, Offline) its own separate create page. The message ended with "uske bad…", so more points may follow.

| Change | Verification |
|---|---|
| **Simple icons.** The 12×12 pixel icon set (`PixelIconData.kt`, colour pixel art plus glyph aliases) was deleted. `ui/theme/SimpleIconData.kt` holds 61 single-path Material Symbols Rounded icons (Apache-2.0, licence in `assets/licenses/`). `Icons.kt` builds each `ImageVector` once (cached) and tints it; `PixelGlyph`/`PixelArt` became `AppIcon`/`ArtIcon`. There is no icon library dependency, so the dex stays small. | `SimpleIconDataTest`: every path parses and every icon name used in the sources exists. `iconSheet` screenshot. |
| **System font.** Monocraft regular/bold and its OFL licence were removed; `AppFont = FontFamily.Default` with a 1.1× font scale so the sans text stays readable on phones. The control editor labels use the bold system typeface. | All screenshots re-rendered and reviewed. |
| **Account pages.** `AccountsScreen` lists the saved accounts (active rim, badges, remove with confirmation) next to three choice cards. Each card opens `Overlay.AddAccount(kind)`, which pushes in from the right; Back returns to Accounts. Microsoft: an explanation panel and a 3-step indicator driven by `MsaState` (code shown as large letters, copy, Custom Tab, expiry, cancel, retry with the real error). Ely.by: username, password with show/hide, 2FA, inline error with shake, "Create Ely.by account" link; uses the new `LauncherViewModel.signInEly` returning a `Result`. Offline: live rules (length, characters, duplicate), live preview with the offline UUID, a warning that it is not a Minecraft login; uses `createOffline`, which also makes the account active. Each flow ends on an animated success pane (ring draw + check pop). | `addMicrosoft`, `addEly`, `addOffline`, `accounts` at 800×360 dp and 720×320 dp (7 new screenshots). The small-phone Ely form was clipped on the first render, so 2FA and Sign in were moved onto one row and the register link into the side panel. |
| **Mobile animations (event-driven only).** Press: spring squeeze plus dim. `staggerIn`: spring rise and scale. New `popOnChange` (dock icon pop on select, step dots, validation ticks, preview avatar) and `shakeOn` (wrong input). `GlassSegmented`: a sliding selection pill measured with `onPlaced`. `GlassSwitch`: spring thumb. `GlassCard`: animated accent rim and fill on selection. Buttons animate size and enabled state. Dock: colour fade. Tabs and overlays use springy slides. Home carousel: snap fling, `animateItem` and auto-scroll to the selected card. Instances: `animateItem`, and the detail panel cross-slides on change. Download popup and toast use springs. No new infinite animations; everything is skipped with Reduce motion and in previews. | Compiles; lint; screenshots. Frame timing not measured on a phone. |

Gates (local): `assembleDebug`, `lintDebug` 0 errors (22 warnings, informational), `:core:test` 143/143, `:app:testDebugUnitTest` 2/2 (`SimpleIconDataTest`), bundle check (169 libs, every DT_NEEDED resolves), host SDL3 test 73/73 and LWJGL SDL bindings OK, Paparazzi 31 screenshots (24 real screens + 7 kit/game menu). GitHub Actions is still refused for billing reasons. Not yet checked on a physical phone.

## Round 11 (ignore notch, in-launcher OptiFine, profile pictures, Mojo layouts, offline skins)

Local gates on 2026-11-03:
- `:core:test`: 162 tests, 0 failures (1 skipped by design). The new or extended suites are:
  - `PojavLayoutImportTest` (9), which includes the owner's MojoLauncher `c.json` and editing imported layouts.
  - `OfflineSkinsTest` (6), which includes a real HTTP round-trip and RSA signature check against `LocalSkinServer`.
  - `OptiFineDownloadsTest` (4), run against saved optifine.net and BMCLAPI responses.
- `:app:testDebugUnitTest`: 2/2.
- `:app:lintDebug`: 0 errors. 23 informational warnings, all in files this round did not touch.
- `:app:assembleDebug`: OK.
- Bundle check: 169 libs, every DT_NEEDED resolves.

Paparazzi: 37 screenshots. The new ones are:
- `optifine`, `optifineForInstance`, `smallOptifine`.
- `offlineSkin`, `smallOfflineSkin`.
- `skinRender`: a UV check with a synthetic multi-colour skin, front and back, classic and slim, plus a cape.
- `importedMojoLayoutInGame`: c.json drawn by the real in-game `TouchOverlayView`.

Live checks:
- The optifine.net `adloadx` → `downloadx` flow and the BMCLAPI redirects were tried with curl.
- The Mojang profile and session APIs answered as expected for a premium name.

The native code did not change this round, so the host SDL3 test was not re-run.

Not verified on a phone:
- The cutout behaviour on a notched device.
- Animated GIF and WebP playback.
- The skin as seen inside a running game through authlib-injector and the local server.
- An OptiFine download over mobile data.

## Round 11 fix 1 (device report: "Could not find agent library instrument", exit 134; backdrop on every page)

**Cause.** `-javaagent` is HotSpot shorthand for the `instrument` agent library, which is loaded by bare name. On Android
the app's linker namespace does not search the runtime folder. `libinstrument.so` also needs `libjli.so`, which was never
preloaded. Both lookups failed, so the VM aborted (exit 134) whenever an agent was used. That was the offline skin (and
Ely.by, which uses the same agent).

**Fix.**
- `AndroidRuntimeEnv` preloads `libjli.so` and then `libinstrument.so` by absolute path, only when an agent is requested.
- `withAgentPaths` rewrites `-javaagent:<jar>=<opts>` to the exactly equivalent `-agentpath:<runtime>/lib/libinstrument.so=<jar>=<opts>`. The Java 8 layout is handled too.
- If a runtime lacks those libraries, the offline skin is dropped and the game starts with the default skin.
- CrashAnalyzer now names this failure precisely instead of suggesting a natives rebuild.

**Verified.**
- `LaunchTest.javaAgentsUseTheRuntimesInstrumentLibraryByPath` and `CrashAnalyzerTest.javaAgentLoadFailureIsNotCalledANativesProblem`.
- On the host (JDK 17): a test agent receives identical arguments through `-javaagent` and through `-agentpath`.
- On the host: the real authlib-injector 1.2.8 loaded through `-agentpath` fetched and parsed the metadata and public key from `LocalSkinServer`.
- All four bundled runtimes contain `libinstrument.so` and `libjli.so` (checked inside the tarballs).

**Backdrop.** The selected profile's background picture now shows behind every launcher page, not just Home. It is a
single instance, so a GIF keeps playing across pages, with a little extra dimming away from Home.

Gates: core 164 tests, 0 failures (1 skipped); app 2/2; lint 0 errors; assembleDebug; bundle check OK. Not yet re-tested on the phone.

## Round 13 (Forge/NeoForge, skin & cape browser, splash, create/edit pages, default layout, editor drag)

**Forge and NeoForge.** These loaders are installed by the official installer jar, so its processors patch the game exactly as
they do on desktop.
- The installer is downloaded from the Forge/NeoForge Maven and checked against its `.sha1`. Legacy (pre-1.13) installers are refused.
- It runs `--installClient <game root>` on the bundled Java of the right major version.
- It runs in a separate `:jtask` process (`JavaTaskService`). A process can host only one JVM, and the installer may call `System.exit`.
- The launcher binds the service, which shares the installing process's priority, so Android does not stop it in the background.
- It streams the installer log into the download popup as short steps (download, "Patching: binarypatcher", …) and reads the exit code from a result file.
- At launch, the client jar is also provided under the Forge version's own name (`versions/<id>/<id>.jar`), which Forge's `-DignoreList` expects. `config/fml.toml` gets `earlyWindowControl = false`, because the early GLFW window cannot draw on Android.
- Version lists come from Forge's `maven-metadata.json` (★ = `promotions_slim.json` recommended) and from NeoForge's Maven API, mapped to Minecraft versions. NeoForge 1.20.1 uses the legacy `net.neoforged:forge` artifact.
- Modrinth packs for Forge/NeoForge are accepted; their short loader versions are normalised (`47.2.0` → `1.20.1-47.2.0`).

**Verified on the host:**
- `LoaderLiveTest` (opt-in, `CS_LIVE_LOADERS=1`) ran the real Forge 1.20.1-47.4.28 installer through `LoaderInstaller.install` with a desktop-process runner. It finished in about 50 s and produced `1.20.1-forge-47.4.28`, the named client jar, the Forge libraries and progress steps.
- NeoForge 21.1.228 installed headless with the same command.
- `LoaderTest`: metadata parsing, NeoForge mapping and ordering, installer inspection, sha1 refusal, failing-installer reporting, the Forge launch plan (BootstrapLauncher, `-p` module path, `ignoreList`, named jar last on the class path, `--launchTarget forgeclient`) and the `fml.toml` rewrite.

**Not verified:** the installer and Forge in game on a phone.

**Skin & cape browser** (Browse → Skins & capes):
- It searches LittleSkin's public skin library (all/classic/slim/capes, popular/newest, endless paging).
- Previews are drawn from the real texture. The detail popup has a card-flip front/back view.
- Each texture can be:
  - applied to an offline account (skin or cape, through the local skin server);
  - uploaded as the skin of a Microsoft account through the official `minecraft/profile/skins` API (multipart, classic/slim);
  - saved as a PNG to Downloads/CS Launcher.
- HD and private textures are not listed. Every download is checked against the sizes Minecraft accepts.
- `SkinLibraryTest` covers parsing against a real LittleSkin answer, the query and user agent, download validation and the upload body.

**UI:**
- Splash animation with the CS logo, plus a new app icon and system splash.
- Default background picture.
- Loader logos: each new profile gets its loader's logo (Fabric, Quilt, Forge, NeoForge, OptiFine, modpack). Catalog modpacks get the pack's own icon.
- New-profile page:
  - Loader tiles with real logos.
  - The Minecraft list shows only versions the chosen loader (or OptiFine) supports.
  - A loader-version picker marks the recommended build with ★.
- Profile editor:
  - Renderer, Java and control layout are popup selectors with status badges. Renderers that cannot work show their reason and cannot be picked.
  - Asks before discarding unsaved changes and shows the real validation messages.
- In-game menu: the Game group has only Screenshot. The Layout row can set the current layout as the default, which every new profile then uses.
- Control editor: dragging no longer restarts the gesture on every move, so buttons follow the finger smoothly. Picking a button up lifts it with a glow.

Gates: core 176 tests, 0 failures (2 skipped: OptiFine fixture, opt-in live loader test); app 2/2; lint 0 errors (25 warnings, the 2 new ones are the intentionally absent monochrome icon); assembleDebug OK.

## Round 13 fix 1 (GitHub Actions "Android build" failed)

**Cause.** CI failed in the `:app:checkAndroidApi` step: `AndroidJavaTaskRunner` (the Forge/NeoForge installer log reader)
called `StringBuilder.indexOf(String)` and `StringBuilder.substring(int,int)`. Android's public API (`api-versions.xml`)
does not declare these members on `java.lang.StringBuilder`, so the minSdk check failed. The local gates did not run this
task, so the problem was missed there.

**Fix.** The log reader now uses String APIs only. It also reads whole lines up to the last `\n`, so a UTF-8 character or a
line is never split across 256 KB reads; the final read flushes any unterminated tail.

**Gates, now including `:app:checkAndroidApi`:**
- core: 176 tests, 0 failures (2 skipped).
- app: 2/2.
- checkAndroidApi: 1152 class files, 0 incompatible references.
- lint: 0 errors.
- assembleDebug OK; bundle check OK; same signing certificate.

## Round 14 (VulkanMod, splash, modpack icon, dynamic cursor, full-screen log)

**VulkanMod: `libc.so.6` not found (device screenshot).** VulkanMod brings its own JNA and LWJGL Vulkan/VMA jars, and they
only have glibc (desktop Linux) natives. JNA could not find an Android `libjnidispatch.so`, so it unpacked its desktop build,
and that build needs glibc's `libc.so.6`. The fix has several parts:
- **android-extras component** (bundled, 809,678 B):
  - JNA's official Android dispatch libraries 5.2.2, 6.1.6 and 7.0.4, taken unmodified from the JNA AARs on Maven Central (SHA-1 checked).
  - `liblwjgl_vma.so` built from source for LWJGL 3.3.2, 3.3.3, 3.4.1 and 3.4.3.
- **LaunchPlanner:**
  - reads the JNA version inside the mod jars and points `jna.boot.library.path` at the matching native;
  - sets `jna.nosys=true` and `jna.noclasspath=true`, so JNA can never fall back to the glibc build;
  - points `org.lwjgl.librarypath` at the VMA native that matches the LWJGL version VulkanMod nests.
- **Vulkan window support in the launcher's own GLFW (`csglfw.c`) and SDL3:**
  - `glfwVulkanSupported`, `glfwGetRequiredInstanceExtensions` (`VK_KHR_surface` + `VK_KHR_android_surface`) and `glfwCreateWindowSurface` (an Android surface on the game window);
  - `GLFW_NO_API` windows get no EGL surface.
- **`libcsvulkan.so`** (new, own code):
  - LWJGL's Vulkan library. It forwards everything to the system `libvulkan.so`.
  - When the screen is rotated, it reports an un-rotated surface of the game's render size. VulkanMod copies `currentTransform` into the swapchain, and without this the picture would come out sideways.
- Recording is unavailable while a Vulkan renderer draws, and it says so (the recorder captures OpenGL frames).
- On Android 14+ the game surface survives backgrounding (`SURFACE_LIFECYCLE_FOLLOWS_ATTACHMENT`). On older versions a Vulkan game can lose its picture after going to the background.
- **Not yet verified on a device.**

**Splash.** Replaced with a simple one:
- The logo and name fade up on black, a thin line fills, then it fades into the launcher, in about 0.9 s.
- No full-screen canvas, gradients or springs. Every moving value is read in `graphicsLayer`/`drawBehind`, so nothing recomposes while it animates.
- The fade-out waits until the launcher underneath has drawn its first frames.

**Modrinth modpack icon.**
- The pack's Modrinth project icon becomes the profile picture. The launcher looks the pack up by the `.mrpack`'s SHA-1 (`/v2/version_file/{sha1}` → `/v2/project/{id}`), which gives the full-size icon.
- This also works for `.mrpack` files picked from storage. The catalog picture is the fallback.
- Without network the modpack symbol is kept.

**Dynamic cursor** (behaviour like Zalith Launcher 2; own implementation):
- `glfwCreateStandardCursor`/`glfwSetCursor`/`glfwCreateCursor` and `SDL_SetCursor` report the game's cursor to the app (arrow, I-beam, crosshair, hand, the four resize shapes, move, not-allowed, and custom cursor images).
- The virtual mouse draws that shape at its hotspot, and a physical mouse gets the matching system `PointerIcon`.
- Can be turned off in Settings › Dynamic cursor.

**Full-screen game log** (`GameLogConsole`):
- Its own window over the game. The game keeps rendering and shows through a translucent background that the system blurs slightly (Android 12+ cross-window blur; otherwise a darker scrim).
- Shows Starting/Running, the Game/Renderer log, Problems only, Auto-scroll, Copy and Close.
- Opens by itself while the game starts (Settings › Show log while starting) and closes once the game renders, unless you used it.
- The in-game menu's Log tab and Live log tile open it.

**Gates:**
- core: 188 tests, 0 failures (2 skipped). New: AndroidExtrasTest 7, ModrinthIconTest 3, GameCursorShapeTest 2.
- app: 2/2.
- checkAndroidApi: 1168 class files, 0 incompatible references.
- lint: 0 errors.
- assembleDebug OK.
- Bundle check: 174 shared libraries, every DT_NEEDED resolves.
- `libcsvulkan.so` exports only `vkGetInstanceProcAddr`.

## Round 14 fix 1 (device report: 26.3 terrain shaders, VulkanMod session stuck)

**26.3 terrain shaders fail** (`'_uniform' : undeclared identifier`, `'_instance_00_00' : syntax error`, invisible terrain).
- **Cause:** a MobileGlues bug at our pinned commit. Upstream has no fix yet (MobileGlues-release issues #474, #477, #479).
  - MobileGlues post-processes the shaders that SPIRV-Cross produces, and `process_uniform_declarations()` matched `uniform` inside identifiers too.
  - So `if (_uniform_instance_00_03.UseRgss == 1)` was rewritten to `if (_uniform _instance_00_03 ;`.
- **Fix:** our own patch `tools/natives/patches/mobileglues/0001-uniform-keyword-token-boundary.patch`.
  - It rewrites only the whole `uniform` token.
  - It adds a suffix to MobileGlues' shader cache key, so shaders broken and cached before the fix are translated again.
- **Verified:** a host test of the patched function. The original code reproduces the exact broken output from the device log; the patched code keeps identifiers intact and still rewrites real `uniform … = …;` declarations.
- **Packaging:** rebuilt for arm64-v8a as component `mobileglues 97558a6915-cs1-r1`. The new version makes installed copies update automatically.

**VulkanMod 26.1.2 session ended with exit 137.**
- 137 is what the in-game "Force stop" records. The game log stops early in Minecraft's `Main`, after mixin set-up and before any window or Vulkan code, so the stuck point is unknown.
- The old `libc.so.6` JNA failure no longer appears.
- **Added so the next report shows where it waits:**
  - `NativeBridge.dumpJavaThreads()` prints every Java thread with its stack into the game log, like jstack. It runs on a fresh thread attached to the game VM.
  - It runs automatically on Force stop, when the game writes nothing for 120 s while starting, and from the log console's Threads button.
  - The console shows a "no new output for N s" hint after 30 s.

## Round 14 fix 2 (Vulkan still not working)

Cause found by research, not guessed: Minecraft 26.2+'s Vulkan renderer and current VulkanMod need a **Vulkan 1.2** device with
`VK_KHR_dynamic_rendering` (and, for Minecraft, `VK_KHR_synchronization2`, push descriptors, vertex attribute divisor and nine
features). Adreno 619 phones (SD695, e.g. realme 10 Pro) often still run Qualcomm driver 512.5xx = **Vulkan 1.1.128** with no
dynamic rendering or synchronization2 (vulkan.gpuinfo.org reports), so no launcher can start Vulkan on that driver.

What changed:
* **Mesa Turnip 26.2.6** built from the pinned tarball (`tools/natives/build_turnip.sh`, NDK r26 clang, KGSL, API 29) and bundled
  as component `turnip` (2.7 MB zip). Loaded with **libadrenotools** (`tools/natives/build_adrenotools.sh`, 5 libraries in
  `jniLibs/arm64-v8a`) into a private copy of the system Vulkan loader. Verified from Mesa's sources that Turnip enables every
  extension Minecraft needs and reports Vulkan 1.3 on Adreno 619 (`a6xx_gen1`, hardware multiview).
* `libcsvkdriver.so`: one place that opens the loader (system or Turnip) and a **probe** (JNI) that measures instance/device
  version, extensions, features, driver id/name and the graphics queue. `libcsvulkan.so`, GLFW and SDL3 all use the same loader.
* **SDL3 Vulkan windows/surfaces** (`SDL_WINDOW_VULKAN`, `SDL_Vulkan_*`), needed by Minecraft 26.3's own Vulkan backend; the
  `vkGetInstanceProcAddr` handed out by SDL is the very symbol LWJGL resolves (Mojang compares them).
* Profiles: **Graphics API** (Automatic / OpenGL / Vulkan) and **Vulkan driver** (Automatic / System / Mesa Turnip) with the
  measured state of both drivers; Settings > Rendering and the diagnostic report show it. Launch: `GraphicsPlanner` picks a
  driver that meets the requirements, passes `--graphicsBackend vulkan|opengl` only to jars whose `Main` accepts it, and sets
  `CS_VK_DRIVER=turnip` / `CS_TURNIP_DIR`. Vanilla Vulkan that cannot run falls back to OpenGL with the reason; VulkanMod with
  no capable driver is blocked with the missing items unless a driver is chosen explicitly.
* The Turnip probe runs in the launcher process only when needed, behind a crash marker; results are cached per build + Android
  fingerprint.
* `check_bundle_needed.py`: GPU-driver components may need `libhardware.so` (visible in adrenotools' /system namespace).

Gates on this host: `:core:test` 199 tests / 0 failures (11 new: `VulkanTest`, `AndroidExtrasTest` Vulkan plans),
`:app:testDebugUnitTest`, `:app:checkAndroidApi`, `:app:lintDebug`, `:app:assembleDebug` successful; bundle DT_NEEDED check OK
(183 libraries). **Not device-verified**: the driver probe and Turnip loading can only be proven on a phone.

## Round 14 fix 3 (profile icon does not change)

Device feedback: the Vulkan probe works on the realme 10 Pro: system driver Adreno 619 / Vulkan 1.1.128 / 512.530 lacks
Vulkan 1.2, `VK_KHR_dynamic_rendering` and `VK_KHR_synchronization2`, so it shows MISSING. Mesa Turnip reports Vulkan 1.3.354 and READY.

Icon bugs fixed:
* With a picture as icon (e.g. a modpack's Modrinth icon), tapping a symbol changed nothing because the picture wins.
  Tapping a symbol now uses that symbol and removes the picture.
* "grass" was also the old default ("automatic" = loader logo), so picking the grass block on a Fabric/Forge/OptiFine
  profile fell back to the logo. An explicit pick is stored as `grass-block`.
* Icon, icon picture and background now save immediately. Before, they waited for Save, and leaving through the
  "Discard changes?" dialog lost them.
Gates: core tests; app unit tests 5/5 (new `ProfileIconTest`); checkAndroidApi; lint; assembleDebug; bundle check OK.

## Round 15 (modpack icons, Discord Rich Presence, media viewer, Forge picker, menu lag, animations)
Built on the 2 GB build host with `--max-workers=1`, `-Xmx1100m -XX:MaxMetaspaceSize=700m`, and a 3 GB swap file.

| Gate | Result |
|---|---|
| `:core:test` | ✅ 212 tests, 0 failures. New: `ModrinthIconTest` (6), `RichPresenceTest` (7) |
| `:app:testDebugUnitTest` | ✅ 5 tests, 0 failures |
| `:app:checkAndroidApi` | ✅ no API-level violations |
| `:app:lintDebug` | ✅ 0 errors (warnings only: Gradle versions, modifier-parameter style, etc.) |
| `:app:assembleDebug` | ✅ clean repack; `check_bundle_needed.py`: every `DT_NEEDED` resolves |

Changes:
* **Modpack icon (R15-1):** profiles store `modrinthProjectId` and `iconUrl`. Modrinth installs record them, and older
  modpack profiles are backfilled through a Modrinth search on the pack name, with the version suffix stripped.
* **Discord Rich Presence (R15-2):** see `docs/DISCORD_RICH_PRESENCE.md`. The core logic is tested. The `:discord`
  C++/JNI bridge is not compiled here because the Discord Social SDK (portal download) is absent. The app build
  without it is verified, and Settings → Discord reports "Not included in this build".
* **Home logo (R15-3):** the CS Launcher logo sits top-left with a spring pop-in.
* **In-launcher media viewer (R15-4):** screenshots get swipe paging, pinch/double-tap zoom, share and delete; videos
  play in-app. Thumbnails are decoded off the main thread and cached in an LRU.
* **Forge create flow (R15-6):** the left list shows only Minecraft versions the selected loader supports; the loader
  version is a compact picker under the loader icons.
* **In-game menu lag (R15-7):** the menu view is laid out in advance (INVISIBLE instead of GONE), and opening animates
  only in the graphics layer.
* **Animations (R15-5):**
  * Popups now animate out as well as in, with a fade/scale/drop of 140 ms.
  * Status buttons slide their label (Install → Preparing… → Play).
  * Content and Browse grids no longer replay the delayed entrance while scrolling.
  * Content cards slide when the list changes.
  * All of this is graphics-layer only and turns off with Reduce motion.

Not verified on a device in this round: Discord presence (needs the SDK and App ID), and video playback across all
codecs (Android `VideoView`).

## Discord Rich Presence like CSL2 (2026-11-07)

* Replaced the optional `:discord` module (C++ `discordpp`, Developer Portal art assets, user-entered Application ID)
  with CSL2's approach: the Discord Social SDK `.aar` is bundled in `app/libs`, a C bridge (`csdiscord.c`) resolves
  the SDK's C API with `dlsym`, and the application ID `1563136590275153960` is built in. No Discord login.
* Scenes as in CSL2: Home screen, Launching, Loading, Main menu, Singleplayer world, LAN world, Multiplayer (saved
  server name and icon read from `servers.dat`), with private addresses hidden. Pictures come from public URLs
  (CSL2 asset repo, Modrinth CDN, or icons uploaded once to the CSL2 Supabase bucket).
* The launcher process releases the Discord connection in `onStop`; the game process takes over after 1.5 s and
  clears the presence on exit.
* Gates: `:core:test` 211 tests and `:app:testDebugUnitTest` 5 tests, all passing; `:app:checkAndroidApi` OK; lint 0
  errors (lint found an `AnimatedContent` preview that ignored its target state, which is now fixed); `:app:assembleDebug`
  OK with the pinned payload, 187 MB APK; `check_bundle_needed.py` OK (189 shared libraries, every `DT_NEEDED`
  resolves, including `libdiscord_partner_sdk.so` and `libcsdiscord.so` for arm64-v8a, armeabi-v7a and x86_64).
* Not verified here (needs a phone with the Discord app signed in): the presence actually showing on a Discord
  profile.

## 1.1.8: create-dialog crash, Java runtime setup, signed release APK from GitHub Actions (2026-11-07)

* **Crash when tapping Forge/NeoForge in "New profile":** the loader-build card was an `AnimatedContent` whose
  outgoing content read the live `loaderVersions` list and called `.first()` on it. Switching loader (for example
  Fabric → Forge) clears that list at once, so the card that was animating out threw `NoSuchElementException` and the
  app closed. The card now animates a value snapshot (`LoaderPick`) of the list. No other `AnimatedContent` /
  `AnimatedVisibility` in the UI reads a list or a nullable with `.first()`/`!!` in its content.
* **"Automatic Java 21 setup failed: bundled/arm64-v8a/runtimes/jre21.tar.xz":** the file is in the APK (checked in
  the released APKs), but the phone's AssetManager would not open the large stored asset. `AssetBundleSource` now
  falls back to reading the entry straight from the installed APK with `java.util.zip`, and `AutoProvisioner` falls
  back to downloading the same AngelAuraMC build (verified against GitHub's published SHA-256) if the bundled copy
  still can't be read or is damaged. If both fail, the message says so and what to do. New tests:
  `unreadableBundledRuntimeFallsBackToVerifiedDownload`, `unreadableBundleAndNoNetworkExplainsBoth`.
* **Signed release APK from GitHub Actions:** CI now builds `:app:assembleRelease` (not debuggable, no R8 because JNI
  looks classes up by name), verifies the signature with `apksigner` (v2 + v3), and publishes
  `CSLauncherPro-<version>-build<N>.apk` plus its SHA-256 as a GitHub Release on every push to main. It is signed with
  the repository secrets' keystore if `CS_RELEASE_KEYSTORE_BASE64` (+ passwords, alias) are set, otherwise with the
  project key every earlier APK used (certificate SHA-256 `0ce5f955…068c66c`), so it installs as an update and keeps
  instances, worlds and accounts. `versionCode` = 1000 + commit count (full-history checkout), `versionName` 1.1.8.
* Gates (local): `:core:test` 213 tests and `:app:testDebugUnitTest` 5 tests, all passing; `:app:checkAndroidApi` OK;
  lint 0 errors; `:app:assembleRelease` OK (183 MB, signature verified, not debuggable); `check_bundle_needed.py` OK
  (189 shared libraries, every `DT_NEEDED` resolves).

## Build 81 (2026-11-15): the Home picture cards are the picture, not a box

* **Reported from a phone screenshot:** the swipeable picture cards looked like "a picture inside a black box".
  Two things made that box: the supplied artwork is a banner painted on a flat near-black field (720×538, lossy
  WebP), and `PictureCard` itself painted `Color(0xFF0A0A0A)`, a 1 dp rim and a 16 dp rounded clip behind the image.
* **Art fixed in the repo, reproducibly:** `tools/cards/key_cards.py` keys that field out to transparency and then
  trims the empty margin away. A plain dark-colour key is not enough, because the characters wear the same black as
  the field, so per card only pixels that are neutral *and* inside that card's luminance band *and* connected to the
  image border are removed. `Mods & Packs` is the hard case (dead flat black field, same value as the suit): there
  only the fact that the artwork is shaded tells them apart, so it keys on the luminance spread inside a 15×15
  window being ≤ 1 level. The untouched pictures are kept in `tools/cards/original/`; the tool is deterministic
  (running it twice gives byte-identical WebP).
* **UI fixed:** `PictureCard` now draws the artwork only - `ContentScale.Fit` inside a 1.38 slot (the pictures are
  now 660×483 to 712×518), no panel, no rim, no clip. The appearance light sweep is composited with
  `BlendMode.SrcAtop` against an offscreen `graphicsLayer`, so the shine can only land on pixels the picture itself
  painted and never on what is behind it. Under reduced motion there is no layer and no sweep at all.
* **Test rewritten for the new contract:** `PictureCardsTest` reads the VP8L stream header of each card, so it
  proves the file is lossless WebP **with an alpha bit**, that the trimmed art fits its slot (ratio 1.30-1.46) and
  stays under 250 KiB, and it greps `PictureCards.kt` to make sure no `background(Color(`, no `border`, no `clip`
  and no `ContentScale.Crop` come back.
* **Gates (local):** `EXIT=0` - `:core:test` 340 tests, `:app:testDebugUnitTest` 12 tests (3 of them the new card
  tests), `:hostagent:test` 4 tests, all passing; `:app:checkAndroidApi`, `:app:checkRegexIcu`, `:app:lintDebug`
  and `:app:assembleRelease` OK. Inside the built APK all five `card_*.webp` are the new `VP8L` files and the old
  lossy ones are gone (verified by searching the packaged bytes).
* **Honest limits:** where compressed artwork met the flat field, a dark rim of one or two pixels remains, which
  reads as a soft outline; the small leftovers of the pictures' own drop shadow were left alone on purpose, because
  an extra pass that removed them also nibbled the banner edges and shifted the trim box. Nothing was verified on a
  phone - the transparency itself is proven by the file format and by the test above.

## Build 82 (2026-11-15): Part 2 - every action of the launcher works outside the app

This is the "Advanced Android shortcuts" pass: the launcher's actions can now be reached from the lock screen area,
the home screen, a link, an automation app or a keyboard, and each one runs the same code as the button inside the
app. Nothing here is a stub, and nothing here can behave differently from the launcher: one catalog decides what
exists, one policy decides whether it may run right now, and one dispatcher runs it.

* **One source of truth** (`core/shortcuts/`): `ShortcutId` (43 actions in 8 groups) carries the api name, the title,
  the hint, the icon key, the group, whether it needs a running game, whether it is a toggle and whether it is on by
  default. `ShortcutPolicy.verdict(...)` is the only producer of a refusal, in a fixed order - switched off,
  automation not allowed, Android too old, launcher locked, argument missing, no game, no instance - and every refusal
  carries the exact sentence the UI shows. `ShortcutPolicy.spec(...)` gives the settings row, the widget row and the
  tile subtitle from the same data, so the wording cannot drift either.
* **Settings → Advanced shortcuts** (a new page, reached from the General section): every action with a switch, why it
  is unavailable when it is, per-instance "needs an unlock" ticks, the widget/instance pinning, the automation
  master switch, the persistent-notice switch, "open on the last instance", the Assist gesture, keyboard chords, and
  a copyable block with the whole broadcast API. Availability is re-checked on demand ("Re-check") instead of by a
  timer.
* **Long-press and pinned shortcuts**: `res/xml/shortcuts.xml` for the four that always exist (Quick Play, Worlds,
  Record, Shortcuts) plus dynamic per-instance shortcuts on Android 7.1+ - the long-press list now holds the four
  enabled actions and "Play <instance>" for the instances that exist, republished when the selection or the instance
  list changes. `DynamicShortcuts.requestPin` offers "add to Home screen" for one instance and reports a refusal
  honestly when the launcher does not support pinning. Disabled actions stay visible with
  `shortcutDisabledMessage` saying why, instead of vanishing.
* **Five Quick Settings tiles** (`PlayTile`, `BoostTile`, `RecordTile`, `FriendsTile`, `StopTile`): the label, the
  checked state and the content description all come from the policy. `RecordTile` reads the running game's beacon, so
  it says "Recording" because the *game* is recording, not because a setting says so. Tiles are refreshed by one
  in-app broadcast (registered `RECEIVER_NOT_EXPORTED`), never by polling, so a hidden tile costs nothing.
* **Nine home-screen widgets** (Quick launch, Single instance, Instance grid, Server status, Downloads, Performance,
  Quick actions, Playtime, Skin head): all nine are one builder over **one** flat layout, `res/layout/widget_cs.xml`
  (37 ids, unused groups set to `GONE`), because an `<include>`ed layout cannot be addressed per placed widget - that
  is how widgets end up with buttons that are painted but unreachable. Nothing blocks a paint: an unpinged server
  says "checking…" and the widget is redrawn when the answer arrives; the skin face is a cached nearest-neighbour 8×8
  crop of the real skin file; repaints are coalesced to 1.5 s.
* **Deep links**: `cslauncher://<action>[/<instance>][?url|slug|file|code|on]` and the same path under
  `https://cslauncher.pro/` (the shareable form), plus `cslauncher://open/<page>` aliases (`worlds`, `mods`,
  `controls`, `about`, `gallery`, `fps`, …). Only `ShortcutLinks.parse` reads a link; untrusted arguments are
  **dropped, not sanitised** - a hostile host, a non-http URL, a path with `..`, a code with odd characters - and the
  action still runs with nothing dangerous attached. `source` is stamped by the entry point and never taken from the
  link, so a link cannot describe itself as trusted. A test walks every friendly name through the parser, which
  caught two aliases that pointed at api names the catalog does not have; the alias table now references
  `ShortcutId.X.api` so that class of drift cannot come back.
* **Tasker / MacroDroid / Termux API** (`AutomationReceiver`, off until "Allow automation" is on, exported with no
  signature permission because an automation app has a different signature): named actions plus a generic
  `…action.RUN` with the action id, per-action results through the ordered-broadcast extras (`0` done, `1` automation
  off, `2` locked, `3` wrong state, `4` not an action), and a **read-only** `STATUS` broadcast that answers with
  instance, version, running state, fps, render scale, recording, boost, world sharing, playtime today, accounts and
  instance counts - no account name, no token, no path. Toggles now accept an explicit desired state
  (`ShortcutRequest.on`, `?on=1` in a link, `…EXTRA_ON` in a broadcast, and `RECORD_START`/`RECORD_STOP` mean *set*,
  not *flip*): a script that asks for something that already is that way gets "already that way" instead of the
  opposite.
* **Keyboard and remote**: `Ctrl+P` play, `Ctrl+Shift+P` stop, `Ctrl+R` record, `Ctrl+L` FPS overlay, `F5`
  performance, `Alt+M` pointer, `Alt+B` boost - handled in `onKeyDown`, so a focused text field keeps its own
  shortcuts, and every chord is judged by the same policy as a tile: a key can only do what is switched on.
* **Lockable launches**: an instance can require the device unlock before an outside request may launch it; the check
  happens in the trampoline *and* in MainActivity, so neither the windowless path nor the window path walks past the
  token gate, and `MainActivity` drops any shortcut while the launcher is locked.
* **Notifications**: the optional persistent "ready" notice (Quick Play / Worlds / Shortcuts, off by default) and the
  "tap to run" notice that stands in for anything that needs a window; both are behind an explicit
  `POST_NOTIFICATIONS` check and a `SecurityException` handler, so a denied permission costs a silent shortcut, not a
  crash. The running game's own notice keeps its single `Close` action.
* **Shared game bridge**: the launcher and the `:game` process exchange three small files in `files/config` - a
  `GameBeacon` written every 3 s (and cleared on exit, with `pid` checks so a dead game cannot look alive), a
  read-once command list with a 60 s TTL and a 16-entry bound (`GameCommands`), and a daily playtime log
  (`PlaytimeLog`, which attributes a session that crosses midnight to the day it started on). A tile does not ask the
  launcher for state, so it works while the launcher is killed. `ShortcutBridgeTest` asserts that the command ids the
  game understands are exactly the ones the catalog can enqueue - a half-added command fails the build.
* **No windowless fake**: a request that needs a screen and arrives without one becomes one notification the player
  taps once. The one-shot foreground service this used to be was removed - on Android 14 it needs a service type this
  job does not legitimately have, and every action that does not need a window finishes in milliseconds.
* **Verified gates (local)**: `EXIT=0` for the whole chain after the last change (the release APK, lint and the app
  tests were rebuilt; `:core:test` and `:hostagent:test` were up to date on that run and had passed 4 minutes
  earlier on the same code) - `:core:test` 373 tests in 57 classes, 0 failures (2 skipped by design), `:app:testDebugUnitTest` 12 tests, 0 failures, `:hostagent:test`
  4 tests, 0 failures, `:app:checkAndroidApi`, `:app:checkRegexIcu`, `:app:lintDebug` (0 errors, 91 warnings), `:app:assembleRelease` OK.
  Four new test files cover the link grammar and its hostile inputs, the policy order and every refusal message, the
  config file's atomic write / unknown-key tolerance / corrupt-file copy / dynamic-list clamping, and the whole
  bridge (TTL, read-once, beacon staleness, midnight attribution, double-tap debounce).
* **What is *not* claimed**: none of this was run on a phone in this environment - no device, no emulator - so tiles,
  widgets and pinned shortcuts are verified by compilation, by `aapt2`/resource linking, by the manifest entries and
  by the unit tests above, not by a screenshot. `versionName` stays 1.0. The `https://cslauncher.pro` links open the
  launcher through the app chooser; skipping the chooser needs `/.well-known/assetlinks.json` on that domain, which
  is a hosting step.
