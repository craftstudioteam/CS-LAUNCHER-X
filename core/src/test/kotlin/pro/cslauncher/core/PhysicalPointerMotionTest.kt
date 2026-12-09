package pro.cslauncher.core

import kotlin.test.*
import pro.cslauncher.core.controls.DynamicCursor
import pro.cslauncher.core.controls.PhysicalPointerMotion
import pro.cslauncher.core.settings.CursorSettings

class PhysicalPointerMotionTest {
    @Test fun reopeningGuiAndMovingFromOldAndroidPositionDoesNotJump() {
        val c = DynamicCursor(CursorSettings()); c.setBounds(1000, 600)
        val input = PhysicalPointerMotion()
        c.onGrabChanged(false)
        assertNull(input.absolute(7, 70f, 100f)) // stale Android pointer location, not the game cursor
        val (dx, dy) = input.absolute(7, 73f, 98f)!!
        c.moveAbsolute(c.x + dx, c.y + dy)
        assertEquals(503f, c.x); assertEquals(298f, c.y)
        // The game warps its pointer; Android's position remains unchanged.
        c.syncFromGame(300f, 200f)
        val (nextX, nextY) = input.absolute(7, 75f, 101f)!!
        c.moveAbsolute(c.x + nextX, c.y + nextY)
        assertEquals(302f, c.x); assertEquals(203f, c.y)
    }
    @Test fun capturedMouseUsesRelativeMovementWithoutVirtualMouseSensitivity() {
        val c = DynamicCursor(CursorSettings(sensitivity = 3f)); c.setBounds(100, 100); c.onGrabChanged(false)
        val input = PhysicalPointerMotion(); val (dx, dy) = input.captured(1, 8f, -5f)!!
        c.moveAbsolute(c.x + dx, c.y + dy)
        assertEquals(58f, c.x); assertEquals(45f, c.y)
        c.moveAbsolute(c.x + 1000f, c.y - 1000f)
        assertEquals(99f, c.x); assertEquals(0f, c.y)
    }
    @Test fun captureLossDeviceDisconnectAndMultipleMiceRebaselineSafely() {
        val input = PhysicalPointerMotion()
        assertNull(input.absolute(1, 10f, 20f)); assertNull(input.absolute(2, 500f, 300f))
        assertEquals(2f to 3f, input.absolute(1, 12f, 23f))
        assertEquals(5f to -2f, input.absolute(2, 505f, 298f))
        assertEquals(4f to 1f, input.captured(1, 4f, 1f))
        assertNull(input.absolute(1, 12f, 23f))
        input.removeDevice(2); assertNull(input.absolute(2, 700f, 400f))
        input.reset(); assertNull(input.absolute(1, 50f, 50f))
        assertNull(input.absolute(1, Float.NaN, 10f)); assertNull(input.absolute(1, 60f, 60f))
    }
}
