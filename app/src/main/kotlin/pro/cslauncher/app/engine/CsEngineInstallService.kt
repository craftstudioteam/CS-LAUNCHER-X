package pro.cslauncher.app.engine

import android.app.Notification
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
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.craftstudio.cslauncher.engine.horizon.HorizonNative
import pro.cslauncher.app.CsApp
import pro.cslauncher.app.ui.MainActivity
import pro.cslauncher.core.engine.CsEngineInstallState
import pro.cslauncher.core.util.CsLog

/**
 * Installs the CS Engine's shared game resources (one download for every CS Engine profile) in the engine process
 * (`:horizon`), so the 60 MB engine library is never loaded into the launcher. A dataSync foreground service: the
 * download keeps going with the launcher closed, resumes after the system restarts it (START_STICKY; the engine
 * continues from its partial files), and can be cancelled from the launcher.
 *
 * Progress goes to the shared state file ([CsEngine.installState]) with a 3 s heartbeat; the engine's own
 * `nativeReady` check plus the index files must pass before `cs-ready.json` is written.
 */
class CsEngineInstallService : Service(), HorizonNative.InstallListener {
    companion object {
        private const val TAG = "CsEngineInstall"
        const val ACTION_START = "pro.cslauncher.csengine.INSTALL"
        const val ACTION_CANCEL = "pro.cslauncher.csengine.CANCEL"
        private const val NOTIFICATION_ID = 41
        private const val HEARTBEAT_MS = 3000L

        fun start(ctx: Context) = ContextCompat.startForegroundService(ctx, Intent(ctx, CsEngineInstallService::class.java).setAction(ACTION_START))
        fun cancel(ctx: Context) { ctx.startService(Intent(ctx, CsEngineInstallService::class.java).setAction(ACTION_CANCEL)) }
    }

    @Volatile private var cancelled = false
    @Volatile private var worker: Thread? = null
    private val main = Handler(Looper.getMainLooper())
    private var lastNotify = 0L
    private val heartbeat = object : Runnable {
        override fun run() { if (worker == null) return; CsEngine.touchState(this@CsEngineInstallService); main.postDelayed(this, HEARTBEAT_MS) }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val n = notification("Preparing", 0, indeterminate = true)
        if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else startForeground(NOTIFICATION_ID, n)
    }

    private fun notification(text: String, percent: Int, indeterminate: Boolean = false): Notification {
        val open = PendingIntent.getActivity(this, 41, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(MainActivity.EXTRA_OPEN_DOWNLOADS, true), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val cancel = PendingIntent.getService(this, 42, Intent(this, CsEngineInstallService::class.java).setAction(ACTION_CANCEL), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CsApp.CHANNEL_INSTALL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Installing the CS Engine")
            .setContentText(text)
            .setContentIntent(open)
            .addAction(0, "Cancel", cancel)
            .setOnlyAlertOnce(true).setOngoing(true)
            .setProgress(100, percent, indeterminate)
            .build()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            cancelled = true
            if (worker == null) { CsEngine.setState(this, CsEngineInstallState.CANCELLED, "Cancelled"); stop() }
            return START_NOT_STICKY
        }
        if (worker != null) return START_STICKY
        if (!HorizonNative.load()) { finish("The CS Engine library is not available in this build"); return START_NOT_STICKY }
        cancelled = false
        CsEngine.setState(this, CsEngineInstallState.RUNNING, "Preparing")
        worker = Thread(::run, "cs-engine-install").also { it.start() }
        main.removeCallbacks(heartbeat); main.postDelayed(heartbeat, HEARTBEAT_MS)
        return START_STICKY
    }

    private fun run() {
        var error: String? = null
        try {
            CsEngine.clearReadyMarker(this)
            val engineData = CsEngine.stageEngineData(this)
            val cache = CsEngine.cacheDir(this).apply { mkdirs() }
            val home = CsEngine.home(this).absolutePath
            CsLog.i(TAG, "installing into $home (engine ${CsEngine.label(this)})")
            error = HorizonNative.nativeInstall(home, cache.absolutePath, engineData.absolutePath, this)
            if (error == null && !cancelled) {
                onProgress("Verifying installation", 0, 0)
                if (HorizonNative.nativeReady(home) && CsEngine.resourcesLookComplete(this)) CsEngine.writeReadyMarker(this)
                else error = "The engine reported the installation as incomplete. Retry to resume it."
            }
        } catch (t: Throwable) {
            CsLog.e(TAG, "install failed: $t", t)
            error = t.message ?: t.toString()
        }
        val result = error
        main.post { finish(result) }
    }

    private fun finish(error: String?) {
        worker = null
        main.removeCallbacks(heartbeat)
        when {
            cancelled || error?.contains("cancel", ignoreCase = true) == true -> CsEngine.setState(this, CsEngineInstallState.CANCELLED, "Cancelled")
            error == null && CsEngine.readyMarker(this).isFile -> CsEngine.setState(this, CsEngineInstallState.DONE, "Installed", 1, 1)
            else -> CsEngine.setState(this, CsEngineInstallState.FAILED, "Failed", error = error ?: "The installation is incomplete")
        }
        CsLog.i(TAG, "finished: ${CsEngine.installState(this).let { "${it.status} ${it.error.orEmpty()}" }}")
        stop()
    }

    private fun stop() {
        if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE) else @Suppress("DEPRECATION") stopForeground(true)
        stopSelf()
    }

    @android.annotation.SuppressLint("MissingPermission")   // a foreground service notification; failures are ignored
    override fun onProgress(stage: String?, done: Long, total: Long) {
        CsEngine.setState(this, CsEngineInstallState.RUNNING, stage.orEmpty(), done, total)
        val now = System.currentTimeMillis()
        if (now - lastNotify < 700) return
        lastNotify = now
        val s = CsEngine.installState(this)
        val pct = s.overallPercent(now)
        runCatching { NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, notification("${s.stageLabel} · $pct%", pct)) }
    }

    override fun isCancelled(): Boolean = cancelled

    override fun onDestroy() { main.removeCallbacks(heartbeat); super.onDestroy() }
}
