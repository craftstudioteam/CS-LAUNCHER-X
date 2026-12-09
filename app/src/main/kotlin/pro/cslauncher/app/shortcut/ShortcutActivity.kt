package pro.cslauncher.app.shortcut

import android.app.Activity
import android.os.Bundle
import android.widget.Toast
import pro.cslauncher.core.shortcuts.ShortcutId
import pro.cslauncher.core.util.CsLog

/**
 * Invisible trampoline for every outside tap: a Quick Settings tile, a widget button, a pinned shortcut, a deep
 * link, a notification action. It exists so all of them run the same code with the same checks, in a context that
 * Android treats as "the user asked for this" - which is what lets a tile open a screen at all.
 *
 * It never shows a window of its own (translucent theme, no content) and finishes as soon as the request is handed
 * over, so the launcher's own intro, tab and state are untouched.
 */
class ShortcutActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val req = ShortcutIntents.requestOf(intent)
        if (req == null) { CsLog.w(TAG, "no usable shortcut in ${intent?.action}"); finish(); return }
        when (val out = ShortcutHost.run(this, req)) {
            is Outcome.Refused -> if (sayNo()) Toast.makeText(this, out.why, Toast.LENGTH_SHORT).show()
            is Outcome.Started -> if (sayNo()) Toast.makeText(this, out.what, Toast.LENGTH_SHORT).show()
            Outcome.Handled -> Unit
        }
        WidgetRefresh.all(this)
        finish()
    }

    /** A tile already shows its own state; only say something when the player would otherwise wonder. */
    private fun sayNo(): Boolean = intent?.getStringExtra(ShortcutIntents.EXTRA_SOURCE) !in SILENT
    companion object {
        private const val TAG = "Shortcut"
        private val SILENT = setOf("widget")
    }
}

/**
 * The path for actions that arrive with no window at all - a Tasker step, a tile tap while the screen is locked, a
 * broadcast. Everything an outside tap may do without a UI (flip a switch, tell the running game something, arm the
 * recorder) runs right here, in the receiving process, in milliseconds. Anything that needs a screen is turned into
 * one notification the player taps once, because starting an activity from the background is not allowed and we do
 * not fake it. No foreground service: on Android 14 that needs a service type we do not legitimately have, and
 * nothing here needs longer than the receiver's own window.
 */
object ShortcutRun {
    fun fromOutside(ctx: android.content.Context, req: pro.cslauncher.core.shortcuts.ShortcutRequest): Outcome {
        val v = ShortcutHost.verdict(ctx, req.id)
        if (!v.ok) return Outcome.Refused(v.reason ?: "Not available now")
        if (ShortcutIntents.needsUi(req.id)) {
            LauncherNotice.tapToRun(ctx, req)
            return Outcome.Started("Tap the notification to ${req.id.title.lowercase()}")
        }
        return runCatching { ShortcutHost.run(ctx, req, allowUi = false) }
            .getOrElse { e -> CsLog.w("Shortcut", "${req.id.api}: ${e.message}"); LauncherNotice.tapToRun(ctx, req); Outcome.Started("Tap the notification to ${req.id.title.lowercase()}") }
    }
}
