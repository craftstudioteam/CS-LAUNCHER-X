package pro.cslauncher.core

import kotlin.test.*
import pro.cslauncher.core.settings.Resolutions

class ResolutionsTest {
    @Test fun presetsAreEvenAndAscending() {
        val presets = Resolutions.PRESETS
        assertTrue(presets.size >= 10, "the official launcher lists a longer set than the old four choices")
        for (p in presets) {
            assertTrue(p.width >= Resolutions.MIN_SIDE && p.height >= Resolutions.MIN_SIDE, "$p is too small")
            assertEquals(0, p.width % 2, "$p width must be even")
            assertEquals(0, p.height % 2, "$p height must be even")
        }
        assertEquals(presets.sortedBy { it.width.toLong() * it.height }, presets, "presets must ascend by pixel count")
        assertEquals("854×480", presets.first().label)
        assertEquals("3840×2160", presets.last().label)
    }

    @Test fun deviceResolutionIsNull() {
        assertNull(Resolutions.sanitize(null, null))
        assertNull(Resolutions.sanitize(1280, null))
        assertNull(Resolutions.sanitize(null, 720))
        assertEquals("Device (full screen)", Resolutions.describe(null, null))
    }

    @Test fun oddSidesRoundDown() {
        val size = Resolutions.sanitize(1281, 721)
        assertNotNull(size)
        assertEquals(1280, size.width)
        assertEquals(720, size.height)
    }

    @Test fun outOfRangeIsRejected() {
        assertNull(Resolutions.sanitize(Resolutions.MIN_SIDE - 2, 720))
        assertNull(Resolutions.sanitize(1280, Resolutions.MIN_SIDE - 2))
        assertNull(Resolutions.sanitize(Resolutions.MAX_SIDE + 2, 2160))
        assertNull(Resolutions.sanitize(1280, Resolutions.MAX_SIDE + 2))
        assertNotNull(Resolutions.sanitize(Resolutions.MIN_SIDE, Resolutions.MIN_SIDE))
    }

    @Test fun labelsSeparatePresetsFromCustomSizes() {        assertEquals("1280×720", Resolutions.describe(1280, 720))
        assertEquals("1600×720 · 20:9", Resolutions.describe(1600, 720))
        assertEquals("16:9", Resolutions.PRESETS.first { it.width == 1920 }.aspect)
        assertEquals("20:9", Resolutions.Preset(1600, 720).aspect)
        assertNotNull(Resolutions.preset(1920, 1080))
        assertNull(Resolutions.preset(1600, 720))
    }

    @Test fun percentScaleSnapsToFivePercentSteps() {
        assertEquals(25, Resolutions.snapPercent(1))
        assertEquals(25, Resolutions.snapPercent(25))
        assertEquals(25, Resolutions.snapPercent(27))
        assertEquals(30, Resolutions.snapPercent(28))
        assertEquals(55, Resolutions.snapPercent(53))
        assertEquals(100, Resolutions.snapPercent(100))
        assertEquals(100, Resolutions.snapPercent(400))
        assertEquals(0.75f, Resolutions.scaleOf(75), 0.0001f)
        assertEquals(25, Resolutions.percentOf(0.25f))
        assertEquals(80, Resolutions.percentOf(0.794f))
        assertEquals(14, Resolutions.PERCENT_STOPS)
    }

    @Test fun percentSizeIsEvenAndScalesTheScreen() {
        val full = Resolutions.sizeFor(100, 1080, 2400)
        assertEquals(1080, full.width)
        assertEquals(2400, full.height)
        val half = Resolutions.sizeFor(50, 1080, 2400)
        assertEquals(540, half.width)
        assertEquals(1200, half.height)
        assertEquals(0, half.width % 2)
        assertEquals(0, half.height % 2)
        val quarter = Resolutions.sizeFor(25, 1080, 2400)
        assertEquals(270, quarter.width)
        assertEquals(600, quarter.height)
    }

    @Test fun percentForRecoversAnExplicitSize() {
        assertEquals(50, Resolutions.percentFor(540, 1200, 1080, 2400))
        assertEquals(25, Resolutions.percentFor(270, 600, 1080, 2400))
        assertEquals(100, Resolutions.percentFor(1080, 2400, 0, 0))
    }
}
