package pro.cslauncher.core.profile

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import pro.cslauncher.core.install.LauncherDirs
import pro.cslauncher.core.util.*
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.UUID

@Serializable enum class LoaderType { VANILLA, FABRIC, QUILT, FORGE, NEOFORGE }
@Serializable data class LoaderSpec(val type: LoaderType, val version: String)
@Serializable enum class GameDirMode { SHARED, ISOLATED, CUSTOM }
@Serializable enum class RunOutcome { SUCCESS, CRASHED, FAILED_TO_START, KILLED }
@Serializable data class RunStatus(val outcome: RunOutcome, val atMs: Long, val stage: String? = null, val exitCode: Int? = null, val summary: String? = null)
/** Remembers a working renderer for a specific configuration fingerprint (version + components + device). */
@Serializable data class RendererMemo(val rendererId: String, val fingerprint: String, val atMs: Long)

@Serializable
data class Profile(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val versionId: String,                       // base Minecraft version
    val loader: LoaderSpec? = null,
    val launchVersionId: String? = null,         // installed loader version id (inheritsFrom base)
    val runtimeId: String? = null,               // null = automatic
    val rendererId: String = "auto",
    val rendererOptions: Map<String, String> = emptyMap(),
    /** "auto" | "opengl" | "vulkan" (Minecraft 26.2+'s own Vulkan renderer; Vulkan mods always use Vulkan). */
    val graphicsApi: String = "auto",
    /** Vulkan driver: "auto" | "system" (vendor driver) | "turnip" (bundled Mesa Turnip, Adreno GPUs). */
    val vulkanDriver: String = "auto",
    val memoryMb: Int? = null,                   // null = recommended
    val jvmArgs: String = "",
    val gameArgs: String = "",
    val gameDirMode: GameDirMode = GameDirMode.ISOLATED,
    val customGameDir: String? = null,
    val controlLayoutId: String = "default-touch",
    val renderScale: Float = 1.0f,
    val resolutionWidth: Int? = null,
    val resolutionHeight: Int? = null,
    val fullscreen: Boolean = false,
    val env: Map<String, String> = emptyMap(),
    val iconKey: String = "grass",
    /** Custom icon picture (file name inside the profile's media folder); overrides [iconKey] when present. */
    val iconImage: String? = null,
    /** Background picture or animation (PNG, JPEG, WebP, GIF, HEIF/AVIF…; file name inside the media folder). */
    val backgroundImage: String? = null,
    /** Modrinth project a modpack instance was installed from (used to fetch its icon later, e.g. after an update). */
    val modrinthProjectId: String? = null,
    /** Public https URL of the instance's icon (the modpack's Modrinth icon); shown in Discord Rich Presence. */
    val iconUrl: String? = null,
    val installationState: String = "existing",
    val installationError: String? = null,

    val createdAtMs: Long = System.currentTimeMillis(),
    val lastPlayedAtMs: Long? = null,
    val lastRun: RunStatus? = null,
    val rendererMemo: RendererMemo? = null,
    /** null = Minecraft Java Edition (JVM pipeline); "horizon" = the native CS Engine (see core/engine/CsEngine.kt). */
    val engine: String? = null,
    /** CS Engine renderer: null = engine default, else "vulkan-compatibility" | "vulkan" | "opengl". */
    val engineRenderer: String? = null,
    /** CS Engine resolution scale in percent (25–100). */
    val engineRenderScale: Int = 100,
    /**
     * Name of the isolated instance folder under `instances/` (the instance's name, e.g. "Survival 1.21"). Managed by
     * [ProfileStore] only; null = the old id-named folder, until the store renames it.
     */
    val folder: String? = null,
) {
    val effectiveVersionId get() = launchVersionId ?: versionId
    /** True for a CS Engine profile: never installed or launched through the Java pipeline. */
    val isCsEngine: Boolean get() = engine == pro.cslauncher.core.engine.CsEngineSpec.ENGINE_ID
    val isStarlingEngine: Boolean get() = engine == pro.cslauncher.core.engine.StarlingProfileSpec.ENGINE_ID
    /** Unknown native identifiers are not Java and must never fall back to its launch pipeline. */
    val isNativeEngine: Boolean get() = engine != null

    fun gameDir(dirs: LauncherDirs): Path = when (gameDirMode) {
        GameDirMode.SHARED -> dirs.sharedGameDir
        // The store's current folder wins over this copy's (an older copy may predate a rename).
        GameDirMode.ISOLATED -> dirs.instances.resolve((InstanceFolders.live(dirs, id) ?: folder)?.let { InstanceFolders.check(it) } ?: LauncherDirs.checkId(id))
        GameDirMode.CUSTOM -> Paths.get(customGameDir ?: error("Custom game directory not set"))
    }
}

