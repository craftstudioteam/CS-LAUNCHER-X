package pro.cslauncher.core.launch

import kotlinx.serialization.Serializable
import pro.cslauncher.core.account.LaunchSession
import pro.cslauncher.core.component.InstalledComponent
import pro.cslauncher.core.component.LwjglCompat
import pro.cslauncher.core.install.*
import pro.cslauncher.core.meta.LaunchFeatures
import pro.cslauncher.core.platform.PlatformInfo
import pro.cslauncher.core.profile.JvmArgs
import pro.cslauncher.core.profile.Profile
import pro.cslauncher.core.renderer.GraphicsDecision
import pro.cslauncher.core.renderer.RendererConfig
import pro.cslauncher.core.renderer.VulkanReport
import pro.cslauncher.core.renderer.VulkanUse
import pro.cslauncher.core.runtime.JavaRuntime
import pro.cslauncher.core.util.Redactor
import java.io.File
import java.nio.file.Files
import java.nio.file.Path

/**
 * Immutable, serialisable launch configuration. Created once per launch; profile edits during startup do not
 * affect it. The access token is NOT stored: [TOKEN_PLACEHOLDER] is substituted in memory via [withSecret].
 */
@Serializable
data class LaunchPlan(
    val planVersion: Int = 1,
    val profileId: String,
    val profileName: String,
    val versionId: String,
    val mainClass: String,
    val javaHome: String,
    val javaMajor: Int,
    val javaExecutable: String,
    val libjvm: String?,
    val classpath: List<String>,
    val nativeDirs: List<String>,
    val jvmArgs: List<String>,
    val gameArgs: List<String>,
    val workingDir: String,
    val env: Map<String, String>,
    val rendererId: String,
    val rendererContext: String,
    val rendererLibraries: Map<String, String>,
    val controlLayoutId: String,
    val sessionDir: String,
    val logFile: String,
    val width: Int,
    val height: Int,
    /** Android: file names of mods that render through Vulkan (VulkanMod…); empty for OpenGL. */
    val vulkanMods: List<String> = emptyList(),
    /** Android: the game renders with Vulkan (Minecraft 26.2+'s renderer or a Vulkan mod). */
    val vulkan: Boolean = false,
    /** Android: Vulkan driver when [vulkan]: "system" or "turnip". */
    val vulkanDriver: String? = null,
    /** What Discord Rich Presence shows for this run (profile, version, loader, public icon). */
    val presence: pro.cslauncher.core.presence.PresenceInfo? = null,
    val createdAtMs: Long = System.currentTimeMillis(),
) {
    companion object { const val TOKEN_PLACEHOLDER = "@@CS_ACCESS_TOKEN@@" }
    fun withSecret(accessToken: String) = copy(gameArgs = gameArgs.map { it.replace(TOKEN_PLACEHOLDER, accessToken) })
    /** Puts the local skin server's address (known only once it listens, in the game process) into the JVM arguments. */
    fun withSkinServer(address: String) = copy(jvmArgs = jvmArgs.map { it.replace(pro.cslauncher.core.account.LocalSkinLaunch.ADDRESS_PLACEHOLDER, address) })
    /** JVM arguments still waiting for a skin server address (the agent must not start with a placeholder URL). */
    val needsSkinServer get() = jvmArgs.any { pro.cslauncher.core.account.LocalSkinLaunch.ADDRESS_PLACEHOLDER in it }
    fun withoutSkinServer() = copy(jvmArgs = jvmArgs.filterNot { pro.cslauncher.core.account.LocalSkinLaunch.ADDRESS_PLACEHOLDER in it || it == "-Dauthlibinjector.noShowServerName" })
    fun redactedCommandLine(): String = (listOf(javaExecutable) + Redactor.redactArgs(jvmArgs) + mainClass + Redactor.redactArgs(gameArgs)).joinToString(" ")
}

