package pro.cslauncher.app.engine

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import pro.cslauncher.app.Services
import pro.cslauncher.core.download.DownloadTask
import pro.cslauncher.core.download.TaskState
import pro.cslauncher.core.engine.CsEngineModEntry
import pro.cslauncher.core.engine.CsEngineModsFile
import pro.cslauncher.core.engine.CsEngineOptions
import pro.cslauncher.core.engine.CsEngineRegistry
import pro.cslauncher.core.util.FsUtil
import pro.cslauncher.core.util.Integrity
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Mods and resource packs of a CS Engine profile, from the engine's registry (index.json) instead of Modrinth/CurseForge,
 * which only know Java mods. Three kinds:
 *  - built-in native mods: compiled into the engine; turning one on is a `mod.<id>:true` line in horizon-mods.txt,
 *  - .hmod mods: downloaded (sha256 checked) to horizon-mods/ and turned on the same way,
 *  - resource packs: downloaded to resourcepacks/ and selected in options.txt.
 * The in-game Mods / Resource Packs screens read the same files, so changes made here show up there and the other way round.
 */
object CsEngineMods {
    const val MODS_DIR = "horizon-mods"
    const val PACKS_DIR = "resourcepacks"

    fun builtList(ctx: Context): CsEngineRegistry.BuiltList = CsEngineRegistry.parseBuiltList(CsEngine.readAsset(ctx, CsEngine.ASSET_NATIVE_MODS))

    /** The registry, fresh when online, else the last copy (marked [Index.cached]). */
    data class Index(val entries: List<CsEngineModEntry>, val cached: Boolean)

    suspend fun loadIndex(ctx: Context): Result<Index> = withContext(Dispatchers.IO) {
        val cache = File(ctx.cacheDir, "horizon-index.json")
        val built = builtList(ctx)
        val fresh = runCatching { Services.http.getText(CsEngineRegistry.INDEX_URL) }
        val text = fresh.getOrNull()
        if (text != null) {
            val parsed = runCatching { CsEngineRegistry.parseIndex(text, built) }
            if (parsed.isSuccess) {
                runCatching { FsUtil.writeAtomic(cache.toPath(), text) }
                return@withContext Result.success(Index(parsed.getOrThrow(), false))
            }
        }
        if (cache.isFile) runCatching { CsEngineRegistry.parseIndex(cache.readText(), built) }.getOrNull()?.let { return@withContext Result.success(Index(it, true)) }
        Result.failure(fresh.exceptionOrNull() ?: IllegalStateException("The CS Engine mod list could not be read"))
    }

    private fun modsFile(gameDir: File) = File(gameDir, CsEngineModsFile.NAME)

    fun modStates(gameDir: File): LinkedHashMap<String, Boolean> =
        modsFile(gameDir).takeIf { it.isFile }?.let { runCatching { CsEngineModsFile.parse(it.readText()) }.getOrNull() } ?: LinkedHashMap()

    private fun writeModStates(gameDir: File, m: Map<String, Boolean>) {
        gameDir.mkdirs()
        FsUtil.writeAtomic(modsFile(gameDir).toPath(), CsEngineModsFile.render(m))
    }

    fun setModOn(gameDir: File, id: String, on: Boolean) = writeModStates(gameDir, modStates(gameDir).also { it[id] = on })

    private fun dirFor(gameDir: File, e: CsEngineModEntry) = File(gameDir, if (e.kind == CsEngineModEntry.Kind.RESOURCE_PACK) PACKS_DIR else MODS_DIR)

    /** Installed: pack file present; .hmod file present and turned on; built-in mod has its line (on or off, the game toggles it). */
    fun isInstalled(gameDir: File, e: CsEngineModEntry, states: Map<String, Boolean> = modStates(gameDir)): Boolean = when (e.kind) {
        CsEngineModEntry.Kind.RESOURCE_PACK -> e.fileName != null && File(dirFor(gameDir, e), e.fileName!!).isFile
        CsEngineModEntry.Kind.HMOD -> e.fileName != null && File(dirFor(gameDir, e), e.fileName!!).isFile && states[e.id] == true
        CsEngineModEntry.Kind.NATIVE -> states.containsKey(e.id)
    }

    /** Turns a pack in resourcepacks/ on or off in options.txt (what the in-game Resource Packs screen reads). */
    fun selectPack(gameDir: File, fileName: String, on: Boolean) {
        val opts = File(gameDir, "options.txt")
        val text = if (opts.isFile) opts.readText() else ""
        if (!on && text.isEmpty()) return
        gameDir.mkdirs()
        FsUtil.writeAtomic(opts.toPath(), CsEngineOptions.editPacks(text, fileName, on))
    }

    /** Built-in mods turn on at once; downloads are verified against the registry's sha256 before they replace anything. */
    suspend fun install(gameDir: File, e: CsEngineModEntry, onBytes: (Long) -> Unit = {}): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            require(e.available) { e.unavailableReason?.takeIf { it.isNotBlank() } ?: "${e.name} is not available for this engine build" }
            if (e.kind == CsEngineModEntry.Kind.NATIVE) { setModOn(gameDir, e.id, true); return@runCatching }
            val name = e.fileName ?: error("The registry entry has no file")
            val url = e.fileUrl ?: error("The registry entry has no download")
            val dir = dirFor(gameDir, e).apply { mkdirs() }
            val tmp = File(dir, "$name.part")
            tmp.delete()
            val result = Services.downloads.downloadOne(DownloadTask(url, tmp.toPath(), Integrity(sha256 = e.fileSha256?.takeIf { it.length == 64 }), label = name), onBytes)
            if (result.state != TaskState.DONE && result.state != TaskState.SKIPPED) { tmp.delete(); error(result.error ?: "Download failed") }
            Files.move(tmp.toPath(), File(dir, name).toPath(), StandardCopyOption.REPLACE_EXISTING)
            if (e.kind == CsEngineModEntry.Kind.RESOURCE_PACK) selectPack(gameDir, name, true) else setModOn(gameDir, e.id, true)
        }
    }

    /** Removes the downloaded file (if any) and the mod's line / the pack's selection. Worlds are never touched. */
    fun remove(gameDir: File, e: CsEngineModEntry) {
        if (e.kind != CsEngineModEntry.Kind.NATIVE) e.fileName?.let { File(dirFor(gameDir, e), it).delete() }
        if (e.kind == CsEngineModEntry.Kind.RESOURCE_PACK) e.fileName?.let { selectPack(gameDir, it, false) }
        else writeModStates(gameDir, modStates(gameDir).also { it.remove(e.id) })
    }

    /** Files in the profile that did not come from the registry (copied in by hand), so they can be listed and removed too. */
    fun localFiles(gameDir: File, known: Collection<CsEngineModEntry>): List<File> {
        val names = known.mapNotNull { it.fileName }.toSet()
        return listOf(MODS_DIR, PACKS_DIR).flatMap { d -> File(gameDir, d).listFiles()?.filter { it.isFile && !it.name.endsWith(".part") && it.name !in names }.orEmpty() }
            .sortedBy { it.name.lowercase() }
    }
}
