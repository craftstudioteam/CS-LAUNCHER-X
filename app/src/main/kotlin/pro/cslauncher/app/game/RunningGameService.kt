package pro.cslauncher.app.game

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import pro.cslauncher.app.R
import pro.cslauncher.core.util.CsLog

/**
 * The game currently running in this process (one game per process: ":game" for Java Edition, ":horizon" for the
 * CS Engine). The game activity registers its controls; the notification buttons call them.
 */
object RunningGame {
    interface Controls {
        /** Save and quit, exactly like the in-game "Quit" button. */
        fun close()
        /** Stop the game process immediately, like the in-game "Force stop". */
        fun terminate()
    }
    @Volatile var controls: Controls? = null
        private set
    @Volatile var activityClass: Class<out Activity>? = null
        private set

    fun register(activity: Class<out Activity>, c: Controls) { activityClass = activity; controls = c }
    fun clear() { controls = null }
}

/**
 * "Game running" notification with one Close button (it ends the game at once), as a foreground service of the game's own process so Android
 * keeps the game alive while the player looks at another app (Discord, a guide…). Close asks the game to save and quit;
 * if it has not exited after [CLOSE_TIMEOUT_MS] (stuck world save, frozen mod) it is stopped like Terminate.
 * Terminate stops it at once. The service never outlives the game: the process ends with the game.
 */
abstract class RunningGameServiceBase : Service() {
    private val main = Handler(Looper.getMainLooper())
    private var title = "Minecraft"; private var text = ""; private var startedAt = 0L; private var closing = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                title = intent.getStringExtra(EXTRA_TITLE) ?: title
                text = intent.getStringExtra(EXTRA_TEXT) ?: text
                if (startedAt == 0L) startedAt = System.currentTimeMillis()
                closing = false
                goForeground()
            }
            ACTION_CLOSE -> {
                val c = RunningGame.controls
                if (c == null) { stopNow(); return START_NOT_STICKY }
                if (!closing) {
                    closing = true
                    CsLog.i(TAG, "Close from the notification: saving and quitting")
                    goForeground()
                    main.post { runCatching { c.close() }.onFailure { CsLog.w(TAG, "close: ${it.message}") } }
                    main.postDelayed({
                        // Still here: the game did not finish saving in time.
                        RunningGame.controls?.let { CsLog.w(TAG, "The game did not quit within ${CLOSE_TIMEOUT_MS / 1000} s; stopping it"); it.terminate() }
                    }, CLOSE_TIMEOUT_MS)
                }
            }
            ACTION_TERMINATE -> {
                CsLog.i(TAG, "Terminate from the notification")
                val c = RunningGame.controls
                if (c == null) stopNow() else main.post { runCatching { c.terminate() }.onFailure { android.os.Process.killProcess(android.os.Process.myPid()) } }
            }
            ACTION_STOP -> stopNow()
            else -> if (startedAt == 0L) { stopNow(); return START_NOT_STICKY }
        }
        return START_NOT_STICKY
    }

    private fun goForeground() {
        val n = build()
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, n,
                if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0)
        } catch (e: Exception) {
            // Not allowed as a foreground service right now (e.g. started from the background): a plain notification.
            CsLog.w(TAG, "foreground service refused (${e.message}); showing a normal notification")
            runCatching { getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, n) }
        }
    }

    private fun build(): Notification {
        ensureChannel(this)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        fun action(a: String, code: Int) = PendingIntent.getService(this, code, Intent(this, javaClass).setAction(a), flags)
        val open = RunningGame.activityClass?.let { cls ->
            PendingIntent.getActivity(this, 10, Intent(this, cls).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP), flags)
        }
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_game)
            .setContentTitle(if (closing) "Saving and closing…" else title)
            .setContentText(if (closing) "$title will close by itself when the world is saved" else text)
            .setWhen(startedAt).setShowWhen(true).setUsesChronometer(!closing)
            .setOngoing(true).setOnlyAlertOnce(true).setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(open)
            .addAction(0, "Close", action(ACTION_TERMINATE, 12))   // one button: ends the game right away
            .build()
    }

    private fun stopNow() {
        runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
        runCatching { getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID) }
        stopSelf()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val c = RunningGame.controls
        val target = rootIntent?.component?.className
        if (c == null) {
            stopNow()
        } else if (target != null && target == RunningGame.activityClass?.name) {
            CsLog.i(TAG, "Game task removed from Recents; stopping the game process")
            stopNow()
            main.post { runCatching { c.terminate() }.onFailure { android.os.Process.killProcess(android.os.Process.myPid()) } }
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() { main.removeCallbacksAndMessages(null); super.onDestroy() }

    companion object {
        const val TAG = "GameNotice"
        const val CHANNEL = "game_running"
        const val NOTIFICATION_ID = 0x6A3E
        const val ACTION_START = "pro.cslauncher.game.notice.START"
        const val ACTION_CLOSE = "pro.cslauncher.game.notice.CLOSE"
        const val ACTION_TERMINATE = "pro.cslauncher.game.notice.TERMINATE"
        const val ACTION_STOP = "pro.cslauncher.game.notice.STOP"
        const val EXTRA_TITLE = "title"
        const val EXTRA_TEXT = "text"
        const val CLOSE_TIMEOUT_MS = 45_000L

        fun ensureChannel(ctx: Context) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL) == null)
                nm.createNotificationChannel(NotificationChannel(CHANNEL, "Game running", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Shown while Minecraft runs, with a Close button that ends the game"
                    setShowBadge(false); setSound(null, null); enableVibration(false)
                })
        }

        /** Starts (or updates) the notification for the game of this process. Never throws. */
        fun start(ctx: Context, service: Class<out RunningGameServiceBase>, title: String, text: String) {
            runCatching {
                ctx.startService(Intent(ctx, service).setAction(ACTION_START).putExtra(EXTRA_TITLE, title).putExtra(EXTRA_TEXT, text))
            }.onFailure { CsLog.w(TAG, "could not show the game notification: ${it.message}") }
        }

        /** Graceful close with the same bounded fallback as the notification. */
        fun requestClose(ctx: Context, service: Class<out RunningGameServiceBase>) {
            runCatching { ctx.startService(Intent(ctx, service).setAction(ACTION_CLOSE)) }
                .onFailure { CsLog.w(TAG, "could not request close: ${it.message}") }
        }

        fun stop(ctx: Context, service: Class<out RunningGameServiceBase>) {
            runCatching { ctx.startService(Intent(ctx, service).setAction(ACTION_STOP)) }
            runCatching { ctx.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID) }
        }
    }
}

/** Java Edition games (":game" process). */
class RunningGameService : RunningGameServiceBase()

/** CS Engine games (":horizon" process). */
class RunningEngineService : RunningGameServiceBase()
