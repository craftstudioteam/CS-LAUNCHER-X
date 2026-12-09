package pro.cslauncher.app.shortcut

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import pro.cslauncher.core.shortcuts.AutomationContract
import pro.cslauncher.core.shortcuts.ShortcutConfig
import pro.cslauncher.core.shortcuts.ShortcutId
import pro.cslauncher.core.shortcuts.ShortcutLinks
import pro.cslauncher.core.shortcuts.ShortcutPolicy
import pro.cslauncher.core.shortcuts.ShortcutRequest
import pro.cslauncher.core.util.CsLog

/**
 * The automation entry point, for Tasker, MacroDroid, Termux (`am broadcast`) and any other app that can send an
 * explicit broadcast. Documented in `docs/ANDROID_SHORTCUTS.md`; every action here is also reachable by hand, and the whole
 * receiver does nothing at all until "Automation" is on in Settings → Advanced shortcuts.
 *
 * It answers the sender back (ordered broadcast results) so a script can wait for a real outcome instead of guessing:
 * [AutomationContract.EXTRA_RESULT_CODE] is 0 when the action ran, 1 when automation is off, 2 when the launcher is
 * locked, 3 when the state is wrong (no game running, no instance) and 4 for an unknown action.
 */
class AutomationReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val cfg = pro.cslauncher.app.Services.shortcuts.also { it.reload() }.let { it.state.value }
        val action = intent.action.orEmpty()
        if (!cfg.automation) {
            CsLog.i("Shortcut", "automation broadcast refused (switch is off): $action")
            reply(this, AutomationContract.RESULT_REFUSED_DISABLED, "Turn on Settings → Advanced shortcuts → Automation")
            return
        }
        if (action == AutomationContract.ACTION_STATUS) {
            reply(this, AutomationContract.RESULT_DONE, ShortcutStatus.json(ctx, cfg))
            return
        }
        val req = request(ctx, intent, action)
        if (req == null) { reply(this, AutomationContract.RESULT_DONE, "Nothing to do - it is already that way"); return }
        val v = ShortcutPolicy.verdict(req.id, cfg,
            gameRunning = ShortcutHost.liveGame(ctx) != null,
            hasProfile = runCatching { pro.cslauncher.app.Services.profiles.load().profiles.isNotEmpty() }.getOrDefault(false),
            androidApi = android.os.Build.VERSION.SDK_INT,
            fromAutomation = true)
        if (!v.ok) {
            reply(this, when (v.availability) {
                pro.cslauncher.core.shortcuts.Availability.OFF -> AutomationContract.RESULT_REFUSED_DISABLED
                else -> AutomationContract.RESULT_REFUSED_STATE
            }, v.reason ?: "Not available now")
            return
        }
        // SET-style actions carry an explicit want (on/off); everything else runs as the catalog action.
        val out = ShortcutHost.run(ctx, req, allowUi = false)
        reply(this, if (out is Outcome.Refused) AutomationContract.RESULT_REFUSED_STATE else AutomationContract.RESULT_DONE,
            out.toString(), ShortcutStatus.json(ctx, cfg))
    }

    private fun request(ctx: Context, intent: Intent, action: String): ShortcutRequest? {
        val api = intent.getStringExtra(AutomationContract.EXTRA_SHORTCUT) ?: AutomationContract.ACTIONS[action]?.api ?: return null
        val id = ShortcutId.fromApi(api) ?: return null
        @Suppress("DEPRECATION")
        val profileId = ShortcutLinks.safeToken(intent.getStringExtra(AutomationContract.EXTRA_PROFILE))
            ?: runCatching { pro.cslauncher.app.Services.profiles.load().selectedId }.getOrNull()
        val want = when {
            intent.hasExtra(AutomationContract.EXTRA_ON) -> intent.getBooleanExtra(AutomationContract.EXTRA_ON, false)
            action == AutomationContract.ACTION_RECORD_START -> true
            action == AutomationContract.ACTION_RECORD_STOP -> false
            else -> null
        }
        // "SET x = on" when it is already on is a success with nothing to do, not a failed toggle.
        if (want != null && id.toggle && want == ShortcutHost.stateOf(ctx, id)) return null
        return ShortcutRequest(
            id = id, profileId = profileId,
            code = intent.getStringExtra(AutomationContract.EXTRA_JOIN)?.let { ShortcutLinks.safeCode(it) },
            url = intent.getStringExtra(AutomationContract.EXTRA_URL),
            slug = intent.getStringExtra(AutomationContract.EXTRA_SLUG),
            on = want,
            source = "automation",
        )
    }

    /**
     * Results go back through the ordered-broadcast extras. A broadcast that was not started for results (the common
     * case from `am broadcast`) simply ignores this.
     */
    private fun reply(r: BroadcastReceiver, code: Int, text: String, status: String? = null) {
        runCatching {
            r.resultCode = code
            r.resultData = text
            if (status != null) r.setResultExtras(android.os.Bundle().apply { putString(AutomationContract.EXTRA_STATUS_JSON, status) })
        }
    }
}

/** The read-only facts an automation app may ask about. Nothing private, nothing that can be written. */
object ShortcutStatus {
    fun json(ctx: Context, cfg: ShortcutConfig): String = runCatching {
        kotlinx.serialization.json.Json.encodeToString(pro.cslauncher.core.shortcuts.LauncherStatus.serializer(), snapshot(ctx, cfg))
    }.getOrDefault("{}")

    fun snapshot(ctx: Context, cfg: ShortcutConfig): pro.cslauncher.core.shortcuts.LauncherStatus {
        val S = pro.cslauncher.app.Services
        val live = ShortcutHost.liveGame(ctx)
        val pf = runCatching { S.profiles.load() }.getOrNull()
        val p = pf?.profiles?.firstOrNull { it.id == pf.selectedId } ?: pf?.profiles?.firstOrNull()
        return pro.cslauncher.core.shortcuts.LauncherStatus(
            versionName = versionName(ctx),
            gameRunning = live != null,
            launchState = when {
                live != null -> "RUNNING"
                runCatching { pro.cslauncher.app.install.InstallManager.anyActive() }.getOrDefault(false) -> "DOWNLOADING"
                else -> "IDLE"
            },
            profileName = live?.profileName ?: p?.name,
            versionId = live?.versionId ?: p?.effectiveVersionId,
            recording = live?.recording == true,
            boost = if (S.settings.state.value.performancePreset == pro.cslauncher.core.settings.PerformancePreset.PERFORMANCE) "performance" else "balanced",
            accounts = runCatching { S.accounts.load().accounts.size }.getOrDefault(0),
            profiles = pf?.profiles?.size ?: 0,
            downloading = S.downloads.activeBatches.value.size,
            playtimeTodayMs = runCatching { S.playtime.summarize(System.currentTimeMillis()).todayMs }.getOrDefault(0L),
            renderScalePercent = live?.renderScalePercent ?: -1,
            worldShared = live?.sharingWorld == true,
        )
    }

    private fun versionName(ctx: Context): String = runCatching {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "?"
    }.getOrDefault("?")
}
