package pro.cslauncher.app.shortcut

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.os.Build
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import pro.cslauncher.app.R
import pro.cslauncher.app.Services
import pro.cslauncher.core.shortcuts.ShortcutId
import pro.cslauncher.core.shortcuts.ShortcutLinks
import pro.cslauncher.core.shortcuts.ShortcutRequest
import pro.cslauncher.core.util.CsLog

/**
 * The launcher's own notifications, so that the persistent "ready" notice, the one-tap hand-off for a background
 * request and the widget's share sheet all behave like one system:
 *
 *  * silent channels with low importance - none of these make a sound or light up the badge;
 *  * every button on them is a real [ShortcutRequest] that goes through the same [ShortcutHost] as a tile or a
 *    long-press shortcut, so no notification button can be a dead end;
 *  * nothing here can launch the game by itself: the persistent notice appears only while no game runs, and the
 *    one-tap notice exists because Android forbids a background app from raising a window without the user tapping.
 */
object LauncherNotice {
    const val CHANNEL_READY = "launcher_ready"
    const val ID_PERSISTENT = 0x5C20
    const val ID_TAP = 0x5C21

    fun ensureChannel(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_READY) == null) {
            val c = NotificationChannel(CHANNEL_READY, "Launcher shortcuts", NotificationManager.IMPORTANCE_LOW)
            c.description = "Quick Play, the ready notice and shortcut hand-offs. Silent."
            c.setShowBadge(false)
            c.setSound(null, null)
            c.enableVibration(false)
            c.lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            runCatching { nm.createNotificationChannel(c) }
        }
    }

    private fun flags() = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

    /** The activity intent every notice button uses: the trampoline, so a tap runs the same code as a tile tap. */
    fun openIntent(ctx: Context, req: ShortcutRequest, code: Int): PendingIntent =
        PendingIntent.getActivity(ctx, code, Intent(ctx, ShortcutActivity::class.java)
            .setAction(ShortcutIntents.ACTION_RUN)
            .putExtra(ShortcutIntents.EXTRA_REQUEST, ShortcutLinks.uri(req))
            .putExtra(ShortcutIntents.EXTRA_SOURCE, "notice"), flags())

    /** Shows, updates or hides the persistent notice. Called when settings, profiles or the game change. */
    fun syncPersistent(ctx: Context) {
        val cfg = Services.shortcuts.also { it.reload() }.let { ShortcutHost.config() }
        val nm = NotificationManagerCompat.from(ctx)
        // Android 13+ needs the player's notification permission; without it the shortcut still works, it just
        // stays quiet - we never nag from a background path.
        if (Build.VERSION.SDK_INT >= 33 && ctx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) { runCatching { nm.cancel(ID_PERSISTENT) }; return }
        val running = ShortcutHost.liveGame(ctx) != null
        if (!cfg.persistentNotification || running) { runCatching { nm.cancel(ID_PERSISTENT) }; return }
        ensureChannel(ctx)
        val pf = runCatching { Services.profiles.load() }.getOrNull()
        val p = pf?.profiles?.firstOrNull { it.id == pf.selectedId } ?: pf?.profiles?.firstOrNull()
        val last = p?.lastRun
        val text = when {
            p == null -> "Create an instance to use Quick Play"
            else -> "${p.name} - Minecraft ${p.effectiveVersionId}" +
                (if (last != null) ", last run ${pro.cslauncher.app.shortcut.widgets.WidgetViews.runOutcome(last.outcome)}" else "")
        }
        val n = NotificationCompat.Builder(ctx, CHANNEL_READY)
            .setSmallIcon(R.drawable.ic_stat_game)
            .setContentTitle(if (p == null) "CS Launcher X" else "Play ${p.name}")
            .setContentText(text)
            .setOngoing(false)                    // removable by hand: a permanent notice must not be a cage
            .setSilent(true).setOnlyAlertOnce(true).setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setContentIntent(openIntent(ctx, ShortcutRequest(ShortcutId.QUICK_PLAY, p?.id, source = "notice"), 71))
            .addAction(R.drawable.ic_shortcut_world, "Worlds", openIntent(ctx, ShortcutRequest(ShortcutId.OPEN_WORLDS, p?.id, source = "notice"), 72))
            .addAction(R.drawable.ic_tile_boost, "FPS Boost", openIntent(ctx, ShortcutRequest(ShortcutId.TOGGLE_BOOST, p?.id, source = "notice"), 73))
            .addAction(R.drawable.ic_shortcut_settings, "Shortcuts", openIntent(ctx, ShortcutRequest(ShortcutId.OPEN_SHORTCUTS, source = "notice"), 74))
            .setDeleteIntent(PendingIntent.getBroadcast(ctx, 75, Intent(ctx, ShortcutPump::class.java)
                .setAction(ACTION_HIDE)
                .putExtra(ShortcutIntents.EXTRA_SOURCE, "notice"), flags()))
            .build()
        try { nm.notify(ID_PERSISTENT, n) }
        catch (e: SecurityException) { CsLog.w("Shortcut", "no notification permission: ${e.message}") }
    }

    const val ACTION_HIDE = "pro.cslauncher.shortcut.HIDE_NOTICE"

    fun hideAll(ctx: Context) {
        runCatching { NotificationManagerCompat.from(ctx).cancel(ID_PERSISTENT) }
        runCatching { NotificationManagerCompat.from(ctx).cancel(ID_TAP) }
    }

    /**
     * One-tap hand-off: an outside request (Tasker, a widget while the launcher is closed) that must open a screen
     * cannot raise a window by itself, so it asks for one tap that does exactly the original action.
     */
    fun tapToRun(ctx: Context, req: ShortcutRequest) {
        ensureChannel(ctx)
        val n = NotificationCompat.Builder(ctx, CHANNEL_READY)
            .setSmallIcon(R.drawable.ic_stat_game)
            .setContentTitle(req.id.title)
            .setContentText(if (req.id.needsGame) "Tap to run this in the launcher" else "Tap to ${req.id.title.lowercase()}")
            .setAutoCancel(true).setSilent(true).setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(openIntent(ctx, req, 76))
            .addAction(R.drawable.ic_tile_stop, "Dismiss", PendingIntent.getBroadcast(ctx, 77,
                Intent(ctx, ShortcutPump::class.java).setAction(ACTION_HIDE), flags()))
            .build()
        if (Build.VERSION.SDK_INT >= 33 && ctx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) return
        try { NotificationManagerCompat.from(ctx).notify(ID_TAP, n) }
        catch (e: SecurityException) { CsLog.w("Shortcut", "no notification permission: ${e.message}") }
    }

    /** What "Share the last problem" puts in the share sheet: the real tail of the real log, nothing invented. */
    fun diagnosticText(): String = runCatching {
        val log = Services.launcherLogFile
        if (!log.isFile) return "No launcher log yet - nothing has been recorded on this device."
        val bytes = tail(log, 24_000).toString(Charsets.UTF_8)
        val lines = bytes.lines().filter { it.isNotBlank() }
        val kept = lines.takeLast(60)
        buildString {
            appendLine("CS Launcher X - launcher log (last ${kept.size} lines)")
            appendLine("device: ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}, Android ${android.os.Build.VERSION.RELEASE} (${Services.platform.osVersion}, ${Services.abi})")
            appendLine()
            kept.forEach { appendLine(redact(it)) }
        }.trim()
    }.getOrElse { "Could not read the launcher log: ${it.message}" }

    /** Last bytes of a file without reading the whole thing (the log can be tens of MB). */
    private fun tail(file: java.io.File, maxBytes: Int): ByteArray = runCatching {
        java.io.RandomAccessFile(file, "r").use { raf ->
            val from = (raf.length() - maxBytes).coerceAtLeast(0L)
            raf.seek(from)
            val buf = ByteArray((raf.length() - from).toInt())
            raf.readFully(buf)
            // Start on a line boundary so the first line is not a fragment.
            val nl = buf.indexOfByte(10)
            if (nl in 0 until buf.size - 1) buf.copyOfRange(nl + 1, buf.size) else buf
        }
    }.getOrDefault(ByteArray(0))

    private fun ByteArray.indexOfByte(b: Byte): Int { for (i in indices) if (this[i] == b) return i; return -1 }

    /** Tokens, secrets and Authorization lines never leave the device through a share sheet. */
    fun redact(line: String): String {
        var s = line
        s = s.replace(Regex("""(?i)(authorization|bearer|token|secret|password|code)\s*[=:]\s*\S+"""), "$1=[redacted]")
        s = s.replace(Regex("eyJ[A-Za-z0-9_-]{10,}"), "[jwt-redacted]")
        return s
    }
}
