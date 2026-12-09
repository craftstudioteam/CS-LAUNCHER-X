package pro.cslauncher.core

import pro.cslauncher.core.controls.*
import pro.cslauncher.core.settings.*
import kotlin.test.*

/**
 * Virtual mouse (touchpad pointer) in menus: visibility follows the on/off switch, a tap clicks exactly where the
 * pointer is even if the finger wobbles, holding drags, and every tap is a complete down/up click.
 */
class VirtualMouseTest {
    private val geo = Geometry(2000, 1000, 2f)   // touch slop = 9 dp = 18 px
    private fun engine(on: Boolean, longPressMs: Int = 300): Triple<TouchEngine, RecordingSink, DynamicCursor> {
        val s = RecordingSink()
        val cur = DynamicCursor(CursorSettings().withVirtualMouse(on)).also { it.setBounds(geo.widthPx, geo.heightPx) }
        val e = TouchEngine(DefaultLayouts.defaultTouch(), geo, TouchSettings(longPressMs = longPressMs), s, cursor = cur)
        e.setCursorGrabbed(false)
        return Triple(e, s, cur)
    }

    @Test fun pointerOnlyWhenTheVirtualMouseIsOn() {
        val (_, _, off) = engine(on = false)
        assertFalse(off.visible, "off: never drawn")
        val (eOn, _, on) = engine(on = true)
        assertTrue(on.visible, "on: drawn in menus")
        eOn.setCursorGrabbed(true); assertFalse(on.visible, "hidden while the game captures the mouse")
    }

    @Test fun fingerWobbleDuringATapDoesNotMoveThePointer() {
        val (e, s, cur) = engine(on = true)
        val x0 = cur.x; val y0 = cur.y
        e.onPointerDown(0, 400f, 600f, 0)
        e.onPointerMove(0, 408f, 606f, 30); e.onPointerMove(0, 395f, 611f, 60)   // < 18 px from the start
        e.onPointerUp(0, 395f, 611f, 120)
        assertEquals(x0, cur.x); assertEquals(y0, cur.y)
        e.tick(120 + TouchEngine.CLICK_RELEASE_MS)
        assertEquals(listOf("mouse:0:down", "mouse:0:up"), s.events, "still a click, at the unmoved pointer")
    }

    @Test fun aSlowTapStillClicksAndASlideDoesNot() {
        val (e, s, cur) = engine(on = true, longPressMs = 300)
        e.onPointerDown(0, 400f, 600f, 0); e.onPointerUp(0, 400f, 600f, 280)        // slower than the old 250 ms limit
        e.tick(1000)
        assertEquals(listOf("mouse:0:down", "mouse:0:up"), s.events)
        s.events.clear()
        val x0 = cur.x
        e.onPointerDown(0, 400f, 600f, 2000); e.onPointerMove(0, 430f, 600f, 2020); e.onPointerMove(0, 470f, 600f, 2040)
        e.onPointerUp(0, 470f, 600f, 2060); e.tick(3000)
        assertTrue(s.events.isEmpty(), "a slide moves the pointer and never clicks")
        assertEquals(x0 + 70f, cur.x, "pointer follows the slide (the slop is not lost once sliding)")
    }

    @Test fun holdStillThenSlideDragsAnItem() {
        val (e, s, cur) = engine(on = true, longPressMs = 300)
        val x0 = cur.x
        e.onPointerDown(0, 400f, 600f, 0)
        e.tick(200); assertTrue(s.events.isEmpty(), "not yet a long press")
        e.tick(310); assertEquals(listOf("mouse:0:down"), s.events, "long press holds the left button")
        e.onPointerMove(0, 410f, 600f, 330); e.onPointerMove(0, 500f, 600f, 360)
        assertEquals(x0 + 100f, cur.x, "the held pointer moves with the finger, even inside the slop")
        assertEquals(cur.x, s.ax, "position updates are sent to the game while holding")
        e.onPointerUp(0, 500f, 600f, 400)
        assertEquals(listOf("mouse:0:down", "mouse:0:up"), s.events, "released when the finger lifts")
    }

    @Test fun fastDoubleTapGivesTwoCompleteClicks() {
        val (e, s, _) = engine(on = true)
        e.onPointerDown(0, 400f, 600f, 0); e.onPointerUp(0, 400f, 600f, 40)
        e.onPointerDown(0, 400f, 600f, 55); e.onPointerUp(0, 400f, 600f, 70)          // before the first release was due
        e.tick(200)
        assertEquals(listOf("mouse:0:down", "mouse:0:up", "mouse:0:down", "mouse:0:up"), s.events)
    }

    @Test fun pendingReleaseIsDeliveredWhenTheGameGrabsTheMouse() {
        val (e, s, _) = engine(on = true)
        e.onPointerDown(0, 400f, 600f, 0); e.onPointerUp(0, 400f, 600f, 40)          // e.g. a tap on "Back to game"
        e.setCursorGrabbed(true)
        assertEquals(listOf("mouse:0:down", "mouse:0:up"), s.events, "no button is left stuck down")
        assertFalse(e.needsTicks)
    }

