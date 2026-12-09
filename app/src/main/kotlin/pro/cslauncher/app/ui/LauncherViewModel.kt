package pro.cslauncher.app.ui

import pro.cslauncher.core.content.ModrinthCatalog

import android.app.ActivityManager
import android.app.Application
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import pro.cslauncher.app.BuildConfig
import pro.cslauncher.app.Services
import pro.cslauncher.app.game.GameActivity
import pro.cslauncher.app.install.InstallJob
import pro.cslauncher.app.install.InstallManager
import pro.cslauncher.app.engine.CsEngine
import pro.cslauncher.app.engine.CsEngineInstaller
import pro.cslauncher.app.engine.CsEngineLaunch
import pro.cslauncher.core.engine.CsEngineSpec
import pro.cslauncher.app.install.JobKind
import pro.cslauncher.app.install.JobStatus
import pro.cslauncher.app.ui.media.ProfileMedia
import pro.cslauncher.core.account.*
import pro.cslauncher.core.activity.ActivityItem
import pro.cslauncher.core.activity.ActivityKind
import pro.cslauncher.core.content.*
import pro.cslauncher.core.diagnostics.CrashAnalyzer
import pro.cslauncher.core.diagnostics.FailureKind
import pro.cslauncher.core.diagnostics.Diagnosis
import pro.cslauncher.core.launch.*
import pro.cslauncher.core.meta.VersionManifest
import pro.cslauncher.core.perf.PerformanceAdvisor
import pro.cslauncher.core.profile.*
import pro.cslauncher.core.settings.LauncherSettings
import pro.cslauncher.core.util.CsJson
import pro.cslauncher.core.util.FsUtil

import java.io.File
import java.nio.file.Files

/** OptiFine profiles launch an "<mc>-OptiFine_<edition>" version. */
val Profile.isOptiFine: Boolean get() = launchVersionId?.contains("-OptiFine_") == true

enum class PlayState(val label: String) {
    INSTALL("Install"), DOWNLOADING("Downloading"), VERIFYING("Verifying"), PREPARING("Preparing"), LAUNCHING("Launching"),
    PLAYING("Playing"), UPDATING("Updating"), ENGINE_UNAVAILABLE("Engine not ready"), REPAIR_REQUIRED("Repair Required"), LAUNCH_FAILED("Launch Failed"), READY("Play"), NO_PROFILE("Create a profile")
}

sealed class MsaState {
    data object Idle : MsaState()
    data class Working(val message: String) : MsaState()
    data class Error(val message: String) : MsaState()
    data class Done(val name: String) : MsaState()
}

data class LastFailure(val title: String, val issues: List<LaunchIssue>, val diagnoses: List<Diagnosis>, val sessionDir: String?)

/** Pre-launch mod check result shown before the game starts (Fix / Continue). */
data class PreflightUi(
    val profileId: String, val profileName: String, val problems: List<pro.cslauncher.core.content.ModProblem>,
    val fixing: Boolean = false, val step: String? = null, val outcomes: List<pro.cslauncher.core.content.FixOutcome> = emptyList(),
    /** The renderer picked for the profile failed to start the game last time; Fix switches the profile to Auto. */
    val renderer: RendererIssue? = null,
    /** What Fix did about the renderer (shown with the mod outcomes). */
    val rendererFixed: String? = null,
)

data class RendererIssue(val rendererId: String, val rendererName: String, val reason: String)

/** Mods screen: last update check for a profile, and the updates that are being installed. */
data class ModUpdatesUi(
    val profileId: String, val checking: Boolean = false, val result: pro.cslauncher.core.content.UpdateCheckResult? = null,
    val error: String? = null, val updating: Set<String> = emptySet(),
)

data class UiState(
    val profiles: ProfilesFile = ProfilesFile(),
    val accounts: AccountsFile = AccountsFile(),
    val manifest: VersionManifest? = null,
    val manifestError: String? = null,
    val installed: Set<String> = emptySet(),
    val needsRepair: Set<String> = emptySet(),
    val launch: LaunchStatus? = null,
    val launching: Boolean = false,
    val gameRunning: Boolean = false,
    val gameState: LaunchState? = null,
    val failure: LastFailure? = null,
    val activity: List<ActivityItem> = emptyList(),
    val message: String? = null,
    /** CS Engine: the shared engine resources are installed / an engine game is running (`:horizon`). */
    val engineInstalled: Boolean = false,
    val engineRunning: Boolean = false,
    val preflight: PreflightUi? = null,
) {
    val selected: Profile? get() = profiles.profiles.firstOrNull { it.id == profiles.selectedId } ?: profiles.profiles.firstOrNull()
    val activeAccount: Account? get() = accounts.accounts.firstOrNull { it.id == accounts.activeId }
}

/** Upper bound for the pre-launch Fix (mod lookups + downloads); after it the popup is handed back to the user. */
internal const val PREFLIGHT_FIX_TIMEOUT_MS = 180_000L

class LauncherViewModel(app: Application) : AndroidViewModel(app) {
    private val s = Services
    private val _ui = MutableStateFlow(UiState())
    val ui: StateFlow<UiState> = _ui
    val settings: StateFlow<LauncherSettings> = s.settings.state
    val jobs: StateFlow<Map<String, InstallJob>> = InstallManager.jobs
    /**
     * Jobs for the UI, at most ~4 updates per second. Installers report every finished file, which used to recompose
     * the whole launcher thousands of times per download (the main source of UI lag while downloading).
     */
    @OptIn(FlowPreview::class)
    val uiJobs: StateFlow<Map<String, InstallJob>> = InstallManager.jobs.sample(250).stateIn(viewModelScope, SharingStarted.Eagerly, InstallManager.jobs.value)
    private val _msa = MutableStateFlow<MsaState>(MsaState.Idle)
    val msa: StateFlow<MsaState> = _msa
    private val _launchFinale = MutableSharedFlow<CompletableDeferred<Unit>>(extraBufferCapacity = 1)
    val launchFinale: SharedFlow<CompletableDeferred<Unit>> = _launchFinale
    private var msaJob: Job? = null
    // v2: v1 entries could blame a renderer for failures it did not cause, so they are no longer read.
    private val failedFingerprintsFile get() = s.dirs.config.resolve("renderer-failures-v2.txt").toFile()
    private val rendererFailures by lazy { pro.cslauncher.core.renderer.RendererFailureLog(s.dirs.config.resolve("renderer-startup-failures.json")) }

    /** The profile's explicitly chosen renderer could not start the game on an earlier launch (Auto handles itself). */
    private fun rendererIssue(p: Profile): RendererIssue? {
        if (p.rendererId == "auto") return null
        val f = rendererFailures.find(p.id, p.rendererId) ?: return null
        val name = s.renderers.byId(p.rendererId)?.displayName ?: p.rendererId
        return RendererIssue(p.rendererId, name, f.reason)
    }
    private val processedFile get() = s.dirs.config.resolve("processed-sessions.txt").toFile()
    private val sessionLock = Any()
    /** Newly launched Java session directory and timestamp, until its `session.json` appears or the spawn grace elapses. */
    @Volatile private var pendingGameSession: Pair<String, Long>? = null
    /** Timestamp of a CS Engine `startActivity` while the `:horizon` process is spawning. */
    @Volatile private var pendingEngineStartMs: Long = 0L
    val device = s.device
    val facts by lazy { s.device.facts() }

    init {
        // Instance folders are named after their instance ("Survival 1.21" instead of a long number).
        viewModelScope.launch(Dispatchers.IO) { runCatching { if (s.profiles.nameFolders() > 0) reload() } }
        reload()
        refreshManifest(false)
        backfillModpackIcons()
        // Only status changes can change what is installed; progress ticks must not touch the disk.
        viewModelScope.launch(Dispatchers.IO) { jobs.map { m -> m.mapValues { it.value.status } }.distinctUntilChanged().collect { reloadInstalled() } }
        // While a game is marked running, watch for session completion or process exit so "Playing" clears promptly
        // even if the game exits or crashes slightly after MainActivity.onResume(). Idle when no game is running.
        viewModelScope.launch(Dispatchers.IO) {
            _ui.map { it.gameRunning || it.engineRunning }.distinctUntilChanged().collectLatest { running ->
                if (!running) return@collectLatest
                while (isActive) {
                    delay(1_000)
                    runCatching { processSessions() }
                }
            }
        }
        // CS Engine: one shared install for every CS Engine profile (re-attaches to an install running in ":horizon").
        CsEngineInstaller.refresh(app)
        viewModelScope.launch { CsEngineInstaller.state.collect { snap -> _ui.update { it.copy(engineInstalled = snap.installed) } } }
    }

    fun toast(msg: String?) = _ui.update { it.copy(message = msg) }

