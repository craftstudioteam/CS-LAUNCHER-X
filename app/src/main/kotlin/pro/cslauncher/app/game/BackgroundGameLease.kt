package pro.cslauncher.app.game

import android.content.Context
import android.os.PowerManager
import pro.cslauncher.core.util.CsLog

/** Keep CPU available while an opted-in running game is backgrounded; never keep the display on. */
class BackgroundGameLease(context: Context) {
    private val lock = context.getSystemService(PowerManager::class.java)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "CSLauncher:BackgroundGame")
        .apply { setReferenceCounted(false) }
    fun acquire() {
        runCatching { if (!lock.isHeld) lock.acquire() }
            .onFailure { CsLog.w("BackgroundGame", "Could not keep CPU awake: ${it.message}") }
    }
    fun release() { runCatching { if (lock.isHeld) lock.release() } }
}
