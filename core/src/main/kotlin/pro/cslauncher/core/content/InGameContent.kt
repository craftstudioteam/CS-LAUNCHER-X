package pro.cslauncher.core.content

import kotlinx.serialization.Serializable
import pro.cslauncher.core.util.*
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.zip.ZipFile

/**
 * The running instance as seen by the in-game content browser (resource packs, shader packs and mods downloaded while
 * the game is open). Built from the launch plan and a quick look at the instance's mods folder.
 */
data class GameContentContext(
    val mcVersion: String,
    /** "", "fabric", "quilt", "forge", "neoforge" or "optifine". */
    val loader: String,
    val gameDir: Path,
    val hasIris: Boolean,
    val hasOptiFine: Boolean,
) {
    /** Mods can only be added to instances with a mod loader. */
    val supportsMods: Boolean get() = loader in setOf("fabric", "quilt", "forge", "neoforge")
    val shaderLoader: String? get() = when { hasIris -> "Iris"; hasOptiFine -> "OptiFine"; else -> null }

    companion object {
        fun detect(gameDir: Path, mcVersion: String, loader: String): GameContentContext {
            val mods = runCatching { Files.list(gameDir.resolve("mods")).use { s -> s.iterator().asSequence().map { it.fileName.toString().lowercase() }.toList() } }.getOrDefault(emptyList())
                .filter { it.endsWith(".jar") }
            // Iris (Fabric/Quilt/NeoForge) or Oculus (its Forge port) load shader packs; OptiFine as loader or mod.
            val iris = mods.any { it.startsWith("iris") || it.startsWith("oculus") }
            val optifine = loader == "optifine" || mods.any { it.startsWith("optifine") || it.startsWith("optifabric") }
            return GameContentContext(mcVersion, loader, gameDir, iris, optifine)
        }
    }
}

enum class GameContentKind(val label: String, val project: ProjectKind, val folder: String) {
    RESOURCE_PACK("Resource packs", ProjectKind.RESOURCE_PACK, "resourcepacks"),
    SHADER("Shaders", ProjectKind.SHADER, "shaderpacks"),
    MOD("Mods", ProjectKind.MOD, "mods"),
    WORLD("Worlds", ProjectKind.WORLD, "saves"),
}

enum class CompatLevel { COMPATIBLE, POSSIBLE, MISMATCH, NEEDS_SHADER_LOADER, UNKNOWN }
data class Compat(val level: CompatLevel, val note: String?)

object GameContent {
    /** "1.21.4" → "1.21", "1.8.9" → "1.8", "26.3.1" → "26.3", "26.3" → "26.3"; null for snapshots and odd strings. */
    fun family(v: String): String? {
        val parts = v.split('.')
        if (parts.size < 2 || parts.take(2).any { it.toIntOrNull() == null }) return null
        return parts[0] + "." + parts[1]
    }

    /**
     * Verdict for a search result against the running game, from the search metadata only (so the list needs no extra
     * request per card). Shader packs need a shader loader first; then the listed game versions decide.
     */
    fun evaluate(project: CatalogProject, kind: GameContentKind, ctx: GameContentContext): Compat {
        if (kind == GameContentKind.SHADER) {
            val c = project.categories.map { it.lowercase() }
            val wantsIris = "iris" in c; val wantsOptiFine = "optifine" in c; val vanilla = "vanilla" in c || "canvas" in c
            val any = wantsIris || wantsOptiFine || vanilla
            val ok = vanilla || (wantsIris && ctx.hasIris) || (wantsOptiFine && ctx.hasOptiFine) || (!any && (ctx.hasIris || ctx.hasOptiFine))
            if (!ok) return Compat(CompatLevel.NEEDS_SHADER_LOADER, when {
                wantsIris && !wantsOptiFine -> "Needs Iris (or Oculus on Forge) in this instance"
                wantsOptiFine && !wantsIris -> "Needs OptiFine in this instance"
                else -> "Needs Iris or OptiFine in this instance"
            })
        }
        if (kind == GameContentKind.MOD && ctx.supportsMods && project.categories.isNotEmpty() &&
            project.categories.none { it.equals(ctx.loader, true) } && !(ctx.loader == "quilt" && project.categories.any { it.equals("fabric", true) }))
            return Compat(CompatLevel.MISMATCH, "Made for another mod loader")
        val versions = project.gameVersions
        if (versions.isEmpty()) return Compat(CompatLevel.UNKNOWN, null)
        if (ctx.mcVersion in versions) return Compat(CompatLevel.COMPATIBLE, null)
        val fam = family(ctx.mcVersion)
        if (fam != null && versions.any { family(it) == fam }) return Compat(CompatLevel.POSSIBLE, "Listed for other $fam.x versions")
        return Compat(CompatLevel.MISMATCH, "Not listed for ${ctx.mcVersion}")
    }

