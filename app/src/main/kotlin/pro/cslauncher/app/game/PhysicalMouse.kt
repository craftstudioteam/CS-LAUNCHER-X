package pro.cslauncher.app.game

import android.view.InputDevice
import android.view.MotionEvent
import pro.cslauncher.core.controls.PhysicalInput
import pro.cslauncher.core.controls.PhysicalMouseButtonMask

/** Common Android mouse event normalization for GLFW/SDL and CS Engine. */
object PhysicalMouse {
    fun connected(): Boolean = InputDevice.getDeviceIds().any { id ->
        InputDevice.getDevice(id)?.let { !it.isVirtual && it.supportsSource(InputDevice.SOURCE_MOUSE) } == true
    }

    fun updateButtons(input: PhysicalInput, event: MotionEvent, mods: Int) {
        val action = when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> PhysicalMouseButtonMask.Action.DOWN
            MotionEvent.ACTION_UP -> PhysicalMouseButtonMask.Action.UP
            MotionEvent.ACTION_CANCEL -> PhysicalMouseButtonMask.Action.CANCEL
            MotionEvent.ACTION_BUTTON_PRESS -> PhysicalMouseButtonMask.Action.BUTTON_PRESS
            MotionEvent.ACTION_BUTTON_RELEASE -> PhysicalMouseButtonMask.Action.BUTTON_RELEASE
            else -> PhysicalMouseButtonMask.Action.OTHER
        }
        val mask = PhysicalMouseButtonMask.from(action, event.buttonState, event.actionButton)
        input.mouseButtons(event.deviceId, mask, mods)
    }
}
