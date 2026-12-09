package pro.cslauncher.app.shortcut

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import pro.cslauncher.core.util.CsLog

/**
 * Runs a shortcut without ever bringing a window forward. Used where Android will not let us start an activity (a
 * locked device behind a tile, a broadcast from an automation app): the action itself still runs - record, boost,
 * overlay - and anything that genuinely needs the launcher window becomes a one-tap notification instead of failing
 * in silence.
 */
class ShortcutPump : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent?) {
        val req = ShortcutIntents.requestOf(intent) ?: return
        runCatching {
            val out = ShortcutHost.run(ctx, req, allowUi = false)
            if (out is Outcome.Started && ShortcutIntents.needsUi(req.id)) LauncherNotice.tapToRun(ctx, req)
        }.onFailure { CsLog.w("Shortcut", "pump ${req.id.api}: ${it.message}") }
    }
}
