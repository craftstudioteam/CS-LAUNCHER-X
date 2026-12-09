package pro.cslauncher.app.ui

import android.view.Surface
import org.junit.Assert.*
import org.junit.Test
import pro.cslauncher.app.ui.screens.StageMotionFilter

class StageMotionTest {
    @Test fun calibratesSmoothsAndBoundsMotion() {
        val f = StageMotionFilter()
        val first = f.sample(2f, 5f, Surface.ROTATION_0)
        assertEquals(0f, first.x, .001f)
        assertEquals(0f, first.y, .001f)
        val one = f.sample(20f, -20f, Surface.ROTATION_0)
        assertTrue(one.x > 0f && one.x < 1f)
        assertTrue(one.y < 0f && one.y > -1f)
        repeat(150) { f.sample(200f, -200f, Surface.ROTATION_0) }
        val last = f.sample(200f, -200f, Surface.ROTATION_0)
        assertTrue(last.x <= 1f && last.y >= -1f)
        assertEquals(last, f.sample(Float.NaN, 0f, Surface.ROTATION_0))
    }
    @Test fun rotationRecalibratesAndMapsLandscapeAxes() {
        val f = StageMotionFilter()
        f.sample(0f, 0f, Surface.ROTATION_0)
        val reset = f.sample(1f, 2f, Surface.ROTATION_90)
        assertEquals(0f, reset.x, .001f)
        val rotated = f.sample(1f, 6f, Surface.ROTATION_90)
        assertTrue(rotated.x < 0f)
    }
}
