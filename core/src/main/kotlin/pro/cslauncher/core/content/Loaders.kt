package pro.cslauncher.core.content

import kotlinx.serialization.json.*
import pro.cslauncher.core.install.LauncherDirs
import pro.cslauncher.core.meta.VersionMetadata
import pro.cslauncher.core.net.HttpStatusException
import pro.cslauncher.core.net.HttpTransport
import pro.cslauncher.core.profile.LoaderType
import pro.cslauncher.core.util.*
import java.io.IOException
import java.net.URLEncoder
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.zip.ZipFile

data class LoaderVersion(val version: String, val stable: Boolean, val recommended: Boolean = false) {
    /** What users see: Forge versions are stored as "<mc>-<forge>"; only the Forge part is shown. */
    fun display(mc: String): String = version.removePrefix("$mc-")
}
data class LoaderSupport(val supported: Boolean, val reason: String)

/** A short Java program run on the bundled runtime (Forge/NeoForge installers), outside the game. */
data class JavaTask(
    val javaMajor: Int,
    val classpath: List<String>,
    val mainClass: String,
    val args: List<String>,
    val workDir: String,
    val logFile: String,
    val heapMb: Int = 1024,
)

/** Runs a [JavaTask] to completion and returns its exit code; [onLine] receives its output lines as they appear. */
fun interface JavaTaskRunner { fun run(task: JavaTask, onLine: (String) -> Unit): Int }

class LoaderInstallException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * Installs mod loaders.
 *  - Fabric and Quilt publish launcher-ready profiles (inheritsFrom the vanilla version), so installation is a verified
 *    metadata download; libraries are fetched by the normal installer.
 *  - Forge and NeoForge ship an installer that must run "processors" (deobfuscation, binary patching of the client).
 *    The official installer is downloaded from the project's Maven (SHA-1 checked) and run headless
 *    (`--installClient <launcher root>`) on the bundled Java runtime through a [JavaTaskRunner]; it writes the
 *    version profile and libraries into the standard layout, which the launcher then verifies.
 */
