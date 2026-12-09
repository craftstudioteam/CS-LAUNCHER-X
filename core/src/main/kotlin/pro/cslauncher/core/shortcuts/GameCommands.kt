package pro.cslauncher.core.shortcuts

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import pro.cslauncher.core.util.CsJson
import pro.cslauncher.core.util.CsLog
import java.nio.file.Files
import java.nio.file.Path

/**
 * The way an entry point outside the game process (a Quick Settings tile, a widget button, a Tasker broadcast, a
 * notification button while the game owns the screen) asks the running game to do something.
 *
 * The launcher writes a short JSON list into the game's session folder; the game drains it once a second while the
 * HUD needs it and while commands are pending. No socket, no extra service, nothing to keep alive: the game is the
 * one process that can act on its own surface, and a stale command is simply dropped instead of firing later.
 */
@Serializable
data class GameCommand(val api: String, val arg: String? = null, val atMs: Long, val id: String)

/** Commands older than this are never executed: the player did not mean "in ten minutes". */
const val GAME_COMMAND_TTL_MS = 60_000L
const val GAME_COMMANDS_MAX = 16

/** Commands the game understands. Kept as ids so a new entry point cannot invent a new one. */
object GameCommandApi {
    const val TOGGLE_RECORD = "toggle_record"
    const val SAVE_REPLAY = "save_replay"
    const val ARM_RECORD_ON_READY = "arm_record"
    const val TOGGLE_MOUSE = "toggle_mouse"
    const val TOGGLE_HUD = "toggle_fps_hud"
    const val OPEN_MENU = "open_menu"
    const val CLOSE_GAME = "close_game"
    const val TOGGLE_LAN = "toggle_lan"
    const val OPEN_PERF = "open_perf"
    val ALL = setOf(TOGGLE_RECORD, SAVE_REPLAY, ARM_RECORD_ON_READY, TOGGLE_MOUSE, TOGGLE_HUD, OPEN_MENU, CLOSE_GAME, TOGGLE_LAN, OPEN_PERF)
}

object GameCommands {
    const val FILE = "game-commands.json"
    /** A command older than this is dropped instead of run. */
    const val TTL = GAME_COMMAND_TTL_MS
    /** How many commands the file may hold. */
    const val MAX = GAME_COMMANDS_MAX

    /** True for anything the game will actually run: unknown ids and expired commands are dropped. */
    fun accept(cmd: GameCommand, nowMs: Long): Boolean =
        cmd.api in GameCommandApi.ALL && nowMs - cmd.atMs in 0 until GAME_COMMAND_TTL_MS

    fun fileFor(sessionDir: Path): Path = sessionDir.resolve(FILE)

    /**
     * Adds one command and returns the list written. Reads the current file first, because a tile and a widget can
     * write at the same moment; the list stays bounded so a game that is not draining cannot grow the file. The
     * folder is the launcher's shared config folder, which both processes can see.
     */
    @Synchronized
    fun enqueue(sessionDir: Path, api: String, arg: String?, nowMs: Long, id: String): List<GameCommand> {
        val f = fileFor(sessionDir)
        val cur = read(sessionDir)
        val next = (cur + GameCommand(api, arg, nowMs, id)).takeLast(GAME_COMMANDS_MAX)
        return runCatching {
            Files.createDirectories(sessionDir)
            pro.cslauncher.core.util.FsUtil.writeAtomic(f, CsJson.encodeToString(ListSerializer(GameCommand.serializer()), next))
            next
        }.getOrElse { e -> CsLog.w("GameCmd", "enqueue $api: ${e.message}"); cur }
    }

    fun read(sessionDir: Path): List<GameCommand> = runCatching {
        val f = fileFor(sessionDir)
        if (!Files.isRegularFile(f)) emptyList() else CsJson.decodeFromString(ListSerializer(GameCommand.serializer()), f.toFile().readText())
    }.getOrDefault(emptyList())

    /** Fresh commands only, in order, with everything expired or unknown discarded. */
    fun drain(sessionDir: Path, nowMs: Long, seen: MutableSet<String>): List<GameCommand> {
        val keep = read(sessionDir).filter { accept(it, nowMs) && it.id !in seen }
        keep.forEach { seen += it.id }
        return keep
    }

    @Synchronized
    fun clear(sessionDir: Path) { runCatching { Files.deleteIfExists(fileFor(sessionDir)) } }
}
