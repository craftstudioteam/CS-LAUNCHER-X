package pro.cslauncher.core

import kotlin.test.*
import pro.cslauncher.core.settings.*

class BackgroundPolicyTest {
    @Test fun keepAndCloseAreDistinct() {
        assertEquals(BackgroundAction.KEEP, backgroundAction(false, false, false, true))
        assertEquals(BackgroundAction.CLOSE, backgroundAction(false, false, false, false))
    }
    @Test fun childEditorAndDestructionDoNotTriggerAutoClose() {
        for (keep in listOf(false, true)) {
            assertEquals(BackgroundAction.NONE, backgroundAction(false, false, true, keep))
            assertEquals(BackgroundAction.NONE, backgroundAction(false, true, false, keep))
            assertEquals(BackgroundAction.NONE, backgroundAction(true, false, false, keep))
        }
    }
    @Test fun defaultIsKeepAndGyroIsOptIn() {
        assertTrue(LauncherSettings().keepGameInBackground)
        assertFalse(LauncherSettings().gyro.enabled)
    }
}
