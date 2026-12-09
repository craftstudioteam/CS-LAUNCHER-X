package pro.cslauncher.app.shortcut

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import pro.cslauncher.core.settings.withVirtualMouse
import pro.cslauncher.app.Services
import pro.cslauncher.app.game.RunningEngineService
import pro.cslauncher.app.game.RunningGameService
import pro.cslauncher.core.settings.PerformancePreset
import pro.cslauncher.core.settings.virtualMouseOn
import pro.cslauncher.core.shortcuts.GameCommandApi
import pro.cslauncher.core.shortcuts.GameCommands
import pro.cslauncher.core.shortcuts.GameBeacon
import pro.cslauncher.core.shortcuts.ShortcutConfig
import pro.cslauncher.core.shortcuts.ShortcutId
import pro.cslauncher.core.shortcuts.ShortcutLinks
import pro.cslauncher.core.shortcuts.ShortcutPolicy
import pro.cslauncher.core.shortcuts.ShortcutRequest
import pro.cslauncher.core.shortcuts.Verdict
import pro.cslauncher.core.util.CsLog

/**
 * Everything outside the launcher window arrives through here: long-press shortcuts, pinned shortcuts, Quick
 * Settings tiles, widget buttons, notification buttons, `cslauncher://` links and Tasker broadcasts. All of them
 * carry the same payload - a [ShortcutLinks] URI, or the matching extras - so there is exactly one parse and
 * exactly one policy in front of every entry point.
 */
object ShortcutIntents {
    const val EXTRA_REQUEST = "cs.shortcut.request"      // the cslauncher:// link; text survives process death
    const val EXTRA_SOURCE = "cs.shortcut.source"        // "tile", "widget", "broadcast", "link", "notice"…
    const val EXTRA_ON = "cs.shortcut.on"                // explicit ON/OFF for a toggle (tiles and Tasker)

    const val ACTION_RUN = "pro.cslauncher.shortcut.RUN"

    object Extras {
        const val API = "cs.shortcut.api"
        const val PROFILE = "cs.shortcut.profile"
        const val CODE = "cs.shortcut.code"
        const val URL = "cs.shortcut.url"
        const val SLUG = "cs.shortcut.slug"
    }

    /** Requests the launcher window has to handle itself: a screen must open, or a launch must be planned. */
    private val NEEDS_UI = setOf(
        ShortcutId.QUICK_PLAY, ShortcutId.PLAY_PROFILE, ShortcutId.FIX_AND_LAUNCH, ShortcutId.NEW_PROFILE,
        ShortcutId.OPEN_WORLDS, ShortcutId.OPEN_MOD_BROWSER, ShortcutId.OPEN_MODS_INSTALLED, ShortcutId.OPEN_SETTINGS,
        ShortcutId.OPEN_SHORTCUTS, ShortcutId.OPEN_SKINS, ShortcutId.OPEN_SCREENSHOTS, ShortcutId.OPEN_DOWNLOADS,
        ShortcutId.OPEN_LOGS, ShortcutId.OPEN_ACCOUNTS, ShortcutId.OPEN_CONTROLS, ShortcutId.OPEN_FRIENDS,
        ShortcutId.OPEN_PERF_DASHBOARD, ShortcutId.IMPORT_WORLD, ShortcutId.INSTALL_MODPACK, ShortcutId.INSTALL_MOD,
        ShortcutId.JOIN_WORLD,
    )

    fun needsUi(id: ShortcutId): Boolean = id in NEEDS_UI

    /** Reads a request from any intent shape. Returns null for anything that is not ours (or is malformed). */
    fun requestOf(intent: Intent?): ShortcutRequest? {
        intent ?: return null
        val from = intent.getStringExtra(EXTRA_SOURCE) ?: "app"
        ShortcutLinks.parse(intent.getStringExtra(EXTRA_REQUEST) ?: intent.dataString)?.let { return it.copy(source = from) }
        val api = intent.getStringExtra(Extras.API) ?: return null
        val id = ShortcutId.fromApi(api) ?: return null
        return ShortcutRequest(
            id = id,
            profileId = ShortcutLinks.safeToken(intent.getStringExtra(Extras.PROFILE)),
            code = intent.getStringExtra(Extras.CODE),
            url = intent.getStringExtra(Extras.URL)?.takeIf { it.startsWith("https://") },
            slug = intent.getStringExtra(Extras.SLUG),
            source = from,
        )
    }