data class LaunchInput(
    val profile: Profile,
    val resolved: ResolvedVersion,
    val runtime: JavaRuntime,
    val session: LaunchSession,
    val renderer: RendererConfig,
    val memoryMb: Int,
    val width: Int,
    val height: Int,
    val sessionDir: Path,
    val lwjglComponent: InstalledComponent? = null, // Android: LWJGL jars + natives built for bionic
    val glfwShim: Path? = null,                     // Android: libcsglfw.so from the APK
    val launcherVersion: String = "1.0.0",
    val extras: InstalledComponent? = null,         // Android: android-extras (JNA dispatch, LWJGL VMA builds)
    val shadercLibrary: Path? = null,               // Android: libshaderc.so from the LWJGL 3.4 component
    val graphics: GraphicsDecision? = null,         // Android: OpenGL or Vulkan, and which Vulkan driver
    val turnipDir: Path? = null,                    // Android: directory of the bundled Turnip driver
    val tunedJvm: Boolean = false,                  // mobile-tuned G1 flags (GameTuning.jvmFlags)
)

class LaunchPlanException(message: String) : Exception(message)

class LaunchPlanner(private val dirs: LauncherDirs, private val platform: PlatformInfo) {

    fun plan(input: LaunchInput): LaunchPlan {
        val rv = input.resolved; val meta = rv.meta; val p = input.profile
        val gameDir = p.gameDir(dirs)
        val nativesDir: Path = if (platform.isAndroid) input.lwjglComponent?.libDir ?: throw LaunchPlanException("LWJGL Android component is not installed")
                               else dirs.nativesDir(meta.id)

        // Vulkan renderer mods bring their own LWJGL Vulkan modules (see VulkanMods).
        val vk = if (platform.isAndroid) VulkanMods.scan(gameDir.resolve("mods")) else VulkanModScan.NONE
        val fabric = p.loader?.type == pro.cslauncher.core.profile.LoaderType.FABRIC || meta.mainClass.startsWith("net.fabricmc.loader.")
        val fabricLwjglOverrides = FabricLwjglOverrides.create(vk, input.lwjglComponent, fabric, input.sessionDir)
        // Minecraft 26.2+ rendering with its own Vulkan backend (VMA from the launcher's LWJGL component version).
        val g = input.graphics
        val vanillaVulkan = platform.isAndroid && vk.mods.isEmpty() && g?.use == VulkanUse.MINECRAFT && g.vulkan
        val vanillaVma: Path? = if (!vanillaVulkan) null else {
            val ver = input.lwjglComponent?.lwjglVersion ?: throw LaunchPlanException("LWJGL Android component is not installed")
            val extras = input.extras ?: throw LaunchPlanException("Minecraft's Vulkan renderer needs the Android extras component. " +
                "Reinstall or update CS Launcher X so its bundled components are installed again.")
            val dir = AndroidExtras.vmaRoot(extras).resolve(ver)
            if (!Files.isRegularFile(dir.resolve("liblwjgl_vma.so"))) throw LaunchPlanException("No Android build of LWJGL Vulkan Memory Allocator $ver is installed " +
                "(have ${AndroidExtras.vmaVersions(extras).joinToString().ifEmpty { "none" }}). Set Graphics API to OpenGL, or update CS Launcher X.")
            dir
        }
        val vmaDir: Path? = vanillaVma ?: vk.modules["lwjgl-vma"]?.let { bundledVer ->
            val ver = if (fabricLwjglOverrides.isNotEmpty()) input.lwjglComponent!!.lwjglVersion!! else bundledVer
            val extras = input.extras ?: throw LaunchPlanException("${vk.mods.joinToString()} renders with Vulkan, which needs the Android extras component. " +
                "Reinstall or update CS Launcher X so its bundled components are installed again.")
            val dir = AndroidExtras.vmaRoot(extras).resolve(ver)
            if (!Files.isRegularFile(dir.resolve("liblwjgl_vma.so"))) throw LaunchPlanException("${vk.mods.joinToString()} bundles LWJGL Vulkan Memory Allocator $ver. " +
                "CS Launcher X has Android builds for LWJGL ${AndroidExtras.vmaVersions(extras).joinToString().ifEmpty { "(none)" }}: " +
                "install a release of the mod made for this Minecraft version, or remove it to play with OpenGL.")
            dir
        }

        // ---- classpath: metadata order, Android LWJGL substitution, client jar last ----
        val cp = LinkedHashMap<String, Path>()
        val lwjglJars = input.lwjglComponent?.jars().orEmpty().filter { VulkanMods.moduleOf(it.fileName.toString()) !in vk.modules.keys }
        for (rl in rv.libraries.filter { it.onClasspath }) {
            val c = rl.library.coordinate
            if (platform.isAndroid && c.group == "org.lwjgl") continue
            cp.putIfAbsent(c.versionlessKey, rl.file)
        }
        if (platform.isAndroid) lwjglJars.forEach { cp.putIfAbsent("component:" + it.fileName, it) }
        // Forge/NeoForge expect the game jar under the loader version's own name (their -DignoreList skips "<id>.jar");
        // the loader installer provides that copy. Everything else uses the jar of the version that ships one.
        cp["client"] = dirs.versionJar(meta.id).takeIf { meta.id != rv.jarVersionId && Files.isRegularFile(it) } ?: dirs.versionJar(rv.jarVersionId)
        val classpath = cp.values.map { it.toAbsolutePath().toString() }

        val features = LaunchFeatures(hasCustomResolution = input.width > 0 && input.height > 0)
        val assetIndexId = meta.assetIndex?.id ?: meta.assets ?: "legacy"
        val legacyAssets = dirs.assets.resolve("virtual").resolve(assetIndexId)
        val values = mapOf(
            "auth_player_name" to input.session.username,
            "auth_uuid" to input.session.uuid,
            "auth_access_token" to (if (input.session.isOffline) input.session.accessToken else LaunchPlan.TOKEN_PLACEHOLDER),
            "auth_session" to (if (input.session.isOffline) input.session.accessToken else "token:${LaunchPlan.TOKEN_PLACEHOLDER}:${input.session.uuid}"),
            "auth_xuid" to input.session.xuid,
            "clientid" to input.session.clientId,
            "user_type" to input.session.userType,
            "user_properties" to "{}",
            "version_name" to meta.id,
            "version_type" to meta.type.id.replace("modded", "release"),
            "game_directory" to gameDir.toAbsolutePath().toString(),
            "assets_root" to dirs.assets.toAbsolutePath().toString(),
            "game_assets" to (if (Files.isDirectory(legacyAssets)) legacyAssets else dirs.assets).toAbsolutePath().toString(),
            "assets_index_name" to assetIndexId,
            "resolution_width" to input.width.toString(),
            "resolution_height" to input.height.toString(),
            "natives_directory" to nativesDir.toAbsolutePath().toString(),
            "launcher_name" to "CS Launcher X",
            "launcher_version" to input.launcherVersion,
            "classpath" to classpath.joinToString(File.pathSeparator),
            "classpath_separator" to File.pathSeparator,
            "library_directory" to dirs.libraries.toAbsolutePath().toString(),
            "path" to (meta.logging?.let { dirs.logConfigs.resolve(it.fileId).toAbsolutePath().toString() } ?: ""),
        )
        val unresolved = linkedSetOf<String>()
        fun sub(s: String) = ArgumentBuilder.substitute(s, values, unresolved)

        // ---- JVM arguments ----
        val jvm = mutableListOf<String>()
        jvm += "-Xms${minOf(512, input.memoryMb)}m"; jvm += "-Xmx${input.memoryMb}m"
        if (meta.jvmArguments.isNotEmpty()) jvm += ArgumentBuilder.expand(meta.jvmArguments, platform, features).map(::sub)
        else { jvm += "-Djava.library.path=${values["natives_directory"]}"; jvm += "-cp"; jvm += values.getValue("classpath") }
        meta.logging?.let { lg -> if (Files.isRegularFile(dirs.logConfigs.resolve(lg.fileId))) jvm += sub(lg.argument) }
        jvm += "-Dminecraft.launcher.brand=CS Launcher X"
        jvm += "-Dminecraft.launcher.version=${input.launcherVersion}"
        jvm += "-Dlog4j2.formatMsgNoLookups=true"
        jvm += "-Djava.io.tmpdir=${input.sessionDir.resolve("tmp").toAbsolutePath()}"
        if (jvm.none { it.startsWith("-Dfile.encoding") }) jvm += "-Dfile.encoding=UTF-8"
        val nativeDirs = listOfNotNull(vmaDir, nativesDir).map { it.toAbsolutePath().toString() }
        if (platform.isAndroid) {
            // LWJGL splits this on the path separator; the mod's VMA build comes first.
            jvm += "-Dorg.lwjgl.librarypath=${nativeDirs.joinToString(File.pathSeparator)}"
            jnaOptions(input, rv).forEach { jvm += it }
            val shim = input.glfwShim ?: throw LaunchPlanException("GLFW integration library missing from the APK")
            jvm += "-Dorg.lwjgl.glfw.libname=${shim.toAbsolutePath()}"
            jvm += "-Dorg.lwjgl.util.NoChecks=true"
            jvm += "-Djava.awt.headless=true"
            // Child processes (OSHI, mods running commands): the default POSIX_SPAWN goes through the JRE's jspawnhelper
            // executable, which Android's linker cannot start ("libc++_shared.so" not found). FORK execs directly
            // (supported by Java 8 to 25 on Linux).
            jvm += "-Djdk.lang.Process.launchMechanism=FORK"
            val lw = input.lwjglComponent?.lwjglVersion
            if (lw != null && LwjglCompat.majorMinor(lw) >= LwjglCompat.majorMinor(LwjglCompat.SDL_BRIDGE_MIN)) {
                // LWJGL 3.4 (Minecraft 26.x). SDL3 calls go to the launcher's bridge inside libcsglfw.so; the shader
                // toolchain the 26.3 OpenGL backend uses (GLSL -> shaderc -> SPIR-V -> SPIRV-Cross -> GLSL) comes from
                // the component. Vulkan is not offered (the bridge renders through EGL): pointing LWJGL at a library
                // that does not exist makes VK.create() fail, which Minecraft handles by staying on OpenGL.
                jvm += "-Dorg.lwjgl.sdl.libname=${shim.toAbsolutePath()}"
                jvm += "-Dorg.lwjgl.shaderc.libname=${nativesDir.resolve("libshaderc.so").toAbsolutePath()}"
                jvm += "-Dorg.lwjgl.spvc.libname=${nativesDir.resolve("libspirv-cross.so").toAbsolutePath()}"
                if (!vk.usesVulkan && !vanillaVulkan) jvm += "-Dorg.lwjgl.vulkan.libname=${nativesDir.resolve("vulkan-not-available.so").toAbsolutePath()}"
            }
            if (vk.usesVulkan || vanillaVulkan) {
                // libcsvulkan.so (next to libcsglfw.so in the APK) forwards to the Vulkan loader (system driver, or the
                // bundled Turnip driver: CS_VK_DRIVER) and presents the swapchain unrotated; the window surface comes
                // from libcsglfw.so (glfwCreateWindowSurface / SDL_Vulkan_CreateSurface) through the same loader.
                jvm += "-Dorg.lwjgl.vulkan.libname=${shim.resolveSibling("libcsvulkan.so").toAbsolutePath()}"
                if ("lwjgl-shaderc" in vk.modules && jvm.none { it.startsWith("-Dorg.lwjgl.shaderc.libname=") }) {
                    val sc = input.shadercLibrary?.takeIf { Files.isRegularFile(it) } ?: throw LaunchPlanException("${vk.mods.joinToString()} compiles shaders with shaderc, " +
                        "which comes with the LWJGL 3.4 Android component. Reinstall or update CS Launcher X so its bundled components are installed again.")
                    jvm += "-Dorg.lwjgl.shaderc.libname=${sc.toAbsolutePath()}"
                }
            }
        }
        input.renderer.jvmProps.forEach { (k, v) -> jvm += "-D$k=$v" }
        val userJvm = JvmArgs.tokenize(p.jvmArgs)
        val errors = JvmArgs.validate(userJvm).filter { it.severity == JvmArgs.Severity.ERROR }
        if (errors.isNotEmpty()) throw LaunchPlanException("Invalid JVM arguments: " + errors.joinToString { "${it.arg} (${it.message})" })
        if (input.tunedJvm) jvm += pro.cslauncher.core.perf.GameTuning.jvmFlags(input.memoryMb, userJvm)
        if (fabricLwjglOverrides.isEmpty()) jvm += userJvm else {
            // Preserve any user-provided extra mods instead of silently overriding their setting.
            val prefix = "-Dfabric.addMods="
            val existing = userJvm.filter { it.startsWith(prefix) }.lastOrNull()?.removePrefix(prefix)
            jvm += userJvm.filterNot { it.startsWith(prefix) }
            jvm += prefix + (listOfNotNull(existing?.takeIf { it.isNotBlank() }) + fabricLwjglOverrides.map { it.toString() }).joinToString(File.pathSeparator)
        }

        // ---- game arguments ----
        val game = mutableListOf<String>()
        game += if (meta.usesModernArguments && meta.gameArguments.isNotEmpty()) ArgumentBuilder.expand(meta.gameArguments, platform, features).map(::sub)
                else ArgumentBuilder.legacy(meta.legacyArguments ?: throw LaunchPlanException("Version ${meta.id} defines no game arguments")).map(::sub)
        if (features.hasCustomResolution && meta.gameArguments.isEmpty()) game += listOf("--width", input.width.toString(), "--height", input.height.toString())
        if (p.fullscreen && "--fullscreen" !in game) game += "--fullscreen"
        game += JvmArgs.tokenize(p.gameArgs)
        // 26.2+: the launch argument overrides the in-game "Graphics API" option (and its crash-recovery switch).
        if (platform.isAndroid && g?.use == VulkanUse.MINECRAFT && vk.mods.isEmpty() && game.none { it == "--graphicsBackend" })
            game += listOf("--graphicsBackend", if (vanillaVulkan) "vulkan" else "opengl")

        if (unresolved.isNotEmpty()) throw LaunchPlanException("Unresolved launch placeholders: ${unresolved.joinToString()}")

        val env = LinkedHashMap<String, String>()
        env.putAll(input.renderer.env.filterValues { it.isNotEmpty() })
        env.putAll(p.env)
        val usesVulkan = platform.isAndroid && (vk.usesVulkan || vanillaVulkan)
        val vulkanDriver = if (!usesVulkan) null else (g?.driver ?: VulkanReport.SYSTEM)
        if (vulkanDriver == VulkanReport.TURNIP) {
            val dir = input.turnipDir ?: throw LaunchPlanException("The Mesa Turnip driver is not installed. Choose the system Vulkan driver, or reinstall CS Launcher X.")
            env["CS_VK_DRIVER"] = "turnip"; env["CS_TURNIP_DIR"] = dir.toAbsolutePath().toString()
        }
        val logFile = input.sessionDir.resolve("game-output.log")
        return LaunchPlan(
            profileId = p.id, profileName = p.name, versionId = meta.id, mainClass = meta.mainClass,
            javaHome = input.runtime.home.toAbsolutePath().toString(), javaMajor = input.runtime.major,
            javaExecutable = input.runtime.javaExecutable.toAbsolutePath().toString(), libjvm = input.runtime.libjvm()?.toAbsolutePath()?.toString(),
            classpath = classpath, nativeDirs = nativeDirs, jvmArgs = jvm, gameArgs = game,
            workingDir = gameDir.toAbsolutePath().toString(), env = env,
            rendererId = input.renderer.rendererId, rendererContext = input.renderer.contextKind.name,
            rendererLibraries = listOfNotNull(input.renderer.glLibrary?.let { "gl" to it }, input.renderer.eglLibrary?.let { "egl" to it },
                input.renderer.osmesaLibrary?.let { "osmesa" to it }).associate { it.first to it.second.toAbsolutePath().toString() },
            controlLayoutId = p.controlLayoutId, sessionDir = input.sessionDir.toAbsolutePath().toString(), logFile = logFile.toAbsolutePath().toString(),
            width = input.width, height = input.height, vulkanMods = if (vk.usesVulkan) vk.mods else emptyList(),
            vulkan = usesVulkan, vulkanDriver = vulkanDriver, presence = pro.cslauncher.core.presence.PresenceInfo.of(p),
        )
    }

    /**
     * JNA on Android: point it at the bundled bionic `libjnidispatch.so` matching the game's JNA and forbid extracting
     * the glibc build from the jar (that one fails with `library "libc.so.6" not found`). OSHI must not use libudev.
     */
    private fun jnaOptions(input: LaunchInput, rv: ResolvedVersion): List<String> {
        val o = mutableListOf("-Doshi.os.linux.allowudev=false")
        val jar = rv.libraries.firstOrNull { it.library.coordinate.group == "net.java.dev.jna" && it.library.coordinate.artifact == "jna" }?.file
            ?.takeIf { Files.isRegularFile(it) } ?: return o
        val expected = JnaNatives.expectedNativeVersion(jar) ?: return o
        val dir = JnaNatives.select(input.extras, expected) ?: return o
        o += "-Djna.boot.library.path=${dir.toAbsolutePath()}"
        o += "-Djna.noclasspath=true"
        return o
    }
}
