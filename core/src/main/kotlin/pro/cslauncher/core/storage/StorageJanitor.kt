package pro.cslauncher.core.storage

import pro.cslauncher.core.install.LauncherDirs
import pro.cslauncher.core.util.FsUtil
import java.nio.file.Files
import java.nio.file.Path

/**
 * Automatic, silent cleanup of launcher-owned leftovers. It never touches user content (worlds, mods, packs,
 * screenshots, recordings, backups, configs, accounts) and never anything another process may still be using:
 *
 *  - launch sessions: only the newest [keepSessions] are kept (each holds the game log, plan and a private temp dir);
 *    the `tmp` dir of older kept sessions is emptied too (JNA and mods unpack native files there on every launch);
 *  - interrupted runtime/component installs (`.incoming`, `.staging-*`) older than [staleAfterMs];
 *  - files of the bundled Java runtimes that the game never reads ([RuntimePruner]).
 *
 * The newest session and anything modified within [staleAfterMs] are always left alone, so a game that is still
 * running in its own process keeps its files.
 */
class StorageJanitor(
    private val dirs: LauncherDirs,
    private val keepSessions: Int = 10,
    private val staleAfterMs: Long = 30 * 60_000L,
    private val now: () -> Long = System::currentTimeMillis,
) {
    data class Report(val sessionsRemoved: Int, val tempDirsCleared: Int, val stagingRemoved: Int, val runtimeFilesRemoved: Int, val bytesFreed: Long) {
        override fun toString() = "removed $sessionsRemoved old sessions, cleared $tempDirsCleared temp dirs, $stagingRemoved interrupted installs, " +
            "$runtimeFilesRemoved unused runtime files (${bytesFreed / 1024 / 1024} MB)"
    }

    fun run(): Report {
        var freed = 0L; var sessions = 0; var temps = 0; var staging = 0; var rtFiles = 0
        fun delete(root: Path, p: Path): Boolean {
            val size = FsUtil.sizeOf(p)
            return runCatching { FsUtil.deleteTreeWithin(root, p) }.map { freed += size; true }.getOrDefault(false)
        }

        // Sessions are named yyyyMMdd-HHmmss-<profile>, so name order is launch order.
        val all = children(dirs.sessions).filter { Files.isDirectory(it) }.sortedByDescending { it.fileName.toString() }
        all.forEachIndexed { i, s ->
            if (i == 0 || recent(s)) return@forEachIndexed
            if (i >= keepSessions) { if (delete(dirs.sessions, s)) sessions++; return@forEachIndexed }
            val tmp = s.resolve("tmp")
            if (Files.isDirectory(tmp) && !recent(tmp) && children(tmp).isNotEmpty()) {
                var any = false
                children(tmp).forEach { if (delete(tmp, it)) any = true }
                if (any) temps++
            }
        }

        for (root in listOf(dirs.runtimeRoot, dirs.componentRoot)) {
            children(root).filter { it.fileName.toString().let { n -> n == ".incoming" || n.startsWith(".staging-") } }
                .filter { !recent(it) }
                .forEach { if (delete(root, it)) staging++ }
        }

        for (rt in children(dirs.runtimeRoot).filter { Files.isDirectory(it) && !it.fileName.toString().startsWith(".") }) {
            val r = RuntimePruner.prune(rt); rtFiles += r.first; freed += r.second
        }
        return Report(sessions, temps, staging, rtFiles, freed)
    }

    private fun recent(p: Path) = runCatching { now() - Files.getLastModifiedTime(p).toMillis() < staleAfterMs }.getOrDefault(true)
    private fun children(p: Path): List<Path> = if (!Files.isDirectory(p)) emptyList() else Files.list(p).use { it.collect(java.util.stream.Collectors.toList()) }
}

/**
 * Removes parts of an installed Java runtime that a running game never reads: the javac symbol table (`lib/ct.sym`,
 * ~10 MB in Java 25), sources, headers, man pages, jmods and demos. The VM, class library (`lib/modules` / `rt.jar`),
 * native libraries, fonts, security files and the legal notices stay untouched.
 */
object RuntimePruner {
    val REMOVABLE = listOf("lib/ct.sym", "lib/src.zip", "src.zip", "man", "include", "jmods", "demo", "sample")

    /** Returns (entries removed, bytes freed). Only acts on a directory that really is a Java home (has `release`). */
    fun prune(home: Path): Pair<Int, Long> {
        if (!Files.isRegularFile(home.resolve("release"))) return 0 to 0L
        var n = 0; var bytes = 0L
        for (rel in REMOVABLE) {
            val p = home.resolve(rel)
            if (!Files.exists(p)) continue
            val size = FsUtil.sizeOf(p)
            if (runCatching { FsUtil.deleteTreeWithin(home, p) }.isSuccess) { n++; bytes += size }
        }
        return n to bytes
    }
}
