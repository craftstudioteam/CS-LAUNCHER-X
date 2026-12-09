# LWJGL and Execute JAR investigation

## Scope and evidence

This is source/metadata analysis, not a physical-device reproduction. The launcher intentionally sets `minecraft.launcher.brand=cslauncherpro`, so a mod mentioning that brand alone is not proof the report came from the Pro app.

- Mojang's 26.2 manifest contains LWJGL 3.4.1 coordinates; 26.3 uses 3.4.3.
- On Android, `LaunchCoordinator` chooses components using only major/minor; `LaunchPlanner` omits Mojang LWJGL and inserts the component's jars. `lwjgl34-android` is 3.4.3. `tools/natives34/build.sh` builds 3.4.3 native bindings and downloads the 3.4.3 modules, so an ordinary 26.2 launch receives 3.4.3, not 3.4.1. The earlier comment that 3.4.3 is a superset does not establish compatibility.
- Sodium's published `sodium-fabric-0.9.0+mc26.2.jar` (Modrinth version 3QgJXuSK) was verified against its published SHA-512 and disassembled: `PreLaunchChecks.isUsingKnownCompatibleLwjglVersion` compares `Version.getVersion().startsWith("3.4.1")`. See https://github.com/CaffeineMC/sodium/issues/2561 and https://github.com/CaffeineMC/sodium/issues/3869. Mods can also affect class loading; an actual run/log is required to confirm which component was loaded on a device.
- This also affects possible combinations such as 1.20.1 (3.3.1 requested, 3.3.3 bundled). A nonblocking launch log warning reports mismatches. It is **not a fix** and does not disable Sodium checks.
- The actual signed-build payload was SHA-256 verified and unpacked: component `lwjgl34-android` is 3.4.3-r2 with 13 Java modules and 8 ARM64 native libraries; all declared file hashes match. `org.lwjgl.Version` in the shipped core jar reports 3.4.3+4 on the host (Fabric may show the 3.4.3-snapshot fallback). The 3.4.3 VMA JNI library is supplied by android-extras. Static export verification checked 5,111 symbols across the 3.4.3 bundle plus the 3.4.3 VMA library, with zero missing; excluded Windows/macOS/FreeBSD, io_uring, and Windows-only methods were not tested. This does not prove end-to-end Android ABI, Vulkan, OpenAL behaviour, GLFW or renderer compatibility.
- The real fix requires a separately built, version-matched Android 3.4.1 Java/native bundle, component selection, native ABI/export verification and end-to-end device testing across GLFW/LTW/MobileGLues/OpenAL/Vulkan. Do not replace only JARs, falsify version metadata, or remove Sodium's check.

## Vulkan

Built-in Minecraft Vulkan already probes actual GPU capabilities and falls back to OpenGL. Vulkan-only mods cannot fall back without being disabled. The planner now blocks an unsupported forced driver rather than knowingly launching a Vulkan-only mod on it. Hardware probe accuracy and actual Minecraft runs still require device testing.

## Execute JAR

MojoLauncher `AWTActivity` uses a Java AWT display and input bridge, reads the manifest entry point and determines minimum Java. CS Launcher X currently has only a headless Java task service. Settings > Storage & Runtimes > Execute a JAR therefore runs **command-line/headless JARs only** and is not equivalent to Mojo's graphical installer feature. GUI/Swing JARs require an AWT display/input backend that is not present.

The picker copies and inspects a bounded file, reads the manifest and main-class bytecode version, selects an Android Java runtime automatically or via user choice, asks for confirmation, runs in the existing separate `:jtask` process, and displays output/exit code. A process is not a sandbox: the JAR has the app's UID and network and data access. External manifest Class-Path entries are not supported. Some installers need different JVMs, UI, dependencies, special flags, or game-directory setup and may fail. Never run untrusted JARs. No physical Android execution is claimed by source/CI tests.