/** Folder names for isolated instances: the instance name, made safe for every file system and file manager. */
object InstanceFolders {
    /** Current folder of every instance this process has seen, per instances root (filled by [ProfileStore] on load/save). */
    private val known = java.util.concurrent.ConcurrentHashMap<String, String>()
    private fun key(dirs: LauncherDirs, id: String) = dirs.instances.toAbsolutePath().normalize().toString() + "\u0000" + id
    internal fun live(dirs: LauncherDirs, id: String): String? = known[key(dirs, id)]
    internal fun remember(dirs: LauncherDirs, profiles: List<Profile>) {
        for (p in profiles) { val k = key(dirs, p.id); if (p.folder != null) known[k] = p.folder else known.remove(k) }
    }
    private val BAD = Regex("[\\\\/:*?\"<>|\\u0000-\\u001F\\u007F]")
    private val NUMBERED = Regex("^(.*) \\((\\d+)\\)$")

    /** "My: World?" → "My_ World_"; never empty, no leading/trailing dots or spaces, at most 64 characters. */
    fun sanitize(name: String): String {
        val s = name.replace(BAD, "_").replace(Regex("\\s+"), " ").trim().trim('.', ' ').take(64).trim().trim('.', ' ')
        return when {
            s.isEmpty() || s == "." || s == ".." -> "Instance"
            s.uppercase().substringBefore('.') in RESERVED -> "${s}_"
            else -> s
        }
    }

    fun check(folder: String): String {
        require(folder.isNotBlank() && folder.length <= 80 && folder != "." && folder != ".." && !BAD.containsMatchIn(folder) && folder.trim() == folder) { "Invalid instance folder '$folder'" }
        return folder
    }

    /** True when [folder] already is [base] or a numbered variant of it ("base (2)"). */
    fun fits(folder: String, base: String): Boolean = folder.equals(base, ignoreCase = true) || NUMBERED.matchEntire(folder)?.groupValues?.get(1).equals(base, ignoreCase = true)

    fun numbered(base: String, n: Int) = if (n <= 1) base else "$base ($n)"

    private val RESERVED = setOf("CON", "PRN", "AUX", "NUL") + (1..9).flatMap { listOf("COM$it", "LPT$it") }
}

data class ValidationProblem(val field: String, val message: String)

object ProfileValidator {
    private val ENV_KEY = Regex("^[A-Za-z_][A-Za-z0-9_]{0,63}$")
    fun validate(p: Profile): List<ValidationProblem> {
        val out = mutableListOf<ValidationProblem>()
        runCatching { LauncherDirs.checkId(p.id) }.onFailure { out += ValidationProblem("id", "Invalid profile identifier") }
        if (p.name.isBlank()) out += ValidationProblem("name", "Profile name cannot be empty")
        if (p.name.length > 64) out += ValidationProblem("name", "Profile name is longer than 64 characters")
        runCatching { LauncherDirs.checkId(p.versionId) }.onFailure { out += ValidationProblem("versionId", "Invalid version id") }
        p.memoryMb?.let { if (it < 512) out += ValidationProblem("memoryMb", "At least 512 MB is required") }
        if (p.gameDirMode == GameDirMode.CUSTOM && p.customGameDir.isNullOrBlank()) out += ValidationProblem("customGameDir", "Choose a game directory")
        if ((p.resolutionWidth == null) != (p.resolutionHeight == null)) out += ValidationProblem("resolution", "Both resolution dimensions are required")
        if (p.resolutionWidth != null && p.resolutionWidth !in 320..7680) out += ValidationProblem("resolution", "Width must be 320–7680")
        if (p.resolutionHeight != null && p.resolutionHeight !in 240..4320) out += ValidationProblem("resolution", "Height must be 240–4320")
        if (p.renderScale !in 0.25f..1.0f) out += ValidationProblem("renderScale", "Render scale must be between 25% and 100%")
        if (p.graphicsApi !in pro.cslauncher.core.renderer.GraphicsApi.ALL) out += ValidationProblem("graphicsApi", "Unknown graphics API '${p.graphicsApi}'")
        if (p.vulkanDriver !in pro.cslauncher.core.renderer.VulkanDriverChoice.ALL) out += ValidationProblem("vulkanDriver", "Unknown Vulkan driver '${p.vulkanDriver}'")
        p.env.keys.filterNot { ENV_KEY.matches(it) }.forEach { out += ValidationProblem("env", "Invalid environment variable name '$it'") }
        if (p.isCsEngine) {
            if (p.engineRenderScale !in 25..100) out += ValidationProblem("engineRenderScale", "Resolution scale must be between 25% and 100%")
            if (p.engineRenderer != null && p.engineRenderer !in pro.cslauncher.core.engine.CsEngineSpec.RENDERERS) out += ValidationProblem("engineRenderer", "Unknown CS Engine renderer '${p.engineRenderer}'")
            if (p.gameDirMode != GameDirMode.ISOLATED) out += ValidationProblem("gameDirMode", "CS Engine profiles keep their own folder")
        }
        if (p.isStarlingEngine) {
            if (p.gameDirMode != GameDirMode.ISOLATED) out += ValidationProblem("gameDirMode", "Starling profiles keep their own folder")
            if (p.versionId != pro.cslauncher.core.engine.StarlingProfileSpec.VERSION_ID) out += ValidationProblem("versionId", "Incorrect Starling version")
            if (p.loader != null || p.launchVersionId != null) out += ValidationProblem("loader", "Starling does not use Java loaders")
        }
        JvmArgs.validate(JvmArgs.tokenize(p.jvmArgs)).filter { it.severity == JvmArgs.Severity.ERROR }.forEach { out += ValidationProblem("jvmArgs", it.message) }
        return out
    }
}

