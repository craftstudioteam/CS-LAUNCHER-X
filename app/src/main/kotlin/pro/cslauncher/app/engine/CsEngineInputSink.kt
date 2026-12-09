package pro.cslauncher.app.engine

import com.craftstudio.cslauncher.engine.horizon.HorizonNative
import pro.cslauncher.app.game.OverlayTextTarget
import pro.cslauncher.core.controls.Glfw
import pro.cslauncher.core.controls.InputAction
import pro.cslauncher.core.controls.InputSink
import pro.cslauncher.core.engine.CsEngineKeys

/**
 * The CS control system (touch layouts, joystick, touch camera, virtual mouse, gamepad, keyboard) to the CS Engine's
 * host-input queue, which the engine drains once per frame. Positions are window pixels; camera motion is a delta.
 */
class CsEngineInputSink(private val onCommand: (InputAction) -> Unit) : InputSink, OverlayTextTarget {
    @Volatile var keyboardOpen = false
    /** The keyboard was opened by hand while no text field is open: typed letters, digits and space act as keys. */
    @Volatile var manualKeyboard = false

    override fun key(key: Int, action: Int, mods: Int) {
        if (action == Glfw.REPEAT) return
        val token = CsEngineKeys.token(key) ?: return
        HorizonNative.nativeHostKey(token, action == Glfw.PRESS)
    }
    override fun mouseButton(button: Int, pressed: Boolean, mods: Int) { if (button in 0..4) HorizonNative.nativeHostButton(button, pressed) }
    override fun scroll(dx: Double, dy: Double) = HorizonNative.nativeHostScroll(dx.toFloat(), dy.toFloat())
    override fun cursorDelta(dx: Float, dy: Float) { if (dx != 0f || dy != 0f) HorizonNative.nativeHostLook(dx.toDouble(), dy.toDouble()) }
    override fun cursorAbsolute(x: Float, y: Float) = HorizonNative.nativeHostCursor(x.toDouble(), y.toDouble())
    override fun command(action: InputAction) = onCommand(action)

    // soft keyboard
    override fun text(s: String) {
        if (s.isEmpty()) return
        if (keyboardOpen || !manualKeyboard) { HorizonNative.nativeHostText(s); return }
        // No text field: tap the matching keys, like a hardware keyboard (E opens the inventory, 1–9 pick a slot…).
        for (ch in s) {
            val k = glfwKeyFor(ch) ?: continue
            CsEngineKeys.token(k)?.let { HorizonNative.nativeHostKey(it, true); HorizonNative.nativeHostKey(it, false) }
        }
    }
    override fun key(glfwKey: Int, down: Boolean) { CsEngineKeys.token(glfwKey)?.let { HorizonNative.nativeHostKey(it, down) } }

    /** A CS command token (`cs:hud_edit`, `cs:exit`, …): a press and a release. */
    fun hostCommand(token: String) { HorizonNative.nativeHostKey(token, true); HorizonNative.nativeHostKey(token, false) }
    fun releaseAll() = HorizonNative.nativeHostReleaseAll()

    companion object {
        /** GLFW key for a typed character (letters, digits, space), or null. */
        fun glfwKeyFor(ch: Char): Int? = when (ch) {
            in 'a'..'z' -> Glfw.KEY_A + (ch - 'a')
            in 'A'..'Z' -> Glfw.KEY_A + (ch - 'A')
            in '0'..'9' -> Glfw.KEY_0 + (ch - '0')
            ' ' -> Glfw.KEY_SPACE
            else -> null
        }
    }
}
