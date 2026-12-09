package pro.cslauncher.core.settings

import kotlin.math.roundToInt

/**
 * Game window sizes offered next to the device resolution.
 *
 * The list follows the sizes the official Minecraft launcher offers (4:3, 16:10 and 16:9 presets in ascending pixel
 * count), so a player coming from the desktop launcher finds the same choices. The device size is always available
 * (`null` width/height, see [LauncherSettings.defaultResolutionWidth] and a profile's `resolutionWidth`), and any other
 * size can be typed in: [sanitize] accepts it when both sides are 320-4096 pixels, rounding odd sides down to the next
 * even number that hardware scalers and the recorder need.
 *
 * A chosen resolution is a render size, not a window size: the game draws that many pixels and the picture is stretched
 * to the whole screen, so a smaller size means a higher frame rate without black bars.
 */
object Resolutions {
    /** Smallest accepted side in pixels. */
    const val MIN_SIDE = 320

    /** Largest accepted side in pixels (4K). */
    const val MAX_SIDE = 4096

    data class Preset(val width: Int, val height: Int) {
        val label: String get() = "${width}×$height"

        /** Reduced aspect ratio, e.g. `16:9`; empty when the height is zero (never happens for a preset). */
        val aspect: String
            get() {
                val g = gcd(width, height)
                return if (g <= 0) "" else "${width / g}:${height / g}"
            }

        private fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)
    }

    /** Presets in ascending pixel count; the first entry is the smallest window the official launcher lists. */
    val PRESETS: List<Preset> = listOf(
        854 to 480,     // 16:9  — the classic "small" window
        1024 to 768,    // 4:3
        1280 to 720,    // 16:9  — 720p
        1152 to 864,    // 4:3
        1280 to 800,    // 16:10
        1366 to 768,    // 16:9  — laptop panel
        1440 to 810,    // 16:9
        1600 to 900,    // 16:9
        1680 to 1050,   // 16:10
        1920 to 1080,   // 16:9  — 1080p
        1920 to 1200,   // 16:10
        2560 to 1440,   // 16:9  — 1440p
        2560 to 1600,   // 16:10
        3840 to 2160,   // 16:9  — 4K
    ).map { (w, h) -> Preset(w, h) }

    /** The preset matching [width]×[height], or null for the device size and for custom sizes. */
    fun preset(width: Int, height: Int): Preset? = PRESETS.firstOrNull { it.width == width && it.height == height }

    /**
     * Validates a typed size. Returns null for the device resolution (either side missing) and for sizes outside
     * [MIN_SIDE]..[MAX_SIDE]; odd sides are rounded down so the result is even on both axes.
     */
    fun sanitize(width: Int?, height: Int?): Preset? {
        if (width == null || height == null) return null
        if (width < MIN_SIDE || height < MIN_SIDE || width > MAX_SIDE || height > MAX_SIDE) return null
        return Preset(even(width), even(height))
    }

    /** Label for settings rows: device size, a preset, or a custom size with its aspect ratio. */
    fun describe(width: Int?, height: Int?): String {
        if (width == null || height == null) return "Device (full screen)"
        val size = sanitize(width, height) ?: return "Device (full screen)"
        val known = preset(size.width, size.height)
        return when {
            known != null -> known.label
            size.aspect.isNotEmpty() -> "${size.label} · ${size.aspect}"
            else -> size.label
        }
    }

    // ---------------------------------------------------------------- percentage scale (MJ-Launcher style)

    /** Lowest selectable render scale: the game still draws a quarter of the screen's pixels. */
    const val PERCENT_MIN = 25

    /** Native screen resolution. */
    const val PERCENT_MAX = 100

    /** The slider moves in 5 % steps, like the resolution slider in MJ Launcher. */
    const val PERCENT_STEP = 5

    /** Number of stops on a [PERCENT_MIN]..[PERCENT_MAX] slider (for Compose's `steps`). */
    const val PERCENT_STOPS = (PERCENT_MAX - PERCENT_MIN) / PERCENT_STEP - 1

    /** Snaps any percentage to the nearest [PERCENT_STEP] inside [PERCENT_MIN]..[PERCENT_MAX]. */
    fun snapPercent(percent: Int): Int =
        ((percent + PERCENT_STEP / 2) / PERCENT_STEP * PERCENT_STEP).coerceIn(PERCENT_MIN, PERCENT_MAX)

    /** The percentage shown for a stored render scale (0.25..1.0). */
    fun percentOf(scale: Float): Int = snapPercent((scale.coerceIn(0f, 2f) * 100f).roundToInt())

    /** The stored render scale for a percentage. */
    fun scaleOf(percent: Int): Float = snapPercent(percent) / 100f

    /** Label for the percentage control, e.g. `75%`. */
    fun percentLabel(percent: Int): String = "${snapPercent(percent)}%"

    /**
     * The pixels a percentage draws on a [deviceWidth]×[deviceHeight] screen. Both sides are even because hardware
     * scalers and the recorder need even rows and columns.
     */
    fun sizeFor(percent: Int, deviceWidth: Int, deviceHeight: Int): Preset {
        val s = scaleOf(percent)
        return Preset(
            even((deviceWidth.coerceAtLeast(2) * s).roundToInt()).coerceAtLeast(2),
            even((deviceHeight.coerceAtLeast(2) * s).roundToInt()).coerceAtLeast(2),
        )
    }

    /** Percentage closest to an explicit size on this screen (used when a profile stores exact pixels). */
    fun percentFor(width: Int, height: Int, deviceWidth: Int, deviceHeight: Int): Int {
        if (deviceWidth <= 0 || deviceHeight <= 0) return PERCENT_MAX
        val fx = width.toFloat() / deviceWidth
        val fy = height.toFloat() / deviceHeight
        return snapPercent((((fx + fy) / 2f) * 100f).roundToInt())
    }

    private fun even(v: Int): Int = if (v % 2 == 0) v else v - 1
}