/** Tokenizes and validates user JVM arguments so invalid flags are reported before the JVM refuses to start. */
object JvmArgs {
    enum class Severity { INFO, WARNING, ERROR }
    data class Finding(val arg: String, val severity: Severity, val message: String)

    fun tokenize(s: String): List<String> {
        val out = mutableListOf<String>(); val cur = StringBuilder(); var quote: Char? = null; var any = false
        for (c in s) {
            when {
                quote != null -> if (c == quote) quote = null else cur.append(c)
                c == '"' || c == '\'' -> { quote = c; any = true }
                c.isWhitespace() -> { if (cur.isNotEmpty() || any) { out += cur.toString(); cur.clear(); any = false } }
                else -> cur.append(c)
            }
        }
        if (cur.isNotEmpty() || any) out += cur.toString()
        return out
    }

    fun validate(args: List<String>): List<Finding> = args.map { a ->
        when {
            a == "-cp" || a == "-classpath" || a.startsWith("-Djava.class.path") -> Finding(a, Severity.ERROR, "The classpath is managed by the launcher")
            a == "-jar" -> Finding(a, Severity.ERROR, "-jar is not supported; the launcher starts the version's main class")
            a.startsWith("-Xmx") || a.startsWith("-Xms") -> Finding(a, Severity.WARNING, "Memory flags override the profile memory setting")
            a.startsWith("-Djava.library.path") -> Finding(a, Severity.WARNING, "Overriding java.library.path can break native loading")
            a.startsWith("-javaagent") || a.startsWith("-agentpath") || a.startsWith("-agentlib") -> Finding(a, Severity.WARNING, "Java agents run arbitrary code inside the game")
            a.startsWith("-XX:") || a.startsWith("-D") || a.startsWith("-X") || a.startsWith("--add-") || a.startsWith("-verbose") || a.startsWith("--enable-") -> Finding(a, Severity.INFO, "ok")
            a.startsWith("-") -> Finding(a, Severity.WARNING, "Unrecognised JVM option; the JVM may refuse to start")
            else -> Finding(a, Severity.ERROR, "'$a' is not a JVM option (did you mean a game argument?)")
        }
    }.filter { it.severity != Severity.INFO }
}

@Serializable data class ProfilesFile(val schemaVersion: Int = ProfileStore.SCHEMA, val selectedId: String? = null, val profiles: List<Profile> = emptyList())

/** What a profile deletion will remove; presented to the user before anything happens. */
data class DeletionPlan(val profile: Profile, val removesConfigOnly: Boolean, val gameDir: Path?, val gameDirBytes: Long, val sharedWithOthers: Boolean)

class ProfileStore(private val file: Path, private val dirs: LauncherDirs) {
    companion object { const val SCHEMA = 2 }
    private val lock = Any()
    /** False while a game could be using instance folders (another process runs it): folders are then never renamed. */
    @Volatile var canRenameFolders: () -> Boolean = { true }