    /** What a shortcut, tile, widget button or notification action fires. Always the same trampoline activity. */
    fun pendingFor(ctx: Context, req: ShortcutRequest, requestCode: Int = req.id.ordinal + 40): PendingIntent =
        PendingIntent.getActivity(ctx, requestCode, trampolineIntent(ctx, req), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    /**
     * The trampoline intent itself, for the callers that must hand over a real Intent (a Quick Settings tile on
     * Android 14). Same extras, same action - there is one way in, from every direction.
     */
    fun trampolineIntent(ctx: Context, req: ShortcutRequest): Intent =
        Intent(ctx, ShortcutActivity::class.java).setAction(ACTION_RUN)
            .putExtra(EXTRA_REQUEST, ShortcutLinks.uri(req))
            .putExtra(EXTRA_SOURCE, req.source)

    /** Same, for the pending intents that must not bring the launcher window forward (tiles while locked). */
    fun pendingBroadcast(ctx: Context, req: ShortcutRequest, requestCode: Int = req.id.ordinal + 90): PendingIntent =
        PendingIntent.getBroadcast(ctx, requestCode, Intent(ctx, ShortcutPump::class.java)
            .putExtra(EXTRA_REQUEST, ShortcutLinks.uri(req)).putExtra(EXTRA_SOURCE, req.source),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    /** Hands a request to the launcher window, opening it when it is not there. */
    fun toUi(ctx: Context, req: ShortcutRequest) {
        runCatching {
            ctx.startActivity(Intent(ctx, pro.cslauncher.app.ui.MainActivity::class.java)
                .putExtra(EXTRA_REQUEST, ShortcutLinks.uri(req))
                .putExtra(EXTRA_SOURCE, req.source)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        }.onFailure { CsLog.w("Shortcut", "could not open the launcher for ${req.id.api}: ${it.message}") }
    }
}

/** What an entry point should say after asking for an action. */
sealed class Outcome {
    data object Handled : Outcome() { override fun toString() = "shown" }
    data class Started(val what: String) : Outcome() { override fun toString() = what }
    data class Refused(val why: String) : Outcome() { override fun toString() = why }
}

/**
 * Runs what can run without a window; forwards what needs one. No Compose in here, so a tile, a widget, a
 * notification button and a Tasker broadcast all behave exactly like the button in the launcher.
 */
object ShortcutHost {
    private const val TAG = "Shortcut"

    fun config(): ShortcutConfig { val s = Services.shortcuts; s.reload(); return s.state.value }

    fun verdict(ctx: Context, id: ShortcutId, cfg: ShortcutConfig = config()): Verdict = ShortcutPolicy.verdict(
        id = id, cfg = cfg,
        gameRunning = liveGame(ctx) != null,
        hasProfile = runCatching { Services.profiles.load().profiles.isNotEmpty() }.getOrDefault(false),
        androidApi = android.os.Build.VERSION.SDK_INT,
    )

    /** The running game, or null. Only true while its own process is alive and its beacon is young. */
    fun liveGame(ctx: Context): GameBeacon? = runCatching { GameBeacon.read(Services.dirs.config, ::pidAlive) }.getOrNull()

    private fun pidAlive(pid: Int): Boolean = runCatching { java.io.File("/proc/$pid").isDirectory }.getOrDefault(false)

    fun run(ctx: Context, req: ShortcutRequest, allowUi: Boolean = true): Outcome {
        val v = verdict(ctx, req.id)
        if (!v.ok) { CsLog.i(TAG, "refused ${req.describe()} from ${req.source}: ${v.availability}"); return Outcome.Refused(v.reason ?: "Not available now") }
        val beacon = liveGame(ctx)
        val out = when (req.id) {
            ShortcutId.STOP_GAME -> stopGame(beacon)
            ShortcutId.TOGGLE_RECORD -> withGame(beacon, req, if (beacon != null) beacon.recording else Services.shortcuts.state.value.armRecord,
                onNow = "Recording", offNow = "Nothing is recording", armed = "Recorder armed for the next launch")
            ShortcutId.SAVE_REPLAY, ShortcutId.CLOSE_MENU, ShortcutId.LAN_SHARE -> when (beacon) {
                null -> Outcome.Refused(ShortcutPolicy.needsGameText(req.id))
                else -> { queue(beacon, req.id); Outcome.Started(when (req.id) {
                    ShortcutId.SAVE_REPLAY -> "Asking the game to save the clip"
                    ShortcutId.CLOSE_MENU -> "Opening the game menu"
                    else -> "Telling the game to share this world"
                }) }
            }
            ShortcutId.RECORD_ARM -> {
                val armed = Services.shortcuts.state.value.armRecord
                if (req.on == false) { Services.shortcuts.update { it.copy(armRecord = false) }; Outcome.Started("Not armed") }
                else if (armed) Outcome.Started("Already armed for the next launch")
                else { Services.shortcuts.update { it.copy(armRecord = true) }; Outcome.Started("Recorder armed for the next launch") }
            }
            ShortcutId.TOGGLE_MOUSE -> if (beacon != null) gameToggle(beacon, req, stateOf(ctx, req.id)) else mouseForNextLaunch(req.on)
            ShortcutId.TOGGLE_CURSOR_HUD -> if (beacon != null) gameToggle(beacon, req, stateOf(ctx, req.id)) else hudToggle(req.on)
            ShortcutId.OPEN_PERF_DASHBOARD -> if (beacon != null) { queue(beacon, req.id); Outcome.Started("Performance page opened over the game") } else { ShortcutIntents.toUi(ctx, req); Outcome.Handled }
            ShortcutId.TOGGLE_BOOST -> boostToggle(req.on)
            ShortcutId.TOGGLE_VOICE -> voiceToggle(req.on)
            else -> {
                // Everything that needs a window (open a page, launch an instance, import a file) is queued for the
                // launcher; from the background that becomes one notification, never a half-done action.
                if (!allowUi) Outcome.Refused("Needs the launcher screen: ${req.id.title}")
                else { ShortcutIntents.toUi(ctx, req); Outcome.Handled }
            }
        }
        CsLog.i(TAG, "${req.describe()} from ${req.source} -> $out")
        WidgetRefresh.all(ctx)
        return out
    }

    private fun stopGame(beacon: GameBeacon?): Outcome {
        if (beacon == null) return Outcome.Refused("Minecraft is not running")
        val svc = if (beacon.process == "horizon") RunningEngineService::class.java else RunningGameService::class.java
        runCatching { Services.app.startService(Intent(Services.app, svc).setAction(pro.cslauncher.app.game.RunningGameServiceBase.ACTION_CLOSE)) }
            .onFailure { CsLog.w(TAG, "close: ${it.message}") }
        return Outcome.Started("Saving and closing the game")
    }

    /**
     * A game-side toggle, with the state the game is really in. When the request says "on" and it is already on - a
     * script's `RECORD_STOP` sent twice, say - nothing is queued: the game only understands "flip", so flipping it
     * back would be the wrong answer to a request that is already satisfied.
     */
    private fun withGame(beacon: GameBeacon?, req: ShortcutRequest, current: Boolean, onNow: String, offNow: String, armed: String): Outcome {
        if (beacon == null) return if (req.on == false) Outcome.Started(offNow) else { Services.shortcuts.update { it.copy(armRecord = true) }; Outcome.Started(armed) }
        val want = req.on ?: !current
        if (want == current) return Outcome.Started(if (current) "Already $onNow" else offNow)
        queue(beacon, req.id)
        return Outcome.Started(if (want) "Told the game to start - $onNow when the world is ready" else "Told the game to stop")
    }

    private fun gameToggle(beacon: GameBeacon, req: ShortcutRequest, current: Boolean): Outcome {
        val want = req.on ?: !current
        if (want == current) return Outcome.Started(if (current) "Already on in the game" else "Already off in the game")
        queue(beacon, req.id)
        return Outcome.Started("Told the game to switch it " + if (want) "on" else "off")
    }

    private fun queue(beacon: GameBeacon, id: ShortcutId) {
        val api = when (id) {
            ShortcutId.TOGGLE_RECORD -> GameCommandApi.TOGGLE_RECORD
            ShortcutId.SAVE_REPLAY -> GameCommandApi.SAVE_REPLAY
            ShortcutId.TOGGLE_MOUSE -> GameCommandApi.TOGGLE_MOUSE
            ShortcutId.TOGGLE_CURSOR_HUD -> GameCommandApi.TOGGLE_HUD
            ShortcutId.CLOSE_MENU -> GameCommandApi.OPEN_MENU
            ShortcutId.LAN_SHARE -> GameCommandApi.TOGGLE_LAN
            ShortcutId.OPEN_PERF_DASHBOARD -> GameCommandApi.OPEN_PERF
            else -> GameCommandApi.ARM_RECORD_ON_READY
        }
        GameCommands.enqueue(Services.dirs.config, api, null, System.currentTimeMillis(), "${id.api}-${System.nanoTime()}")
    }

    private fun mouseForNextLaunch(desired: Boolean?): Outcome {
        val on = desired ?: !Services.settings.state.value.cursor.virtualMouseOn
        Services.settings.update { it.copy(cursor = it.cursor.withVirtualMouse(on)) }
        return Outcome.Started(if (on) "Virtual mouse will be on" else "Virtual mouse will be off")
    }

    private fun hudToggle(desired: Boolean?): Outcome {
        val on = desired ?: !Services.settings.state.value.touch.showFpsHud
        Services.settings.update { it.copy(touch = it.touch.copy(showFpsHud = on)) }
        return Outcome.Started(if (on) "FPS overlay on" else "FPS overlay off")
    }

    private fun boostToggle(desired: Boolean?): Outcome {
        val on = desired ?: Services.settings.state.value.performancePreset != PerformancePreset.PERFORMANCE
        Services.settings.update { it.copy(performancePreset = if (on) PerformancePreset.PERFORMANCE else PerformancePreset.BALANCED) }
        return Outcome.Started(if (on) "FPS Boost on for the next launch" else "Back to the balanced preset")
    }

    private fun voiceToggle(desired: Boolean?): Outcome {
        val on = desired ?: Services.settings.state.value.voiceGuide == pro.cslauncher.core.settings.VoiceGuideMode.OFF
        Services.settings.update { it.copy(voiceGuide = if (on) pro.cslauncher.core.settings.VoiceGuideMode.FIRST_TIME else pro.cslauncher.core.settings.VoiceGuideMode.OFF) }
        return Outcome.Started(if (on) "Voice guide on" else "Voice guide off")
    }

    /** Whether a tile or widget should look switched on right now. */
    fun stateOf(ctx: Context, id: ShortcutId): Boolean {
        val s = Services.settings.state.value
        val beacon = liveGame(ctx)
        return when (id) {
            ShortcutId.TOGGLE_BOOST -> s.performancePreset == PerformancePreset.PERFORMANCE
            ShortcutId.TOGGLE_VOICE -> s.voiceGuide != pro.cslauncher.core.settings.VoiceGuideMode.OFF
            ShortcutId.TOGGLE_MOUSE -> s.cursor.virtualMouseOn
            ShortcutId.RECORD_ARM -> Services.shortcuts.state.value.armRecord
            ShortcutId.TOGGLE_CURSOR_HUD -> s.touch.showFpsHud
            ShortcutId.TOGGLE_RECORD -> beacon?.recording == true
            ShortcutId.LAN_SHARE -> beacon?.sharingWorld == true
            else -> false
        }
    }
}
