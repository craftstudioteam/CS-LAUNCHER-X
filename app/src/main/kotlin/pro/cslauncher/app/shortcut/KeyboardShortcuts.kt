package pro.cslauncher.app.shortcut

import android.app.Activity
import android.view.KeyEvent
import pro.cslauncher.app.Services
import pro.cslauncher.core.shortcuts.ShortcutId
import pro.cslauncher.core.shortcuts.ShortcutLinks
import pro.cslauncher.core.shortcuts.ShortcutPolicy
import pro.cslauncher.core.shortcuts.ShortcutRequest
import pro.cslauncher.core.util.CsLog

/**
 * Keyboard and remote-control chords, for a phone in a case with a keyboard, a tablet or a device driven from a
 * media remote. Handled in the launcher window only (the game already gets every key from its own layout engine),
 * and every chord is one catalog action - so a chord cannot do something the player switched off, and the settings
 * page lists exactly these keys next to the switch that controls them.
 *
 *  * Ctrl+P  Quick Play            * Ctrl+Shift+P  record on/off
 *  * Ctrl+M  virtual mouse         * Ctrl+I  FPS overlay
 *  * Ctrl+B  FPS Boost             * Ctrl+F  friends
 *  * F5      worlds                * Ctrl+L  launch log
 *  * Ctrl+,  settings              * Ctrl+K  the Advanced shortcuts page itself
 */
object KeyboardShortcuts {
    /** Keys that must not be swallowed when the launcher is not the thing to control (a dialog owns them, say). */
    val CHORDS: Map<Pair<Int, Int>, ShortcutId> = mapOf(
        (KeyEvent.KEYCODE_P to CTRL) to ShortcutId.QUICK_PLAY,
        (KeyEvent.KEYCODE_P to (CTRL or SHIFT)) to ShortcutId.TOGGLE_RECORD,
        (KeyEvent.KEYCODE_M to CTRL) to ShortcutId.TOGGLE_MOUSE,
        (KeyEvent.KEYCODE_I to CTRL) to ShortcutId.TOGGLE_CURSOR_HUD,
        (KeyEvent.KEYCODE_B to CTRL) to ShortcutId.TOGGLE_BOOST,
        (KeyEvent.KEYCODE_F to CTRL) to ShortcutId.OPEN_FRIENDS,
        (KeyEvent.KEYCODE_F5 to 0) to ShortcutId.OPEN_WORLDS,
        (KeyEvent.KEYCODE_L to CTRL) to ShortcutId.OPEN_LOGS,
        (KeyEvent.KEYCODE_COMMA to CTRL) to ShortcutId.OPEN_SETTINGS,
        (KeyEvent.KEYCODE_K to CTRL) to ShortcutId.OPEN_SHORTCUTS,
    )
    private const val CTRL = KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON or KeyEvent.META_CTRL_RIGHT_ON
    private const val SHIFT = KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON or KeyEvent.META_SHIFT_RIGHT_ON

    fun idFor(keyCode: Int, meta: Int): ShortcutId? = CHORDS[keyCode to modifiersOf(meta)]

    /** Normalised modifier mask: only Ctrl and Shift matter here, so a stuck Alt or Caps Lock cannot break a chord. */
    fun modifiersOf(meta: Int): Int = (if (meta and CTRL != 0) CTRL else 0) or (if (meta and SHIFT != 0) SHIFT else 0)

    fun handle(activity: Activity, e: KeyEvent): Boolean {
        if (e.action != KeyEvent.ACTION_DOWN || e.repeatCount > 0) return false
        if (!Services.shortcuts.also { it.reload() }.let { it.state.value.keyboardShortcuts }) return false
        val id = idFor(e.keyCode, e.metaState) ?: return false
        val cfg = Services.shortcuts.state.value
        val v = ShortcutPolicy.verdict(id, cfg, gameRunning = ShortcutHost.liveGame(activity) != null,
            hasProfile = runCatching { Services.profiles.load().profiles.isNotEmpty() }.getOrDefault(false),
            fromAutomation = false,
            hasRequest = id != ShortcutId.PLAY_PROFILE || lastProfile() != null)
        if (!v.ok) { activity.toast(v.reason ?: "Not available now"); return true }
        val req = ShortcutRequest(id, lastProfile(), source = "keyboard")
        CsLog.i("Shortcut", "key ${KeyEvent.keyCodeToString(e.keyCode)} -> ${id.api}")
        // The same host a tile calls; when the action needs the launcher window the shell applies it (the chord
        // only has to wake it), so no second navigation path exists for keys.
        val out = if (ShortcutIntents.needsUi(id)) { ShortcutRouter.toLauncher(activity, req); Outcome.Handled } else ShortcutHost.run(activity, req, allowUi = false)
        if (out is Outcome.Refused) activity.toast(out.why)
        WidgetRefresh.all(activity)
        return true
    }

    private fun Activity.toast(msg: String) = runCatching { android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_SHORT).show() }

    private fun lastProfile(): String? = runCatching { Services.profiles.load().selectedId }.getOrNull()
}
