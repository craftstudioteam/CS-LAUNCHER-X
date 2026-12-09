package pro.cslauncher.core.controls

import pro.cslauncher.core.util.FsUtil
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.nameWithoutExtension

/**
 * File-backed control layouts (one validated JSON file per layout) in the visible `controlmap` folder. The built-in
 * default is always available and can be customised: a saved "default-touch" file overrides it, and [resetDefault]
 * restores the original.
 *
 * Any other JSON put into the folder (a CS Launcher X export or a Pojav/Mojo/Zalith layout, any file name) is imported
 * automatically the next time layouts are listed: it is converted and saved as `<id>.json`, and the original file moves
 * to `.originals/` (never deleted). A file that is not a layout moves to `not-imported/` with a note explaining why.
 */
class ControlLayoutStore(private val dir: Path) {
    private val idPattern = Regex("^[a-z0-9_-]{1,40}$")
    private var importing = false

    /** Layouts in display order (the default first). Imports files dropped into the folder first. */
    fun list(): List<ControlLayout> { importDropped(); return listSaved() }

    /** Files imported from the folder by the last [list] call (display names), for a short "imported" message. */
    @Volatile var lastImported: List<String> = emptyList(); private set

    private fun importDropped() {
        if (importing || !Files.isDirectory(dir)) return
        importing = true
        val done = mutableListOf<String>()
        try {
            val files = runCatching { dir.listDirectoryEntries().filter { Files.isRegularFile(it) && it.extension.equals("json", true) } }.getOrDefault(emptyList())
            for (f in files) {
                val text = runCatching { FsUtil.readText(f) }.getOrNull() ?: continue
                val own = runCatching { ControlLayoutCodec.decode(text) }.getOrNull()
                if (own != null && own.id == f.nameWithoutExtension && idPattern.matches(own.id)) continue   // a stored layout
                // The original moves aside first, so the converted layout can never overwrite it (same file name).
                val kept = park(f, ".originals", null).getOrNull() ?: continue
                runCatching { importWithReport(text, f.fileName.toString()) }
                    .onSuccess { r -> done += r.layout.name }
                    .onFailure { e -> park(kept, "not-imported", "Not imported: ${e.message ?: e.javaClass.simpleName}\n") }
            }
        } finally { importing = false }
        lastImported = done
    }

    /** Moves a processed file out of the way without ever overwriting another one. */
    private fun park(f: Path, sub: String, note: String?): Result<Path> = runCatching {
        val target = dir.resolve(sub); Files.createDirectories(target)
        var dest = target.resolve(f.fileName.toString()); var n = 2
        while (Files.exists(dest)) dest = target.resolve("${f.nameWithoutExtension} ($n).${f.extension}").also { n++ }
        Files.move(f, dest)
        if (note != null) FsUtil.writeAtomic(target.resolve("${dest.fileName}.txt"), note)
        dest
    }

    private fun listSaved(): List<ControlLayout> {
        val saved = if (!Files.isDirectory(dir)) emptyList() else dir.listDirectoryEntries().filter { it.extension == "json" }
            .mapNotNull { p -> runCatching { ControlLayoutCodec.decode(pro.cslauncher.core.util.FsUtil.readText(p)) }.getOrNull()?.takeIf { it.id == p.nameWithoutExtension } }
        val default = saved.firstOrNull { it.id == DEFAULT_ID } ?: DefaultLayouts.defaultTouch()
        return listOf(default) + saved.filter { it.id != DEFAULT_ID }.sortedBy { it.name.lowercase() }
    }

    /** Falls back to the default layout when [id] is unknown or its file is invalid (the game must stay controllable). */
    fun load(id: String): ControlLayout = list().firstOrNull { it.id == id } ?: list().first()

    fun save(layout: ControlLayout) {
        require(idPattern.matches(layout.id)) { "Invalid layout id '${layout.id}'" }
        val problems = ControlLayoutCodec.validate(layout)
        if (problems.isNotEmpty()) throw LayoutValidationException(problems)
        Files.createDirectories(dir)
        FsUtil.writeAtomic(dir.resolve("${layout.id}.json"), ControlLayoutCodec.encode(layout))
    }

    /** Imports shared JSON. Never overwrites an existing layout: a clashing id gets a numeric suffix. */
    fun import(text: String): ControlLayout = importWithReport(text).layout

    /**
     * Imports our format or a Pojav-family layout (named after [fileName] when it has no name of its own) and
     * returns the notes produced while converting it.
     */
    fun importWithReport(text: String, fileName: String? = null): ImportReport {
        val display = fileName?.substringAfterLast('/')?.substringBeforeLast('.')?.replace('_', ' ')?.trim()?.take(48)?.ifBlank { null } ?: "Imported layout"
        val slug = display.lowercase().replace(Regex("[^a-z0-9_-]+"), "-").trim('-').take(32).ifBlank { "imported" }
        val report = ControlLayoutCodec.decodeWithReport(text, slug, display)
        return report.copy(layout = store(report.layout))
    }

    private fun store(parsed: ControlLayout): ControlLayout {
        val base = parsed.id.lowercase().replace(Regex("[^a-z0-9_-]"), "-").take(32).ifBlank { "imported" }
        val taken = listSaved().map { it.id }.toSet()
        var id = base; var n = 2
        while (id in taken) id = "$base-${n++}"
        return parsed.copy(id = id).also(::save)
    }

    fun export(id: String): String = ControlLayoutCodec.encode(load(id))

    fun delete(id: String) {
        require(id != DEFAULT_ID) { "The default layout cannot be deleted (use reset instead)" }
        Files.deleteIfExists(dir.resolve("$id.json"))
    }

    fun resetDefault() { Files.deleteIfExists(dir.resolve("$DEFAULT_ID.json")) }

    companion object {
        const val DEFAULT_ID = "default-touch"

        /** Moves layouts from the old private folder into [to] once (never overwriting a file already there). */
        fun migrate(from: Path, to: Path) {
            if (!Files.isDirectory(from)) return
            runCatching {
                Files.createDirectories(to)
                from.listDirectoryEntries().filter { Files.isRegularFile(it) }.forEach { f ->
                    val dest = to.resolve(f.fileName.toString())
                    if (!Files.exists(dest)) Files.move(f, dest)
                }
                if (from.listDirectoryEntries().isEmpty()) Files.deleteIfExists(from)
            }
        }
    }
}
