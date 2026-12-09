package pro.cslauncher.core

import pro.cslauncher.core.shortcuts.Availability
import pro.cslauncher.core.shortcuts.ShortcutConfig
import pro.cslauncher.core.shortcuts.ShortcutId
import pro.cslauncher.core.shortcuts.ShortcutPolicy
import kotlin.test.*

/**
 * The policy is what makes "no dead buttons" testable: every refusal has to name itself, and every action has to be
 * reachable when nothing stands in the way. If a future entry appears in the catalog without a reason string, or a
 * switch stops meaning anything, one of these tests fails.
 */
class ShortcutPolicyTest {
    private val all = ShortcutConfig()

    /** Everything switched on: the tests below then exercise the *other* rules, not the default-off choices. */
    private val onAll = ShortcutConfig(enabled = ShortcutId.ALL.associate { it.api to true })

    @Test fun `everything is available with a game running and an instance`() {
        for (id in ShortcutId.ALL) {
            val v = ShortcutPolicy.verdict(id, onAll, gameRunning = true, hasProfile = true)
            assertEquals(Availability.OK, v.availability, "${id.api} refused: ${v.reason}")
        }
    }

    @Test fun `a switched off action is refused and says where to switch it on`() {
        for (id in ShortcutId.ALL) {
            val cfg = all.withEnabled(id, false)
            val v = ShortcutPolicy.verdict(id, cfg, gameRunning = true, hasProfile = true)
            assertEquals(Availability.OFF, v.availability, id.api)
            assertNotNull(v.reason, id.api)
            assertTrue(v.reason!!.contains("Advanced shortcuts"), "${id.api}: ${v.reason}")
        }
    }

    @Test fun `game-only actions explain that the game is closed`() {
        val cfg = onAll
        for (id in ShortcutId.ALL.filter { it.needsGame }) {
            val v = ShortcutPolicy.verdict(id, cfg, gameRunning = false, hasProfile = true)
            assertEquals(Availability.NO_GAME, v.availability, id.api)
            assertNotNull(v.reason, id.api)
        }
        // ...and they are allowed again once a game is up.
        assertEquals(Availability.OK, ShortcutPolicy.verdict(ShortcutId.STOP_GAME, onAll, gameRunning = true).availability)
    }

    @Test fun `playing needs an instance and says so`() {
        for (id in listOf(ShortcutId.QUICK_PLAY, ShortcutId.PLAY_PROFILE, ShortcutId.FIX_AND_LAUNCH)) {
            val v = ShortcutPolicy.verdict(id, onAll, gameRunning = false, hasProfile = false)
            assertEquals(Availability.NO_PROFILE, v.availability, id.api)
            assertEquals("Create an instance first", v.reason)
        }
    }

    @Test fun `free launcher shortcuts do not require activation`() {
        for (id in listOf(ShortcutId.QUICK_PLAY, ShortcutId.TOGGLE_RECORD, ShortcutId.STOP_GAME, ShortcutId.TOGGLE_BOOST, ShortcutId.JOIN_WORLD)) {
            assertEquals(Availability.OK, ShortcutPolicy.verdict(id, onAll, gameRunning = true).availability, id.api)
        }
    }

    @Test fun `automation is dead until the player allows it and says which switch it needs`() {
        val v = ShortcutPolicy.verdict(ShortcutId.QUICK_PLAY, onAll, fromAutomation = true)
        assertEquals(Availability.AUTOMATION_OFF, v.availability)
        assertEquals("Automation is not allowed for this launcher", v.reason)
        assertEquals(Availability.OK, ShortcutPolicy.verdict(ShortcutId.QUICK_PLAY, onAll.copy(automation = true), fromAutomation = true).availability)
    }

    @Test fun `a link that does not say which instance is refused instead of guessing`() {
        val v = ShortcutPolicy.verdict(ShortcutId.PLAY_PROFILE, onAll, hasRequest = false)
        assertEquals(Availability.BAD_REQUEST, v.availability)
        assertNotNull(v.reason)
        assertTrue(v.reason!!.contains("cslauncher://play/"), v.reason!!)
    }

    @Test fun `toggle state text is short enough for a tile and never null for a toggle`() {
        for (id in ShortcutId.ALL.filter { it.toggle }) {
            for (on in listOf(true, false)) {
                val t = ShortcutPolicy.stateText(id, on)
                assertNotNull(t, id.api)
                assertTrue(t.length <= 16, "${id.api}: '$t' is too long for a tile")
            }
        }
        assertNull(ShortcutPolicy.stateText(ShortcutId.QUICK_PLAY, true))
    }

    @Test fun `titles and hints exist for every action and fit the surfaces`() {
        for (id in ShortcutId.ALL) {
            assertTrue(id.title.isNotBlank() && id.title.length <= 22, "${id.api} title '${id.title}'")
            assertTrue(id.hint.length >= 8, "${id.api} hint '${id.hint}'")
            assertTrue(id.api.matches(Regex("[a-z0-9_]{3,32}")), id.api)
            assertNotNull(ShortcutGroupLabel.of(id), id.api)
        }
        assertEquals(ShortcutId.ALL.size, ShortcutId.ALL.map { it.api }.distinct().size, "duplicate api names")
    }

    @Test fun `the spec carries the reason a row cannot be tapped`() {
        val off = ShortcutPolicy.spec(ShortcutId.QUICK_PLAY, all.withEnabled(ShortcutId.QUICK_PLAY, false))
        assertFalse(off.canTap)
        assertFalse(off.enabled)
        assertNotNull(off.unavailableReason, "a row must say where the switch is")
        assertTrue(off.unavailableReason!!.contains("Advanced shortcuts"), off.unavailableReason!!)
        val noGame = ShortcutPolicy.spec(ShortcutId.STOP_GAME, onAll, gameRunning = false)
        assertTrue(noGame.enabled, "the player switched it on, so the row stays on the widget")
        assertFalse(noGame.available, "but a tap now would do nothing")
        assertFalse(noGame.canTap)
        assertEquals("Minecraft is not running", noGame.unavailableReason)
    }

    private object ShortcutGroupLabel {
        fun of(id: ShortcutId): String? = id.group.label.takeIf { it.isNotBlank() }
    }
}