    private fun io(block: suspend CoroutineScope.() -> Unit) = viewModelScope.launch(Dispatchers.IO) {
        try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) { toast(e.message ?: e.toString()) }
    }

    fun reload() = io {
        _ui.update { it.copy(profiles = s.profiles.load(), accounts = s.accounts.load(), activity = s.activity.list()) }
        reloadInstalled()
        processSessions()
    }

    private fun marker(v: String) = s.dirs.versionDir(v).resolve(".cs-installed")
    private fun repairFlag(v: String) = s.dirs.versionDir(v).resolve(".cs-needs-repair")

    private fun reloadInstalled() {
        val ids = _ui.value.profiles.profiles.map { it.effectiveVersionId }.toSet()
        _ui.update { st -> st.copy(installed = ids.filter { Files.isRegularFile(marker(it)) }.toSet(), needsRepair = ids.filter { Files.isRegularFile(repairFlag(it)) }.toSet()) }
    }

    fun refreshManifest(force: Boolean) = io {
        val m = runCatching { s.manifests.load(force) }
        _ui.update { it.copy(manifest = m.getOrNull() ?: it.manifest, manifestError = m.exceptionOrNull()?.let { e -> "Version list unavailable: ${e.message}" }) }
    }

    // ------------------------------------------------------------------ play state
    fun playState(st: UiState, jobs: Map<String, InstallJob>): PlayState {
        val p = st.selected ?: return PlayState.NO_PROFILE
        if (p.isNativeEngine && !p.isCsEngine) return PlayState.ENGINE_UNAVAILABLE
        if (p.isCsEngine) {
            if (st.engineRunning) return PlayState.PLAYING
            if (st.launching) return PlayState.LAUNCHING
            val job = jobs[CsEngineInstaller.JOB_KEY]?.takeIf { it.active }
            if (job != null) return if (job.stage.contains("Verif", true) || job.stage.contains("Unpack", true)) PlayState.VERIFYING else PlayState.DOWNLOADING
            if (!st.engineInstalled) return PlayState.INSTALL
            if (st.failure != null) return PlayState.LAUNCH_FAILED
            return PlayState.READY
        }
        val v = p.effectiveVersionId
        val job = (jobs["task:profile-${p.id}"] ?: jobs[v])?.takeIf { it.active }
        if (st.gameRunning) return if (st.gameState == LaunchState.RUNNING) PlayState.PLAYING else PlayState.LAUNCHING
        if (job != null) return when {
            job.kind == JobKind.VERIFY_REPAIR || job.stage.contains("Verif", true) -> PlayState.VERIFYING
            p.lastPlayedAtMs != null -> PlayState.UPDATING
            else -> PlayState.DOWNLOADING
        }
        if (st.launching) return when (st.launch?.state) { LaunchState.INITIALIZING_GAME, LaunchState.LOADING_GAME -> PlayState.LAUNCHING; else -> PlayState.PREPARING }
        if (v in st.needsRepair) return PlayState.REPAIR_REQUIRED
        if (p.installationState in listOf("pending", "installing", "incomplete") || v !in st.installed) return PlayState.INSTALL
        if (st.failure != null) return PlayState.LAUNCH_FAILED
        return PlayState.READY
    }

    fun primaryAction() {
        val st = _ui.value; val p = st.selected ?: return
        when (playState(st, jobs.value)) {
            PlayState.INSTALL -> if (p.isCsEngine) installCsEngine() else installProfile(p.id)
            PlayState.ENGINE_UNAVAILABLE -> toast("Starling Preview is not playable yet; the installer and host bridge are still being integrated")
            PlayState.REPAIR_REQUIRED -> repair(p.effectiveVersionId)
            PlayState.READY, PlayState.LAUNCH_FAILED -> { pro.cslauncher.app.audio.VoiceGuide.play(getApplication(), pro.cslauncher.app.audio.VoiceGuide.Clip.PLAY); play() }
            else -> {}
        }
    }

    fun install(versionId: String) = InstallManager.start(getApplication(), versionId, JobKind.INSTALL) { ok -> afterJob(versionId, ok) }
    fun repair(versionId: String) = InstallManager.start(getApplication(), versionId, JobKind.VERIFY_REPAIR) { ok -> afterJob(versionId, ok) }
    fun cancelJob(versionId: String) = InstallManager.cancel(versionId)
    private fun afterJob(v: String, ok: Boolean) = io {
        if (ok) { Files.createDirectories(marker(v).parent); marker(v).toFile().writeText(System.currentTimeMillis().toString()); Files.deleteIfExists(repairFlag(v)) }
        else if (Files.isRegularFile(marker(v))) { Files.deleteIfExists(marker(v)); repairFlag(v).toFile().writeText("verify failed") }
        reloadInstalled()
    }

    // ------------------------------------------------------------------ launch
    private fun isProcessRunning(processName: String): Boolean {
        val am = getApplication<Application>().getSystemService(ActivityManager::class.java) ?: return false
        return am.runningAppProcesses?.any {
            it.processName == processName &&
                it.importance != ActivityManager.RunningAppProcessInfo.IMPORTANCE_GONE
        } == true
    }

    private fun gameProcessId(): Int? {
        val app = getApplication<Application>()
        val am = app.getSystemService(ActivityManager::class.java) ?: return null
        return am.runningAppProcesses?.firstOrNull {
            it.processName == app.packageName + ":game" && it.importance != ActivityManager.RunningAppProcessInfo.IMPORTANCE_GONE
        }?.pid
    }
    private fun gameProcessAlive(): Boolean = gameProcessId() != null

    private fun horizonProcessAlive(): Boolean = isProcessRunning(getApplication<Application>().packageName + ":horizon")

    /** True only when a Java session is actively running (false once `session.json` records its exit, even during process teardown). */
    private fun javaGameActive(): Boolean {
        val pid = gameProcessId()
        val alive = pid != null
        if (SessionTracker.activeGameState(s.dirs.sessions, alive, pid) != null) return true
        val pending = pendingGameSession ?: return false
        val elapsed = System.currentTimeMillis() - pending.second
        if (File(pending.first, "session.json").isFile || elapsed >= GAME_SESSION_FILE_TIMEOUT_MS) { pendingGameSession = null; return false }
        return alive || elapsed < GAME_SPAWN_GRACE_MS
    }

    /** If a previous game process recorded its exit and is inside its short `killProcess` delay, wait briefly for it to vanish. */
    private suspend fun awaitProcessExit(processSuffix: String, timeoutMs: Long = 2_000L): Boolean {
        val name = getApplication<Application>().packageName + processSuffix
        val deadline = System.currentTimeMillis() + timeoutMs
        while (isProcessRunning(name)) {
            if (System.currentTimeMillis() >= deadline) return false
            delay(80)
        }
        return true
    }

    /** Full physical screen size in landscape order, matching the fullscreen `SurfaceView` of [GameActivity]. */
    private fun fullscreenDisplaySize(): Pair<Int, Int> {
        val app = getApplication<Application>()
        val dm = android.util.DisplayMetrics()
        runCatching {
            val wm = app.getSystemService(android.view.WindowManager::class.java)
            if (android.os.Build.VERSION.SDK_INT >= 30) DisplayBounds30.landscapeSize(wm)?.let { return it }
            @Suppress("DEPRECATION") wm?.defaultDisplay?.getRealMetrics(dm)
        }
        val src = if (dm.widthPixels > 0 && dm.heightPixels > 0) dm else app.resources.displayMetrics
        return maxOf(src.widthPixels, src.heightPixels) to minOf(src.widthPixels, src.heightPixels)
    }

    /** World to open with Quick Play on the next launch of that instance (World management → Play). */
    @Volatile private var pendingWorld: Pair<String, String>? = null

    /** Selects [profileId] and starts it straight into the world in saves/[folder] (Minecraft 1.20+). */
    fun playWorld(profileId: String, folder: String) = io {
        s.profiles.select(profileId)
        _ui.update { it.copy(profiles = s.profiles.load()) }
        pendingWorld = profileId to folder
        withContext(Dispatchers.Main) { play() }
    }

    @Volatile private var preflightRunning = false

    private suspend fun awaitLaunchFinale() {
        if (settings.value.reduceMotion || _launchFinale.subscriptionCount.value == 0) return
        val ack = CompletableDeferred<Unit>()
        if (_launchFinale.tryEmit(ack)) {
            withTimeoutOrNull(2_600L) { ack.await() }
        }
    }

    /** Server joins are bound to the selected profile, never a silently substituted instance. */
    private data class PendingServer(val profileId: String, val address: String, val accountId: String)
    private var pendingServer: PendingServer? = null

    fun playServer(address: String = "mc.hypixel.net") {
        val st = _ui.value
        val p = st.selected ?: run { toast("Select an instance first"); return }
        if (st.launching || javaGameActive() || engineGameAlive() || preflightRunning || st.preflight != null) {
            toast("Finish the current launch first"); return
        }
        if (p.isNativeEngine) { toast("This server requires a Java instance. Select one in Instances; your selection has not been changed."); return }
        val account = st.activeAccount ?: run { toast("Add an account first (Accounts)"); return }
        // Server-list ping does not reveal online-mode. Let the server authenticate the selected account.
        if (p.effectiveVersionId !in st.installed || p.installationState in listOf("pending", "installing", "incomplete")) {
            toast("Install the selected instance first"); return
        }
        pendingWorld = null
        pendingServer = PendingServer(p.id, address, account.id)
        play()
    }

    fun play(skipModCheck: Boolean = false) {
        val st = _ui.value; val p = st.selected ?: return
        if (pendingServer != null && (pendingServer?.profileId != p.id || pendingServer?.accountId != st.activeAccount?.id)) {
            pendingServer = null; toast("Server launch cancelled: selected instance or account changed"); return
        }
        if (st.launching || javaGameActive() || engineGameAlive()) { pendingServer = null; toast("The game is already running"); return }
        if (p.isCsEngine) { playEngine(p); return }
        if (p.isNativeEngine) { pendingServer = null; pendingWorld = null; toast("Starling Preview is not playable yet"); return }
        if (jobs.value["task:profile-${p.id}"]?.active == true || p.installationState in listOf("pending", "installing", "incomplete")) {
            toast("Complete the instance installation first"); return
        }
        val acc = st.activeAccount ?: run { toast("Add an account first (Accounts)"); return }
        // Pre-launch check: a renderer that already failed on this phone, and mods that would stop the game (wrong
        // loader/version, missing library, duplicates, …).
        val loaderId = pro.cslauncher.core.content.LoaderTypeId.of(p.loader?.type)
        if (!skipModCheck) {
            if (preflightRunning || st.preflight != null) return
            preflightRunning = true
            viewModelScope.launch(Dispatchers.IO) {
                val renderer = try { rendererIssue(p) } catch (e: Exception) { null }
                val problems = try {
                    if (loaderId == null) emptyList()
                    else pro.cslauncher.core.content.ModDoctor.check(ModManager(p.gameDir(s.dirs)).list(), p.versionId, loaderId)
                } catch (e: Exception) { pro.cslauncher.core.util.CsLog.w("Preflight", "mod check failed: ${e.message}"); emptyList() }
                finally { preflightRunning = false }
                if (problems.isEmpty() && renderer == null) withContext(Dispatchers.Main) { play(skipModCheck = true) }
                else _ui.update { it.copy(preflight = PreflightUi(p.id, p.name, problems, renderer = renderer)) }
            }
            return
        }
        if (!LaunchLocks.tryAcquire(p.id)) return
        _ui.update { it.copy(launching = true, failure = null, launch = null) }
        viewModelScope.launch(Dispatchers.IO) {
            val sm = LaunchStateMachine()
            val watch = launch { sm.status.collect { stt -> _ui.update { it.copy(launch = stt) } } }
            try {
                if (!awaitProcessExit(":game")) {
                    // Never kill an active JVM: only reap an app-owned :game process after the latest
                    // session has explicitly recorded a terminal state. A stale/headless process cannot
                    // host a second JVM, so wait for Android to remove it before creating a new one.
                    val latest = SessionTracker.listSessionDirs(s.dirs.sessions).firstOrNull()
                    val rec = latest?.let { SessionTracker.readSession(it) }
                    val runningPid = gameProcessId()
                    val stalePid = rec?.processId != null && runningPid != null && rec.processId != runningPid
                    if (pendingGameSession == null && rec != null &&
                        (stalePid || rec.endedAtMs != null || rec.state == LaunchState.EXITED || rec.state == LaunchState.FAILED)) {
                        val app = getApplication<Application>()
                        val am = app.getSystemService(ActivityManager::class.java)
                        am?.runningAppProcesses?.filter {
                            it.uid == android.os.Process.myUid() && it.processName == app.packageName + ":game" && it.pid != android.os.Process.myPid()
                        }?.forEach { android.os.Process.killProcess(it.pid) }
                    }
                    if (!awaitProcessExit(":game", 4_000L)) {
                        toast("Previous game is still closing. Please try again.")
                        LaunchLocks.release(p.id)
                        return@launch
                    }
                }
                val account = ensureFreshSession(acc)
                val (dispW, dispH) = fullscreenDisplaySize()
                val st0 = settings.value
                val tuning = pro.cslauncher.core.perf.PerfTuning(st0.performancePreset, st0.frameRateLimit, st0.optimizedJvmFlags)
                // The preset's render scale is an upper limit (Balanced 85%, Battery saver 70%); Custom uses the profile's.
                val scale = (if (st0.performancePreset == pro.cslauncher.core.settings.PerformancePreset.CUSTOM) p.renderScale
                    else minOf(p.renderScale, pro.cslauncher.core.perf.PerformanceAdvisor.presetRenderScale(st0.performancePreset))).coerceIn(0.25f, 1f)
                val (w, h) = pro.cslauncher.core.controls.CursorCoordMapper.renderSize(dispW, dispH, scale, p.resolutionWidth, p.resolutionHeight)
                val shim = File(getApplication<Application>().applicationInfo.nativeLibraryDir, "libcsglfw.so").toPath()
                // Offline accounts: authlib-injector + a loopback session server started by the game process — the
                // player's skin/cape, friends' CS skins, and guests getting into a world this player hosts (CS Friends).
                val skinAgent = if (account.type == AccountType.OFFLINE) {
                    runCatching { ElyAuthenticator(s.http).ensureAgent(s.dirs.cache.resolve("auth")) }
                        .onFailure { toast("Skins and world hosting need a one-time download (authlib-injector). Playing without them: ${it.message}") }.getOrNull()
                } else null
                val baseProfile = if (account.type == AccountType.CUSTOM) {
                    val server = authServerFor(account)
                    val agent = ElyAuthenticator(s.http).ensureAgent(s.dirs.cache.resolve("auth"))
                    p.copy(jvmArgs = p.jvmArgs + YggdrasilClient.agentArgs(agent, server).joinToString("") { " \"$it\"" })
                } else if (account.type == AccountType.ELY_BY) {
                    val agent = ElyAuthenticator(s.http).ensureAgent(s.dirs.cache.resolve("auth"))
                    p.copy(jvmArgs = p.jvmArgs + " \"-javaagent:${agent.toAbsolutePath()}=${ElyAuthenticator.AUTHLIB_INJECTOR_API}\"")
                } else if (skinAgent != null) {
                    p.copy(jvmArgs = p.jvmArgs + LocalSkinLaunch.jvmArgs(skinAgent.toAbsolutePath()).joinToString("") { " \"$it\"" })
                } else p
                // CS Friends: Join World (cross-version translator + connect arguments) and the hosted world's icon.
                val gameDir = p.gameDir(s.dirs).toFile()
                val server = pendingServer?.takeIf { it.profileId == p.id && it.accountId == account.id }?.address
                pendingServer = null
                val join = if (server != null) pro.cslauncher.app.friends.FriendsLaunch.Join(server,
                    pro.cslauncher.core.friends.JoinArgs.gameArgs(server, p.versionId), null)
                else runCatching { pro.cslauncher.app.friends.FriendsLaunch.takeJoin(gameDir, p.versionId, (p.loader?.type?.name ?: "VANILLA").lowercase()) }
                    .onFailure { pro.cslauncher.core.util.CsLog.w("Launch", "join: ${it.message}") }.getOrNull()
                join?.let { j -> toast(j.message ?: "Joining ${j.address}") }
                pro.cslauncher.app.friends.FriendsLaunch.writeServerIcon(getApplication(), gameDir, p.iconImage)
                pro.cslauncher.app.game.branding.GameBrandingManager.applyBranding(getApplication(), gameDir, p.versionId, settings.value.minecraftBranding)
                val world = pendingWorld?.takeIf { it.first == p.id }?.second.also { pendingWorld = null }
                val worldArgs = if (join == null && world != null) {
                    if (pro.cslauncher.core.friends.JoinArgs.supportsQuickPlay(p.versionId)) { toast("Opening world “$world”"); listOf("--quickPlaySingleplayer", world) }
                    else { toast("Minecraft ${p.versionId} can't open a world directly. Pick “$world” in Singleplayer."); emptyList() }
                } else emptyList()
                val extraArgs = (join?.gameArgs ?: emptyList()) + worldArgs
                val launchProfile = if (extraArgs.isEmpty()) baseProfile else baseProfile.copy(gameArgs = baseProfile.gameArgs + extraArgs.joinToString("") { " \"$it\"" })
                // Vulkan: the vendor driver is always measured (cached); the bundled Turnip driver only when this profile
                // may render with Vulkan (Graphics API = Vulkan, or a Vulkan renderer mod is installed).
                val mayUseVulkan = p.graphicsApi == pro.cslauncher.core.renderer.GraphicsApi.VULKAN ||
                    runCatching { pro.cslauncher.core.launch.VulkanMods.scan(p.gameDir(s.dirs).resolve("mods")).usesVulkan }.getOrDefault(false)
                val vkCtx = runCatching {
                    if (mayUseVulkan) pro.cslauncher.app.platform.VulkanProbe.context()
                    else pro.cslauncher.core.renderer.VulkanContext(pro.cslauncher.app.platform.VulkanProbe.system(), null, null)
                }.getOrNull()
                val req = LaunchRequest(launchProfile, { s.accounts.session(account, settings.value.msaClientId) }, { rv -> s.device.rendererEnvironment(rv) }, facts, w, h,
                    glfwShim = shim, failedRendererFingerprints = failedFingerprints(), launcherVersion = BuildConfig.VERSION_NAME, vulkan = vkCtx, tuning = tuning)
                val prepared = s.coordinator.prepare(req, sm)
                if (skinAgent != null) writeSkinLaunch(account, File(prepared.plan.sessionDir))
                prepared.warnings.forEach { pro.cslauncher.core.util.CsLog.w("Launch", it.message) }
                sm.advance(LaunchState.INITIALIZING_GAME)
                val intent = Intent(getApplication(), GameActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra(GameActivity.EXTRA_SESSION_DIR, prepared.plan.sessionDir).putExtra(GameActivity.EXTRA_ACCOUNT_ID, account.id)
                    .putExtra(GameActivity.EXTRA_FINGERPRINT, prepared.rendererFingerprint).putExtra(GameActivity.EXTRA_RENDER_SCALE, scale)
                    .putExtra(GameActivity.EXTRA_PLAYER_NAME, account.username).putExtra(GameActivity.EXTRA_PLAYER_SKIN, presenceSkin(account))
                    .apply {
                        val rw = p.resolutionWidth; val rh = p.resolutionHeight
                        if (rw != null && rh != null && rw > 0 && rh > 0) {
                            putExtra(GameActivity.EXTRA_RES_WIDTH, rw)
                            putExtra(GameActivity.EXTRA_RES_HEIGHT, rh)
                        }
                    }
                s.profiles.upsert(p.copy(lastPlayedAtMs = System.currentTimeMillis()))
                s.activity.add(ActivityItem(ActivityKind.LAUNCHED, "Launched ${p.name}", "${prepared.plan.versionId} · ${prepared.renderer.backend?.displayName ?: prepared.plan.rendererId}", profileId = p.id), settings.value.recentActivityEnabled)
                pendingGameSession = prepared.plan.sessionDir to System.currentTimeMillis()
                awaitLaunchFinale()
                withContext(Dispatchers.Main) { getApplication<Application>().startActivity(intent) }
                _ui.update { it.copy(gameRunning = true, gameState = LaunchState.INITIALIZING_GAME) }
            } catch (e: LaunchBlockedException) {
                pendingGameSession = null
                _ui.update { it.copy(failure = LastFailure("Launch blocked", e.issues, emptyList(), null)) }
                LaunchLocks.release(p.id)
            } catch (e: AuthException) {
                pendingGameSession = null
                _ui.update { it.copy(failure = LastFailure("Sign-in required", listOf(LaunchIssue(LaunchState.VALIDATING, e.message ?: "Sign in again", FixAction.SIGN_IN)), emptyList(), null)) }
                LaunchLocks.release(p.id)
            } catch (e: Exception) {
                pendingGameSession = null
                runCatching { sm.fail(e.message ?: "error") }
                _ui.update { it.copy(failure = LastFailure("Launch failed", listOf(LaunchIssue(sm.state, e.message ?: e.toString(), FixAction.NONE)), emptyList(), null)) }
                LaunchLocks.release(p.id)
            } finally {
                pendingServer = null
                watch.cancel()
                _ui.update { it.copy(launching = false) }
                reload()
            }
        }
    }

    /** Where the Discord presence gets the player's skin from: an https URL, or the offline skin file. */
    private fun presenceSkin(acc: Account): String? = when (acc.type) {
        AccountType.OFFLINE -> skins.effectiveSkinFile(acc.id)?.toAbsolutePath()?.toString()
        AccountType.ELY_BY -> "https://skinsystem.ely.by/skins/${java.net.URLEncoder.encode(acc.username, "UTF-8")}.png"
        else -> acc.skinUrl?.replaceFirst(Regex("^http://textures\\.minecraft\\.net/"), "https://textures.minecraft.net/")?.takeIf { it.startsWith("https://") }
    }

    /** The stored server of a custom-server account (falls back to its API root when the server entry was removed). */
    private fun authServerFor(acc: Account): AuthServer {
        val root = acc.authServer ?: throw AuthException("${acc.username} has no authentication server saved. Remove the account and sign in again.")
        return authServerStore.find(root) ?: AuthServer(root, acc.authServerName ?: root)
    }

    /** Refreshes an expired Microsoft session with the stored refresh token before launching. */
    private fun ensureFreshSession(acc: Account): Account {
        if (acc.type == AccountType.CUSTOM) {
            val server = authServerFor(acc)
            val (token, client) = s.accounts.yggdrasilTokens(acc.id)
            val ygg = YggdrasilClient(s.http)
            if (ygg.validate(server, token, client)) return acc
            val session = try { ygg.refresh(server, token, client) } catch (e: AuthException) {
                s.accounts.upsert(acc.copy(needsRelogin = true))
                throw AuthException("${e.message} Open Accounts and sign in to ${server.name} again.")
            }
            s.accounts.storeYggdrasilTokens(acc.id, session.accessToken, session.clientToken)
            val updated = acc.copy(username = session.profileName, uuid = session.profileId, needsRelogin = false)
            s.accounts.upsert(updated)
            return updated
        }
        if (acc.type == AccountType.ELY_BY) {
            val (token, client) = s.accounts.elyTokens(acc.id)
            val login = try {
                ElyAuthenticator(s.http).refresh(token, client, acc)
            } catch (e: AuthException) {
                s.accounts.upsert(acc.copy(needsRelogin = true))
                throw AuthException("${e.message} Open Accounts and sign in to Ely.by again.")
            }
            // Keep the account's creation date and skin; refresh responses may omit the profile.
            val refreshed = if (login.account.id == acc.id) login.account.copy(
                addedAtMs = acc.addedAtMs, skinUrl = acc.skinUrl, needsRelogin = false
            ) else login.account
            s.accounts.storeElyTokens(refreshed.id, login.token, login.client)
            s.accounts.upsert(refreshed)
            return refreshed
        }
        if (acc.type != AccountType.MICROSOFT) return acc
        if ((acc.accessTokenExpiresAtMs ?: 0) > System.currentTimeMillis() + 5 * 60_000) return acc
        val refresh = s.accounts.refreshToken(acc.id) ?: throw AuthException("Session for ${acc.username} expired. Sign in again.")
        val auth = MicrosoftAuthenticator(s.http)
        val tokens = try { auth.refresh(refresh) } catch (e: AuthException) { s.accounts.upsert(acc.copy(needsRelogin = true)); throw e }
        val login = auth.loginMinecraft(tokens.accessToken)
        s.accounts.storeMicrosoftTokens(acc.id, login.accessToken, tokens.refreshToken)
        val updated = acc.copy(username = login.name, skinUrl = login.skinUrl, accessTokenExpiresAtMs = System.currentTimeMillis() + login.expiresInSec * 1000, needsRelogin = false)
        s.accounts.upsert(updated)
        return updated
    }

    private fun failedFingerprints(): Set<String> = if (failedFingerprintsFile.isFile) failedFingerprintsFile.readLines().filter { it.isNotBlank() }.toSet() else emptySet()

    /** Reads session records written by the game process and applies their results once. */
    private fun processSessions() = synchronized(sessionLock) {
        val dirs = SessionTracker.listSessionDirs(s.dirs.sessions).map { it.toFile() }
        val processed = if (processedFile.isFile) processedFile.readLines().filter { it.isNotBlank() }.toMutableSet() else mutableSetOf()
        val pid = gameProcessId()
        val alive = pid != null
        val latest = dirs.firstOrNull()
        var activeState: LaunchState? = null
        var dirtyProcessed = false

        for (dir in dirs.take(10)) {
            val isLatest = dir == latest
            if (!isLatest && dir.name in processed) continue
            val rec = SessionTracker.readSession(dir.toPath()) ?: continue
            if (SessionTracker.isSessionActive(rec, isLatest, alive, pid)) {
                activeState = rec.state
                continue
            }
            if (dir.name in processed) continue
            val profile = s.profiles.load().profiles.firstOrNull { it.id == rec.profileId }
            val outcome = when {
                rec.stoppedByUser -> RunOutcome.KILLED
                rec.endedAtMs == null -> RunOutcome.KILLED
                rec.state == LaunchState.EXITED -> RunOutcome.SUCCESS
                Milestone.READY in rec.milestones -> RunOutcome.CRASHED
                else -> RunOutcome.FAILED_TO_START
            }
            if (profile != null) {
                var p = profile.copy(lastRun = RunStatus(outcome, rec.endedAtMs ?: System.currentTimeMillis(), rec.failedAt?.name, rec.exitCode, rec.message ?: rec.crashLine))
                if (Milestone.READY in rec.milestones && rec.rendererFingerprint != null) p = p.copy(rendererMemo = RendererMemo(rec.rendererId, rec.rendererFingerprint!!, System.currentTimeMillis()))
                s.profiles.upsert(p)
            }
            val gameDir = profile?.gameDir(s.dirs)
            val diagnoses = if (outcome == RunOutcome.SUCCESS || rec.stoppedByUser) emptyList() else runCatching {
                CrashAnalyzer.analyze(CrashAnalyzer.collectEvidence(gameDir ?: s.dirs.root, File(dir, "game-output.log").toPath()), rec.exitCode)
            }.getOrDefault(emptyList())
            // Only a failure that can be the renderer's fault counts against it (pointer-tag aborts, Java errors,
            // missing files etc. do not), so an unrelated failure can never lock a working renderer out.
            val rendererSuspect = diagnoses.isEmpty() || diagnoses.first().kind.rendererRelated
            // A renderer that could not even create the window (no graphics backend) failed even though the game logged
            // a line that counts as RENDER_INIT ("Failed to create backend OpenGL").
            val noBackend = outcome == RunOutcome.FAILED_TO_START && diagnoses.firstOrNull()?.kind == FailureKind.GRAPHICS_INIT
            if (outcome == RunOutcome.FAILED_TO_START && (Milestone.RENDER_INIT !in rec.milestones || noBackend) && rec.rendererFingerprint != null && rendererSuspect)
                failedFingerprintsFile.appendText(rec.rendererFingerprint + "\n")   // next auto selection prefers another renderer configuration
            if (profile != null) runCatching {
                if (Milestone.READY in rec.milestones) rendererFailures.clear(profile.id, rec.rendererId)
                else if (noBackend && profile.rendererId != "auto" && profile.rendererId == rec.rendererId)
                    rendererFailures.record(pro.cslauncher.core.renderer.RendererFailure(profile.id, rec.rendererId, diagnoses.first().explanation, System.currentTimeMillis()))
            }
            if (outcome != RunOutcome.SUCCESS && !rec.stoppedByUser && isLatest) {
                val processCrashed = outcome == RunOutcome.KILLED && diagnoses.any { it.kind != FailureKind.PROCESS_KILLED }
                val title = when {
                    outcome == RunOutcome.CRASHED || processCrashed -> "Game crashed"
                    outcome == RunOutcome.KILLED -> "Game was stopped"
                    else -> "Game failed to start"
                }
                _ui.update { it.copy(failure = LastFailure(title,
                    listOfNotNull(rec.message?.let { m -> LaunchIssue(rec.failedAt ?: LaunchState.INITIALIZING_GAME, m, FixAction.NONE) }), diagnoses, dir.absolutePath)) }
                s.activity.add(ActivityItem(ActivityKind.CRASHED, title, diagnoses.firstOrNull()?.kind?.title ?: (rec.crashLine ?: "exit ${rec.exitCode}"), profileId = rec.profileId), settings.value.recentActivityEnabled)
            }
            processed += dir.name
            dirtyProcessed = true
            LaunchLocks.release(rec.profileId)
        }
        if (dirtyProcessed) processedFile.writeText(processed.toList().takeLast(200).joinToString("\n"))

        // Preserve "Launching…" during the brief window between startActivity(GameActivity) and GameSession writing session.json.
        val pending = pendingGameSession
        if (pending != null) {
            val started = File(pending.first, "session.json").isFile
            val elapsed = System.currentTimeMillis() - pending.second
            if (started || (!alive && elapsed >= GAME_SPAWN_GRACE_MS) || elapsed >= GAME_SESSION_FILE_TIMEOUT_MS) {
                pendingGameSession = null
            } else if (activeState == null) {
                activeState = LaunchState.INITIALIZING_GAME
            }
        }

        // Clear gameRunning immediately once the session has ended (even if ":game" is still inside its exit delay).
        _ui.update { it.copy(gameRunning = activeState != null, gameState = activeState) }
        checkEngineSession()
        _ui.update { it.copy(profiles = s.profiles.load(), activity = s.activity.list()) }
    }

    fun dismissFailure() = _ui.update { it.copy(failure = null) }

    // ------------------------------------------------------------------ CS Engine
    private val enginePlayingFile get() = File(getApplication<Application>().filesDir, "cs-engine-playing")

    /** True while an engine game is actively running (false once it marked its exit or its process stopped). */
    private fun engineGameAlive(): Boolean {
        val marker = SessionTracker.readEngineMarker(enginePlayingFile.toPath()) ?: return false
        if (marker.ended) return false
        if (horizonProcessAlive()) return true
        val start = pendingEngineStartMs
        return start > 0L && System.currentTimeMillis() - start < ENGINE_SPAWN_GRACE_MS
    }

    /** Starts (or resumes) the shared CS Engine resource download; progress shows in the download bubble. */
    fun installCsEngine() {
        val app = getApplication<Application>()
        CsEngine.unsupportedReason(app)?.let { toast(it); return }
        if (CsEngine.isInstalled(app)) { toast("The CS Engine is installed"); CsEngineInstaller.refresh(app); return }
        if (!CsEngineInstaller.ensureInstalling(app)) toast("The CS Engine install could not start")
    }
    fun cancelCsEngineInstall() = CsEngineInstaller.cancel(getApplication())
    /** Removes the shared resources (asked first); CS Engine profiles, worlds and packs stay. */
    fun uninstallCsEngine() = io {
        if (engineGameAlive()) { toast("Close the CS Engine first"); return@io }
        CsEngineInstaller.uninstall(getApplication()); toast("CS Engine resources removed")
    }
    /** Downloads and unpacks the shared resources again (repair); profiles and worlds stay. */
    fun reinstallCsEngine() = io {
        if (engineGameAlive()) { toast("Close the CS Engine first"); return@io }
        CsEngineInstaller.reinstall(getApplication())
    }

    fun createCsEngineProfile(name: String, renderer: String?, renderScale: Int, icon: String? = null) = io {
        val displayName = name.trim().ifBlank { CsEngineSpec.DISPLAY_NAME }
        require(s.profiles.load().profiles.none { it.name.equals(displayName, ignoreCase = true) }) {
            "An instance named '$displayName' already exists. Choose a different name."
        }
        val p = Profile(name = displayName, versionId = CsEngineSpec.VERSION_ID, engine = CsEngineSpec.ENGINE_ID,
            engineRenderer = renderer?.takeIf { it in CsEngineSpec.RENDERERS }, engineRenderScale = renderScale.coerceIn(25, 100),
            iconKey = icon ?: CsEngineSpec.ICON_KEY, gameDirMode = GameDirMode.ISOLATED, controlLayoutId = settings.value.defaultControlLayoutId,
            installationState = "ready")
        val errors = ProfileValidator.validate(p)
        require(errors.isEmpty()) { errors.joinToString { it.message } }
        s.profiles.upsert(p); s.profiles.select(p.id)
        CsEngineLaunch.prepareGameHome(p.gameDir(s.dirs).toFile())
        reload()
        withContext(Dispatchers.Main) { if (!CsEngine.isInstalled(getApplication())) installCsEngine() }
    }

    /** Create the isolated profile without installing or claiming Starling is playable. */
    fun createStarlingProfile(name: String, icon: String? = null) = io {
        val spec = pro.cslauncher.core.engine.StarlingProfileSpec
        val p = spec.newProfile(name, settings.value.defaultControlLayoutId, icon)
        require(s.profiles.load().profiles.none { it.name.equals(p.name, ignoreCase = true) }) {
            "An instance named '${p.name}' already exists. Choose a different name."
        }
        s.profiles.upsert(p)
        try {
            val stored = s.profiles.load().profiles.first { it.id == p.id }
            spec.prepareGameHome(stored.gameDir(s.dirs))
        } catch (e: Exception) {
            s.profiles.delete(p.id, deleteGameDir = false)
            throw e
        }
        s.profiles.select(p.id); reload()
        toast("Starling profile created. The engine is not playable yet.")
    }

    private fun playEngine(p: Profile) {
        val app = getApplication<Application>()
        CsEngine.unsupportedReason(app)?.let { toast(it); return }
        if (!CsEngine.isInstalled(app)) { installCsEngine(); toast("The CS Engine is installing; play when it is ready"); return }
        val acc = _ui.value.activeAccount ?: run { toast("Add an account first (Accounts)"); return }
        if (!LaunchLocks.tryAcquire(p.id)) return
        _ui.update { it.copy(launching = true, failure = null, launch = null) }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                if (!awaitProcessExit(":horizon")) { toast("Wait a moment for the CS Engine to finish closing"); LaunchLocks.release(p.id); return@launch }
                // The stored token is used when a refresh fails (the engine then reports the problem itself).
                val account = runCatching { ensureFreshSession(acc) }.onFailure { pro.cslauncher.core.util.CsLog.w("CsEngine", "session refresh: ${it.message}") }.getOrDefault(acc)
                val session = if (account.type == AccountType.MICROSOFT) runCatching { s.accounts.session(account, settings.value.msaClientId) }.getOrNull() else null
                if (account.type == AccountType.MICROSOFT && session == null) toast("The Microsoft session is not available: playing offline as ${account.username}. Sign in again to play online.")
                val gameDir = p.gameDir(s.dirs).toFile()
                val join = runCatching { s.friendsStore.consumePendingJoin() }.getOrNull()?.address?.trim()?.takeIf { it.isNotEmpty() }
                val intent = CsEngineLaunch.intent(app, p, gameDir, account, session, skins, join, p.controlLayoutId ?: settings.value.defaultControlLayoutId)
                runCatching { File(CsEngine.home(app), CsEngine.ERROR_FILE).delete() }
                val startedAt = System.currentTimeMillis()
                pendingEngineStartMs = startedAt
                SessionTracker.writeEngineStarted(enginePlayingFile.toPath(), p.id, startedAt)
                s.profiles.upsert(p.copy(lastPlayedAtMs = startedAt))
                s.activity.add(ActivityItem(ActivityKind.LAUNCHED, "Launched ${p.name}", "${CsEngineSpec.DISPLAY_NAME} · Minecraft ${CsEngineSpec.MINECRAFT_VERSION}", profileId = p.id), settings.value.recentActivityEnabled)
                awaitLaunchFinale()
                withContext(Dispatchers.Main) { app.startActivity(intent) }
                _ui.update { it.copy(engineRunning = true) }
            } catch (e: Exception) {
                pendingEngineStartMs = 0L
                runCatching { enginePlayingFile.delete() }
                _ui.update { it.copy(failure = LastFailure("Launch failed", listOf(LaunchIssue(LaunchState.PREPARING_RUNTIME, e.message ?: e.toString(), FixAction.NONE)), emptyList(), null)) }
                LaunchLocks.release(p.id)
            } finally {
                _ui.update { it.copy(launching = false) }
                reload()
            }
        }
    }

    /** After an engine game: free the profile and show the engine's own error report, if it wrote one. */
    private fun checkEngineSession() {
        val f = enginePlayingFile
        val marker = SessionTracker.readEngineMarker(f.toPath())
        if (marker == null) { pendingEngineStartMs = 0L; _ui.update { it.copy(engineRunning = false) }; return }
        val alive = horizonProcessAlive()
        if (alive) pendingEngineStartMs = 0L
        val spawning = !marker.ended && pendingEngineStartMs > 0L && System.currentTimeMillis() - pendingEngineStartMs < ENGINE_SPAWN_GRACE_MS
        if (!marker.ended && (alive || spawning)) { _ui.update { it.copy(engineRunning = true) }; return }
        pendingEngineStartMs = 0L
        f.delete()
        if (marker.profileId.isNotEmpty()) LaunchLocks.release(marker.profileId)
        _ui.update { it.copy(engineRunning = false) }
        val err = File(CsEngine.home(getApplication()), CsEngine.ERROR_FILE)
        if (!marker.stoppedByUser && err.isFile && err.lastModified() >= marker.startedAtMs) {
            val text = runCatching { err.readText().trim().take(600) }.getOrDefault("")
            if (text.isNotEmpty()) _ui.update { it.copy(failure = LastFailure("CS Engine stopped", listOf(LaunchIssue(LaunchState.LOADING_GAME, text, FixAction.NONE)), emptyList(), null)) }
        }
    }

    // ------------------------------------------------------------------ profiles
    fun select(id: String) = io { pendingServer = null; s.profiles.select(id); reload() }
    fun playProfile(id: String) = io {
        s.profiles.select(id)
        _ui.update { it.copy(profiles = s.profiles.load()) }
        reloadInstalled()
        withContext(Dispatchers.Main) { primaryAction() }
    }
    fun saveProfile(p: Profile) = io {
        require(jobs.value["task:profile-${p.id}"]?.active != true) { "Wait for installation to finish before editing this instance" }
        require((p.memoryMb ?: 512) <= userMaxHeapMb()) { "Memory is more than this phone's RAM (${userMaxHeapMb()} MB)" }
        val problems = ProfileValidator.validate(p)
        if (problems.isNotEmpty()) { toast(problems.joinToString { it.message }); return@io }
        // The editor may hold a copy from before the modpack icon arrived in the background: keep that icon.
        val stored = s.profiles.load().profiles.firstOrNull { it.id == p.id }
        val toSave = if (stored != null && p.iconImage == null && p.iconKey == "modpack" && stored.iconKey == "modpack" && stored.iconImage != null && stored.iconUrl != null)
            p.copy(iconImage = stored.iconImage, iconUrl = stored.iconUrl, modrinthProjectId = stored.modrinthProjectId) else p
        s.profiles.upsert(toSave); ProfileMedia.prune(mediaRoot, p.id, setOf(toSave.iconImage, toSave.backgroundImage)); reload()
    }
    /** Saves only the look of a profile (icon symbol, icon picture, background) without touching other edits. */
    fun saveProfileLook(id: String, iconKey: String, iconImage: String?, backgroundImage: String?) = io {
        val cur = s.profiles.load().profiles.firstOrNull { it.id == id } ?: return@io
        if (cur.iconKey == iconKey && cur.iconImage == iconImage && cur.backgroundImage == backgroundImage) return@io
        // A picture or symbol the user picks replaces the modpack's Modrinth icon, so its public URL no longer applies.
        s.profiles.upsert(cur.copy(iconKey = iconKey, iconImage = iconImage, backgroundImage = backgroundImage,
            iconUrl = cur.iconUrl.takeIf { iconImage != null && iconImage == cur.iconImage }))
        ProfileMedia.prune(mediaRoot, id, setOf(iconImage, backgroundImage)); reload()
    }
    fun createProfile(name: String, versionId: String, loader: LoaderType,
        memoryMb: Int? = settings.value.defaultMemoryMb,
        runtimeId: String? = settings.value.defaultRuntimeId,
        rendererId: String = settings.value.defaultRenderer,
        icon: String? = null, jvmArgs: String = settings.value.defaultJvmArgs,
        directory: GameDirMode = GameDirMode.ISOLATED, loaderVersion: String? = null,
        customGameDir: String? = null) = io {
        val displayName = name.trim().ifBlank { "$versionId ${loader.name.lowercase().replaceFirstChar(Char::uppercase)}" }
        require(s.profiles.load().profiles.none { it.name.equals(displayName, ignoreCase = true) }) {
            "An instance named '$displayName' already exists. Choose a different name."
        }
        val p = Profile(name = displayName,
            versionId = versionId, memoryMb = memoryMb, runtimeId = runtimeId,
            rendererId = rendererId, iconKey = icon ?: pro.cslauncher.app.ui.screens.defaultIconFor(loader), jvmArgs = jvmArgs,
            gameDirMode = directory, customGameDir = customGameDir?.trim()?.ifBlank { null },
            controlLayoutId = settings.value.defaultControlLayoutId,
            fullscreen = settings.value.defaultFullscreen,
            resolutionWidth = settings.value.defaultResolutionWidth,
            resolutionHeight = settings.value.defaultResolutionHeight,
            renderScale = pro.cslauncher.core.settings.Resolutions.scaleOf(settings.value.defaultRenderScale),
            loader = if (loader == LoaderType.VANILLA) null else LoaderSpec(loader, loaderVersion?.let { LoaderInstaller.normalizeVersion(loader, versionId, it) } ?: ""),
            installationState = "pending")
        val errors = ProfileValidator.validate(p)
        require(errors.isEmpty()) { errors.joinToString { it.message } }
        require(memoryMb == null || memoryMb <= userMaxHeapMb()) { "Memory is more than this phone's RAM (${userMaxHeapMb()} MB)" }
        s.profiles.upsert(p); s.profiles.select(p.id); reload()
        installProfile(p.id)
    }

    /** All dependencies and runtime provisioning share the foreground installation queue. */
    fun installProfile(id: String) = io {
        if (jobs.value["task:profile-$id"]?.active == true) { toast("This instance is already installing"); return@io }
        val original = s.profiles.load().profiles.first { it.id == id }
        if (original.isCsEngine) { withContext(Dispatchers.Main) { installCsEngine() }; return@io }
        if (original.isNativeEngine) { toast("Starling Preview installer is not ready"); return@io }
        val loaderLabel = original.loader?.takeIf { it.type != LoaderType.VANILLA }?.let {
            "${it.type.name.lowercase().replaceFirstChar(Char::uppercase)} ${it.version.ifBlank { "latest" }}"
        } ?: if (original.isOptiFine) "OptiFine" else "Vanilla"
        val started = InstallManager.startTask(getApplication(), "profile-$id",
            "${original.name} · ${original.versionId} · $loaderLabel", { ok ->
            io {
                val current = s.profiles.load().profiles.firstOrNull { it.id == id }
                if (current != null) s.profiles.upsert(current.copy(installationState = if (ok) "ready" else "incomplete",
                    installationError = if (ok) null else "Installation incomplete. Open Downloads for details and retry from Profiles."))
                reload()
            }
        }) {
            var p = s.profiles.load().profiles.first { it.id == id }
            s.profiles.upsert(p.copy(installationState = "installing")); reload()
            progress("Validating directory")
            val dir = p.gameDir(s.dirs)
            Files.createDirectories(dir)
            require(Files.isWritable(dir)) { "Instance directory is not writable" }
            require(FsUtil.usableSpace(dir) > 256L * 1024 * 1024) { "Less than 256 MB free in instance storage" }
            val manifest = s.manifests.load()
            installVersion(p.versionId, manifest)
            if (p.loader != null) {
                val li = s.loaders
                require(li.support(p.loader!!.type).supported) { li.support(p.loader!!.type).reason }
                val versions = li.versions(p.loader!!.type, p.versionId)
                val selected = p.loader!!.version.takeIf { it.isNotBlank() }
                    ?: versions.firstOrNull { it.recommended }?.version ?: versions.firstOrNull { it.stable }?.version ?: versions.firstOrNull()?.version
                    ?: error("No compatible loader for ${p.versionId}")
                require(versions.any { it.version == selected }) { "Loader $selected is incompatible with ${p.versionId}" }
                val lName = pro.cslauncher.app.ui.screens.loaderName(p.loader!!.type)
                progress("Installing $lName", selected)
                val launchId = li.install(p.loader!!.type, p.versionId, selected) { step -> progress("Installing $lName", step) }
                p = p.copy(loader = p.loader!!.copy(version = selected), launchVersionId = launchId)
                s.profiles.upsert(p.copy(installationState = "installing")); reload()
                installVersion(launchId, manifest)
            }
            val resolved = s.installer.resolve(p.effectiveVersionId, manifest)
            val required = pro.cslauncher.core.runtime.RuntimeSelector.requiredMajorFor(resolved.meta.javaMajor)
            s.provisioner.ensureRuntime(required) { progress("Java runtime", it) }
            val choice = pro.cslauncher.core.runtime.RuntimeSelector.select(required, resolved.meta.usesLwjgl3,
                s.runtimes.list(), s.platform, p.runtimeId)
            require(choice.runtime != null) { choice.reason }
            s.profiles.upsert(p.copy(installationState = "ready", installationError = null)); reload()
            true
        }
        if (!started) toast("An installation for this instance is already running")
    }
    fun duplicate(id: String, name: String) = io { s.profiles.duplicate(id, name); reload() }
    fun deletionPlan(id: String) = s.profiles.planDeletion(id)
    fun delete(id: String, deleteFiles: Boolean) = io {
        require(jobs.value["task:profile-$id"]?.active != true) { "Cancel or finish installation before removing this instance" }
        s.profiles.delete(id, deleteFiles); ProfileMedia.deleteAll(mediaRoot, id); reload()
    }

    // ------------------------------------------------------------------ profile icon & background images
    val mediaRoot: File get() = File(getApplication<Application>().filesDir, "profile_media")

    /** Downloads an https picture as [profileId]'s icon; null (logged) when it fails or is not an image. */
    private fun applyRemoteIcon(profileId: String, url: String): File? = runCatching {
        require(url.startsWith("https://")) { "not https" }
        s.http.open(url).use { r ->
            require(r.code in 200..299) { "HTTP ${r.code}" }
            ProfileMedia.store(mediaRoot, profileId, ProfileMedia.Kind.ICON, r.body)
        }
    }.onFailure { pro.cslauncher.core.util.CsLog.w("Modpack", "Icon download failed ($url): ${it.message}") }.getOrNull()

    private val iconBackfillTried = java.util.Collections.synchronizedSet(HashSet<String>())

    /**
     * Gives modpack instances that still show the generic modpack symbol their Modrinth icon: instances installed
     * before icons were fetched, or whose icon download failed (offline). Uses the remembered project id, else an exact
     * name match on Modrinth. Runs in the background once per instance per app start; never replaces a picture or a
     * symbol the user chose.
     */
    fun backfillModpackIcons() = viewModelScope.launch(Dispatchers.IO) {
        val todo = runCatching { s.profiles.load().profiles }.getOrDefault(emptyList())
            .filter { it.iconImage == null && it.iconKey == "modpack" && iconBackfillTried.add(it.id) }
        if (todo.isEmpty()) return@launch
        val catalog = ModrinthCatalog(s.http)
        var changed = false
        for (p in todo) {
            val ref = runCatching { p.modrinthProjectId?.let(catalog::projectById) ?: catalog.findModpackByName(p.name) }
                .onFailure { pro.cslauncher.core.util.CsLog.w("Modpack", "Icon lookup for ${p.name} failed: ${it.message}") }.getOrNull()
            val url = ref?.iconUrl ?: continue
            val f = applyRemoteIcon(p.id, url) ?: continue
            // Re-read: only fill the icon if the user has not picked one meanwhile.
            val cur = s.profiles.load().profiles.firstOrNull { it.id == p.id }
            if (cur == null || cur.iconImage != null || cur.iconKey != "modpack") { f.delete(); continue }
            runCatching { s.profiles.upsert(cur.copy(iconImage = f.absolutePath, iconUrl = url, modrinthProjectId = ref.id)) }
                .onSuccess { changed = true; pro.cslauncher.core.util.CsLog.i("Modpack", "Icon for ${p.name} from Modrinth project ${ref.id}") }
        }
        if (changed) reload()
    }

    /** Copies a picked image (PNG, JPEG, GIF, WebP, HEIF/AVIF, BMP; animated GIF/WebP kept as is) and returns the stored path. */
    suspend fun importProfileImage(profileId: String, kind: ProfileMedia.Kind, uri: android.net.Uri): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val app = getApplication<Application>()
            val input = app.contentResolver.openInputStream(uri) ?: error("Cannot open the picked file")
            ProfileMedia.store(mediaRoot, profileId, kind, input).absolutePath
        }
    }
    fun exportProfile(id: String): String = s.profiles.export(id)
    fun importProfile(text: String) = io { s.profiles.import(text); reload() }
    /** Recommended upper limit (leaves room for Android and the renderer); going above it only shows a warning. */
    fun maxHeapMb() = PerformanceAdvisor.maxHeapMb(facts)
    /** The most the player can choose: the phone's whole RAM (8 GB phone → 8192 MB). */
    fun userMaxHeapMb() = PerformanceAdvisor.userMaxHeapMb(facts)
    fun recommendedHeapMb() = PerformanceAdvisor.recommendedHeapMb(facts)

    // ------------------------------------------------------------------ accounts
    fun addEly(username: String, password: String, otp: String) = io {
        val login = ElyAuthenticator(s.http).login(username.trim(), password, otp.trim())
        s.accounts.storeElyTokens(login.account.id, login.token, login.client)
        s.accounts.upsert(login.account); s.accounts.setActive(login.account.id); reload()
    }
    fun addOffline(name: String) = io { s.accounts.addOffline(name.trim()); reload() }

    /** Ely.by sign-in for the dedicated page: the result (or the real error) is returned so the page can show it inline. */
    suspend fun signInEly(username: String, password: String, otp: String): Result<Account> = withContext(Dispatchers.IO) {
        runCatching {
            val login = ElyAuthenticator(s.http).login(username.trim(), password, otp.trim())
            s.accounts.storeElyTokens(login.account.id, login.token, login.client)
            s.accounts.upsert(login.account); s.accounts.setActive(login.account.id)
            login.account
        }.also { reload() }
    }

    /**
     * Creates a local (offline) account and makes it active; returns it or the validation error. With [usePremiumSkin]
     * the skin and cape of the premium player with the same name (if any) are downloaded and used in game.
     */
    suspend fun createOffline(name: String, usePremiumSkin: Boolean = false): Result<Account> = withContext(Dispatchers.IO) {
        runCatching { s.accounts.addOffline(name.trim()).also { s.accounts.setActive(it.id) } }
            .onSuccess { acc -> if (usePremiumSkin) runCatching { applyPremiumSkinNow(acc.id, acc.username) }.onFailure { toast("Account created; the premium skin could not be loaded: ${it.message}") } }
            .also { reload() }
    }

    // ------------------------------------------------------------------ offline skins & capes
    val skins by lazy { OfflineSkinStore(s.dirs.config.resolve("offline-skins")) }
    private val _skinVersion = MutableStateFlow(0)
    /** Bumped whenever a skin or cape changes, so heads and previews reload. */
    val skinVersion: StateFlow<Int> = _skinVersion.asStateFlow()
    private fun skinsChanged() { _skinVersion.update { it + 1 } }

    /** Public profile of the premium player called [name] (null = no such player). Network; call off the main thread. */
    suspend fun lookupPremium(name: String): Result<PremiumSkinLookup.PremiumProfile?> = withContext(Dispatchers.IO) { runCatching { PremiumSkinLookup(s.http).lookup(name) } }

    /** Downloads and stores the premium player's skin + cape for an offline account. Returns what was applied. */
    private fun applyPremiumSkinNow(accountId: String, name: String): String {
        val lookup = PremiumSkinLookup(s.http)
        val prof = lookup.lookup(name) ?: return "No premium player is called $name"
        val tex = lookup.download(prof)
        val parts = ArrayList<String>()
        if (tex.skin != null) { skins.setSkin(accountId, tex.skin!!, prof.slim, "premium:${prof.name}"); parts += "skin" }
        if (tex.cape != null) { skins.setCape(accountId, tex.cape!!, "premium:${prof.name}"); parts += "cape" }
        skinsChanged()
        return if (parts.isEmpty()) "${prof.name} uses the default skin" else "Using ${prof.name}'s ${parts.joinToString(" and ")}"
    }
    suspend fun applyPremiumSkin(accountId: String, name: String): Result<String> = withContext(Dispatchers.IO) { runCatching { applyPremiumSkinNow(accountId, name) } }

    suspend fun setOfflineSkin(accountId: String, png: ByteArray, slim: Boolean): Result<Unit> = withContext(Dispatchers.IO) { runCatching { skins.setSkin(accountId, png, slim, "file"); skinsChanged() } }
    suspend fun setOfflineCape(accountId: String, png: ByteArray): Result<Unit> = withContext(Dispatchers.IO) { runCatching { skins.setCape(accountId, png, "file"); skinsChanged() } }
    fun setOfflineSkinSlim(accountId: String, slim: Boolean) = io { skins.setSlim(accountId, slim); skinsChanged() }
    fun clearOfflineSkin(accountId: String) = io { skins.clearSkin(accountId); skinsChanged() }
    fun useDefaultCape(accountId: String) = io { skins.useDefaultCape(accountId); skinsChanged() }
    fun clearOfflineCape(accountId: String) = io { skins.clearCape(accountId); skinsChanged() }

    // ------------------------------------------------------------------ skin & cape library (LittleSkin)
    val skinLibrary by lazy { pro.cslauncher.core.content.SkinLibrary(s.http) }
    private val textureCache = android.util.LruCache<Long, ByteArray>(160)
    private val textureDir: File get() = File(getApplication<Application>().cacheDir, "skinlib")

    suspend fun skinLibraryPage(filter: pro.cslauncher.core.content.SkinFilter, query: String, sort: pro.cslauncher.core.content.SkinSort, page: Int) =
        withContext(Dispatchers.IO) { runCatching { skinLibrary.search(filter, query, sort, page) } }

    /** The texture PNG (memory, then disk cache, then network); always validated for Minecraft. */
    suspend fun skinLibraryTexture(item: pro.cslauncher.core.content.SkinLibraryItem): Result<ByteArray> = withContext(Dispatchers.IO) {
        runCatching {
            textureCache.get(item.id) ?: run {
                val f = File(textureDir, "${item.id}.png")
                val cached = f.takeIf { it.isFile && it.length() in 1..SkinImages.MAX_BYTES.toLong() }?.readBytes()
                    ?.takeIf { (if (item.isCape) SkinImages.capeProblem(it) else SkinImages.skinProblem(it)) == null }
                cached ?: skinLibrary.download(item).also { b -> textureDir.mkdirs(); File(textureDir, "${item.id}.part").apply { writeBytes(b); renameTo(f) } }
            }.also { textureCache.put(item.id, it) }
        }
    }

    /**
     * Uses a library texture on an account. Offline: stored for the local skin server (skin or cape). Microsoft: the skin
     * is uploaded to the official Minecraft profile (capes cannot be uploaded there).
     */
    suspend fun applyLibraryTexture(accountId: String, item: pro.cslauncher.core.content.SkinLibraryItem, png: ByteArray): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val acc = s.accounts.load().accounts.firstOrNull { it.id == accountId } ?: error("The account no longer exists")
            when (acc.type) {
                AccountType.OFFLINE -> {
                    if (item.isCape) skins.setCape(acc.id, png, "littleskin:${item.id}") else skins.setSkin(acc.id, png, item.slim, "littleskin:${item.id}")
                    skinsChanged()
                    "“${item.name}” is now the ${if (item.isCape) "cape" else "skin"} of ${acc.username}"
                }
                AccountType.MICROSOFT -> {
                    require(!item.isCape) { "Minecraft only lets Microsoft accounts wear capes they own; library capes work on offline accounts" }
                    val fresh = ensureFreshSession(acc)
                    val token = s.secrets.get("${fresh.id}.mc") ?: throw AuthException("No stored session for ${fresh.username}. Sign in again.")
                    val url = pro.cslauncher.core.content.MinecraftSkinUploader(s.http).upload(token, png, item.slim)
                    s.accounts.upsert(fresh.copy(skinUrl = url ?: fresh.skinUrl)); reload(); skinsChanged()
                    "“${item.name}” is now the skin of ${fresh.username} on every server"
                }
                AccountType.ELY_BY -> error("Ely.by skins are changed on ely.by; use Save to keep the PNG")
                AccountType.CUSTOM -> error("Skins of ${acc.authServerName ?: "server"} accounts are changed on that server's website; use Save to keep the PNG")
            }
        }
    }

    /** Saves a texture PNG to Downloads/CS Launcher X (Android 10+) or the app's download folder, returning where. */
    suspend fun saveTexture(item: pro.cslauncher.core.content.SkinLibraryItem, png: ByteArray): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val app = getApplication<Application>()
            val name = FsUtil.safeFileName("${item.name}-${item.id}").take(80) + ".png"
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                val values = android.content.ContentValues().apply {
                    put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, name)
                    put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "image/png")
                    put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, android.os.Environment.DIRECTORY_DOWNLOADS + "/CS Launcher X")
                }
                val uri = app.contentResolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: error("Could not create the file")
                app.contentResolver.openOutputStream(uri)?.use { it.write(png) } ?: error("Could not write the file")
                "Saved to Downloads/CS Launcher X/$name"
            } else {
                val dir = File(app.getExternalFilesDir(android.os.Environment.DIRECTORY_DOWNLOADS) ?: app.filesDir, "skins").apply { mkdirs() }
                File(dir, name).writeBytes(png)
                "Saved to ${dir.absolutePath}/$name"
            }
        }
    }

    /** Describes the account's skin for the game process (local-skins.json next to the plan). */
    /**
     * The game process's session-server settings. With a CS account the skin is published first, so friends on either
     * CS launcher load it from the public CS URL (textures are signed with the key all CS launchers share).
     */
    private fun writeSkinLaunch(account: Account, sessionDir: File) {
        val skin = skins.effectiveSkinFile(account.id); val cape = skins.effectiveCapeFile(account.id); val slim = skins.effectiveSlim(account.id)
        val (skinHash, capeHash) = pro.cslauncher.app.friends.FriendsLaunch.publishSkin(account.username, account.uuid, skin?.toFile(), slim, cape?.toFile())
        val cfg = LocalSkinLaunch(account.username, account.uuid, skin?.toAbsolutePath()?.toString(), slim, cape?.toAbsolutePath()?.toString(),
            remoteSkins = true, publishedSkinHash = skinHash, publishedCapeHash = capeHash)
        FsUtil.writeAtomic(sessionDir.toPath().resolve(LocalSkinLaunch.FILE), CsJson.encodeToString(LocalSkinLaunch.serializer(), cfg))
    }

    // ------------------------------------------------------------------ CS Friends: Join World
    /**
     * "Join World" from an invite, a hosting friend or a notification: remembers the address for the launch that
     * follows (cross-version translators are prepared then) and presses Play on the selected instance.
     */
    fun joinWorld(address: String, engine: String?, version: String?, hostId: String?) {
        if (address.isBlank()) return
        if (_ui.value.launching || javaGameActive() || engineGameAlive()) { toast("Close the running game first, then join from the launcher"); return }
        // A CS Engine world needs a CS Engine profile, a Java world a Java one: the selected profile if it fits, else the first.
        val horizon = engine.equals(CsEngineSpec.ENGINE_ID, ignoreCase = true)
        if (engine != null && !horizon && !engine.equals("java", ignoreCase = true)) {
            toast("This engine is not supported for joining yet"); return
        }
        val st = _ui.value
        val fits: (Profile) -> Boolean = { if (horizon) it.isCsEngine else !it.isNativeEngine }
        val target = st.selected?.takeIf(fits) ?: st.profiles.profiles.firstOrNull(fits)
        if (target == null) { toast(if (horizon) "This world runs on the CS Engine: create a CS Engine profile first (Instances → New → CS Engine)" else "Create a Java instance first (Instances)"); return }
        io {
            if (target.id != st.selected?.id) { s.profiles.select(target.id); _ui.update { it.copy(profiles = s.profiles.load()) } }
            pro.cslauncher.app.friends.FriendsLaunch.setPendingJoin(address, if (horizon) null else version, hostId)
            toast("Joining $address")
            withContext(Dispatchers.Main) { play() }
        }
    }

    /** True when an account with this id is already stored (offline ids are "offline-<lowercase name>"). */
    fun hasAccount(id: String) = _ui.value.accounts.accounts.any { it.id == id }
    fun setActiveAccount(id: String) = io { s.accounts.setActive(id); reload() }
    fun removeAccount(id: String) = io { s.accounts.remove(id); if (id.startsWith("offline-")) runCatching { skins.clearAll(id) }; skinsChanged(); reload() }

    /** The page shows the result while the code from Microsoft's page is turned into a Minecraft session. */
    fun finishMicrosoft(code: String) {
        msaJob?.cancel()
        msaJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val auth = MicrosoftAuthenticator(s.http)
                _msa.value = MsaState.Working("Checking the Microsoft sign-in…")
                val tokens = auth.exchangeCode(code)
                _msa.value = MsaState.Working("Signing in to Xbox Live and Minecraft…")
                val login = auth.loginMinecraft(tokens.accessToken)
                if (!login.ownsGame) throw AuthException("This Microsoft account does not own Minecraft: Java Edition.")
                val acc = Account("msa-" + login.uuid.replace("-", ""), AccountType.MICROSOFT, login.name, login.uuid, login.xuid,
                    accessTokenExpiresAtMs = System.currentTimeMillis() + login.expiresInSec * 1000, skinUrl = login.skinUrl)
                s.accounts.storeMicrosoftTokens(acc.id, login.accessToken, tokens.refreshToken)
                s.accounts.upsert(acc); s.accounts.setActive(acc.id)
                _msa.value = MsaState.Done(login.name)
                reload()
            } catch (e: CancellationException) { _msa.value = MsaState.Idle
            } catch (e: Exception) { _msa.value = MsaState.Error(e.message ?: e.toString()) }
        }
    }
    fun failMicrosoft(message: String) { msaJob?.cancel(); _msa.value = MsaState.Error(message) }

    // ------------------------------------------------------------------ custom authentication servers (authlib-injector)
    val authServerStore by lazy { AuthServerStore(s.dirs.config.resolve("auth_servers.json")) }
    private val _authServers = MutableStateFlow<List<AuthServer>>(emptyList())
    val authServers: StateFlow<List<AuthServer>> = _authServers
    /** Server picked from the accounts list; the custom-server page opens with it selected. */
    val pickedAuthServer = MutableStateFlow<String?>(null)
    fun reloadAuthServers() = io { _authServers.value = authServerStore.list() }

    /** Looks the address up (authlib-injector API location + metadata) and saves it as a sign-in option. */
    suspend fun addAuthServer(typed: String): Result<AuthServer> = withContext(Dispatchers.IO) {
        runCatching { authServerStore.add(YggdrasilClient(s.http).resolve(typed)) }.onSuccess { _authServers.value = authServerStore.list() }
    }
    fun removeAuthServer(apiRoot: String) = io { authServerStore.remove(apiRoot); _authServers.value = authServerStore.list() }

    /** Password sign-in on a custom server; the password is used once and never stored. */
    suspend fun signInCustom(server: AuthServer, username: String, password: String): Result<Account> = withContext(Dispatchers.IO) {
        runCatching {
            val ygg = YggdrasilClient(s.http)
            val session = ygg.authenticate(server, username, password)
            val skin = ygg.textures(server, session.profileId)?.skinUrl
            val id = "ygg-" + pro.cslauncher.core.util.Hashing.sha256(server.apiRoot.lowercase().toByteArray()).take(8) + "-" + session.profileId.replace("-", "")
            val acc = Account(id, AccountType.CUSTOM, session.profileName, session.profileId, skinUrl = skin, authServer = server.apiRoot, authServerName = server.name)
            s.accounts.storeYggdrasilTokens(id, session.accessToken, session.clientToken)
            s.accounts.upsert(acc); s.accounts.setActive(id)
            reload(); acc
        }
    }

    fun cancelMicrosoft() { msaJob?.cancel(); _msa.value = MsaState.Idle }

    // ------------------------------------------------------------------ OptiFine, modpacks, catalog content
    fun inspectOptiFine(jar: File): OptiFineJarInfo = OptiFineInstaller(s.dirs).inspect(jar.toPath())

    /**
     * Installs OptiFine from a jar the user obtained from optifine.net: vanilla first, then the headless patcher, then the
     * resulting version is verified like any other. Attaches to [attachToProfileId] when it is a vanilla profile of the
     * same Minecraft version, otherwise creates an "OptiFine <mc>" profile.
     */
    fun installOptiFine(jar: File, attachToProfileId: String? = null): Boolean {
        val info = try { inspectOptiFine(jar) } catch (e: Exception) { toast(e.message ?: "Not an OptiFine jar"); return false }
        val started = InstallManager.startTask(getApplication(), "optifine-${info.versionId}", "OptiFine ${info.minecraftVersion} ${info.edition}", { reload() }) {
            optiFineWork(jar, info, attachToProfileId)
        }
        if (!started) toast("This OptiFine version is already being installed")
        return started
    }

    private var optiFineCache: List<OptiFineBuild>? = null
    /** OptiFine releases from optifine.net (mirror as fallback); cached for this session. */
    suspend fun optiFineBuilds(refresh: Boolean = false): Result<List<OptiFineBuild>> = withContext(Dispatchers.IO) {
        optiFineCache?.takeIf { !refresh }?.let { return@withContext Result.success(it) }
        runCatching { OptiFineDownloads(s.http).listBuilds().also { optiFineCache = it } }
    }

    /** Downloads OptiFine inside the launcher (no browser), then installs it like an imported jar. */
    fun downloadOptiFine(build: OptiFineBuild, attachToProfileId: String? = null): Boolean {
        val started = InstallManager.startTask(getApplication(), "optifine-${build.minecraftVersion}-OptiFine_${build.edition}", "OptiFine ${build.minecraftVersion} ${build.title}", { reload() }) {
            progress("Downloading OptiFine", build.fileName)
            val dl = OptiFineDownloads(s.http).download(build, s.dirs.cache.resolve("optifine"), { done, total ->
                if (total > 0) progress("Downloading OptiFine", "${done / 1024} / ${total / 1024} KB", (done * 100 / total).toInt(), 100, done)
                else progress("Downloading OptiFine", "${done / 1024} KB", bytes = done)
            }) { OptiFineInstaller(s.dirs).inspect(it) }
            val jar = dl.file.toFile()
            try { optiFineWork(jar, inspectOptiFine(jar), attachToProfileId) } finally { jar.delete() }
        }
        if (!started) toast("This OptiFine version is already being installed")
        return started
    }

    private suspend fun InstallManager.TaskScope.optiFineWork(jar: File, info: OptiFineJarInfo, attachToProfileId: String?): Boolean {
        run {
            val manifest = runCatching { s.manifests.load() }.getOrNull()
            installVersion(info.minecraftVersion, manifest)
            progress("Patching OptiFine", "Building the OptiFine library from your jar")
            val res = OptiFineInstaller(s.dirs).install(jar.toPath()) { done, total -> progress("Patching OptiFine", "$done / $total classes", done, total) }
            installVersion(res.versionId, manifest)
            val existing = attachToProfileId?.let { id -> s.profiles.load().profiles.firstOrNull { it.id == id } }
            val profile = if (existing != null && existing.versionId == info.minecraftVersion && (existing.loader?.type ?: LoaderType.VANILLA) == LoaderType.VANILLA)
                existing.copy(launchVersionId = res.versionId, loader = null)
            else Profile(name = "OptiFine ${info.minecraftVersion}", versionId = info.minecraftVersion, launchVersionId = res.versionId, iconKey = "optifine")
            s.profiles.upsert(profile); s.profiles.select(profile.id)
            s.activity.add(ActivityItem(ActivityKind.INSTALLED, "Installed OptiFine ${info.edition}", "Minecraft ${info.minecraftVersion} · ${profile.name}", profileId = profile.id), settings.value.recentActivityEnabled)
            toast("OptiFine ${info.edition} is ready in “${profile.name}”")
        }
        return true
    }

    private suspend fun InstallManager.TaskScope.modpackWork(mrpack: File, iconKey: String, iconUrl: String? = null, projectId: String? = null) {
        val index = Mrpack.read(mrpack.toPath())
        val inst = ModpackInstaller(s.downloads)
        inst.checkLoaderSupported(index)
        val manifest = runCatching { s.manifests.load() }.getOrNull()
        installVersion(index.minecraftVersion, manifest)
        var profile = Profile(name = index.name.take(64), versionId = index.minecraftVersion, gameDirMode = GameDirMode.ISOLATED, iconKey = iconKey,
            controlLayoutId = settings.value.defaultControlLayoutId)
        if (index.loader != LoaderType.VANILLA) {
            val lName = pro.cslauncher.app.ui.screens.loaderName(index.loader)
            progress("Installing $lName ${index.loaderVersion}")
            val lv = LoaderInstaller.normalizeVersion(index.loader, index.minecraftVersion,
                index.loaderVersion ?: throw ModpackException("Modpack does not name a loader version"))
            val id = s.loaders.install(index.loader, index.minecraftVersion, lv) { step -> progress("Installing $lName", step) }
            installVersion(id, manifest)
            profile = profile.copy(loader = LoaderSpec(index.loader, lv), launchVersionId = id)
        }
        // The pack's Modrinth project picture becomes its profile icon. The project is looked up by the .mrpack's SHA-1
        // (works for packs picked from storage too); the catalog's project and picture are the fallback. Optional: the
        // modpack symbol stays when there is no network or no icon (and is retried later by backfillModpackIcons).
        progress("Getting the modpack icon")
        val ref = runCatching { ModrinthCatalog(s.http).projectForFile(pro.cslauncher.core.util.Hashing.sha1(mrpack.toPath())) }
            .onFailure { pro.cslauncher.core.util.CsLog.w("Modpack", "Modrinth project lookup failed: ${it.message}") }.getOrNull()
        profile = profile.copy(modrinthProjectId = ref?.id ?: projectId)
        val iconCandidates = listOfNotNull(ref?.iconUrl, iconUrl).distinct().filter { it.startsWith("https://") }
        for (u in iconCandidates) if (applyRemoteIcon(profile.id, u)?.let { f -> profile = profile.copy(iconImage = f.absolutePath, iconUrl = u) } != null) break
        if (profile.iconImage == null) pro.cslauncher.core.util.CsLog.w("Modpack", "No icon for ${index.name} (project ${profile.modrinthProjectId ?: "unknown"})")
        val gameDir = profile.gameDir(s.dirs)   // a brand-new instance folder owned by this job
        try {
            val r = inst.installFiles(mrpack.toPath(), gameDir) { p -> progress("Downloading modpack files", p) }
            progress("Finishing", "${r.downloaded} files, ${r.overrides} overrides")
        } catch (e: Throwable) {
            gameDir.toFile().deleteRecursively(); throw e
        }
        s.profiles.upsert(profile); s.profiles.select(profile.id)
        s.activity.add(ActivityItem(ActivityKind.INSTALLED, "Installed modpack ${index.name}", "${index.minecraftVersion} · ${index.loader.name.lowercase()}", profileId = profile.id), settings.value.recentActivityEnabled)
        toast("Modpack “${index.name}” installed")
    }

    /** Installs a local .mrpack (picked with the file picker) as a new isolated profile. */
    fun installModpack(mrpack: File): Boolean {
        val index = try { Mrpack.read(mrpack.toPath()).also { ModpackInstaller(s.downloads).checkLoaderSupported(it) } } catch (e: Exception) { toast(e.message ?: "Not a valid .mrpack"); return false }
        return InstallManager.startTask(getApplication(), "modpack-${index.name}-${index.versionId}", "Modpack ${index.name}", { reload() }) { modpackWork(mrpack, "modpack"); true }
            .also { if (!it) toast("${index.name} is already being installed") }
    }

    /** Downloads a modpack version from the catalog, then installs it like a local .mrpack. */
    fun installModpackFromCatalog(file: CatalogFile, title: String, iconUrl: String? = null): Boolean {
        if (!file.fileName.endsWith(".mrpack")) { toast("Only Modrinth .mrpack modpacks can be installed automatically"); return false }
        return InstallManager.startTask(getApplication(), "modpack-${file.projectId}-${file.versionName}", "Modpack $title", { reload() }) {
            val dir = File(getApplication<Application>().cacheDir, "modpacks").toPath()
            val task = file.task(dir)
            progress("Downloading $title", file.fileName)
            val r = s.downloads.downloadAll("modpack", listOf(task)) { p -> progress("Downloading $title", p) }
            if (!r.ok) throw java.io.IOException(r.summary())
            try { modpackWork(task.destination.toFile(), "modpack", iconUrl, file.projectId.takeIf { file.source == "modrinth" }) } finally { Files.deleteIfExists(task.destination) }
            true
        }.also { if (!it) toast("$title is already being installed") }
    }

    fun installedContent(profile: Profile, kind: ProjectKind): Map<String, IndexedContent> =
        if (kind == ProjectKind.MODPACK) emptyMap() else runCatching { ContentIndex(profile.gameDir(s.dirs)).installed(kind) }.getOrDefault(emptyMap())

    /**
     * Returns installed mods including mods added manually or inside a modpack by hashing unindexed jars against
     * Modrinth/CurseForge and caching them in ContentIndex so Browse shows "Installed" and replaces cleanly on update.
     */
    suspend fun identifyProfileMods(profile: Profile): Map<String, IndexedContent> = withContext(Dispatchers.IO) {
        val gameDir = profile.gameDir(s.dirs)
        val idx = ContentIndex(gameDir)
        val known = runCatching { idx.installed(ProjectKind.MOD) }.getOrDefault(emptyMap())
        val knownFiles = known.values.map { it.fileName.removeSuffix(".disabled").lowercase() }.toSet()
        val missing = runCatching {
            ModManager(gameDir).list().filter { it.file.fileName.toString().removeSuffix(".disabled").lowercase() !in knownFiles }
        }.getOrDefault(emptyList())
        if (missing.isEmpty()) return@withContext known
        val identified = runCatching { modSources().identify(missing.map { it.file }) }.getOrDefault(emptyMap())
        val extras = identified.map { (path, remote) ->
            val info = missing.firstOrNull { it.file == path }
            IndexedContent(
                source = remote.source,
                projectId = remote.projectId,
                title = info?.name ?: path.fileName.toString(),
                fileName = path.fileName.toString(),
                kind = ProjectKind.MOD.name,
                versionName = remote.versionName.ifBlank { info?.version.orEmpty() },
            )
        }
        if (extras.isNotEmpty()) runCatching { idx.record(extras) }
        runCatching { idx.installed(ProjectKind.MOD) }.getOrDefault(known)
    }

    /** Installs a catalog file (with required dependencies for mods) into the profile's game directory. */
    suspend fun installCatalogFile(catalog: ContentCatalog, title: String, file: CatalogFile, kind: ProjectKind, profile: Profile, iconUrl: String? = null): Result<CatalogInstallResult> = withContext(Dispatchers.IO) {
        runCatching {
            require(!profile.isNativeEngine || profile.isCsEngine) { "This native engine's content integration is not ready" }
            val gameDir = profile.gameDir(s.dirs)
            val r = CatalogInstaller(s.downloads).install(catalog, title, file, kind, gameDir, catalogGameVersion(profile), profileLoaderId(profile, kind))
            // Keep the catalog's artwork for cards, including packs with no image in the ZIP.
            iconUrl?.takeIf { it.startsWith("https://") }?.let { url ->
                runCatching {
                    val index = ContentIndex(gameDir)
                    index.installed(kind)[ContentIndex.key(file.source, file.projectId)]?.let { index.record(listOf(it.copy(iconUrl = url))) }
                }
            }
            // CS Engine reads the selected packs from options.txt: select the new pack (and drop the version it replaced) like the in-game screen would.
            if (profile.isCsEngine && kind == ProjectKind.RESOURCE_PACK) runCatching {
                val dir = gameDir.toFile()
                r.replaced.forEach { pro.cslauncher.app.engine.CsEngineMods.selectPack(dir, it, false) }
                r.installed.forEach { pro.cslauncher.app.engine.CsEngineMods.selectPack(dir, it.fileName, true) }
            }
            if (kind == ProjectKind.MOD) {
                s.activity.add(ActivityItem(ActivityKind.MOD_IMPORTED, "Added $title", "${profile.name} · ${file.versionName}", profileId = profile.id), settings.value.recentActivityEnabled)
                val updatedKeys = (r.installed.map { it.key } + ContentIndex.key(file.source, file.projectId)).toSet()
                _modUpdates.update { st ->
                    if (st != null && st.profileId == profile.id && st.result != null) {
                        st.copy(result = st.result.copy(updates = st.result.updates.filterNot { ContentIndex.key(it.remote.source, it.remote.projectId) in updatedKeys }))
                    } else st
                }
            }
            r
        }
    }

    // ------------------------------------------------------------------ pre-launch check & mod updates
    private val modTrash get() = s.dirs.backups.resolve("trash")
    private fun modSources() = pro.cslauncher.core.content.ModSources(s.http, pro.cslauncher.app.content.CurseForgeKey.effective())

    private var preflightJob: kotlinx.coroutines.Job? = null

    /**
     * Pre-launch popup: fix every problem automatically (download the right versions, turn off what has none).
     * Never leaves the popup stuck: the work is time-limited, can be cancelled, and `fixing` is always reset in finally.
     */
    fun preflightFix() {
        val pf = _ui.value.preflight ?: return
        if (pf.fixing) return
        if (preflightJob?.isActive == true) { toast("The previous fix is still stopping, try again in a moment"); return }
        val p = _ui.value.profiles.profiles.firstOrNull { it.id == pf.profileId } ?: run { _ui.update { it.copy(preflight = null) }; return }
        val loaderId = pro.cslauncher.core.content.LoaderTypeId.of(p.loader?.type)
        _ui.update { it.copy(preflight = pf.copy(fixing = true, step = "Starting…", outcomes = emptyList())) }
        fun step(text: String) = _ui.update { u -> if (u.preflight?.profileId == pf.profileId) u.copy(preflight = u.preflight.copy(step = text)) else u }
        preflightJob = viewModelScope.launch(Dispatchers.IO) {
            val gd = p.gameDir(s.dirs)
            var rendererFixed: String? = null
            var outcomes: List<pro.cslauncher.core.content.FixOutcome> = emptyList()
            var note: String? = null
            try {
                // Renderer: back to automatic selection, which skips renderers that already failed on this phone.
                rendererFixed = pf.renderer?.let { r ->
                    step("Switching the renderer to Auto…")
                    runCatching {
                        val cur = s.profiles.load().profiles.firstOrNull { it.id == p.id } ?: return@runCatching null
                        s.profiles.upsert(cur.copy(rendererId = "auto", rendererMemo = null))
                        rendererFailures.clear(p.id, r.rendererId)
                        "Renderer switched from ${r.rendererName} to Auto (it picks a renderer that works on this phone)"
                    }.getOrElse { e -> "Could not change the renderer: ${e.message}" }
                }
                if (loaderId != null && pf.problems.isNotEmpty()) {
                    val r = kotlinx.coroutines.withTimeoutOrNull(PREFLIGHT_FIX_TIMEOUT_MS) {
                        pro.cslauncher.core.content.ModFixer(modSources(), pro.cslauncher.core.content.ModReplacer(s.downloads, modTrash), gd, modTrash, p.versionId, loaderId)
                            .fix(pf.problems) { step(it) }
                    }
                    if (r == null) note = "Fix took too long (slow or no internet) and was stopped. Mods that were already fixed stay fixed."
                    else outcomes = r
                }
            } catch (e: CancellationException) {
                note = "Fix cancelled. Mods that were already fixed stay fixed."
            } catch (e: Throwable) {
                pro.cslauncher.core.util.CsLog.w("Preflight", "Fix failed: ${e.stackTraceToString()}")
                note = "Fix failed: ${e.message ?: e.javaClass.simpleName}"
            } finally {
                // Always: re-check what is left and give the popup back to the user, even after cancel/timeout/crash.
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                    val left = if (loaderId == null) emptyList()
                        else runCatching { pro.cslauncher.core.content.ModDoctor.check(ModManager(gd).list(), p.versionId, loaderId) }.getOrDefault(pf.problems)
                    val profiles = runCatching { s.profiles.load() }.getOrNull()
                    val rendererLeft = runCatching { (profiles ?: _ui.value.profiles).profiles.firstOrNull { it.id == p.id }?.let { rendererIssue(it) } }.getOrNull()
                    _ui.update { u ->
                        val cur = u.preflight
                        val pre = if (cur != null && cur.profileId == pf.profileId) cur.copy(fixing = false, step = null, outcomes = outcomes, problems = left,
                            renderer = rendererLeft, rendererFixed = rendererFixed ?: cur.rendererFixed) else cur
                        if (profiles != null) u.copy(profiles = profiles, preflight = pre) else u.copy(preflight = pre)
                    }
                    note?.let { toast(it) }
                    if (outcomes.isNotEmpty()) runCatching {
                        s.activity.add(ActivityItem(ActivityKind.MOD_IMPORTED, "Fixed mods of ${p.name}",
                            outcomes.joinToString(" · ") { "${it.problem.modName}: ${it.message}" }.take(240), profileId = p.id), settings.value.recentActivityEnabled)
                    }
                }
            }
        }
    }

    /** Pre-launch popup: stop a running Fix. The popup returns to the problem list with what was already done. */
    fun preflightCancelFix() {
        preflightJob?.cancel()
        // Give the popup back at once; a download that is mid-request stops at its next checkpoint in the background and
        // the job's finally block then refreshes the problem list.
        _ui.update { u -> u.preflight?.let { if (it.fixing) u.copy(preflight = it.copy(fixing = false, step = null)) else u } ?: u }
    }

    /** Pre-launch popup: play anyway (or play after fixing). */
    fun preflightContinue() {
        val pf = _ui.value.preflight ?: return
        if (pf.fixing) return
        _ui.update { it.copy(preflight = null) }
        if (_ui.value.selected?.id == pf.profileId) play(skipModCheck = true)
    }

    fun preflightDismiss() {
        if (_ui.value.preflight?.fixing == true) return
        _ui.update { it.copy(preflight = null) }
        pendingWorld = null
        pendingServer = null
    }

    private val _modUpdates = MutableStateFlow<ModUpdatesUi?>(null)
    val modUpdates: StateFlow<ModUpdatesUi?> = _modUpdates

    /** Mods screen: checks every installed mod of [p] on Modrinth/CurseForge for a newer version for its Minecraft version + loader. */
    fun checkModUpdates(p: Profile, quiet: Boolean = false) {
        val loaderId = pro.cslauncher.core.content.LoaderTypeId.of(p.loader?.type) ?: run { if (!quiet) toast("This profile has no mod loader"); return }
        if (_modUpdates.value?.let { it.checking || it.updating.isNotEmpty() } == true) return
        _modUpdates.value = ModUpdatesUi(p.id, checking = true)
        viewModelScope.launch(Dispatchers.IO) {
            val src = modSources()
            val r = runCatching { src.checkUpdates(ModManager(p.gameDir(s.dirs)).list(), catalogGameVersion(p), src.loaderIds(loaderId, p.versionId)) }
            _modUpdates.value = r.fold({ ModUpdatesUi(p.id, result = it) }, { ModUpdatesUi(p.id, error = it.message ?: it.toString()) })
            if (!quiet) r.getOrNull()?.let { res -> toast(if (res.updates.isEmpty()) "All mods are up to date" else "${res.updates.size} update${if (res.updates.size == 1) "" else "s"} available") }
        }
    }

    /** Installs [updates] one by one; old files go to the launcher trash. [onChanged] runs after each file (refresh the list). */
    fun updateMods(p: Profile, updates: List<pro.cslauncher.core.content.ModUpdate>, onChanged: () -> Unit = {}) {
        if (_ui.value.gameRunning || _ui.value.engineRunning || _ui.value.launching) {
            toast("Close the game before updating content"); return
        }
        val cur = _modUpdates.value ?: return
        if (cur.profileId != p.id || cur.checking) return
        val todo = updates.filter { it.file.toString() !in cur.updating }
        if (todo.isEmpty()) return
        _modUpdates.update { it?.copy(updating = it.updating + todo.map { u -> u.file.toString() }) }
        viewModelScope.launch(Dispatchers.IO) {
            var ok = 0; val failed = mutableListOf<String>()
            val replacer = pro.cslauncher.core.content.ModReplacer(s.downloads, modTrash)
            for (u in todo) {
                val r = runCatching { replacer.replace(p.gameDir(s.dirs), u.file, u.latest, u.name) }
                r.onSuccess { ok++ }.onFailure { failed += "${u.name}: ${it.message}" }
                _modUpdates.update { st -> st?.copy(updating = st.updating - u.file.toString(),
                    result = if (r.isSuccess) st.result?.let { res -> res.copy(updates = res.updates.filter { it.file != u.file }, upToDate = res.upToDate + 1) } else st.result) }
                withContext(Dispatchers.Main) { onChanged() }
            }
            if (ok > 0) s.activity.add(ActivityItem(ActivityKind.MOD_IMPORTED, "Updated $ok mod${if (ok == 1) "" else "s"}", p.name, profileId = p.id), settings.value.recentActivityEnabled)
            toast(if (failed.isEmpty()) "Updated $ok mod${if (ok == 1) "" else "s"}" else "Updated $ok, failed ${failed.size}: ${failed.first()}")
        }
    }

    /** Java version the profile's game runs on: its chosen runtime, else the version Minecraft asks for (installed automatically). */
    fun javaMajorFor(p: Profile): Int {
        p.runtimeId?.let { id -> runCatching { s.runtimes.list().firstOrNull { it.id == id }?.major }.getOrNull()?.let { return it } }
        return runCatching { pro.cslauncher.core.meta.VersionMetadata.parse(pro.cslauncher.core.util.FsUtil.readText(s.dirs.versionJson(p.versionId))).javaMajor }.getOrNull()
            ?: pro.cslauncher.core.runtime.RuntimeSelector.requiredMajorFor(null)
    }

    /** Minecraft version used to filter catalogs for a profile: CS Engine profiles ("horizon-26.3") are Minecraft 26.3. */
    fun catalogGameVersion(profile: Profile): String = if (profile.isCsEngine) pro.cslauncher.core.engine.CsEngineSpec.MINECRAFT_VERSION else profile.versionId

    /** Loader facet for catalog queries: mod loader for mods, shader loader (iris/optifine) for shaders, none otherwise. */
    fun profileLoaderId(profile: Profile, kind: ProjectKind): String? = when (kind) {
        ProjectKind.MOD -> profile.loader?.type?.takeIf { it != LoaderType.VANILLA }?.name?.lowercase()
        ProjectKind.SHADER -> if (profile.isOptiFine) "optifine" else null
        else -> null
    }

    // ------------------------------------------------------------------ settings & activity
    fun updateSettings(f: (LauncherSettings) -> LauncherSettings) = io {
        s.settings.update(f)
        val current = s.settings.state.value
        s.downloads.configure(current.downloadConcurrency.coerceIn(1, 16), current.downloadAttempts.coerceIn(1, 6))
    }
    fun clearActivity() = io { s.activity.clear(); reload() }

    companion object {
        private const val GAME_SPAWN_GRACE_MS = 4_000L
        private const val GAME_SESSION_FILE_TIMEOUT_MS = 15_000L
        private const val ENGINE_SPAWN_GRACE_MS = 4_000L
    }
}

@androidx.annotation.RequiresApi(30)
private object DisplayBounds30 {
    fun landscapeSize(wm: android.view.WindowManager?): Pair<Int, Int>? {
        val b = wm?.maximumWindowMetrics?.bounds ?: return null
        val w = b.width(); val h = b.height()
        return if (w > 0 && h > 0) maxOf(w, h) to minOf(w, h) else null
    }
}
