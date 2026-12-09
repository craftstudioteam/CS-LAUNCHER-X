# Starling-based CS Engine integration (experimental)

This branch does **not** yet contain a playable Starling engine and must not
replace the existing CS Engine. The current profile type, process, installer,
controls, data and shipped native library remain the Horizon-based fallback.
The branch builds privately and automatically publishes a separate GitHub prerelease after successful checks; that APK contains the existing fallback and is not a Starling release. Main releases are untouched and pull requests never publish.

## Launcher contract established from the actual source

* `CsEngineLaunch.intent` writes the profile folder and a short-lived account
  session, and serializes `cs_launch`; `CsEngineLaunchRequest.toJson` always
  sets `host_input=true`, sends a scale and sends `skin_model` (including its
  `classic` default). An engine that rejects those values cannot be launched.
* `CsEngineGameActivity` loads `HorizonNative` before `NativeActivity.onCreate`,
  removes Android's input queue and sends touch, gamepad, mouse, keyboard,
  microphone and menu actions through the `nativeHost*` methods. The embedded
  engine must implement those calls and lifecycle, not just render a surface.
* `CsEngineInstallService` and `CsEngine` use the existing Horizon home, data
  zip, readiness markers and `nativeInstall`; Sunrise's preparation kit and
  Java helper/runtime are different and need a separate install implementation.
* Profiles currently use the `horizon` engine identifier, isolated game folder,
  Horizon mod UI and Horizon diagnostics. A new engine needs a distinct identity,
  distinct homes/resources, compatible profile creation, launch, content and
  reporting; old profiles and their files must not be migrated or deleted.
* The engine's Friends calls and e4mc lifecycle must be integrated, not merely
  import the backend. Both launcher-side notices and Join World routing matter.
* A successful ELF/export check or a passing launcher build is not proof of
  successful preparation, native-mod loading or gameplay.

## Release gates

Implement and test the launcher/engine ABI, verified libraries and dependencies,
resource installer, accounts, controls, surface/lifecycle, isolated profile
storage, crash reports and CS Friends/e4mc. Verify real native `.smod` build and
activation as well as actual ARM64 Android gameplay. Review upstream Sunrise
licensing and whole-product launcher obligations, including public complete
corresponding source, before distributing any Sunrise-based launcher or engine.
The current launcher repository is private; a green build does not resolve this.

The copied repository can publish its main-branch launcher APK automatically. Its release notes explicitly identify the existing Horizon fallback; neither a release nor a passing build claims a playable Starling integration.

Destination repository: `JoooaoooDVD/cs-launcher-x` (private). The pinned
`payload-1.3` asset is hosted in that repository so its Actions token can
retrieve it; the original repository is not modified or deleted.

The `cs-starling-profiles` development branch adds a separate `starling-preview`
profile identity and isolated per-profile folders. Profile creation is real and
persistent, but the UI labels it not ready and blocks install/Play and Java mod
routing until the Sunrise host and installer are complete. It is not included
as playable Starling. Availability in the main APK depends on the release branch.
