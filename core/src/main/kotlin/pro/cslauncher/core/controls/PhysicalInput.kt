package pro.cslauncher.core.controls

/** Tracks physical devices separately so duplicate Android mouse actions and device loss cannot leave input stuck. */
class PhysicalInput(
    private val keyEvent: (key: Int, action: Int, mods: Int) -> Unit,
    private val buttonEvent: (button: Int, down: Boolean, mods: Int) -> Unit,
) {
    private val keys = HashMap<Int, MutableSet<Int>>()
    private val buttons = HashMap<Int, Int>()

    fun key(device: Int, key: Int, down: Boolean, repeat: Boolean, mods: Int) {
        val held = keys.getOrPut(device) { HashSet() }
        val wasHeld = keys.values.any { key in it }
        if (down) {
            val newlyHeld = held.add(key)
            if (newlyHeld && !wasHeld) keyEvent(key, Glfw.PRESS, mods)
            else if (repeat && wasHeld) keyEvent(key, Glfw.REPEAT, mods)
        } else {
            if (held.remove(key) && keys.values.none { key in it }) keyEvent(key, Glfw.RELEASE, mods)
            if (held.isEmpty()) keys.remove(device)
        }
    }

    /** Android button bits 1,2,4,8,16 correspond to GLFW buttons 0..4. */
    fun mouseButtons(device: Int, mask: Int, mods: Int) {
        val oldCombined = buttons.values.fold(0) { a, b -> a or b }
        if (mask and 31 == 0) buttons.remove(device) else buttons[device] = mask and 31
        val nowCombined = buttons.values.fold(0) { a, b -> a or b }
        val changed = oldCombined xor nowCombined
        for (button in 0..4) if (changed and (1 shl button) != 0)
            buttonEvent(button, nowCombined and (1 shl button) != 0, mods)
    }

    fun releaseDevice(device: Int) {
        val held = keys.remove(device).orEmpty()
        for (key in held) if (keys.values.none { key in it }) keyEvent(key, Glfw.RELEASE, 0)
        mouseButtons(device, 0, 0)
    }
    fun releaseAll() {
        val allKeys = keys.values.flatMap { it }.toSet(); keys.clear()
        val mask = buttons.values.fold(0) { a, b -> a or b }; buttons.clear()
        allKeys.forEach { keyEvent(it, Glfw.RELEASE, 0) }
        for (button in 0..4) if (mask and (1 shl button) != 0) buttonEvent(button, false, 0)
    }
}

/** Normalize Android's DOWN/UP and BUTTON_PRESS/RELEASE event variants before deduplication. */
object PhysicalMouseButtonMask {
    enum class Action { DOWN, UP, CANCEL, BUTTON_PRESS, BUTTON_RELEASE, OTHER }
    fun from(action: Action, buttonState: Int, actionButton: Int): Int {
        var mask = buttonState and 31
        when (action) {
            Action.DOWN -> if (mask == 0) mask = 1
            Action.UP, Action.CANCEL -> mask = 0
            Action.BUTTON_PRESS -> mask = mask or actionButton
            Action.BUTTON_RELEASE -> mask = mask and actionButton.inv()
            Action.OTHER -> Unit
        }
        return mask and 31
    }
}
