package pro.cslauncher.core.shortcuts

import kotlinx.serialization.Serializable

/**
 * The public, documented face of the launcher for Tasker, MacroDroid, Termux and any other automation app.
 *
 * Security rules, because the receiver has to be exported:
 *  * every action maps to a [ShortcutId], so no automation can reach anything the player cannot reach by hand;
 *  * the whole API is dead until "Automation" is switched on in Settings → Advanced shortcuts;
 *  * nothing here reads or writes accounts, tokens or world contents; [statusJson] only reports state.
 */
object AutomationContract {
    const val ACTION_PREFIX = "pro.cslauncher.action."
    const val ACTION_PLAY = ACTION_PREFIX + "PLAY"
    const val ACTION_STOP = ACTION_PREFIX + "STOP"
    const val ACTION_RECORD_START = ACTION_PREFIX + "RECORD_START"
    const val ACTION_RECORD_STOP = ACTION_PREFIX + "RECORD_STOP"
    const val ACTION_SAVE_REPLAY = ACTION_PREFIX + "SAVE_REPLAY"
    const val ACTION_SET_BOOST = ACTION_PREFIX + "SET_BOOST"
    const val ACTION_STATUS = ACTION_PREFIX + "STATUS"
    /** Anything else from the catalog: pass [EXTRA_SHORTCUT] with the action id. */
    const val ACTION_RUN = ACTION_PREFIX + "RUN"

    const val EXTRA_SHORTCUT = "cs.shortcut"
    const val EXTRA_PROFILE = "cs.profile"
    const val EXTRA_ON = "cs.on"
    const val EXTRA_JOIN = "cs.join"
    const val EXTRA_URL = "cs.url"
    const val EXTRA_SLUG = "cs.slug"
    /** Result of an ordered broadcast: 0 = done, 1 = refused (see [RESULT_*]). */
    const val EXTRA_RESULT_CODE = "cs.result"
    const val EXTRA_RESULT_TEXT = "cs.resultText"
    const val EXTRA_STATUS_JSON = "cs.status"

    const val RESULT_DONE = 0
    const val RESULT_REFUSED_DISABLED = 1
    const val RESULT_REFUSED_STATE = 3
    const val RESULT_UNKNOWN_ACTION = 4

    val ACTIONS = mapOf(
        ACTION_PLAY to ShortcutId.QUICK_PLAY,
        ACTION_STOP to ShortcutId.STOP_GAME,
        ACTION_RECORD_START to ShortcutId.TOGGLE_RECORD,
        ACTION_RECORD_STOP to ShortcutId.TOGGLE_RECORD,
        ACTION_SAVE_REPLAY to ShortcutId.SAVE_REPLAY,
        ACTION_SET_BOOST to ShortcutId.TOGGLE_BOOST,
    )

    /** The broadcast an automation app should send for one catalog id: a named action when it has one. */
    fun actionFor(id: ShortcutId): String = ACTIONS.entries.firstOrNull { it.value == id }?.key ?: ACTION_RUN
    /** Copyable help, shown in Settings → Advanced shortcuts and repeated in docs/ANDROID_SHORTCUTS.md. */
    fun help(): String = buildString {
        appendLine("Send an explicit broadcast to pro.cslauncher.app (class pro.cslauncher.app.shortcut.AutomationReceiver).")
        appendLine("Requires the permission pro.cslauncher.permission.CONTROL and the Automation switch in the launcher.")
        appendLine()
        appendLine("Actions:")
        ACTIONS.keys.sorted().forEach { appendLine("  $it") }
        appendLine("  $ACTION_RUN      plus the string extra $EXTRA_SHORTCUT = one of the ids below")
        appendLine()
        appendLine("Extras:  $EXTRA_PROFILE <instance id>   $EXTRA_ON <true|false>   $EXTRA_JOIN <address>")
        appendLine("         $EXTRA_URL <link>   $EXTRA_SLUG <modrinth slug>   (a toggle with $EXTRA_ON only runs when it would change something)")
        appendLine()
        appendLine("Action ids (the named action when there is one, otherwise $ACTION_RUN + $EXTRA_SHORTCUT):")
        ShortcutId.ALL.sortedBy { it.api }.forEach { appendLine("  ${it.api} -> ${actionFor(it)}") }
        appendLine()
        appendLine("Example (adb / Termux):")
        appendLine("  am broadcast -n pro.cslauncher.app/.shortcut.AutomationReceiver -a $ACTION_PLAY --es $EXTRA_PROFILE <id>")
        appendLine("  am broadcast -n pro.cslauncher.app/.shortcut.AutomationReceiver -a $ACTION_RECORD_STOP")
        appendLine()
        appendLine("$ACTION_STATUS answers, as an ordered broadcast, with the JSON status in $EXTRA_STATUS_JSON.")
    }

    /**
     * An action is a *set* request when the caller says ON/OFF explicitly ([EXTRA_ON]); otherwise toggles flip.
     * This keeps `SET_BOOST off` from accidentally turning boost on.
     */
    fun resolveToggle(desired: Boolean?, current: Boolean): Boolean = desired ?: !current
}

/** What an automation app may ask about. Deliberately tiny and free of anything private. */
@Serializable
data class LauncherStatus(
    val versionName: String,
    val gameRunning: Boolean,
    /** Launch state name (IDLE, PREPARING_RUNTIME, RUNNING …) so a script can wait for the game. */
    val launchState: String,
    val profileName: String? = null,
    val versionId: String? = null,
    val recording: Boolean = false,
    val boost: String? = null,
    val accounts: Int = 0,
    val profiles: Int = 0,
    val downloading: Int = 0,
    /** Playtime recorded by the launcher itself, today, in milliseconds. */
    val playtimeTodayMs: Long = -1,
    /** -1 when no game is running. */
    val renderScalePercent: Int = -1,
    val worldShared: Boolean = false,
)
