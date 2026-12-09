package pro.cslauncher.core

import pro.cslauncher.core.shortcuts.ShortcutConfig
import pro.cslauncher.core.shortcuts.ShortcutId
import pro.cslauncher.core.shortcuts.ShortcutStore
import pro.cslauncher.core.util.CsJson
import java.nio.file.Files
import kotlin.test.*

/** The switches behind every entry point, plus the file that carries them between processes. */
class ShortcutConfigTest {
    @Test fun `defaults are not written to the file so new actions can appear later`() {
        val empty = ShortcutConfig()
        assertTrue(empty.enabled.isEmpty(), "the stored config should hold only explicit answers")
        assertTrue(empty.enabledFor(ShortcutId.OPEN_WORLDS))
        assertFalse(empty.enabledFor(ShortcutId.QUICK_PLAY))
        val on = empty.withEnabled(ShortcutId.QUICK_PLAY, true)
        assertEquals(mapOf(ShortcutId.QUICK_PLAY.api to true), on.enabled)
        // Turning a default-on action off, then on again, leaves no trace at all.
        assertEquals(empty, empty.withEnabled(ShortcutId.OPEN_WORLDS, false).withEnabled(ShortcutId.OPEN_WORLDS, true))
        // ...while an action that defaults to off records the answer that differs from the default only.
        assertEquals(empty, empty.withEnabled(ShortcutId.QUICK_PLAY, false))
    }

    @Test fun `an unknown key in the file is ignored not fatal`() {
        val json = """{"schemaVersion":1,"enabled":{"quick_play":true,"from_a_future_version":true}}"""
        val cfg = CsJson.decodeFromString(ShortcutConfig.serializer(), json)
        assertTrue(cfg.enabledFor(ShortcutId.QUICK_PLAY))
        assertFalse(ShortcutConfig().enabledFor(ShortcutId.STOP_GAME))     // untouched default
    }

    @Test fun `the store writes atomically and reads back what another process would see`() {
        val dir = Files.createTempDirectory("cs-shortcuts")
        try {
            val a = ShortcutStore(dir.resolve("shortcuts.json"))
            a.update { it.copy(enabled = mapOf(ShortcutId.QUICK_PLAY.api to true), automation = true, persistentNotification = true) }
            // A tile or a widget lives in another instance of the class: reload() must see the file, not a cache.
            val b = ShortcutStore(dir.resolve("shortcuts.json"))
            assertTrue(b.state.value.automation)
            assertTrue(b.state.value.enabledFor(ShortcutId.QUICK_PLAY))
            assertTrue(b.state.value.widgetLiveRefresh)   // default, not stored
            a.update { it.copy(armRecord = true) }
            assertTrue(b.reload().armRecord)
            assertFalse(b.reload().consumedArm().armRecord)
            assertFalse(Files.exists(dir.resolve("shortcuts.json.corrupt-marker")))
        } finally { runCatching { Files.walk(dir).sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) } } }
    }

    @Test fun `a damaged config file is kept as a copy and the launcher still starts`() {
        val dir = Files.createTempDirectory("cs-shortcuts-bad")
        try {
            val f = dir.resolve("shortcuts.json")
            Files.writeString(f, "{ this is not json")
            val store = ShortcutStore(f)
            assertEquals(ShortcutConfig(), store.state.value)
            val copies = Files.list(dir).filter { it.fileName.toString().startsWith("shortcuts.corrupt-") }.count()
            assertEquals(1L, copies, "the unreadable file should have been kept for the player")
            store.update { it.copy(automation = true) }
            assertTrue(ShortcutStore(f).reload().automation, "a write after damage must work")
        } finally { runCatching { Files.walk(dir).sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) } } }
    }

    @Test fun `dynamic shortcut list is clamped ordered and never holds an instance-only action`() {
        val cfg = ShortcutConfig(dynamic = listOf(ShortcutId.OPEN_WORLDS.api, ShortcutId.QUICK_PLAY.api),
            enabled = mapOf(ShortcutId.QUICK_PLAY.api to true))
        val ids = cfg.dynamicIds(max = 5)
        assertEquals(ShortcutId.OPEN_WORLDS, ids.first())
        assertEquals(ShortcutId.QUICK_PLAY, ids[1])
        assertTrue(ids.size <= 5)
        assertTrue(ShortcutId.PLAY_PROFILE !in ids, "per-instance shortcuts are published separately, with their own labels")
        assertTrue(ShortcutId.OPEN_MOD_BROWSER in cfg.dynamicIds(max = 5).drop(2), "enabled actions fill the free slots")
        // A player's old order survives an update: unknown names are dropped, not fatal.
        assertEquals(listOf(ShortcutId.OPEN_WORLDS) + emptyList(), cfg.copy(dynamic = listOf("open_worlds", "made_up_action")).dynamicIds(max = 1))
    }

    @Test fun `locking an instance is a set that does not grow forever`() {
        var cfg = ShortcutConfig()
        cfg = cfg.withLock("a", true).withLock("b", true).withLock("a", true)
        assertEquals(listOf("a", "b"), cfg.lockedProfiles)
        cfg = cfg.withLock("a", false)
        assertEquals(listOf("b"), cfg.lockedProfiles)
        assertFalse(cfg.isLocked("a"))
        assertTrue(cfg.isLocked("b"))
    }
}
