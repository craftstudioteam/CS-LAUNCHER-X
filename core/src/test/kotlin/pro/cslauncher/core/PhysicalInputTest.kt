package pro.cslauncher.core

import pro.cslauncher.core.controls.Glfw
import pro.cslauncher.core.controls.PhysicalInput
import pro.cslauncher.core.controls.PhysicalMouseButtonMask
import kotlin.test.*

class PhysicalInputTest {
    private val events = mutableListOf<String>()
    private val input = PhysicalInput({ k, a, m -> events += "key:$k:$a:$m" }, { b, d, m -> events += "mouse:$b:$d:$m" })

    @Test fun simultaneousKeysRepeatsAndReleaseOnFocusLoss() {
        input.key(1, Glfw.KEY_W, true, false, 0); input.key(1, Glfw.KEY_LEFT_SHIFT, true, false, Glfw.MOD_SHIFT)
        input.key(1, Glfw.KEY_W, true, true, Glfw.MOD_SHIFT)
        input.key(1, Glfw.KEY_W, false, false, Glfw.MOD_SHIFT); input.releaseAll()
        assertEquals(listOf("key:87:1:0", "key:340:1:1", "key:87:2:1", "key:87:0:1", "key:340:0:0"), events)
    }
    @Test fun duplicatesDoNotDoubleClickAndAllButtonsWork() {
        input.mouseButtons(10, 1, 0); input.mouseButtons(10, 1, 0); input.mouseButtons(10, 3, 0)
        input.mouseButtons(10, 2, 0); input.mouseButtons(10, 0, 0); input.mouseButtons(10, 28, 0); input.releaseAll()
        assertEquals(listOf("mouse:0:true:0", "mouse:1:true:0", "mouse:0:false:0", "mouse:1:false:0", "mouse:2:true:0", "mouse:3:true:0", "mouse:4:true:0", "mouse:2:false:0", "mouse:3:false:0", "mouse:4:false:0"), events)
    }
    @Test fun disconnectOnlyReleasesTheLastDeviceHoldingAKeyOrButton() {
        input.key(1, Glfw.KEY_W, true, false, 0); input.key(2, Glfw.KEY_W, true, false, 0)
        input.mouseButtons(1, 1, 0); input.mouseButtons(2, 1, 0)
        input.releaseDevice(1)
        assertEquals(listOf("key:87:1:0", "mouse:0:true:0"), events)
        input.releaseDevice(2)
        assertEquals(listOf("key:87:1:0", "mouse:0:true:0", "key:87:0:0", "mouse:0:false:0"), events)
    }
    @Test fun androidDownAndButtonPressPairsAreOneClick() {
        fun send(a: PhysicalMouseButtonMask.Action, state: Int, button: Int = 0) =
            input.mouseButtons(5, PhysicalMouseButtonMask.from(a, state, button), 0)
        send(PhysicalMouseButtonMask.Action.DOWN, 0); send(PhysicalMouseButtonMask.Action.BUTTON_PRESS, 1, 1)
        send(PhysicalMouseButtonMask.Action.BUTTON_RELEASE, 1, 1); send(PhysicalMouseButtonMask.Action.UP, 0)
        assertEquals(listOf("mouse:0:true:0", "mouse:0:false:0"), events)
        events.clear()
        send(PhysicalMouseButtonMask.Action.BUTTON_PRESS, 0, 2); send(PhysicalMouseButtonMask.Action.BUTTON_RELEASE, 2, 2)
        assertEquals(listOf("mouse:1:true:0", "mouse:1:false:0"), events)
    }
}
