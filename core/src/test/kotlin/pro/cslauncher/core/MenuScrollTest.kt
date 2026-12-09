package pro.cslauncher.core

import pro.cslauncher.core.controls.*
import pro.cslauncher.core.settings.*
import kotlin.test.*

class MenuScrollTest {
    private fun engine(virtualMouse: Boolean = false): Pair<TouchEngine, RecordingSink> {
        val sink = RecordingSink()
        val cursor = DynamicCursor(CursorSettings().withVirtualMouse(virtualMouse)).also { it.setBounds(2000, 1000) }
        val engine = TouchEngine(DefaultLayouts.defaultTouch(), Geometry(2000, 1000, 2f), TouchSettings(longPressMs = 300), sink, cursor = cursor)
        engine.setCursorGrabbed(false)
        return engine to sink
    }

    @Test fun directVerticalSwipeScrollsWithoutClicking() {
        val (e, s) = engine()
        e.onPointerDown(0, 800f, 500f, 0)
        e.onPointerMove(0, 802f, 440f, 30)
        e.onPointerMove(0, 802f, 380f, 60)
        e.onPointerUp(0, 802f, 380f, 70); e.tick(200)
        assertTrue(s.events.any { it.startsWith("scroll:-") }, "swipe up sends wheel down")
        assertFalse(s.events.any { it.startsWith("mouse:") }, "a swipe must not click or drag the button under it")
        assertEquals(802f, s.ax); assertEquals(380f, s.ay)
    }

    @Test fun reverseAndSlowMotionAccumulateWholeScrollSteps() {
        val (e, s) = engine()
        e.onPointerDown(0, 800f, 500f, 0)
        for (i in 1..6) e.onPointerMove(0, 800f, 500f + 10f * i, i * 10L)
        assertTrue(s.events.any { it == "scroll:1.0" })
        e.onPointerMove(0, 800f, 440f, 80); e.onPointerUp(0, 800f, 440f, 90)
        assertTrue(s.events.any { it.startsWith("scroll:-") }); assertFalse(s.events.any { it.startsWith("mouse:") })
    }

    @Test fun directTapAndHorizontalDragStillClick() {
        val (e, s) = engine()
        e.onPointerDown(0, 800f, 500f, 0); assertTrue(s.events.isEmpty())
        e.onPointerUp(0, 800f, 500f, 50); e.tick(100)
        assertEquals(listOf("mouse:0:down", "mouse:0:up"), s.events)
        s.clear()
        e.onPointerDown(0, 800f, 500f, 200); e.onPointerMove(0, 870f, 503f, 220)
        assertEquals(listOf("mouse:0:down"), s.events)
        e.onPointerUp(0, 900f, 504f, 240)
        assertEquals(listOf("mouse:0:down", "mouse:0:up"), s.events)
        assertFalse(s.events.any { it.startsWith("scroll:") }); assertEquals(900f, s.ax)
    }

    @Test fun holdingBeforeVerticalMovementDragsItemsInsteadOfScrolling() {
        val (e, s) = engine()
        e.onPointerDown(0, 800f, 500f, 0); e.tick(310)
        e.onPointerMove(0, 800f, 390f, 350); e.onPointerUp(0, 800f, 390f, 400)
        assertEquals(listOf("mouse:0:down", "mouse:0:up"), s.events)
        assertEquals(390f, s.ay)
    }

    @Test fun twoFingerSwipeScrollsAtVirtualPointerWithoutRightClick() {
        val (e, s) = engine(virtualMouse = true)
        e.onPointerDown(0, 800f, 500f, 0)
        e.onPointerDown(1, 900f, 500f, 10)
        e.onPointerMove(0, 800f, 430f, 20)
        e.onPointerMove(1, 900f, 430f, 20)
        e.onPointerUp(1, 900f, 430f, 30); e.onPointerUp(0, 800f, 430f, 40); e.tick(100)
        assertEquals(1000f, s.ax); assertEquals(500f, s.ay)
        assertTrue(s.events.any { it.startsWith("scroll:-") })
        assertFalse(s.events.any { it.startsWith("mouse:") }, "scroll must not also click")
    }

    @Test fun rightClickStillWorksAndCancelDoesNotLeaveButtonsDown() {
        val (e, s) = engine(virtualMouse = true)
        e.onPointerDown(0, 800f, 500f, 0); e.onPointerDown(1, 900f, 500f, 10)
        e.onPointerUp(1, 900f, 500f, 20); e.onPointerUp(0, 800f, 500f, 30); e.tick(100)
        assertEquals(listOf("mouse:1:down", "mouse:1:up"), s.events)
        s.clear(); e.onPointerDown(0, 800f, 500f, 200); e.tick(510); e.onPointerCancel(0)
        assertEquals(listOf("mouse:0:down", "mouse:0:up"), s.events)
    }
}
