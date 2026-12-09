package pro.cslauncher.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import pro.cslauncher.app.ui.theme.SliderValues

class SliderValuesTest {
    @Test fun touchAndAccessibilityValuesClampAndSnap() {
        assertEquals(0f, SliderValues.fromFraction(-3f, 0f..10f, 4), 0f)
        assertEquals(10f, SliderValues.fromFraction(4f, 0f..10f, 4), 0f)
        assertEquals(4f, SliderValues.fromValue(4.7f, 0f..10f, 4), 0.001f)
        assertEquals(0f, SliderValues.fromFraction(Float.NaN, 0f..10f, 0), 0f)
    }
    @Test fun keyboardNudgesUseDiscreteStepsAndRespectEndpoints() {
        assertEquals(6f, SliderValues.nudge(4f, 1, 0f..10f, 4), 0.001f)
        assertEquals(2f, SliderValues.nudge(4f, -1, 0f..10f, 4), 0.001f)
        assertEquals(10f, SliderValues.nudge(10f, 1, 0f..10f, 4), 0.001f)
        assertEquals(0.5f, SliderValues.nudge(0.49f, 1, 0f..1f, 0), 0.001f)
    }
}
