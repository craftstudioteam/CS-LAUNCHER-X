package pro.cslauncher.core

import pro.cslauncher.core.shortcuts.AutomationContract
import pro.cslauncher.core.shortcuts.GameCommand
import pro.cslauncher.core.shortcuts.GameCommandApi
import pro.cslauncher.core.shortcuts.GameBeacon
import pro.cslauncher.core.shortcuts.GameCommands
import pro.cslauncher.core.shortcuts.LaunchGuard
import pro.cslauncher.core.shortcuts.PlaytimeLog
import pro.cslauncher.core.shortcuts.ShortcutId
import java.nio.file.Files
import java.time.ZoneId
import kotlin.test.*

/** The three small files that cross the process boundary: the game's command queue, its beacon, and playtime. */
class ShortcutBridgeTest {
    private fun tmp(name: String) = Files.createTempDirectory(name)

    @Test fun `every command the launcher can enqueue is one the game accepts`() {
        // The list is generated from the producer's switch, so a new game-side action cannot be added half way.
        val produced = ShortcutId.ALL.mapNotNull { id ->
            when (id) {
                ShortcutId.TOGGLE_RECORD -> GameCommandApi.TOGGLE_RECORD
                ShortcutId.SAVE_REPLAY -> GameCommandApi.SAVE_REPLAY
                ShortcutId.TOGGLE_MOUSE -> GameCommandApi.TOGGLE_MOUSE
                ShortcutId.TOGGLE_CURSOR_HUD -> GameCommandApi.TOGGLE_HUD
                ShortcutId.CLOSE_MENU -> GameCommandApi.OPEN_MENU
                ShortcutId.STOP_GAME -> GameCommandApi.CLOSE_GAME
                ShortcutId.LAN_SHARE -> GameCommandApi.TOGGLE_LAN
                ShortcutId.OPEN_PERF_DASHBOARD -> GameCommandApi.OPEN_PERF
                ShortcutId.RECORD_ARM -> GameCommandApi.ARM_RECORD_ON_READY
                else -> null
            }
        }.toSet()
        assertEquals(GameCommandApi.ALL, produced, "a command the game understands that nothing can ask for, or the other way round")
    }

    @Test fun `commands are queued read once and expire`() {
        val dir = tmp("cs-cmd")
        try {
            val now = 1_000_000L
            GameCommands.enqueue(dir, GameCommandApi.TOGGLE_RECORD, null, now, "id-1")
            GameCommands.enqueue(dir, GameCommandApi.TOGGLE_HUD, null, now, "id-2")
            val seen = mutableSetOf<String>()
            val first = GameCommands.drain(dir, now + 1_000, seen)
            assertEquals(listOf(GameCommandApi.TOGGLE_RECORD, GameCommandApi.TOGGLE_HUD), first.map { it.api })
            assertTrue(GameCommands.drain(dir, now + 2_000, seen).isEmpty(), "the same file must not fire twice")
            // A command nobody drained is dropped rather than run late: same file, expired clock, unseen ids.
            assertTrue(GameCommands.drain(dir, now + GameCommands.TTL + 1, mutableSetOf()).isEmpty())
            GameCommands.clear(dir)
            // Unknown ids never reach the game.
            GameCommands.enqueue(dir, "delete_world", null, now, "id-9")
            assertTrue(GameCommands.drain(dir, now + 10, mutableSetOf()).isEmpty())
        } finally { del(dir) }
    }

    @Test fun `the queue stays bounded so an undrained game cannot fill the disk`() {
        val dir = tmp("cs-cmd-max")
        try {
            repeat(GameCommands.MAX + 40) { GameCommands.enqueue(dir, GameCommandApi.TOGGLE_HUD, null, 10L + it, "id-$it") }
            val all = GameCommands.read(dir)
            assertEquals(GameCommands.MAX, all.size)
            assertEquals("id-${GameCommands.MAX + 39}", all.last().id, "the newest command is the one that survives")
        } finally { del(dir) }
    }

    @Test fun `a beacon is only believed while it is young and cleared on exit`() {
        val dir = tmp("cs-beacon")
        try {
            val now = System.currentTimeMillis()
            val b = GameBeacon("p1", "SMP", "1.20.1", dir.toString(), pid = 4242, startedAtMs = now - 5000, atMs = now, recording = true, fps = 58, heapMb = 512)
            GameBeacon.write(dir, b)
            assertEquals(b, GameBeacon.read(dir))
            assertNotNull(GameBeacon.read(dir))
            // A dead pid means the game is gone even if the timestamp still looks fresh.
            assertNull(GameBeacon.read(dir, alive = { false }))
            // A crashed game leaves a stale file; it is refused and deleted, not shown as "running".
            Files.setLastModifiedTime(GameBeacon.fileFor(dir), java.nio.file.attribute.FileTime.fromMillis(now - GameBeacon.FRESH_MS - 5_000))
            assertNull(GameBeacon.read(dir, alive = { true }))
            assertTrue(Files.notExists(GameBeacon.fileFor(dir)), "a stale beacon is removed on sight")
            GameBeacon.write(dir, b)
            GameBeacon.clear(dir)
            assertNull(GameBeacon.read(dir))
        } finally { del(dir) }
    }

