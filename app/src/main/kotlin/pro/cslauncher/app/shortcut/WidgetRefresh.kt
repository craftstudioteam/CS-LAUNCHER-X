package pro.cslauncher.app.shortcut

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import pro.cslauncher.app.shortcut.LauncherNotice
import pro.cslauncher.app.shortcut.tiles.CsTile
import pro.cslauncher.core.util.CsLog

/**
 * Pushes new state to the outside world when something inside changed: a game started, a download moved, a setting
 * flipped. Widgets and tiles are told, and the persistent notice is refreshed. Cheap and rate-limited - nothing here
 * runs on a timer, so a phone that is doing nothing stays doing nothing.
 */
object WidgetRefresh {
    private var lastAt = 0L
    private const val MIN_GAP_MS = 900L

    val widgetClasses: List<Class<out android.appwidget.AppWidgetProvider>> by lazy {
        listOf(
            pro.cslauncher.app.shortcut.widgets.QuickLaunchWidget::class.java,
            pro.cslauncher.app.shortcut.widgets.SingleProfileWidget::class.java,
            pro.cslauncher.app.shortcut.widgets.ProfileGridWidget::class.java,
            pro.cslauncher.app.shortcut.widgets.ServerStatusWidget::class.java,
            pro.cslauncher.app.shortcut.widgets.DownloadWidget::class.java,
            pro.cslauncher.app.shortcut.widgets.PerformanceWidget::class.java,
            pro.cslauncher.app.shortcut.widgets.QuickActionsWidget::class.java,
            pro.cslauncher.app.shortcut.widgets.PlaytimeWidget::class.java,
            pro.cslauncher.app.shortcut.widgets.SkinHeadWidget::class.java,
        )
    }

    fun now(ctx: Context) = all(ctx, force = true)

    fun all(ctx: Context, force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastAt < MIN_GAP_MS) return
        lastAt = now
        val mgr = runCatching { AppWidgetManager.getInstance(ctx) }.getOrNull()
        if (mgr != null) for (cls in widgetClasses) {
            val ids = runCatching { mgr.getAppWidgetIds(ComponentName(ctx, cls)) }.getOrDefault(IntArray(0))
            if (ids.isEmpty()) continue
            runCatching { ctx.sendBroadcast(Intent(ctx, cls).setAction(AppWidgetManager.ACTION_APPWIDGET_UPDATE).putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)) }
                .onFailure { CsLog.w("Widget", "refresh ${cls.simpleName}: ${it.message}") }
        }
        runCatching { ctx.sendBroadcast(Intent(CsTile.ACTION_REFRESH).setPackage(ctx.packageName)) }
        runCatching { LauncherNotice.syncPersistent(ctx) }
    }
}