    /**
     * Gives an isolated instance a folder named after the instance (renaming its existing folder in place, never
     * copying or deleting anything). Keeps the current folder when it already fits the name, when renaming is not
     * allowed right now, or when the rename fails.
     */
    private fun withFolder(p: Profile, others: List<Profile>): Profile {
        if (p.gameDirMode != GameDirMode.ISOLATED) return p
        val base = InstanceFolders.sanitize(p.name)
        val currentName = p.folder ?: p.id
        if (p.folder != null && InstanceFolders.fits(p.folder, base)) return p
        val current = dirs.instances.resolve(currentName)
        val exists = Files.isDirectory(current)
        if (exists && !canRenameFolders()) return p
        val taken = others.filter { it.id != p.id && it.gameDirMode == GameDirMode.ISOLATED }.map { (it.folder ?: it.id).lowercase() }.toSet()
        var n = 1; var name: String
        while (true) {
            name = InstanceFolders.numbered(base, n++)
            val target = dirs.instances.resolve(name)
            if (name.lowercase() !in taken && (!Files.exists(target) || (exists && Files.isSameFile(target, current)))) break
            if (n > 999) return p
        }
        if (!exists) return p.copy(folder = name)
        val target = dirs.instances.resolve(name)
        if (target == current) return p.copy(folder = name)
        return runCatching {
            Files.createDirectories(dirs.instances)
            try { Files.move(current, target, java.nio.file.StandardCopyOption.ATOMIC_MOVE) } catch (e: java.nio.file.AtomicMoveNotSupportedException) { Files.move(current, target) }
            p.copy(folder = name)
        }.getOrElse { p }
    }

    /** Names the folders of instances that still use an id-named folder (once per launcher start). */
    fun nameFolders(): Int = synchronized(lock) {
        val pf = load()
        if (pf.profiles.none { it.gameDirMode == GameDirMode.ISOLATED && it.folder == null }) return 0
        var changed = 0
        val out = ArrayList<Profile>()
        for (p in pf.profiles) {
            val q = if (p.gameDirMode == GameDirMode.ISOLATED && p.folder == null) withFolder(p, out + pf.profiles.filter { o -> out.none { it.id == o.id } }) else p
            if (q.folder != p.folder) changed++
            out += q
        }
        if (changed > 0) save(pf.copy(profiles = out))
        changed
    }

    fun load(): ProfilesFile = synchronized(lock) {
        if (!Files.isRegularFile(file)) return ProfilesFile()
        val root = parseJsonObject(pro.cslauncher.core.util.FsUtil.readText(file), "profiles.json")
        val migrated = migrate(root)
        CsJson.decodeFromJsonElement(ProfilesFile.serializer(), migrated).also { InstanceFolders.remember(dirs, it.profiles) }
    }

    /** v1 stored "memory" as a string like "2G" and "renderer" instead of "rendererId". */
    internal fun migrate(root: JsonObject): JsonObject {
        val v = root.int("schemaVersion") ?: 1
        if (v >= SCHEMA) return root
        val profiles = (root.arr("profiles") ?: JsonArray(emptyList())).map { el ->
            val o = el.jsonObject.toMutableMap()
            o["memory"]?.let { m ->
                val s = m.jsonPrimitive.content.uppercase()
                val mb = when { s.endsWith("G") -> s.dropLast(1).toDoubleOrNull()?.times(1024)?.toInt(); s.endsWith("M") -> s.dropLast(1).toIntOrNull(); else -> s.toIntOrNull() }
                o.remove("memory"); if (mb != null) o["memoryMb"] = JsonPrimitive(mb)
            }
            o["renderer"]?.let { o.remove("renderer"); o["rendererId"] = it }
            JsonObject(o)
        }
        return JsonObject(root + mapOf("schemaVersion" to JsonPrimitive(SCHEMA), "profiles" to JsonArray(profiles)))
    }

    fun save(pf: ProfilesFile) = synchronized(lock) {
        backup()
        FsUtil.writeAtomic(file, CsJson.encodeToString(ProfilesFile.serializer(), pf.copy(schemaVersion = SCHEMA)))
        InstanceFolders.remember(dirs, pf.profiles)
    }

    fun upsert(p: Profile): ProfilesFile = synchronized(lock) {
        val problems = ProfileValidator.validate(p)
        require(problems.isEmpty()) { problems.joinToString("; ") { it.message } }
        val pf = load()
        // The folder belongs to the store: callers often save an older copy of a profile.
        val stored = pf.profiles.firstOrNull { it.id == p.id }
        val named = withFolder(if (stored != null) p.copy(folder = stored.folder) else p.copy(folder = null), pf.profiles)
        val list = pf.profiles.filterNot { it.id == p.id } + named
        val next = pf.copy(profiles = list.sortedBy { it.createdAtMs }, selectedId = pf.selectedId ?: p.id)
        save(next); next
    }

