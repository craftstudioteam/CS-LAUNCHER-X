package pro.cslauncher.core.shortcuts

import kotlinx.serialization.Serializable
import pro.cslauncher.core.util.CsJson
import pro.cslauncher.core.util.FsUtil
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes

/**
 * A tiny "the game is here now" file, written by the game process and read by everything outside it: Quick Settings
 * tiles, home-screen widgets, the notification, the automation receiver and the launcher's own screens.
 *
 * It exists so those entry points never have to ask a service, hold a binder or keep a poll loop running: one small
 * JSON file, rewritten every few seconds while the game plays and deleted when the game exits. A reader decides with
 * [isFresh] instead of trusting that a file exists, so a game that was killed - or a phone that rebooted - cannot
 * leave a tile showing "Minecraft running".
 */
@Serializable
data class GameBeacon(
    val profileId: String,
    val profileName: String,
    val versionId: String,
    /** Folder the game's log, plan and command queue live in (absolute path). */
    val sessionDir: String,
    val pid: Int,
    val startedAtMs: Long,
    val atMs: Long,
    /** Which process owns the game: ":game" for Java Edition, ":horizon" for the CS Engine. */
    val process: String = "game",
    val recording: Boolean = false,
    val rendererId: String? = null,
    val fps: Int = -1,
    /** Game JVM heap in use, in megabytes, when the game reports it. */
    val heapMb: Int = -1,
    val renderScalePercent: Int = 100,
    /** Multiplayer address the game is connected to, if any (never a LAN or relay-only address). */
    val serverAddress: String? = null,
    val worldFolder: String? = null,
    val sharingWorld: Boolean = false,
) {
    companion object {
        const val FILE = "game-live.json"
        /** A beacon younger than this is treated as "the game is there": the game writes it every 3 s. */
        const val FRESH_MS = 12_000L

        fun fileFor(dir: Path): Path = dir.resolve(FILE)

        /** One writer, one reader: the same serializer both encodes and decodes this file. */
        fun json(b: GameBeacon): String = CsJson.encodeToString(GameBeacon.serializer(), b)

        fun read(dir: Path, alive: (Int) -> Boolean = { true }): GameBeacon? = runCatching {
            val f = fileFor(dir)
            if (!Files.isRegularFile(f)) return null
            val b = CsJson.decodeFromString(GameBeacon.serializer(), FsUtil.readText(f))
            if (!isFresh(b, f, System.currentTimeMillis(), alive)) { if (stale(dir)) Files.deleteIfExists(f); return null }
            b
        }.getOrNull()

        /** Fresh by timestamp, and the owner process must still be alive if the reader can check that. */
        fun isFresh(b: GameBeacon, file: Path, nowMs: Long, alive: (Int) -> Boolean = { true }): Boolean =
            nowMs - b.atMs <= FRESH_MS && nowMs >= b.atMs - FRESH_MS && runCatching {
                Files.getLastModifiedTime(file).toMillis() >= b.startedAtMs
            }.getOrDefault(true) && alive(b.pid)

        /** Deletes the beacon; a stale file from a killed process is removed on sight, not on a timer. */
        fun write(dir: Path, b: GameBeacon) { runCatching { pro.cslauncher.core.util.FsUtil.writeAtomic(fileFor(dir), json(b)) } }

        fun clear(dir: Path) { runCatching { Files.deleteIfExists(fileFor(dir)) } }

        /**
         * True when the file is there but too old: the game died without cleaning up (a crash, a force stop, a
         * battery pull). The reader shows "not running" and may delete it.
         */
        fun stale(dir: Path, nowMs: Long = System.currentTimeMillis()): Boolean = runCatching {
            val f = fileFor(dir)
            if (!Files.isRegularFile(f)) return false
            val t = Files.readAttributes(f, BasicFileAttributes::class.java).lastModifiedTime().toMillis()
            nowMs - t > FRESH_MS
        }.getOrDefault(false)
    }
}
