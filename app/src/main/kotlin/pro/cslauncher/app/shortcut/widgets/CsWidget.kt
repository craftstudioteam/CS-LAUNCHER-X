package pro.cslauncher.app.shortcut.widgets

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import pro.cslauncher.app.Services
import pro.cslauncher.app.shortcut.ShortcutIntents
import pro.cslauncher.core.util.CsLog

/**
 * Every launcher widget is this class with one [kind] filled in, so the eight widgets on the Android picker share
 * their paint path, their refresh rules and their tap handling; a new widget is a line here plus an XML stub.
 *
 * Refresh rules, kept deliberately cheap: the launcher tells the widgets when something actually changed
 * ([WidgetRefresh]), and a widget that is visible also repaints itself when tapped. No alarms, no jobs, no polling
 * loop that runs while the phone sits in a pocket. Pings and other slow facts are cached in [WidgetViews] and only
 * refreshed on a repaint, so a widget can never become a background network timer.
 */
abstract class CsWidget(private val kind: WidgetViews.Kind) : AppWidgetProvider() {

    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        ids.forEach { paint(ctx, mgr, it) }
    }

    override fun onAppWidgetOptionsChanged(ctx: Context, mgr: AppWidgetManager, widgetId: Int, newOptions: android.os.Bundle?) {
        paint(ctx, mgr, widgetId)     // resized: the number of rows that fit changed
    }

    override fun onDeleted(ctx: Context, ids: IntArray) {
        ctx.getSharedPreferences(WidgetPrefs.NAME, Context.MODE_PRIVATE).edit()
            .apply { ids.forEach { remove(WidgetPrefs.key(it)) }; apply() }
    }

    override fun onReceive(ctx: Context, intent: Intent) {
        super.onReceive(ctx, intent)
        if (intent.action == ACTION_TAP) {
            // A tap on a widget button is a user gesture, so it may bring the launcher forward.
            val req = ShortcutIntents.requestOf(intent) ?: return
            runCatching { ctx.startActivity(newShortcutActivity(ctx, req)) }
                .onFailure { CsLog.w("Widget", "tap ${req.id.api}: ${it.message}") }
        }
    }

    private fun newShortcutActivity(ctx: Context, req: pro.cslauncher.core.shortcuts.ShortcutRequest): Intent =
        Intent(ctx, pro.cslauncher.app.shortcut.ShortcutActivity::class.java)
            .putExtra(ShortcutIntents.EXTRA_REQUEST, pro.cslauncher.core.shortcuts.ShortcutLinks.uri(req))
            .putExtra(ShortcutIntents.EXTRA_SOURCE, "widget")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)

    private fun paint(ctx: Context, mgr: AppWidgetManager, id: Int) {
        runCatching {
            mgr.updateAppWidget(id, WidgetViews.build(ctx, kind, WidgetPrefs.profileFor(ctx, id), id))
        }.onFailure { CsLog.w("Widget", "${kind.name.lowercase()} paint: ${it.message}") }
    }

    companion object {
        /** Sent by a widget button whose work must happen without a window (a tile-style toggle). */
        const val ACTION_TAP = "pro.cslauncher.widget.TAP"
    }
}

/** Per-widget choices (which instance a widget is pinned to), kept in prefs so a paint is a cheap read. */
object WidgetPrefs {
    const val NAME = "cs_widgets"
    fun key(id: Int) = "profile_$id"
    fun profileFor(ctx: Context, id: Int): String? =
        runCatching { ctx.getSharedPreferences(NAME, Context.MODE_PRIVATE).getString(key(id), null) }.getOrNull()
            ?: runCatching { Services.profiles.load().selectedId }.getOrNull()

    fun setProfile(ctx: Context, id: Int, profileId: String?) {
        runCatching {
            ctx.getSharedPreferences(NAME, Context.MODE_PRIVATE).edit()
                .putString(key(id), profileId).apply()
        }
    }
}

/** Coalesced "repaint everything" - a burst of changes becomes one pass over the placed widgets. */
object WidgetScheduler {
    private val handler = Handler(Looper.getMainLooper())
    private var queuedAt = 0L
    private const val GAP_MS = 1_500L

    fun refresh(ctx: Context) {
        val now = SystemClock.elapsedRealtime()
        if (now - queuedAt < GAP_MS) return
        queuedAt = now
        handler.post {
            val mgr = runCatching { AppWidgetManager.getInstance(ctx) }.getOrNull() ?: return@post
            for (cls in pro.cslauncher.app.shortcut.WidgetRefresh.widgetClasses) {
                val ids = runCatching { mgr.getAppWidgetIds(ComponentName(ctx, cls)) }.getOrDefault(IntArray(0))
                if (ids.isEmpty()) continue
                ctx.sendBroadcast(Intent(ctx, cls).setAction(AppWidgetManager.ACTION_APPWIDGET_UPDATE)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids))
            }
        }
    }

    fun refreshNow() { runCatching { refresh(pro.cslauncher.app.Services.app) } }
}

/** The nine widgets, each one line: the picker name comes from its `widget_*` XML stub. */
class QuickLaunchWidget : CsWidget(WidgetViews.Kind.QUICK)
class SingleProfileWidget : CsWidget(WidgetViews.Kind.PROFILE)
class ProfileGridWidget : CsWidget(WidgetViews.Kind.GRID)
class ServerStatusWidget : CsWidget(WidgetViews.Kind.SERVER)
class DownloadWidget : CsWidget(WidgetViews.Kind.DOWNLOAD)
class PerformanceWidget : CsWidget(WidgetViews.Kind.PERFORMANCE)
class QuickActionsWidget : CsWidget(WidgetViews.Kind.ACTIONS)
class PlaytimeWidget : CsWidget(WidgetViews.Kind.PLAYTIME)
class SkinHeadWidget : CsWidget(WidgetViews.Kind.SKIN)
