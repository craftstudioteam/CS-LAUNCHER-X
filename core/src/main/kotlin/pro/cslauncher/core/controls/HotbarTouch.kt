package pro.cslauncher.core.controls

import pro.cslauncher.core.engine.CsEngineKeys

/** Hotbar gestures are owned from down to up; other simultaneous fingers keep their own handlers. */
interface HotbarTouch {
    /** Slot under the finger, or null outside the visible hotbar. */
    fun slotAt(x: Float, y: Float): Int?
    fun select(slot: Int)
}

/**
 * Minecraft Java's vanilla HUD: 182×22 GUI units, centred at the bottom, with nine 20-unit slots.
 * Dimensions are computed from the *game framebuffer*, not Android dp, controls scale or the safe area.
 * The framebuffer is then projected back to the actual SurfaceView in the overlay (including custom resolution,
 * uneven render scaling, cutouts and surface offsets). This is the same integer scale and ceil rounding as Window.
 */
object JavaHotbarGeometry {
    fun guiScale(width: Int, height: Int, requested: Int, forceUnicode: Boolean): Int {
        if (width <= 0 || height <= 0) return 1
        val wanted = requested.coerceAtLeast(0)
        var scale = 1
        while (scale != wanted && scale < width && scale < height &&
            width / (scale + 1) >= 320 && height / (scale + 1) >= 240) scale++
        if (forceUnicode && scale % 2 != 0) scale++
        return scale
    }

    fun slotAt(mapper: CursorCoordMapper, requestedScale: Int, forceUnicode: Boolean, x: Float, y: Float): Int? {
        val sw = mapper.surfaceWidth; val sh = mapper.surfaceHeight
        val rw = mapper.renderWidth; val rh = mapper.renderHeight
        if (sw <= 1 || sh <= 1 || rw <= 1 || rh <= 1) return null
        val sx = x - mapper.offsetX; val sy = y - mapper.offsetY
        if (sx < 0f || sy < 0f || sx >= sw || sy >= sh) return null
        val scale = guiScale(rw, rh, requestedScale, forceUnicode)
        val guiW = (rw + scale - 1) / scale
        val guiH = (rh + scale - 1) / scale
        val gx = sx.toDouble() * guiW / sw
        val gy = sy.toDouble() * guiH / sh
        val left = guiW / 2 - 91
        // Include the one-pixel selection frame at the top; exclude the offhand slot.
        // Overlay coordinates are floats; tolerate sub-pixel roundoff at the left/top edge only.
        if (gx < left - 0.001 || gx >= left + 182 || gy < guiH - 23 - 0.001 || gy >= guiH) return null
        return ((gx - left - 1) / 20).toInt().coerceIn(0, 8)
    }
}

/** Settings saved by Minecraft when its options screen closes. Missing bindings retain vanilla defaults. */
data class JavaHotbarOptions(
    val guiScale: Int = 0,
    val forceUnicode: Boolean = false,
    val bindings: List<InputAction?> = (1..9).map { InputAction.Key(Glfw.KEY_0 + it) },
) {
    companion object {
        fun fromOptions(values: Map<String, String>): JavaHotbarOptions {
            val bindings = (1..9).map { slot ->
                val value = values["key_key.hotbar.$slot"]?.trim()
                if (value == null) InputAction.Key(Glfw.KEY_0 + slot) else parseBinding(value)
            }
            return JavaHotbarOptions(values["guiScale"]?.trim()?.toIntOrNull()?.coerceAtLeast(0) ?: 0,
                values["forceUnicodeFont"]?.trim()?.equals("true", ignoreCase = true) == true, bindings)
        }

        private fun parseBinding(value: String): InputAction? {
            CsEngineKeys.glfwKey(value)?.let { return InputAction.Key(it) }
            val mouse = when (value) {
                "key.mouse.left" -> 0; "key.mouse.right" -> 1; "key.mouse.middle" -> 2
                else -> value.removePrefix("key.mouse.").takeIf { value.startsWith("key.mouse.") }
                    ?.toIntOrNull()?.minus(1)?.takeIf { Glfw.isValidMouse(it) }
            }
            if (mouse != null) return InputAction.Mouse(mouse)
            // Legacy pre-1.13 LWJGL2 default number-row codes.
            val legacy = value.toIntOrNull()
            if (legacy != null && legacy in 2..10) return InputAction.Key(Glfw.KEY_0 + legacy - 1)
            return null // explicit unbound/unsupported key: never send the wrong action
        }
    }
}
