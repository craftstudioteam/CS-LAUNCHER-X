package pro.cslauncher.core.shortcuts

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import pro.cslauncher.core.util.CsJson
import pro.cslauncher.core.util.CsLog
import pro.cslauncher.core.util.FsUtil
import java.nio.file.Files
import java.nio.file.Path

/**
 * File-backed [ShortcutConfig], next to settings.json. Every process (launcher, ":game", a tile) keeps its own
 * instance and reloads before deciding, so a switch flipped in Settings is seen by a tile on its next tap without
 * any IPC. Written atomically; a damaged file never loses the player's data twice (a copy is kept).
 */
class ShortcutStore(private val file: Path) {
    private val _state = MutableStateFlow(read())
    val state: StateFlow<ShortcutConfig> = _state.asStateFlow()

    private fun read(): ShortcutConfig = runCatching {
        if (!Files.isRegularFile(file)) ShortcutConfig()
        else CsJson.decodeFromString(ShortcutConfig.serializer(), FsUtil.readText(file))
    }.getOrElse { e ->
        CsLog.w("Shortcuts", "shortcuts.json unreadable, keeping a copy and using defaults: ${e.message}")
        runCatching { Files.copy(file, file.resolveSibling("shortcuts.corrupt-${System.currentTimeMillis()}.json")) }
        ShortcutConfig()
    }

    @Synchronized fun reload(): ShortcutConfig { read().also { _state.value = it }; return _state.value }

    @Synchronized fun update(transform: (ShortcutConfig) -> ShortcutConfig) {
        val next = transform(_state.value)
        FsUtil.writeAtomic(file, CsJson.encodeToString(ShortcutConfig.serializer(), next))
        _state.value = next
    }
}

/**
 * Stops a shortcut from starting the game twice: taps on a tile, a widget and the launcher button can land within
 * the same second, and Android may also deliver a shortcut intent twice after a process restart.
 *
 * The rule is deliberately simple and boring: while a launch is in flight, or a game is running, or another request
 * arrived less than [DEBOUNCE_MS] ago, a further play request is dropped and reported as such.
 */
object LaunchGuard {
    const val DEBOUNCE_MS = 4_000L

    /** Mutable on purpose: a host keeps one of these per process. */
    class State(@Volatile var startedAtMs: Long = 0L, @Volatile var inFlight: Boolean = false)

    /** True when this request may start a game; [state] is then marked so the next one is refused. */
    @Synchronized
    fun tryBegin(state: State, nowMs: Long, gameRunning: Boolean, hasLiveLaunch: Boolean): Boolean {
        if (gameRunning || hasLiveLaunch) return false
        if (state.inFlight) return false
        if (nowMs - state.startedAtMs < DEBOUNCE_MS) return false
        state.startedAtMs = nowMs; state.inFlight = true
        return true
    }

    @Synchronized fun end(state: State, nowMs: Long) { state.inFlight = false; state.startedAtMs = nowMs }
}
