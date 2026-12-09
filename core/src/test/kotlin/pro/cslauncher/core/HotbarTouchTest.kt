package pro.cslauncher.core

import pro.cslauncher.core.controls.*
import pro.cslauncher.core.settings.TouchSettings
import kotlin.test.*

class HotbarTouchTest {
    private fun point(m: CursorCoordMapper, scaleSetting: Int, unicode: Boolean, slot: Int): Pair<Float, Float> {
        val scale = JavaHotbarGeometry.guiScale(m.renderWidth, m.renderHeight, scaleSetting, unicode)
        val guiW = (m.renderWidth + scale - 1) / scale
        val guiH = (m.renderHeight + scale - 1) / scale
        val left = guiW / 2 - 91
        return (m.offsetX + (left + 11 + 20 * slot).toFloat() * m.surfaceWidth / guiW) to
            (m.offsetY + (guiH - 11f) * m.surfaceHeight / guiH)
    }

    @Test fun allNineSlotsTrackActualMinecraftHudAtDifferentScalesAndResolutions() {
        val configs = listOf(
            CursorCoordMapper(2400, 1080, 2400, 1080) to 0,
            CursorCoordMapper(2400, 1080, 1200, 540) to 0,
            CursorCoordMapper(2400, 1080, 854, 480) to 2,
            CursorCoordMapper(1901, 901, 1278, 718, 33, 17) to 1,
            CursorCoordMapper(1901, 901, 1278, 718, 33, 17) to 3,
        )
        for ((m, setting) in configs) for (slot in 0..8) {
            val (x, y) = point(m, setting, false, slot)
            assertEquals(slot, JavaHotbarGeometry.slotAt(m, setting, false, x, y), "mapper=$m scale=$setting slot=$slot")
        }
        assertEquals(4, JavaHotbarGeometry.guiScale(2400, 1080, 0, false))
        assertEquals(2, JavaHotbarGeometry.guiScale(2400, 1080, 2, false))
        assertEquals(4, JavaHotbarGeometry.guiScale(2400, 1080, 3, true))
        assertEquals(2, JavaHotbarGeometry.guiScale(854, 480, 0, false))
    }

    @Test fun boundaryAndSurfaceOffsetDoNotGrabOtherTouches() {
        val m = CursorCoordMapper(1920, 1080, 1280, 720, 30, 10)
        val scale = JavaHotbarGeometry.guiScale(1280, 720, 0, false)
        val w = (1280 + scale - 1) / scale; val h = (720 + scale - 1) / scale
        fun xy(gx: Float, gy: Float) = (30 + gx * 1920 / w) to (10 + gy * 1080 / h)
        val left = w / 2 - 91
        val (firstX, firstY) = xy(left.toFloat(), h - 11f)
        assertEquals(0, JavaHotbarGeometry.slotAt(m, 0, false, firstX, firstY))
        val (lastX, lastY) = xy(left + 181.9f, h - 11f)
        assertEquals(8, JavaHotbarGeometry.slotAt(m, 0, false, lastX, lastY))
        val (outsideX, _) = xy(left - 0.2f, h - 11f)
        assertNull(JavaHotbarGeometry.slotAt(m, 0, false, outsideX, firstY))
        val (_, aboveY) = xy(left + 10f, h - 24f)
        assertNull(JavaHotbarGeometry.slotAt(m, 0, false, firstX, aboveY))
        assertNull(JavaHotbarGeometry.slotAt(m, 0, false, 0f, 0f))
    }

    @Test fun readsGuiScaleUnicodeAndReboundKeysWithoutGuessingUnboundKeys() {
        val config = JavaHotbarOptions.fromOptions(mapOf(
            "guiScale" to "3", "forceUnicodeFont" to "true",
            "key_key.hotbar.1" to "key.keyboard.r", "key_key.hotbar.2" to "key.mouse.right",
            "key_key.hotbar.3" to "key.keyboard.unknown", "key_key.hotbar.4" to "5"))
        assertEquals(3, config.guiScale); assertTrue(config.forceUnicode)
        assertEquals(InputAction.Key(82), config.bindings[0]); assertEquals(InputAction.Mouse(1), config.bindings[1])
        assertNull(config.bindings[2]); assertEquals(InputAction.Key(52), config.bindings[3])
        assertEquals(InputAction.Key(53), config.bindings[4])
        assertEquals(JavaHotbarOptions(), JavaHotbarOptions.fromOptions(emptyMap()))
    }

