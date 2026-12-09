package pro.cslauncher.app.ui.theme

import kotlin.math.roundToInt

/** Shared clamping/step logic for touch, keyboard and accessibility slider input. */
internal object SliderValues {
    fun fromFraction(fraction: Float, range: ClosedFloatingPointRange<Float>, steps: Int): Float {
        val start = range.start; val end = range.endInclusive
        if (!start.isFinite() || !end.isFinite() || end <= start) return start
        var f = if (fraction.isFinite()) fraction.coerceIn(0f, 1f) else 0f
        if (steps > 0) {
            val intervals = (steps.toLong() + 1).coerceAtMost(10_000).toInt()
            f = (f * intervals).roundToInt() / intervals.toFloat()
        }
        return (start + f * (end - start)).coerceIn(start, end)
    }
    fun fromValue(value: Float, range: ClosedFloatingPointRange<Float>, steps: Int): Float {
        val span = range.endInclusive - range.start
        return fromFraction(if (span > 0f && value.isFinite()) (value - range.start) / span else 0f, range, steps)
    }
    fun nudge(value: Float, direction: Int, range: ClosedFloatingPointRange<Float>, steps: Int): Float {
        val span = range.endInclusive - range.start
        if (span <= 0f || !span.isFinite()) return range.start
        val base = fromValue(value, range, steps)
        val count = if (steps > 0) (steps.toLong() + 1).coerceAtMost(10_000).toFloat() else 100f
        return fromValue(base + direction.coerceIn(-1, 1) * span / count, range, steps)
    }
}
