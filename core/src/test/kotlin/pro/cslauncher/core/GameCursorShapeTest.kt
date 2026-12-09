package pro.cslauncher.core

import pro.cslauncher.core.controls.DynamicCursor
import pro.cslauncher.core.controls.GameCursorShape
import pro.cslauncher.core.settings.CursorSettings
import kotlin.test.*

class GameCursorShapeTest {
    /** The native side (csglfw.c / cssdl3.c) sends GLFW standard shape - GLFW_ARROW_CURSOR; this order is that ABI. */
    @Test fun nativeIdsFollowGlfwOrder() {
        assertEquals(listOf("ARROW", "IBEAM", "CROSSHAIR", "HAND", "RESIZE_EW", "RESIZE_NS", "RESIZE_NWSE", "RESIZE_NESW", "RESIZE_ALL", "NOT_ALLOWED"),
            GameCursorShape.entries.map { it.name })
        assertEquals(GameCursorShape.ARROW, GameCursorShape.fromNative(-1))
        assertEquals(GameCursorShape.ARROW, GameCursorShape.fromNative(99))
        assertEquals(GameCursorShape.IBEAM, GameCursorShape.fromNative(1))
    }

    @Test fun dynamicShapeOnlyWhenEnabledAndNotPlainArrow() {
        val c = DynamicCursor(CursorSettings(followGameCursor = true))
        assertNull(c.dynamicShape)
        c.gameShape = GameCursorShape.HAND; assertEquals(GameCursorShape.HAND, c.dynamicShape)
        c.settings = c.settings.copy(followGameCursor = false); assertNull(c.dynamicShape)
        c.settings = c.settings.copy(followGameCursor = true); c.gameShape = GameCursorShape.ARROW; c.gameCustomImage = true
        assertEquals(GameCursorShape.ARROW, c.dynamicShape)
    }
}