    fun select(id: String) = synchronized(lock) { val pf = load(); require(pf.profiles.any { it.id == id }); save(pf.copy(selectedId = id)) }

    fun duplicate(id: String, newName: String): Profile = synchronized(lock) {
        val src = load().profiles.first { it.id == id }
        val copy = src.copy(id = UUID.randomUUID().toString(), name = newName, folder = null, createdAtMs = System.currentTimeMillis(), lastPlayedAtMs = null, lastRun = null, rendererMemo = null,
            // An isolated duplicate gets its own (empty) directory; shared/custom keep pointing to the same place.
            gameDirMode = src.gameDirMode)
        upsert(copy); copy
    }

    fun planDeletion(id: String): DeletionPlan {
        val pf = load(); val p = pf.profiles.first { it.id == id }
        val gd = runCatching { p.gameDir(dirs) }.getOrNull()
        val shared = pf.profiles.any { it.id != id && runCatching { it.gameDir(dirs) }.getOrNull() == gd }
        return DeletionPlan(p, true, gd, gd?.let { FsUtil.sizeOf(it) } ?: 0, shared)
    }

    /** Deletes the profile configuration. The game directory is only removed when [deleteGameDir] is explicitly true,
     *  it is an isolated launcher-owned instance and no other profile uses it. */
    fun delete(id: String, deleteGameDir: Boolean) = synchronized(lock) {
        val plan = planDeletion(id)
        val pf = load()
        save(pf.copy(profiles = pf.profiles.filterNot { it.id == id }, selectedId = if (pf.selectedId == id) pf.profiles.firstOrNull { it.id != id }?.id else pf.selectedId))
        if (deleteGameDir && plan.profile.gameDirMode == GameDirMode.ISOLATED && !plan.sharedWithOthers && plan.gameDir != null)
            FsUtil.deleteTreeWithin(dirs.instances, plan.gameDir)
    }

    fun export(id: String): String {
        val p = load().profiles.first { it.id == id }
        val o = CsJson.encodeToJsonElement(Profile.serializer(), p.copy(lastRun = null, rendererMemo = null, lastPlayedAtMs = null)).jsonObject
        return CsJson.encodeToString(JsonObject.serializer(), JsonObject(mapOf("format" to JsonPrimitive("cslauncher-profile"), "formatVersion" to JsonPrimitive(1), "profile" to o)))
    }

    fun import(text: String): Profile {
        val root = parseJsonObject(text, "Profile export")
        require(root.str("format") == "cslauncher-profile") { "Not a CS Launcher X profile export" }
        require((root.int("formatVersion") ?: 0) in 1..1) { "Unsupported profile export version" }
        val p = CsJson.decodeFromJsonElement(Profile.serializer(), root.obj("profile") ?: error("Missing profile"))
        // New identity; custom directories from another device are not trusted.
        val imported = p.copy(id = UUID.randomUUID().toString(), folder = null, createdAtMs = System.currentTimeMillis(),
            gameDirMode = if (p.gameDirMode == GameDirMode.CUSTOM) GameDirMode.ISOLATED else p.gameDirMode, customGameDir = null)
        upsert(imported); return imported
    }

    // ---- backups of the profile configuration (not game data) ----
    private val backupDir get() = dirs.backups.resolve("profiles")
    private fun backup() {
        if (!Files.isRegularFile(file)) return
        Files.createDirectories(backupDir)
        Files.copy(file, backupDir.resolve("profiles-${System.currentTimeMillis()}.json"), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        listBackups().drop(15).forEach { Files.deleteIfExists(it) }
    }
    fun listBackups(): List<Path> = if (!Files.isDirectory(backupDir)) emptyList() else
        Files.list(backupDir).use { s -> s.filter { it.fileName.toString().startsWith("profiles-") }.collect(java.util.stream.Collectors.toList()) }.sortedByDescending { it.fileName.toString() }
    fun restoreBackup(backup: Path) = synchronized(lock) {
        require(FsUtil.isInside(backupDir, backup)) { "Not a profile backup" }
        val text = pro.cslauncher.core.util.FsUtil.readText(backup)
        CsJson.decodeFromJsonElement(ProfilesFile.serializer(), migrate(parseJsonObject(text, "backup"))) // validate first
        backup(); FsUtil.writeAtomic(file, text)
    }
}
