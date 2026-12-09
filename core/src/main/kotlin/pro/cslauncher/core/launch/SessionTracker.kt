package pro.cslauncher.core.launch

import pro.cslauncher.core.util.CsJson
import pro.cslauncher.core.util.FsUtil
import java.nio.file.Files
import java.nio.file.Path

/**
 * Pure, deterministic helpers deciding whether a Java Edition or CS Engine game session is still actively running.
 *
 * Separating session completion (`endedAtMs != null` or terminal [LaunchState]) from raw OS process presence prevents
 * the launcher's Play button from getting stuck on "Playing" while `:game` or `:horizon` finishes its shutdown delay
 * after `GameActivity` / `CsEngineGameActivity` has already closed and handed focus back to `MainActivity`.
 */
object SessionTracker {
    data class EngineMarker(val profileId: String, val startedAtMs: Long, val endedAtMs: Long? = null, val stoppedByUser: Boolean = false) {
        val ended: Boolean get() = endedAtMs != null
    }

    /** True only when [rec] belongs to the most recent session, has not ended or failed, and its process is still alive. */
    fun isSessionActive(rec: SessionRecord, isLatest: Boolean, processAlive: Boolean, currentPid: Int? = null): Boolean =
        isLatest && processAlive && (rec.processId == null || currentPid == null || rec.processId == currentPid) &&
            rec.endedAtMs == null && rec.state != LaunchState.EXITED && rec.state != LaunchState.FAILED

    /** Reads `session.json` in [sessionDir], returning null if absent or unreadable. */
    fun readSession(sessionDir: Path): SessionRecord? = runCatching {
        val file = sessionDir.resolve("session.json")
        if (!Files.isRegularFile(file)) return null
        CsJson.decodeFromString(SessionRecord.serializer(), FsUtil.readText(file))
    }.getOrNull()

    /** Sorted session directories (newest first) that contain a `session.json`. */
    fun listSessionDirs(sessionsRoot: Path): List<Path> = runCatching {
        if (!Files.isDirectory(sessionsRoot)) return emptyList()
        Files.list(sessionsRoot).use { stream ->
            stream.filter { Files.isDirectory(it) && Files.isRegularFile(it.resolve("session.json")) }
                .collect(java.util.stream.Collectors.toList())
        }.sortedByDescending { it.fileName.toString() }
    }.getOrDefault(emptyList())

    /**
     * Current live [LaunchState] of the Java game, or null when no game is running (including when the latest session
     * has already recorded its exit while `:game` is still tearing down).
     */
    fun activeGameState(sessionsRoot: Path, processAlive: Boolean, currentPid: Int? = null): LaunchState? {
        if (!processAlive) return null
        val latest = listSessionDirs(sessionsRoot).firstOrNull() ?: return null
        val rec = readSession(latest) ?: return null
        return rec.state.takeIf { isSessionActive(rec, isLatest = true, processAlive = true, currentPid = currentPid) }
    }

    // ------------------------------------------------------------------ CS Engine marker file

    private const val ENDED_PREFIX = "ended:"

    fun writeEngineStarted(file: Path, profileId: String, startedAtMs: Long) {
        FsUtil.writeAtomic(file, "$profileId\n$startedAtMs")
    }

    /** Marks the active engine marker as ended without deleting `profileId`/`startedAtMs` (the launcher still frees locks & checks errors). */
    fun markEngineEnded(file: Path, endedAtMs: Long = System.currentTimeMillis(), stoppedByUser: Boolean = false) {
        runCatching {
            val cur = readEngineMarker(file) ?: return
            if (cur.ended) return
            FsUtil.writeAtomic(file, "${cur.profileId}\n${cur.startedAtMs}\n$ENDED_PREFIX$endedAtMs" + if (stoppedByUser) "\nstopped:user" else "")
        }
    }

    fun readEngineMarker(file: Path): EngineMarker? = runCatching {
        if (!Files.isRegularFile(file)) return null
        val lines = FsUtil.readText(file).lines()
        val profileId = lines.getOrNull(0).orEmpty()
        val startedAt = lines.getOrNull(1)?.trim()?.toLongOrNull() ?: 0L
        val endedAt = lines.firstOrNull { it.startsWith(ENDED_PREFIX) }?.removePrefix(ENDED_PREFIX)?.trim()?.toLongOrNull()
        EngineMarker(profileId, startedAt, endedAt, lines.any { it == "stopped:user" })
    }.getOrNull()

    fun isEngineActive(file: Path, processAlive: Boolean): Boolean {
        if (!processAlive) return false
        val m = readEngineMarker(file) ?: return false
        return !m.ended
    }
}
