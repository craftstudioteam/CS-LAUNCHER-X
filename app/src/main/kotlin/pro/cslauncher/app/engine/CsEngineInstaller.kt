package pro.cslauncher.app.engine

import android.content.Context
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import pro.cslauncher.app.install.InstallJob
import pro.cslauncher.app.install.InstallManager
import pro.cslauncher.app.install.JobKind
import pro.cslauncher.app.install.JobStatus
import pro.cslauncher.core.engine.CsEngineInstallState
import pro.cslauncher.core.engine.CsEngineProfileState
import pro.cslauncher.core.engine.CsEngineSpec

/**
 * Launcher-process side of the CS Engine install: starts/cancels [CsEngineInstallService] (engine process) and mirrors
 * its progress into the download bubble (an external [InstallJob]) and into [state] for the profile cards.
 * The service owns the work; if the launcher is closed and reopened, [refresh] re-attaches to a running install.
 */
object CsEngineInstaller {
    const val JOB_KEY = "task:cs-engine"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var watcher: Job? = null
    @Volatile private var jobStart = 0L

    data class Snapshot(val profileState: CsEngineProfileState, val install: CsEngineInstallState, val installed: Boolean)
    private val _state = MutableStateFlow(Snapshot(CsEngineProfileState.NOT_INSTALLED, CsEngineInstallState(), false))
    /** Shared engine install as the UI shows it (all CS Engine profiles share it). */
    val state: StateFlow<Snapshot> = _state

    fun refresh(ctx: Context) {
        val app = ctx.applicationContext
        scope.launch {
            val s = read(app)
            _state.value = s
            if (s.install.isRunning()) watch(app)
        }
    }

    /** Starts (or resumes) the shared install unless it is installed or already running. */
    fun ensureInstalling(ctx: Context): Boolean {
        val app = ctx.applicationContext
        if (!CsEngine.isSupported(app) || CsEngine.isInstalled(app)) return false
        if (!CsEngine.installState(app).isRunning()) {
            CsEngine.setState(app, CsEngineInstallState.RUNNING, "Starting")
            CsEngineInstallService.start(app)
        }
        watch(app)
        return true
    }

    fun cancel(ctx: Context) = CsEngineInstallService.cancel(ctx.applicationContext)

    /** Deletes the shared resources (asks first in the UI); profiles and their worlds stay. */
    fun uninstall(ctx: Context) {
        val app = ctx.applicationContext
        scope.launch { CsEngine.uninstallResources(app); _state.value = read(app); InstallManager.clearFinished() }
    }

    /** Removes the shared resources and installs them again (repair). */
    fun reinstall(ctx: Context) {
        val app = ctx.applicationContext
        scope.launch {
            CsEngine.uninstallResources(app); InstallManager.clearFinished()
            _state.value = read(app)
            kotlinx.coroutines.withContext(Dispatchers.Main) { ensureInstalling(app) }
        }
    }

    private fun read(ctx: Context): Snapshot {
        val installed = CsEngine.isInstalled(ctx)
        val s = CsEngine.installState(ctx)
        return Snapshot(CsEngineProfileState.of(installed, s), s, installed)
    }

    @Synchronized private fun watch(ctx: Context) {
        if (watcher?.isActive == true) return
        watcher = scope.launch {
            val started = System.currentTimeMillis()
            jobStart = started
            while (isActive) {
                val snap = read(ctx)
                _state.value = snap
                val s = snap.install
                val running = s.isRunning()
                InstallManager.putExternal(job(snap), if (running) ({ cancel(ctx) }) else null)
                // A just-requested start may not have written its first state yet: keep waiting for a few seconds.
                if (!running && System.currentTimeMillis() - started > 8_000) break
                delay(if (running) 700 else 1000)
            }
        }
    }

    private fun job(snap: Snapshot): InstallJob {
        val s = snap.install
        val now = System.currentTimeMillis()
        val status = when {
            snap.installed || s.status == CsEngineInstallState.DONE -> JobStatus.DONE
            s.isRunning(now) -> JobStatus.RUNNING
            s.status == CsEngineInstallState.CANCELLED -> JobStatus.CANCELLED
            else -> JobStatus.FAILED
        }
        val pct = if (status == JobStatus.DONE) 100 else s.overallPercent(now)
        val message = when (status) {
            JobStatus.DONE -> "Installed · ready to play"
            JobStatus.CANCELLED -> "Cancelled · retry resumes the download"
            JobStatus.FAILED -> (if (s.isInterrupted(now)) "Interrupted" else s.error ?: "Failed") + " · retry resumes the download"
            else -> listOf(s.detailLabel, "$pct%").filter { it.isNotEmpty() }.joinToString(" · ")
        }
        return InstallJob(JOB_KEY, JobKind.TASK, status, stage = if (status == JobStatus.RUNNING) s.stageLabel else status.name.lowercase().replaceFirstChar(Char::uppercase),
            message = message, finishedFiles = pct, totalFiles = 100, startedAtMs = jobStart.takeIf { it > 0 } ?: now,
            endedAtMs = if (status == JobStatus.RUNNING) null else now, title = "${CsEngineSpec.DISPLAY_NAME} · Minecraft ${CsEngineSpec.MINECRAFT_VERSION}")
    }
}