class LoaderInstaller(
    private val http: HttpTransport,
    private val dirs: LauncherDirs,
    private val runner: JavaTaskRunner? = null,
    private val installerUrlFor: (LoaderType, String, String) -> String = { t, mc, v -> installerUrl(t, mc, v) },
) {
    private fun meta(type: LoaderType) = when (type) {
        LoaderType.FABRIC -> "https://meta.fabricmc.net/v2"
        LoaderType.QUILT -> "https://meta.quiltmc.org/v3"
        else -> null
    }

    fun support(type: LoaderType): LoaderSupport = when (type) {
        LoaderType.VANILLA -> LoaderSupport(true, "No loader")
        LoaderType.FABRIC, LoaderType.QUILT -> LoaderSupport(true, "Installed from the official ${type.name.lowercase()} metadata service")
        LoaderType.FORGE, LoaderType.NEOFORGE ->
            if (runner != null) LoaderSupport(true, "Official installer, run on the bundled Java runtime")
            else LoaderSupport(false, "The installer needs a Java task runner on this platform")
    }

    // ------------------------------------------------------------------ which Minecraft versions a loader supports

    /** Minecraft versions this loader has builds for (newest first, as published). */
    fun gameVersions(type: LoaderType): List<String> = when (type) {
        LoaderType.VANILLA -> emptyList()
        LoaderType.FABRIC, LoaderType.QUILT ->
            CsJson.parseToJsonElement(http.getText("${meta(type)}/versions/game")).jsonArray.mapNotNull { it.jsonObject.str("version") }
        LoaderType.FORGE -> forgeMetadata().keys.reversed()
        LoaderType.NEOFORGE -> neoForgeByMinecraft().keys.toList()
    }

    fun versions(type: LoaderType, mcVersion: String): List<LoaderVersion> = when (type) {
        LoaderType.FABRIC, LoaderType.QUILT -> {
            val arr = CsJson.parseToJsonElement(http.getText("${meta(type)}/versions/loader/${URLEncoder.encode(mcVersion, "UTF-8")}")).jsonArray
            arr.mapNotNull { el -> val l = el.jsonObject.obj("loader") ?: return@mapNotNull null
                LoaderVersion(l.str("version") ?: return@mapNotNull null, l.bool("stable") ?: !(l.str("version")!!.contains("beta"))) }
        }
        LoaderType.FORGE -> {
            val recommended = runCatching { CsJson.parseToJsonElement(http.getText(FORGE_PROMOS)).jsonObject.obj("promos")?.str("$mcVersion-recommended") }.getOrNull()
            forgeVersionsFor(forgeMetadata(), mcVersion, recommended)
        }
        LoaderType.NEOFORGE -> neoForgeByMinecraft()[mcVersion].orEmpty()
        LoaderType.VANILLA -> emptyList()
    }

    @Volatile private var forgeCache: Map<String, List<String>>? = null
    private fun forgeMetadata(): Map<String, List<String>> = forgeCache ?: parseForgeMetadata(http.getText(FORGE_METADATA)).also { forgeCache = it }

    @Volatile private var neoCache: Map<String, List<LoaderVersion>>? = null
    private fun neoForgeByMinecraft(): Map<String, List<LoaderVersion>> = neoCache ?: run {
        val modern = parseNeoForgeVersions(http.getText(NEOFORGE_VERSIONS))
        // NeoForge for 1.20.1 was published as net.neoforged:forge "1.20.1-47.1.x".
        val legacy = runCatching { CsJson.parseToJsonElement(http.getText(NEOFORGE_LEGACY_VERSIONS)).jsonObject.arr("versions")
            ?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty() }.getOrDefault(emptyList())
        val m = LinkedHashMap(modern)
        if (legacy.isNotEmpty()) m["1.20.1"] = legacy.reversed().map { LoaderVersion(it, true) }
        m
    }.also { neoCache = it }

    // ------------------------------------------------------------------ install

    /** Writes versions/<id>/<id>.json (and, for Forge/NeoForge, the patched libraries) and returns the new version id. */
    fun install(type: LoaderType, mcVersion: String, loaderVersion: String, progress: (String) -> Unit = {}): String = when (type) {
        LoaderType.FABRIC, LoaderType.QUILT -> installFabricLike(type, mcVersion, loaderVersion)
        LoaderType.FORGE, LoaderType.NEOFORGE -> installWithInstaller(type, mcVersion, loaderVersion, progress)
        LoaderType.VANILLA -> throw IllegalArgumentException("Vanilla has no loader")
    }

    private fun installFabricLike(type: LoaderType, mcVersion: String, loaderVersion: String): String {
        val base = meta(type)!!
        val text = http.getText("$base/versions/loader/${URLEncoder.encode(mcVersion, "UTF-8")}/${URLEncoder.encode(loaderVersion, "UTF-8")}/profile/json")
        val parsed = VersionMetadata.parse(text)  // validates structure before anything is written
        require(parsed.inheritsFrom == mcVersion) { "Loader profile inherits from ${parsed.inheritsFrom}, expected $mcVersion" }
        require(parsed.libraries.all { it.artifact?.url?.startsWith("https://") == true }) { "Loader profile contains non-HTTPS libraries" }
        FsUtil.writeAtomic(dirs.versionJson(parsed.id), text)
        return parsed.id
    }

    private fun installWithInstaller(type: LoaderType, mcVersion: String, loaderVersion: String, progress: (String) -> Unit): String {
        val run = runner ?: throw LoaderInstallException(support(type).reason)
        val url = installerUrlFor(type, mcVersion, loaderVersion)
        val name = loaderName(type)
        progress("Downloading the $name installer")
        val jar = downloadInstaller(url)
        val info = readInstaller(jar)
        require(info.minecraftVersion == null || info.minecraftVersion == mcVersion) { "This $name installer is for Minecraft ${info.minecraftVersion}, not $mcVersion" }
        // The installer refuses to run without a launcher profile file in the target folder.
        val profiles = dirs.root.resolve("launcher_profiles.json")
        if (!Files.isRegularFile(profiles)) FsUtil.writeAtomic(profiles, "{\"profiles\":{}}")
        val javaMajor = javaFor(mcVersion)
        progress("Running the $name installer (Java $javaMajor)")
        val log = dirs.cache.resolve("loaders").resolve("${FsUtil.safeFileName(info.versionId)}-install.log")
        Files.createDirectories(log.parent)
        val code = run.run(JavaTask(javaMajor, listOf(jar.toAbsolutePath().toString()), info.mainClass,
            listOf("--installClient", dirs.root.toAbsolutePath().toString()), dirs.root.toAbsolutePath().toString(), log.toString())) { line ->
            installerStep(line)?.let { progress(it) }
        }
        val json = dirs.versionJson(info.versionId)
        if (code != 0 || !Files.isRegularFile(json)) {
            val tail = runCatching { Files.readAllLines(log).takeLast(12).joinToString("\n") }.getOrDefault("")
            throw LoaderInstallException("The $name installer failed (exit $code)." + if (tail.isNotBlank()) "\n$tail" else "")
        }
        val parsed = VersionMetadata.parse(FsUtil.readText(json))
        require(parsed.inheritsFrom == mcVersion) { "$name profile inherits from ${parsed.inheritsFrom}, expected $mcVersion" }
        provideNamedClientJar(parsed.id, mcVersion)
        return parsed.id
    }

    /**
     * Modern Forge/NeoForge ignore the game jar by the name `<version id>.jar` (their `-DignoreList`). A launcher that put
     * the vanilla `<mc>.jar` on the class path instead makes the module system load Minecraft twice, so the client jar is
     * also provided under the loader version's own name (as the official launcher does).
     */
    fun provideNamedClientJar(versionId: String, mcVersion: String) {
        val src = dirs.versionJar(mcVersion); val dst = dirs.versionJar(versionId)
        if (!Files.isRegularFile(src)) return
        if (Files.isRegularFile(dst) && Files.size(dst) == Files.size(src)) return
        Files.createDirectories(dst.parent)
        val tmp = dst.resolveSibling(dst.fileName.toString() + ".tmp")
        Files.copy(src, tmp, StandardCopyOption.REPLACE_EXISTING)
        Files.move(tmp, dst, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    private fun downloadInstaller(url: String): Path {
        val dir = dirs.cache.resolve("loaders"); Files.createDirectories(dir)
        val file = dir.resolve(FsUtil.safeFileName(url.substringAfterLast('/')))
        val expected = runCatching { http.getText("$url.sha1").trim().take(40).lowercase() }.getOrNull()?.takeIf { it.matches(Regex("[0-9a-f]{40}")) }
        if (Files.isRegularFile(file) && expected != null && sha1(file) == expected) return file
        val tmp = dir.resolve(file.fileName.toString() + ".part")
        http.open(url).use { r ->
            if (r.code !in 200..299) throw HttpStatusException(url, r.code, "installer download failed")
            Files.newOutputStream(tmp).use { out -> r.body.copyTo(out) }
        }
        if (expected != null && sha1(tmp) != expected) { Files.deleteIfExists(tmp); throw LoaderInstallException("Installer checksum mismatch for ${file.fileName}") }
        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING)
        return file
    }

    /** Minecraft's own Java requirement (the installer and its processors run on the same runtime as the game). */
    private fun javaFor(mcVersion: String): Int = runCatching {
        VersionMetadata.parse(FsUtil.readText(dirs.versionJson(mcVersion))).javaMajor
    }.getOrNull()?.takeIf { it > 0 } ?: 17

    companion object {
        const val FORGE_METADATA = "https://files.minecraftforge.net/net/minecraftforge/forge/maven-metadata.json"
        const val FORGE_PROMOS = "https://files.minecraftforge.net/net/minecraftforge/forge/promotions_slim.json"
        const val FORGE_MAVEN = "https://maven.minecraftforge.net/net/minecraftforge/forge"
        const val NEOFORGE_VERSIONS = "https://maven.neoforged.net/api/maven/versions/releases/net/neoforged/neoforge"
        const val NEOFORGE_LEGACY_VERSIONS = "https://maven.neoforged.net/api/maven/versions/releases/net/neoforged/forge"
        const val NEOFORGE_MAVEN = "https://maven.neoforged.net/releases/net/neoforged"
        /** Oldest Minecraft this launcher runs (LWJGL 3); older Forge builds are not offered. */
        const val OLDEST_SUPPORTED = "1.13"

        fun loaderName(t: LoaderType) = when (t) { LoaderType.NEOFORGE -> "NeoForge"; else -> t.name.lowercase().replaceFirstChar(Char::uppercase) }

        /** Modpacks name Forge builds without the Minecraft prefix ("47.4.28"); Forge's Maven uses "1.20.1-47.4.28". */
        /**
         * Forge/NeoForge open an "early loading" window with their own GLFW/OpenGL code before Minecraft starts. On Android
         * the game's surface belongs to the launcher's GLFW layer, so that window is switched off in config/fml.toml
         * (other settings in the file are kept). Returns true when the file was changed.
         */
        fun disableEarlyWindow(gameDir: Path): Boolean {
            val f = gameDir.resolve("config").resolve("fml.toml")
            val text = if (Files.isRegularFile(f)) FsUtil.readText(f) else ""
            val key = Regex("(?m)^\\s*earlyWindowControl\\s*=.*$")
            val updated = when {
                key.containsMatchIn(text) -> key.replace(text, "earlyWindowControl = false")
                text.isBlank() -> "# Written by CS Launcher X: the early loading window cannot draw on Android.\nearlyWindowControl = false\n"
                else -> text.trimEnd() + "\nearlyWindowControl = false\n"
            }
            if (updated == text) return false
            Files.createDirectories(f.parent); FsUtil.writeAtomic(f, updated)
            return true
        }

        fun normalizeVersion(type: LoaderType, mcVersion: String, v: String): String = when {
            type == LoaderType.FORGE && !v.startsWith("$mcVersion-") -> "$mcVersion-$v"
            type == LoaderType.NEOFORGE && mcVersion == "1.20.1" && !v.startsWith("1.20.1-") -> "1.20.1-$v"
            else -> v
        }

        fun installerUrl(type: LoaderType, mcVersion: String, v: String): String = when (type) {
            LoaderType.FORGE -> "$FORGE_MAVEN/$v/forge-$v-installer.jar"
            LoaderType.NEOFORGE ->
                if (v.startsWith("$mcVersion-")) "$NEOFORGE_MAVEN/forge/$v/forge-$v-installer.jar"      // 1.20.1 builds
                else "$NEOFORGE_MAVEN/neoforge/$v/neoforge-$v-installer.jar"
            else -> throw IllegalArgumentException("$type has no installer")
        }

        /** maven-metadata.json: { "<mc>": ["<mc>-<forge>", …oldest→newest] }, keys oldest→newest. Pre-1.13 entries dropped. */
        fun parseForgeMetadata(json: String): Map<String, List<String>> {
            val o = CsJson.parseToJsonElement(json).jsonObject
            val out = LinkedHashMap<String, List<String>>()
            for ((mc, arr) in o) {
                if (!atLeast(mc, OLDEST_SUPPORTED)) continue
                out[mc] = arr.jsonArray.mapNotNull { it.jsonPrimitive.contentOrNull }
            }
            return out
        }

        fun forgeVersionsFor(meta: Map<String, List<String>>, mc: String, recommended: String?): List<LoaderVersion> =
            meta[mc].orEmpty().reversed().map { v -> val forge = v.removePrefix("$mc-").substringBefore("-")
                LoaderVersion(v, stable = true, recommended = recommended != null && forge == recommended) }

        /**
         * NeoForge versions encode the Minecraft version: 20.4.x → 1.20.4, 21.0.x → 1.21, 21.1.x → 1.21.1; from 2026 on
         * 26.1.0.x → 26.1, 26.1.1.x → 26.1.1. Returns Minecraft version → builds (newest first), newest Minecraft first.
         */
        fun parseNeoForgeVersions(json: String): Map<String, List<LoaderVersion>> {
            val vs = CsJson.parseToJsonElement(json).jsonObject.arr("versions")?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
            val grouped = LinkedHashMap<String, MutableList<LoaderVersion>>()
            for (v in vs) {
                val mc = neoForgeMinecraft(v) ?: continue
                grouped.getOrPut(mc) { mutableListOf() } += LoaderVersion(v, stable = !v.contains("beta") && !v.contains("alpha"))
            }
            return grouped.entries.reversed().associate { (k, l) -> k to l.reversed() }
        }

        fun neoForgeMinecraft(v: String): String? {
            val parts = v.substringBefore('-').split('.')
            val major = parts.getOrNull(0)?.toIntOrNull() ?: return null
            val minor = parts.getOrNull(1)?.toIntOrNull() ?: return null
            return when {
                major in 20..25 -> if (minor == 0) "1.$major" else "1.$major.$minor"
                major >= 26 -> { val patch = parts.getOrNull(2)?.toIntOrNull() ?: return null; if (patch == 0) "$major.$minor" else "$major.$minor.$patch" }
                else -> null
            }
        }

        /** Numeric release comparison ("1.20.1" ≥ "1.13"); snapshot-like ids are treated as not comparable (false). */
        fun atLeast(v: String, min: String): Boolean {
            val a = v.split('.').map { it.toIntOrNull() ?: return false }
            val b = min.split('.').map { it.toInt() }
            for (i in 0 until maxOf(a.size, b.size)) { val x = a.getOrElse(i) { 0 }; val y = b.getOrElse(i) { 0 }; if (x != y) return x > y }
            return true
        }

        data class InstallerInfo(val versionId: String, val minecraftVersion: String?, val mainClass: String)

        /** Reads the version id, target Minecraft version and entry point from a Forge/NeoForge installer jar. */
        fun readInstaller(jar: Path): InstallerInfo = ZipFile(jar.toFile()).use { z ->
            val profile = z.getEntry("install_profile.json")?.let { e -> z.getInputStream(e).use { it.readBytes().decodeToString() } }
                ?: throw LoaderInstallException("Not a Forge/NeoForge installer (no install_profile.json)")
            val o = CsJson.parseToJsonElement(profile).jsonObject
            if (o["versionInfo"] != null) throw LoaderInstallException("This is a legacy installer for Minecraft before 1.13, which this launcher does not run")
            val id = o.str("version") ?: throw LoaderInstallException("install_profile.json has no version")
            val mc = o.str("minecraft")
            val main = z.getEntry("META-INF/MANIFEST.MF")?.let { e -> z.getInputStream(e).use { it.readBytes().decodeToString() } }
                ?.lineSequence()?.firstOrNull { it.startsWith("Main-Class:") }?.substringAfter(':')?.trim()
                ?: "net.minecraftforge.installer.SimpleInstaller"
            InstallerInfo(LauncherDirs.checkId(id), mc, main)
        }

        /** Short progress text from an installer output line (processor names, downloads), or null to keep the last one. */
        fun installerStep(line: String): String? {
            val l = line.trim()
            return when {
                // Real installer output: "  MainClass: net.minecraftforge.binarypatcher.ConsoleTool" and "Task: DOWNLOAD_MOJMAPS".
                l.startsWith("MainClass:") -> "Patching: " + l.substringAfter(':').trim().split('.').let { if (it.size > 1) it[it.size - 2] else it.last() }.take(48)
                l.startsWith("Task:") -> "Patching: " + l.substringAfter(':').trim().lowercase().replace('_', ' ').take(48)
                l.startsWith("Downloading") && '/' in l -> "Downloading " + l.substringAfterLast('/').take(48)
                l.startsWith("Downloading") -> l.take(48)
                l.startsWith("Considering library") -> "Checking libraries"
                l.startsWith("Extracting") -> "Extracting files"
                l.startsWith("Building Processors") -> "Preparing the patcher"
                l.startsWith("Injecting profile") -> "Writing the profile"
                l.contains("Successfully installed") -> "Installed"
                else -> null
            }
        }

        private fun sha1(p: Path): String {
            val md = MessageDigest.getInstance("SHA-1")
            Files.newInputStream(p).use { ins -> val buf = ByteArray(65536); while (true) { val n = ins.read(buf); if (n < 0) break; md.update(buf, 0, n) } }
            return md.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