    /** Prefers a file for the exact version, then the same family, then the newest (lists are newest first). */
    fun pickBest(files: List<CatalogFile>, mcVersion: String): CatalogFile? {
        if (files.isEmpty()) return null
        files.firstOrNull { mcVersion in it.gameVersions }?.let { return it }
        val fam = family(mcVersion)
        if (fam != null) files.firstOrNull { f -> f.gameVersions.any { family(it) == fam } }?.let { return it }
        return files.first()
    }

    /** Loader filter for the version list: mods use the instance's loader; packs and shaders take any. */
    fun loaderFilter(kind: GameContentKind, ctx: GameContentContext): String? = if (kind == GameContentKind.MOD && ctx.supportsMods) ctx.loader else null

    /**
     * Checks that a downloaded file really is what it claims to be before it is moved into the game folder.
     * @return null when valid, otherwise a short reason.
     */
    fun validate(file: Path, kind: GameContentKind): String? = runCatching {
        ZipFile(file.toFile()).use { z ->
            val names = z.entries().asSequence().map { it.name.replace('\\', '/') }.toList()
            if (names.any { it.startsWith("/") || it.split('/').contains("..") }) return "The archive contains unsafe paths"
            when (kind) {
                GameContentKind.RESOURCE_PACK -> if ("pack.mcmeta" !in names) "Not a resource pack (pack.mcmeta is missing)" else null
                GameContentKind.SHADER -> if (names.none { it.startsWith("shaders/") || Regex("^[^/]+/shaders/").containsMatchIn(it) }) "Not a shader pack (no shaders folder)" else null
                GameContentKind.MOD -> if (names.none { it == "fabric.mod.json" || it == "quilt.mod.json" || it == "META-INF/mods.toml" || it == "META-INF/neoforge.mods.toml" || it == "mcmod.info" })
                    "Not a mod for a known loader" else null
                GameContentKind.WORLD -> if (names.none { it == "level.dat" || it.endsWith("/level.dat") })
                    "Not a Minecraft world (level.dat is missing)" else null
            }
        }
    }.getOrElse { "The file is not a valid archive" }

    /** Moves a validated download into place, never over an existing file with another name's content unless asked. */
    fun install(temp: Path, ctx: GameContentContext, kind: GameContentKind, fileName: String, replace: Boolean, preferredName: String? = null): Path {
        if (kind == GameContentKind.WORLD) {
            return try {
                WorldManager(ctx.gameDir, ctx.gameDir.resolve(".cslauncher").resolve("world-backups"))
                    .import(temp, preferredName ?: fileName.removeSuffix(".zip")).dir
            } finally {
                runCatching { Files.deleteIfExists(temp) }
            }
        }
        val dir = ctx.gameDir.resolve(kind.folder)
        Files.createDirectories(dir)
        val target = dir.resolve(FsUtil.safeFileName(fileName))
        require(target.normalize().startsWith(dir.normalize())) { "Unsafe file name" }
        if (Files.exists(target) && !replace) throw FileAlreadyExistsException(target.toFile(), reason = "${target.fileName} is already in ${kind.folder}")
        Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING)
        return target
    }
}

/**
 * Which catalog projects were installed into this instance by the launcher (`.cslauncher/content-index.json` in the
 * game folder), so the browser can show "Installed" and skip already present dependencies. Files removed by hand are
 * ignored automatically.
 */
class ContentInstallIndex(private val gameDir: Path) {
    @Serializable data class Entry(val projectId: String, val kind: String, val fileName: String, val title: String = "", val installedAtMs: Long = System.currentTimeMillis())
    @Serializable private data class FileModel(val schemaVersion: Int = 1, val entries: List<Entry> = emptyList())
    private val file = gameDir.resolve(".cslauncher").resolve("content-index.json")

    @Synchronized fun entries(): List<Entry> = if (!Files.isRegularFile(file)) emptyList() else
        runCatching { CsJson.decodeFromString(FileModel.serializer(), FsUtil.readText(file)).entries }.getOrDefault(emptyList())
            .filter { e ->
                GameContentKind.entries.firstOrNull { it.name == e.kind }?.let { k ->
                    val p = gameDir.resolve(k.folder).resolve(e.fileName)
                    if (k == GameContentKind.WORLD) Files.isDirectory(p) else Files.isRegularFile(p)
                } == true
            }

    fun installedIds(kind: GameContentKind): Set<String> = entries().filter { it.kind == kind.name }.map { it.projectId }.toSet()

    @Synchronized fun record(e: Entry) {
        val all = entries().filterNot { it.projectId == e.projectId && it.kind == e.kind } + e
        FsUtil.writeAtomic(file, CsJson.encodeToString(FileModel.serializer(), FileModel(entries = all)))
    }
}
