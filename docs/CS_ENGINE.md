# Restored original Rust engine: pinned integration

The current engine is **JoooaoooDVD/cs-engine**, Horizon/Rust, engine 1.0.0 / Horizon 0.7.7 / Minecraft 26.3.
Source commit: `66059d8278f6faa691da21f2709888907b8a09bc`, upstream release run 61.
`tools/cs_engine.lock.json` pins the commit and every downloaded asset digest, including BUILD.json and SHA256SUMS.
The moving release tag cannot silently change the binary: a changed digest fails CI.

History reviewed: the original integration before `a7f4acf`; `a7f4acf` switched to the Starling fork;
`6d99c97` added the Starling prepare kit; `7a8e2cf` accepted its different resource layout.
This update restores the original download/install/NativeActivity flow and the native mod registry.
All 19 declared HorizonNative JNI exports and ANativeActivity_onCreate must exist in the pinned binary.
The matching e4mc bridge and original MIT/third-party notices are fetched from the same locked release.

Starling prepare-kit and java/javac launcher binaries are no longer fetched or packaged. CI checks their absence.
The Rust engine needs its three indexes in `.local/horizon-client/26.3/`; the Starling `resources/` index is ignored.
Ready markers now include distribution + source commit. A previous Starling installation must run resource setup once
before launching, and nativeReady must succeed. No profile saves, mods, or user textures are deleted by migration.
The engine's first setup downloads official game resources; a CI build is not physical-device gameplay validation.

---

# CS Engine (Horizon) in CS Launcher X

CS Launcher X ships the same **CS Engine** as CS Launcher Plus (CSL2): a native, Rust-based engine (Horizon) for
Minecraft **26.3** that runs without Java. It sits next to the normal Java launcher: CS Engine profiles are a profile
type of their own, and Java profiles are unchanged.

## How it gets into the APK (build)

| Step | What happens |
|---|---|
| `tools/fetch_cs_engine.sh` | Downloads release `cs-engine-latest` of `JoooaoooDVD/cs-engine` (public, no token): `libcs_engine.so` (arm64-v8a), `engine-data.zip`, `cs-native-mods.json`, `BUILD.json`, `LICENSE.txt`, `THIRD_PARTY_NOTICES.md`. Every file is checked against the release's `SHA256SUMS.txt`, `BUILD.json` is cross-checked, and the library must export the `HorizonNative` JNI methods (at least 10) plus `ANativeActivity_onCreate`. |
| Output | `app/src/main/jniLibs/arm64-v8a/libcs_engine.so` and `app/src/main/assets/horizon/*` (git-ignored, cached in `.cs-engine-dl/`). |
| CI | `CS_ENGINE_REQUIRED=1 tools/fetch_cs_engine.sh` runs before the tests; after the release build the APK is checked for `lib/arm64-v8a/libcs_engine.so`, `assets/horizon/engine-data.zip` and `assets/horizon/BUILD.json`. Without `CS_ENGINE_REQUIRED` a missing download only disables the feature (the UI says why). |
| JNI | `com.craftstudio.cslauncher.engine.horizon.HorizonNative` (Java, same package/class name the library exports). The engine calls back `onProgress(String,long,long)` / `isCancelled()` by name. |

Supported devices: Android 9+ (API 28), arm64-v8a, engine bundled. Otherwise CS Engine profiles cannot be created and
the reason is shown.

## How it works after build

* **Shared install.** The first CS Engine profile starts `CsEngineInstallService` (foreground, `:horizon` process). It
  calls `nativeInstall(home, cache, engine-data, listener)`, which downloads and unpacks the official Minecraft 26.3
  resources into `dataDir/horizon/.local/horizon-client/26.3`. Progress, cancel and retry appear in the download bubble
  (job `task:cs-engine`); state is kept in `filesDir/cs-engine-install.json`, so an interrupted install resumes.
  Every CS Engine profile uses the same resources.
* **Profiles.** Create → *CS Engine*: name, engine renderer (default / Vulkan compatibility / Vulkan / OpenGL ES),
  resolution 25–100 %, icon. Version id `horizon-26.3`, its own isolated folder for worlds, packs and mods.
* **Launch.** `CsEngineGameActivity` (a `NativeActivity`, process `:horizon`) loads `libcs_engine`. The launcher passes
  the profile folder, renderer, scale, account name/UUID and (for Microsoft accounts with a game profile) a session file
  in `dataDir/horizon/sessions` (mode 0600, deleted after 120 s). Offline and Ely.by accounts play offline with their
  name; the launcher says so.
* **Controls.** The CS Launcher X touch overlay (same layouts and editor as the Java game) is drawn over the engine in
  its own window; input goes through `nativeHost*` (keys, look, cursor, buttons, scroll, text, hotbar taps). Gamepad,
  hardware keyboard and mouse work too.
* **Menu.** Skin and cape (per profile, falling back to the launcher's offline skin; Microsoft keeps the official skin),
  voice chat microphone, control editor, report a problem, exit.
* **Friends.** The engine runs its own CS Friends session (hosting, invites, Join World). Its notices show as normal
  CS Friends notifications. Friends' *Join World* for a world hosted on a CS Engine (`engine = "horizon"`) opens a CS
  Engine profile, exactly as CS Launcher Plus does, so players of both launchers meet.
* **Discord.** Rich Presence shows "CS Engine · Minecraft 26.3" while it runs.
* **Mods & packs.** Content → Mods for a CS Engine profile shows the engine's own list
  (`horizon-rust.github.io/horizon-mods/index.json`): built-in mods (turned on in `horizon-mods.txt`), `.hmod` mods
  (downloaded to `horizon-mods/`, SHA-256 checked) and resource packs (`resourcepacks/`, selected in `options.txt`).
  Modrinth/CurseForge Java mods are not offered for these profiles.
* **Browse with a CS Engine profile selected.** Only the **Mods** list changes: the normal mod browser shows the CS
  Engine list (built-in mods and `.hmod`, same grid, same search; Install / Turn on / Remove act at once). Resource
  packs, shaders and modpacks stay the normal Modrinth/CurseForge browser, filtered for Minecraft 26.3. A resource
  pack installed this way goes to the profile's `resourcepacks/` and is selected in `options.txt`; shader packs go to
  `shaderpacks/` (the engine's support for shaders/-format packs is experimental).
* **Report.** Instance → Report: install state, last Android error, exit report, the end of the engine log, and a
  shareable report file (no tokens).
* **Uninstall/repair.** Profile editor → Engine install: reinstall or uninstall the shared resources. Worlds,
  profiles and mods are never deleted by this.

## Licence

The engine is MIT licensed (© 2026 Ludovic Marie and the Horizon contributors). Licence and third-party notices ship
in `assets/horizon/` and are shown in Settings → About → CS Engine licences.
