package pro.cslauncher.core

import kotlin.test.*
import pro.cslauncher.core.controls.GyroAim
import pro.cslauncher.core.settings.GyroSettings

class GyroAimTest {
    private val s = GyroSettings(enabled = true, deadZone = 0f, smoothingMs = 0f)
    @Test fun integratesAndRemapsLandscape() {
        val a = GyroAim(); assertNull(a.sample(1_000_000_000, 1f, 2f, 1, s))
        val (dx, dy) = a.sample(1_010_000_000, 1f, 2f, 1, s)!!
        assertEquals(-5f, dx, 0.001f); assertEquals(10f, dy, 0.001f)
    }
    @Test fun speedIndependentOfSampleRateAndCanInvert() {
        fun run(dt: Long, count: Int): Float { val a = GyroAim(); a.sample(1_000_000_000, 0f, 1f, 0, s); return (1..count).sumOf { a.sample(1_000_000_000 + it * dt, 0f, 1f, 0, s.copy(invertX = true))!!.first.toDouble() }.toFloat() }
        assertEquals(run(10_000_000, 10), run(20_000_000, 5), 0.001f)
        assertEquals(-50f, run(10_000_000, 10), 0.001f)
    }
    @Test fun stopsDriftAndRejectsStaleOrInvalidSamples() {
        val a = GyroAim(); val z = s.copy(deadZone = .02f)
        assertNull(a.sample(1_000_000_000, 0f, 0f, 0, z))
        assertEquals(0f to 0f, a.sample(1_010_000_000, .01f, -.01f, 0, z))
        assertNull(a.sample(2_000_000_000, 1f, 1f, 0, z))
        assertNull(a.sample(2_010_000_000, Float.NaN, 1f, 0, z))
        assertNull(a.sample(2_020_000_000, 1f, 1f, 0, z))
        a.reset(); assertNull(a.sample(3_000_000_000, 1f, 1f, 0, z))
    }
    @Test fun ringBufferSmoothsJitterLikeZalith2() {
        val a = GyroAim()
        val smooth = GyroSettings(enabled = true, deadZone = 0f, smoothingMs = 25f, smoothing = true, smoothingWindow = 4)
        assertNull(a.sample(1_000_000_000, 0f, 0f, 0, smooth))
        assertEquals(20f, a.sample(1_010_000_000, 0f, 4f, 0, smooth)!!.first, 0.001f) // filled=1 -> 4/1 = 4 -> 4*0.01*500 = 20
        assertEquals(10f, a.sample(1_020_000_000, 0f, 0f, 0, smooth)!!.first, 0.001f) // filled=2 -> (4+0)/2 = 2 -> 10
        assertEquals(6.666f, a.sample(1_030_000_000, 0f, 0f, 0, smooth)!!.first, 0.01f) // filled=3 -> (4+0+0)/3 = 1.333
        assertEquals(5f, a.sample(1_040_000_000, 0f, 0f, 0, smooth)!!.first, 0.001f) // filled=4 -> (4+0+0+0)/4 = 1 -> 5
    }
}