    @Test fun directTouchWhenOffPressesWhereTheFingerIs() {
        val (e, s, cur) = engine(on = false)
        e.onPointerDown(0, 333f, 222f, 0)
        assertEquals(333f, s.ax); assertEquals(222f, s.ay); assertTrue(s.events.isEmpty())
        e.onPointerUp(0, 333f, 222f, 40); e.tick(80)
        assertEquals(listOf("mouse:0:down", "mouse:0:up"), s.events)
        assertFalse(cur.visible)
    }

    @Test fun pointerDefaultsMatchAClassicDesktopArrow() {
        val c = CursorSettings()
        assertEquals(24f, c.sizeDp); assertEquals(CursorShape.ARROW, c.shape); assertEquals(0xFFFFFFFF, c.colorArgb)
        assertFalse(c.clickAnimation, "no ripple by default")
    }

    @Test fun tapAndRightClickSyncExactPointerPositionBeforePressing() {
        val (e, s, cur) = engine(on = true, longPressMs = 300)
        // Even if no slide has happened since enabling virtual mouse (s.ax/s.ay still -1), tapping syncs (cur.x, cur.y) first.
        assertEquals(-1f, s.ax); assertEquals(-1f, s.ay)
        e.onPointerDown(0, 200f, 700f, 0); e.onPointerUp(0, 200f, 700f, 50); e.tick(200)
        assertEquals(cur.x, s.ax); assertEquals(cur.y, s.ay)
        assertEquals(listOf("mouse:0:down", "mouse:0:up"), s.events)

        // Long-press drag also syncs pointer position before holding button 0.
        val (e2, s2, cur2) = engine(on = true, longPressMs = 300)
        e2.onPointerDown(0, 200f, 700f, 0); e2.tick(320)
        assertEquals(cur2.x, s2.ax); assertEquals(cur2.y, s2.ay)
        assertEquals(listOf("mouse:0:down"), s2.events)
    }

    @Test fun cursorCoordMapperAlignsNativeScaledCustomAspectAndCutoutSurfaces() {
        // 1. Native 2408x1080 (screenshot geometry: Singleplayer/Multiplayer/IAS button hitboxes): exact 1:1.
        val native = CursorCoordMapper(2408, 1080, 2408, 1080)
        assertEquals(1302.0, native.toGameX(1302f), 0.01)
        assertEquals(503.0, native.toGameY(503f), 0.01)
        assertEquals(1756.0, native.toGameX(1756f), 0.01)
        assertEquals(644.0, native.toGameY(644f), 0.01)

        // 2. Render scale 0.75 (1806x810) and Balanced 0.85 (2046x918): fractional screen position is identical.
        for (scale in listOf(0.70f, 0.75f, 0.85f, 1.0f)) {
            val (rw, rh) = CursorCoordMapper.renderSize(2408, 1080, scale)
            assertEquals(0, rw % 2); assertEquals(0, rh % 2)
            val m = CursorCoordMapper(2408, 1080, rw, rh)
            val gx = m.toGameX(1756f); val gy = m.toGameY(644f)
            assertEquals(1756.0 / 2408.0, gx / rw, 1e-3, "scale=$scale X")
            assertEquals(644.0 / 1080.0, gy / rh, 1e-3, "scale=$scale Y")
            assertEquals(1756f, m.toOverlayX(gx), 0.5f, "round-trip X at scale=$scale")
            assertEquals(644f, m.toOverlayY(gy), 0.5f, "round-trip Y at scale=$scale")
        }

        // 3. Explicit 16:9 custom resolution (1280x720) on a 20:9 (2408x1080) phone: separate X and Y scales.
        val (cw, ch) = CursorCoordMapper.renderSize(2408, 1080, 0.85f, customWidth = 1280, customHeight = 720)
        assertEquals(1280 to 720, cw to ch)
        val custom = CursorCoordMapper(2408, 1080, cw, ch)
        assertEquals(640.0, custom.toGameX(1204f), 0.01, "centre X maps to centre of 1280")
        assertEquals(360.0, custom.toGameY(540f), 0.01, "centre Y maps to centre of 720")
        assertEquals(1806f, custom.toOverlayX(custom.toGameX(1806f)), 0.5f)
        assertEquals(810f, custom.toOverlayY(custom.toGameY(810f)), 0.5f)

        // 4. Display cutout offset (surface starts 88 px right of overlay) + edge clamping.
        val cutout = CursorCoordMapper(2320, 1080, 2320, 1080, offsetX = 88, offsetY = 0)
        assertEquals(0.0, cutout.toGameX(40f), "touch inside cutout bar clamps to 0")
        assertEquals(500.0, cutout.toGameX(588f), 0.01)
        assertEquals(588f, cutout.toOverlayX(500.0), 0.01f)
        assertEquals(2319.0, cutout.toGameX(5000f), "clamped to renderWidth - 1")
    }
}
