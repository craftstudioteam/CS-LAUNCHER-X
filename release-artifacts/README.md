# APK

The APK is ~172 MB because Java 8/17/21/25, all renderer components and both LWJGL builds (3.3.3 and 3.4.3) are bundled.

## Latest build: Round 14 fix 2 (Vulkan: measured drivers + bundled Mesa Turnip)

* GitHub Release `v1.1.4-round14-fix2` (pre-release, id 433655362, asset 708755973):
  https://github.com/JoooaoooDVD/Pro/releases/tag/v1.1.4-round14-fix2
* File: `CSLauncherPro-1.1.4-round14-fix2-debug.apk`, 175,322,179 bytes.
* SHA-256: `dbdc765342b6770f297a549bde03a6c277e75fe251874439909bfc2069caf8ce` (GitHub's digest of the uploaded asset matches).
* Source: commit `854653f`. Same debug key.
* CI bundled payload (`PAYLOAD_TAG`) now points here (new `turnip` component 26.2.6-r1).
* Gates: core 199 tests / 0 failures; app unit tests; checkAndroidApi; lint; assembleDebug; bundle DT_NEEDED check OK (183 libraries).
* Not yet tested on the phone.

## Previous: Round 14 fix 1 (26.3 terrain shaders, VulkanMod diagnostics)

* GitHub Release `v1.1.3-round14-fix1` (pre-release, id 433607807, asset 708588587):
  https://github.com/JoooaoooDVD/Pro/releases/tag/v1.1.3-round14-fix1
* File: `CSLauncherPro-1.1.3-round14-fix1-debug.apk`, 172,133,390 bytes.
* SHA-256: `ea4ecef0265dc0183c95059bc365654ab7ba7f335f0748f02708817921f4513a`. Checked again after downloading it back.
* Source: commit `7666cff`. Same debug key.
* CI bundled payload (`PAYLOAD_TAG`) now points here (patched MobileGlues component `97558a6915-cs1-r1`).
* Gates:
  * core: 188 tests, 0 failures.
  * app: 2/2.
  * checkAndroidApi: 0 incompatible references.
  * lint: 0 errors.
  * Bundle check: OK.
* GitHub Actions run 41789986401 on `7666cff`: success.
* Not yet tested on the phone.

## Round 14 (VulkanMod, dynamic cursor, full-screen log, new splash, modpack icons)

* GitHub Release `v1.1.2-round14` (pre-release, id 433578480, asset 708476483):
  https://github.com/JoooaoooDVD/Pro/releases/tag/v1.1.2-round14
* File: `CSLauncherPro-1.1.2-round14-debug.apk`, 172,125,134 bytes.
* SHA-256: `71401c875233b07c1431a2ddf4f2934cdf6ece60f97c7f7a1b65445a0680aaeb`. Checked again after downloading it back.
* Source: commit `f988f86`. Same debug key (cert `0ce5f955…068c66c`).
* This APK is also the CI bundled payload: `PAYLOAD_TAG` now points here, because it contains the new android-extras component.
* Gates:
  * core: 188 tests, 0 failures (2 skipped).
  * app: 2/2.
  * checkAndroidApi: 1168 class files, 0 incompatible references.
  * lint: 0 errors.
  * Bundle check: 174 libraries, OK.
* GitHub Actions "Android build" run 41785124874 on `f988f86`: success.
* Not yet tested on the phone (VulkanMod in particular).

## Round 13 fix 1 (GitHub Actions build fixed)

* GitHub Release `v1.1.1-round13-fix1` (pre-release, id 433038410, asset 706548807):
  https://github.com/JoooaoooDVD/Pro/releases/tag/v1.1.1-round13-fix1
* File: `CSLauncherPro-v1.1.1-round13-fix1.apk`, 171,269,013 bytes.
* SHA-256: `52f288a52c6e79ef469f04d9bf112683ea07b20e245cf14e392405aa6c55882b`. Checked again after downloading it back.
* Source: commit `01c9934`. Same debug key (cert `0ce5f955…068c66c`).
* Gates:
  * core: 176 tests, 0 failures (2 skipped).
  * app: 2/2.
  * checkAndroidApi: 0 incompatible references.
  * lint: 0 errors.
  * Bundle check: OK.
* GitHub Actions "Android build" run 41688739567 on `01c9934`: success, all steps green (it also published its own automated build release).
* Not yet tested on the phone.

## Round 13 build (Forge/NeoForge, skin & cape browser, splash, new create/edit pages)

* GitHub Release `v1.1.0-round13` (pre-release, id 432961465, asset 706325731):
  https://github.com/JoooaoooDVD/Pro/releases/tag/v1.1.0-round13
* File: `CSLauncherPro-v1.1.0-round13.apk`, 171,268,529 bytes.
* SHA-256: `f6fe941b977e32949e7e91742ed25c6977fd6798b2505968207381b60bbed88b`. Checked again after downloading it back.
* Source: commit `caccd43`. Same debug key.
* Gates:
  * core: 176 tests, 0 failures (2 skipped).
  * app: 2/2.
  * lint: 0 errors.
  * Bundle check: OK.
* Not yet tested on the phone.

## Round 11 fix 1 (Java agent load fix, backdrop on every page)

* GitHub Release `v1.0.9-round11-fix1` (pre-release, id 432859796, asset 706043772):
  https://github.com/JoooaoooDVD/Pro/releases/tag/v1.0.9-round11-fix1
* File: `CSLauncherPro-1.0.9-round11-fix1-debug.apk`, 171,180,055 bytes.
* SHA-256: `55ecff1a2e325c31949db4cc0636d792321312e2d59675fd55b819efe225f895`. Checked again after downloading it back.
* Source: commit `298ea4b`. Same debug key.
* Gates:
  * core: 164 tests, 0 failures (1 skipped).
  * app: 2/2.
  * lint: 0 errors.
  * Bundle check: OK.
* Not yet re-tested on the phone.

## Round 11 build (ignore notch, in-launcher OptiFine, profile pictures, Mojo layouts, offline skins)

* GitHub Release `v1.0.8-round11` (pre-release, id 432828907, asset 705959701). The repo is private, so log in to download:
  https://github.com/JoooaoooDVD/Pro/releases/tag/v1.0.8-round11
* File: `CSLauncherPro-1.0.8-round11-debug.apk`, 171,180,055 bytes.
* SHA-256: `4e131c7008f007829f0a35dcf52a7f837b3ec51434457336919b0537c94dd693`. Checked again after downloading it back through the API.
* Source: commit `e1c7405`.
* Signed with the same debug key as before, so it installs as an update.
* Gates:
  * lint: 0 errors.
  * core: 162 tests, 0 failures (1 skipped).
  * app: 2/2.
  * Bundle check: 169 libs OK.
  * Paparazzi: 37 screenshots.
* Native code is unchanged since Round 10. Not yet checked on a physical phone.

## Round 10 build (simple icons, system font, separate account pages, mobile animations)

* GitHub Release `v1.0.7-round10` (pre-release, id 432747981, asset 705748491); the repo is private, so log in to download:
  https://github.com/JoooaoooDVD/Pro/releases/tag/v1.0.7-round10
* File: `CSLauncherPro-1.0.7-round10-debug.apk`, 170,565,587 bytes
* SHA-256: `d2c16f347fd84d235bbaff6c24087da379d3dbf3db819438176e9989be7616eb` (checked again after downloading it back through the API)
* Source: commit `0959e58`
* Signed with the shared debug key (cert SHA-256 `0ce5f955…068c66c`), so it installs as an update over earlier rounds.
* Gates: lint 0 errors, core 143/143, app 2/2, bundle 169 libs OK, host SDL3 73/73, Paparazzi 31 screenshots. Not yet checked on a physical phone.

## Round 9 build (new dock layout, dark monochrome glass, live download popup, UI lag fixes)

* GitHub Release `v1.0.6-round9` (pre-release, id 432708951, asset 705640963); the repo is private, so log in to download:
  https://github.com/JoooaoooDVD/Pro/releases/tag/v1.0.6-round9
* File: `CSLauncherPro-1.0.6-round9-debug.apk`, 170,505,546 bytes
* SHA-256: `299210b80701e039b7a3fc913c98d27cdd692388de6807e565ba42c301b6b868` (checked again after downloading it back through the API)
* Source: commit `8742614`
* Signed with the shared debug key (cert SHA-256 `0ce5f955…068c66c`), so it installs as an update over earlier rounds.
* Gates: lint 0 errors, core 143/143, app 3/3, bundle 169 libs OK, host SDL3 73/73, Paparazzi 24 screenshots. Not yet checked on a physical phone.

## Round 8 build (whole UI rebuilt as light iOS-style glassmorphism, animation everywhere)

* GitHub Release `v1.0.5-round8` (pre-release, id 432668648, asset 705535762); the repo is private, so log in to download:
  https://github.com/JoooaoooDVD/Pro/releases/tag/v1.0.5-round8
* File: `CSLauncherPro-1.0.5-round8-debug.apk`, 170,136,720 bytes
* SHA-256: `8928a33c19459cdc83d4ad6d9b6edb0670c22eb14411c35e0b0d9261b9b537e0` (checked again after downloading it back through the API)
* Source: commit `5047ce8` (includes the 2026-10-27 upstream work: Ely.by, instance installs, extra settings)
* Signed with the shared debug key (cert SHA-256 `0ce5f955…068c66c`), so it installs as an update over earlier rounds.
* Built locally because GitHub Actions refuses to start jobs (billing); see `docs/CI_BUILD.md`. Gates passed:
  * `:core:test` 143/143
  * `:app:testDebugUnitTest` 3/3
  * `lintDebug` (0 errors)
  * `assembleDebug`
  * SDL3 host test 73/73
  * `tools/check_bundle_needed.py`: every DT_NEEDED resolves for all 169 shared libraries
  * Paparazzi: 24 screenshots (17 real launcher screens at 800x360 dp and 720x320 dp, plus 7 kit/game-menu shots)
* Not device-verified yet: the new UI on a physical phone, clean recording, 26.3 with the MobileGlues config.

## Round 7 build (phone-perfect pixel UI, download animation, in-game menu, clean recording)

* GitHub Release `v1.0.4-round7` (pre-release, id 423560733, asset 675703335); the repo is private, so log in to download:
  https://github.com/JoooaoooDVD/Pro/releases/tag/v1.0.4-round7
* File: `CSLauncherPro-1.0.4-round7-debug.apk`, 169,941,882 bytes
* SHA-256: `8da3b7c5a7ce873a4ddd43c3af16ca263d2f3006706877cae09b275f0d305335` (checked again after downloading it back through the API)
* Source: commit `8003651`
* Signed with the shared debug key (cert SHA-256 `0ce5f955…068c66c`), so it installs as an update over earlier rounds.
* Built outside CI. Gates passed:
  * `:core:test` 135/135
  * `:app:testDebugUnitTest` 3/3
  * `lintDebug` (0 errors)
  * `assembleDebug`
  * SDL3 host test 73/73
  * `tools/check_bundle_needed.py`: every DT_NEEDED resolves for all 169 shared libraries
  * Paparazzi: 25 screenshots (17 real launcher screens at 800x360 dp and 720x320 dp, plus 8 kit/game-menu shots)
* Not device-verified yet: clean recording (GL blit into the encoder), 26.3 with the MobileGlues error-filter config.

## Round 6 build (pointer fix, virtual-mouse switch, in-game menu, 26.3 MobileGlues config)

* GitHub Release `v1.0.3-round6` (pre-release, id 423532229, asset 675583105):
  https://github.com/JoooaoooDVD/Pro/releases/tag/v1.0.3-round6
* File: `CSLauncherPro-1.0.3-round6-debug.apk`, 170,011,121 bytes
* SHA-256: `3737e8174a2d5bf6b1c478b4bb5787887a139fece6a1c2b1d3317cdc87a6c115` (checked again after downloading it back through the API)
* Source: commit `f583549`
* Signed with the shared debug key (cert SHA-256 `0ce5f955…068c66c`), so it installs as an update over earlier rounds.
* Built outside CI (GitHub Actions still blocked by billing). Gates passed:
  * `:core:test` 135/135
  * `:app:testDebugUnitTest` 3/3
  * `lintDebug` (0 errors)
  * `assembleDebug`
  * SDL3 host test 72/72
  * `tools/check_bundle_needed.py`: every DT_NEEDED resolves for all 169 shared libraries
  * Paparazzi screenshots (6, including the in-game menu)
* Not device-verified yet: 26.3 with the MobileGlues error-filter config, and the in-game menu on a phone.

## Round 5 build (26.3 libc++ fix, OptiFine, modpacks, landscape pixel UI)

* GitHub Release `v1.0.2-round5` (pre-release, id 423515208); the repo is private, so log in to download:
  https://github.com/JoooaoooDVD/Pro/releases/tag/v1.0.2-round5
* File: `CSLauncherPro-1.0.2-round5-debug.apk`, 169,675,705 bytes
* SHA-256: `395d30d67155d2092d4d653a753a412e8df67c52dc8cdf47cab2c526deddc58b` (checked again after downloading it back through the API)
* Source: commit `d8037f7`
* Signed with the shared debug key (cert SHA-256 `0ce5f955…068c66c`), so it installs as an update over Round 3 and Round 4.
* Built outside CI, because GitHub Actions still cannot start jobs (billing). Gates passed:
  * `:core:test` 129/129
  * `:app:testDebugUnitTest` 3/3
  * `checkAndroidApi`
  * `lintDebug` (0 errors)
  * `assembleDebug`
  * `tools/check_bundle_needed.py`: every DT_NEEDED resolves for all 169 shared libraries
  * Paparazzi landscape screenshots
* Not device-verified yet: the 26.3 launch with the libc++ fix, and OptiFine in-game.

## Round 4 build (pointer-tag launch abort, renderer lock-out)

* GitHub Release `v1.0.1-round4` (pre-release); the repo is private, so log in to download:
  https://github.com/JoooaoooDVD/Pro/releases/tag/v1.0.1-round4
* File: `CSLauncherPro-1.0.1-round4-debug.apk`, 168,825,536 bytes
* SHA-256: `9be2031b5f4634ae262a90636e230ca18bb2d90ab4c2896433b3d5868b7b9b11`
* Source: commit `e860680`
* Signed with the shared debug key (`app/debug.keystore`), so it installs as an update over `v1.0.0-round3`.
* Built outside CI, because GitHub Actions is still unable to start jobs (account billing / spending limit; run 40203192844). It was built with the same steps as the workflow's `build` job, using the natives artifacts of CI run 40196553754. Gates passed: `:core:test` 107/107, `RealBundleTest`, `checkRegexIcu`, `checkAndroidApi`, `lintDebug` and `assembleDebug`.

## Round 3 build

* `v1.0.0-round3`, commit `8662fa8`, 168,820,064 bytes, SHA-256 `fa4be06de77eeba12ecaa64257977f1673c25c962a2b7044b6cb3db43c9012f8`. It aborts at launch with "Pointer tag … was truncated" on Android 11+ devices, so use Round 4.

### How it was built

In CI run 40196553754, the `natives` (3 ABIs) and `natives34` (arm64 LWJGL 3.4.3 build, export verification, SDL3 host test, stub-freshness check) jobs passed. The `build` job could not start because of a billing or spending-limit problem on the GitHub account. The APK was then assembled outside CI from those exact CI artifacts, using the same steps as the workflow's `build` job:

* `build.sh package`
* `build_natives.sh runtimes`
* `:core:test` 106/106
* `RealBundleTest` (installs jre8/17/21/25 and checks lwjgl34-android)
* `checkRegexIcu` (0 problems)
* `checkAndroidApi`
* `lintDebug`
* `assembleDebug`
* APK content checks: `lwjgl34-android.zip`, `jre25.tar.xz` and `libcsglfw.so` with 1052 SDL exports on each ABI

Once Actions billing works again, re-run the workflow. It publishes the same APK as the artifact `CSLauncherPro-debug-apk`.

## Previous builds

* Run 40190716929 (commit 8c17944): 150,548,655 bytes, SHA-256 `1723736d9ce19023b82c73d5fcb12341505cdc9cf5cfdcd53cef459e16475fac`. This build crashes on 1.21.x (ICU regex); do not use it.
