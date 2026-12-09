package pro.cslauncher.app.ui

import org.junit.Assert.*
import org.junit.Test
import pro.cslauncher.app.ui.screens.WorldPoint
import pro.cslauncher.app.ui.screens.projectWorld
import pro.cslauncher.app.ui.screens.groundAnchor
import kotlin.math.cos

class VoxelWorldTest {
    @Test fun groundAnchorMatchesProjectedPlayerFeet() {
        for (pitch in listOf(.3f, .36f, .42f)) for ((w, h) in listOf(180f to 200f, 90f to 130f)) {
            val scale = minOf(w / 31f, h / 41f)
            val ground = groundAnchor(17f, h, w, pitch)
            assertEquals(17f + h / 2f + 16f * cos(pitch) * scale, ground, .0001f)
            assertEquals(0f, projectWorld(WorldPoint(0f, 0f, 0f), -.22f, pitch).y, .0001f)
        }
    }
    @Test fun changingCameraMovesWorldInThreeDimensions() {
        val point = WorldPoint(20f, 8f, 40f)
        val a = projectWorld(point, -.22f, .36f)
        val b = projectWorld(point, .02f, .42f)
        assertNotEquals(a.x, b.x)
        assertNotEquals(a.y, b.y)
        assertNotEquals(a.depth, b.depth)
        assertTrue(listOf(b.x,b.y,b.depth).all { it.isFinite() })
    }
}
