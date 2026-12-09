package pro.cslauncher.core.controls

/**
 * Maps cursor positions between the Android overlay view (touch / virtual-mouse canvas pixels) and the game's window /
 * framebuffer pixels, with independent horizontal and vertical scale factors and optional surface offset.
 *
 * Keeping X and Y scales separate ensures exact 1:1 cursor-to-hitbox alignment for:
 *  - native display resolution (`renderScale = 1.0`),
 *  - performance-preset / per-profile render scaling (where even-pixel rounding differs slightly on X and Y),
 *  - explicit custom profile resolutions (`854×480`, `1280×720`, `1920×1080`) stretched onto a 20:9 phone screen,
 *  - display cutout / inset shifts where the `SurfaceView` origin differs from the overlay origin.
 */
data class CursorCoordMapper(
    val surfaceWidth: Int = 1,
    val surfaceHeight: Int = 1,
    val renderWidth: Int = 1,
    val renderHeight: Int = 1,
    /** `surface.left - overlay.left` in screen pixels (0 when both fill the same parent). */
    val offsetX: Int = 0,
    /** `surface.top - overlay.top` in screen pixels (0 when both fill the same parent). */
    val offsetY: Int = 0,
) {
    val scaleX: Float get() = if (surfaceWidth > 0 && renderWidth > 0) renderWidth.toFloat() / surfaceWidth.toFloat() else 1f
    val scaleY: Float get() = if (surfaceHeight > 0 && renderHeight > 0) renderHeight.toFloat() / surfaceHeight.toFloat() else 1f

    /** Overlay canvas X -> game window X, clamped inside `[0, renderWidth - 1]`. */
    fun toGameX(overlayX: Float): Double {
        if (surfaceWidth <= 0 || renderWidth <= 0) return overlayX.toDouble()
        val raw = (overlayX - offsetX).toDouble() * renderWidth.toDouble() / surfaceWidth.toDouble()
        return raw.coerceIn(0.0, (renderWidth - 1).coerceAtLeast(0).toDouble())
    }

    /** Overlay canvas Y -> game window Y, clamped inside `[0, renderHeight - 1]`. */
    fun toGameY(overlayY: Float): Double {
        if (surfaceHeight <= 0 || renderHeight <= 0) return overlayY.toDouble()
        val raw = (overlayY - offsetY).toDouble() * renderHeight.toDouble() / surfaceHeight.toDouble()
        return raw.coerceIn(0.0, (renderHeight - 1).coerceAtLeast(0).toDouble())
    }

    /** Game window X (e.g. `glfwSetCursorPos` / `SDL_WarpMouseInWindow`) -> overlay canvas X. */
    fun toOverlayX(gameX: Double): Float {
        if (surfaceWidth <= 0 || renderWidth <= 0) return gameX.toFloat()
        return (gameX * surfaceWidth.toDouble() / renderWidth.toDouble() + offsetX).toFloat()
    }

    /** Game window Y (e.g. `glfwSetCursorPos` / `SDL_WarpMouseInWindow`) -> overlay canvas Y. */
    fun toOverlayY(gameY: Double): Float {
        if (surfaceHeight <= 0 || renderHeight <= 0) return gameY.toFloat()
        return (gameY * surfaceHeight.toDouble() / renderHeight.toDouble() + offsetY).toFloat()
    }

    companion object {
        val IDENTITY = CursorCoordMapper()

        /** Rounds a pixel dimension down to an even number >= 2 (required by hardware video scalers and GL recorders). */
        fun evenPx(v: Int): Int = (v and 1.inv()).coerceAtLeast(2)

        /**
         * Computes the render buffer size `(renderWidth, renderHeight)` for a `SurfaceView` of `(surfaceWidth, surfaceHeight)`.
         * When a profile specifies an explicit custom resolution (`customWidth` × `customHeight`), that resolution is
         * honoured directly; otherwise the surface size is multiplied by `renderScale`.
         */
        fun renderSize(
            surfaceWidth: Int,
            surfaceHeight: Int,
            renderScale: Float,
            customWidth: Int? = null,
            customHeight: Int? = null,
        ): Pair<Int, Int> {
            if (customWidth != null && customHeight != null && customWidth > 0 && customHeight > 0) {
                return evenPx(customWidth) to evenPx(customHeight)
            }
            val s = renderScale.coerceIn(0.25f, 1f)
            return evenPx((surfaceWidth * s).toInt()) to evenPx((surfaceHeight * s).toInt())
        }
    }
}