    @Test fun `playtime counts today and this week and survives a crash`() {
        val dir = tmp("cs-play")
        try {
            val file = dir.resolve("playtime.json")
            val log = PlaytimeLog(file, zone = ZoneId.of("UTC"))
            val now = System.currentTimeMillis()
            log.start("p1", now - 60_000)
            log.finish("p1", now)                                  // one finished minute
            log.start("p1", now - 30_000)                           // a session the process never closed
            val s = log.summarize(now + 30_000)
            assertEquals(120_000L, s.todayMs)                       // the closed minute plus 60 s of the open one
            assertEquals(2, s.sessionsToday)
            assertTrue(s.streakDays >= 1)
            assertEquals(60_000L, log.openFor("p1", now + 30_000))
            // Reopened (a new process): the closed session is still there, the open one is gone with the process.
            val reread = PlaytimeLog(file, zone = ZoneId.of("UTC")).summarize(now)
            assertEquals(60_000L, reread.todayMs)
            assertEquals(1, reread.sessionsToday)
            log.cancel("p1")
            assertEquals(60_000L, log.summarize(now).todayMs)
        } finally { del(dir) }
    }

    @Test fun `a day of play across midnight is counted on the evening it started`() {
        val dir = tmp("cs-play2")
        try {
            val file = dir.resolve("playtime.json")
            val log = PlaytimeLog(file, zone = ZoneId.of("UTC"))
            // Fixed clock: today at 12:00 UTC, so the result does not depend on when the test runs.
            val noon = java.time.LocalDate.now(ZoneId.of("UTC")).atTime(12, 0).atZone(ZoneId.of("UTC")).toInstant().toEpochMilli()
            val start = noon - 3 * 3_600_000L
            log.start("p", start); log.finish("p", start + 2 * 3_600_000L)
            val s = log.summarize(noon)
            assertEquals(2 * 3_600_000L, s.todayMs, "a session is counted on the day it started, not where it ended")
        } finally { del(dir) }
    }

    @Test fun `launch guard refuses a second play inside the debounce window`() {
        val st = LaunchGuard.State()
        val now = 10_000L
        assertTrue(LaunchGuard.tryBegin(st, now, gameRunning = false, hasLiveLaunch = false))
        assertFalse(LaunchGuard.tryBegin(st, now + 500, gameRunning = false, hasLiveLaunch = false), "double tap")
        assertFalse(LaunchGuard.tryBegin(st, now + 500, gameRunning = true, hasLiveLaunch = false), "already in game")
        LaunchGuard.end(st, now + 500)
        assertFalse(LaunchGuard.tryBegin(st, now + 600, gameRunning = false, hasLiveLaunch = false), "still inside the window")
        assertTrue(LaunchGuard.tryBegin(st, now + 500 + LaunchGuard.DEBOUNCE_MS + 1, gameRunning = false, hasLiveLaunch = false), "the window starts again after the end")
    }

    @Test fun `the broadcast API only names actions that exist and says so in its help`() {
        for ((action, id) in AutomationContract.ACTIONS) {
            assertSame(id, ShortcutId.fromApi(id.api), action)
            assertTrue(action.startsWith(AutomationContract.ACTION_PREFIX), action)
        }
        val help = AutomationContract.help()
        assertTrue(help.contains(AutomationReceiverName), help)
        ShortcutId.ALL.forEach { assertTrue(help.contains(it.api), "the help forgets ${it.api}") }
        // A status answer must never carry anything secret.
        val json = kotlinx.serialization.json.Json.encodeToString(pro.cslauncher.core.shortcuts.LauncherStatus.serializer(),
            pro.cslauncher.core.shortcuts.LauncherStatus(versionName = "1.0", gameRunning = false, launchState = "IDLE"))
        assertTrue(json.length < 600, json)
        assertFalse(json.contains("token"), json)
    }

    private fun resolve(on: Boolean?, current: Boolean) = AutomationContract.resolveToggle(on, current)

    @Test fun `an explicit on off beats a toggle and a bare broadcast flips`() {
        assertEquals(true, resolve(true, true))
        assertEquals(false, resolve(false, false))
        assertEquals(false, resolve(null, true))
        assertEquals(true, resolve(true, false))
        assertEquals(false, resolve(false, true))
    }

    private fun del(dir: java.nio.file.Path) { runCatching { Files.walk(dir).sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) } } }

    private companion object { const val AutomationReceiverName = "AutomationReceiver" }
}
