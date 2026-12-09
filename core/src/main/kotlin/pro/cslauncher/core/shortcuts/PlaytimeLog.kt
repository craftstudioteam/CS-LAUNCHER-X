package pro.cslauncher.core.shortcuts

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import pro.cslauncher.core.util.CsJson
import pro.cslauncher.core.util.FsUtil
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import java.nio.file.Files
import java.nio.file.Path

/**
 * Playtime the widgets and the shortcut settings can show without guessing: one entry per finished session, plus
 * whatever is open right now. The launcher records the start when a game reaches RUNNING and the end when the game
 * process reports its result, so a crash still closes the session instead of inflating the numbers.
 */
@Serializable
data class PlaySession(val profileId: String, val startMs: Long, val endMs: Long)

data class PlaytimeSummary(
    val todayMs: Long,
    val weekMs: Long,
    val sessionsToday: Int,
    val sessionsWeek: Int,
    val streakDays: Int,
    val openSinceMs: Long? = null,
)

class PlaytimeLog(private val file: Path, private val max: Int = 400, private val zone: ZoneId = ZoneId.systemDefault()) {
    private val open = ConcurrentHashMap<String, Long>()

    @Synchronized fun start(profileId: String, atMs: Long) { open[profileId] = atMs }

    @Synchronized fun finish(profileId: String, atMs: Long): Boolean {
        val from = open.remove(profileId) ?: return false
        if (atMs <= from) return true
        val list = read() + PlaySession(profileId, from, atMs)
        FsUtil.writeAtomic(file, CsJson.encodeToString(ListSerializer(PlaySession.serializer()), list.takeLast(max)))
        return true
    }

    /** Drops a session that never really started (a launch that failed before the game rendered). */
    @Synchronized fun cancel(profileId: String) { open.remove(profileId) }

    fun openSince(profileId: String? = null): Long? =
        open.entries.filter { profileId == null || it.key == profileId }.maxOfOrNull { it.value }

    private fun read(): List<PlaySession> = runCatching {
        if (!Files.isRegularFile(file)) emptyList()
        else CsJson.decodeFromString(ListSerializer(PlaySession.serializer()), FsUtil.readText(file))
    }.getOrDefault(emptyList()).filter { it.endMs > it.startMs && it.endMs - it.startMs < 24L * 3600_000 }

    /**
     * [weekStart] is Monday, and a session counts to the day its *start* falls on: a run over midnight is played
     * time of the evening it began, which matches what a player remembers.
     */
    fun summarize(nowMs: Long, zone: ZoneId = this.zone): PlaytimeSummary {
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        val weekStart = today.minusDays(((today.dayOfWeek.value + 6) % 7).toLong())
        val sessions = read()
        val openNow = open.values.sumOf { nowMs - it }.coerceAtLeast(0L)
        fun dayOf(s: PlaySession) = Instant.ofEpochMilli(s.startMs).atZone(zone).toLocalDate()
        val inToday = sessions.filter { dayOf(it) == today }
        val inWeek = sessions.filter { dayOf(it).isAfter(weekStart.minusDays(1)) }
        val days = (sessions + open.entries.map { PlaySession(it.key, it.value, it.value) }).map { dayOf(it) }.distinct()
        var streak = 0
        var d = if (days.contains(today)) today else today.minusDays(1)
        while (days.contains(d)) { streak++; d = d.minusDays(1) }
        val playedToday = inToday.sumOf { it.endMs - it.startMs } + if (open.isNotEmpty()) openNow else 0L
        val playedWeek = inWeek.sumOf { it.endMs - it.startMs } + if (open.isNotEmpty()) openNow else 0L
        return PlaytimeSummary(playedToday.coerceAtLeast(0L), playedWeek.coerceAtLeast(0L),
            inToday.size + if (open.isNotEmpty()) 1 else 0, inWeek.size + if (open.isNotEmpty()) 1 else 0, streak,
            open.values.minOrNull())
    }

    /** How long the open session of one instance has been running, in ms (0 when nothing is open). */
    fun openFor(profileId: String, nowMs: Long): Long {
        val from = open[profileId] ?: return 0L
        return (nowMs - from).coerceAtLeast(0L)
    }

    @Synchronized fun clear() { open.clear(); runCatching { Files.deleteIfExists(file) } }
}