    @Test fun tapAndDragSelectSlotsWithoutMovingCameraWhileOtherFingerMoves() {
        val sink = RecordingSink(); val m = CursorCoordMapper(2000, 1000, 1280, 720)
        val engine = TouchEngine(DefaultLayouts.defaultTouch(), Geometry(2000, 1000, 2f), TouchSettings(), sink)
        val selected = mutableListOf<Int>()
        engine.hotbarTouch = object : HotbarTouch {
            override fun slotAt(x: Float, y: Float) = JavaHotbarGeometry.slotAt(m, 0, false, x, y)
            override fun select(slot: Int) { selected += slot; engine.tracker.tapKey(Glfw.KEY_0 + slot + 1) }
        }
        assertTrue(engine.visibleElements().none { it.first.id.startsWith("hotbar") }, "old fixed hitboxes are gone")
        val move = engine.visibleElements().first { it.first.id == "move" }.second
        engine.onPointerDown(1, move.cx, move.cy, 0)
        engine.onPointerMove(1, move.cx, move.top - 60, 1)
        val (x1, y) = point(m, 0, false, 0)
        engine.onPointerDown(2, x1, y, 2)
        assertEquals(listOf(0), selected)
        engine.onPointerMove(2, x1 + 1, y, 3)
        assertEquals(listOf(0), selected, "no repeat while remaining in same slot")
        val (x4, _) = point(m, 0, false, 3)
        engine.onPointerMove(2, x4, y, 4)
        val (x9, _) = point(m, 0, false, 8)
        engine.onPointerMove(2, x9, y, 5)
        engine.tick(1000)
        engine.onPointerUp(2, x9, y, 1001)
        assertEquals(listOf(0, 3, 8), selected)
        assertEquals(0f, sink.dx); assertEquals(0f, sink.dy)
        assertTrue(sink.events.containsAll(listOf("key:49:down", "key:49:up", "key:52:down", "key:52:up", "key:57:down", "key:57:up")))
        assertFalse(sink.events.any { it.startsWith("mouse:") }, "holding the hotbar never attacks")
        assertEquals(1, engine.activePointerCount, "the movement finger stays active")
        engine.onPointerUp(1, move.cx, move.cy, 1002)
    }

    @Test fun hotbarGestureDoesNotLeakIntoMenusOrAfterCancel() {
        val sink = RecordingSink(); val m = CursorCoordMapper(2000, 1000, 1280, 720)
        val engine = TouchEngine(DefaultLayouts.defaultTouch(), Geometry(2000, 1000, 2f), TouchSettings(), sink)
        val selected = mutableListOf<Int>()
        engine.hotbarTouch = object : HotbarTouch {
            override fun slotAt(x: Float, y: Float) = JavaHotbarGeometry.slotAt(m, 0, false, x, y)
            override fun select(slot: Int) { selected += slot }
        }
        val (x, y) = point(m, 0, false, 1); val (x2, _) = point(m, 0, false, 2)
        engine.onPointerDown(1, x, y, 0); engine.setCursorGrabbed(false)
        engine.onPointerMove(1, x2, y, 1); assertEquals(listOf(1), selected)
        engine.onPointerDown(2, x, y, 2); engine.onPointerUp(2, x, y, 3)
        assertTrue(sink.events.contains("mouse:0:down"), "menus still use normal direct touch")
        engine.setCursorGrabbed(true); engine.overlayHidden = true
        engine.onPointerDown(3, x2, y, 4); engine.onPointerCancel(3)
        assertEquals(listOf(1, 2), selected, "hotbar remains usable when overlay controls are hidden")
    }

    @Test fun explicitCustomControlsStillTakePriority() {
        val control = ControlElement("custom", x = 0.5f, y = 0.5f, actions = listOf(InputAction.Key(Glfw.KEY_Q)))
        val layout = ControlLayout(id = "custom", name = "Custom", modes = mapOf("game" to listOf(control)))
        val sink = RecordingSink(); val engine = TouchEngine(layout, Geometry(1000, 500, 1f), TouchSettings(), sink)
        engine.hotbarTouch = object : HotbarTouch {
            override fun slotAt(x: Float, y: Float) = 4
            override fun select(slot: Int) { fail("overlaid control must win") }
        }
        engine.onPointerDown(0, 500f, 250f, 0); engine.onPointerUp(0, 500f, 250f, 1)
        assertEquals(listOf("key:81:down", "key:81:up"), sink.events)
    }
}
