package pro.cslauncher.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import pro.cslauncher.app.platform.AndroidDevice
import pro.cslauncher.app.platform.KeystoreSecretStore
import pro.cslauncher.core.account.AccountRepository
import pro.cslauncher.core.activity.ActivityLog
import pro.cslauncher.core.component.ComponentManager
import pro.cslauncher.core.download.DownloadManager
import pro.cslauncher.core.install.Installer
import pro.cslauncher.core.install.LauncherDirs
import pro.cslauncher.core.launch.LaunchCoordinator
import pro.cslauncher.core.meta.VersionManifestRepository
import pro.cslauncher.core.net.UrlConnectionTransport
import pro.cslauncher.core.platform.PlatformInfo
import pro.cslauncher.core.profile.ProfileStore
import pro.cslauncher.core.renderer.RendererRegistry
import pro.cslauncher.core.runtime.AutoProvisioner
import pro.cslauncher.core.runtime.RuntimeManager
import pro.cslauncher.app.platform.AssetBundleSource
import pro.cslauncher.core.settings.SettingsStore
import pro.cslauncher.core.util.CsLog
import pro.cslauncher.core.util.LogLevel
import java.io.File

class CsApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val proc = processName()
        Services.init(this)
        val nm = getSystemService(NotificationManager::class.java)   // minSdk 26: channels always exist
        nm.createNotificationChannel(NotificationChannel(CHANNEL_INSTALL, getString(R.string.channel_install), NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CHANNEL_RECORD, getString(R.string.channel_record), NotificationManager.IMPORTANCE_LOW))
        // Launcher process only: unpack bundled LWJGL/renderer packs in the background so renderer status is accurate.
        // (The ":game" and ":jtask" processes only run Java; they must not unpack components at the same time.)
        // CS Friends: notifications + the slow background sync, in the launcher and game processes. The CS Engine
        // process (":horizon") has none: the engine runs its own friends session and its notices are shown from there.
        if (!proc.endsWith(":jtask") && !proc.endsWith(":horizon"))
            runCatching { pro.cslauncher.app.friends.FriendsNotifier.install() }
            .onFailure { CsLog.w("Friends", "notifier: ${it.message}") }
        if (!proc.endsWith(":game") && !proc.endsWith(":jtask") && !proc.endsWith(":horizon"))
            Thread({
                runCatching { Services.provisioner.ensureComponents { CsLog.i("Provision", it) } }.onFailure { CsLog.e("Provision", "Bundled components: ${it.message}", it) }
                // Then the automatic storage cleanup: old launch sessions and their temp files, interrupted installs and
                // unused runtime files. Launcher-owned data only; never worlds, mods, packs, configs or accounts.
                runCatching { pro.cslauncher.core.storage.StorageJanitor(Services.dirs).run() }
                    .onSuccess { CsLog.i("Storage", "Cleanup: $it") }.onFailure { CsLog.w("Storage", "Cleanup failed: ${it.message}") }
            }, "cs-provision").start()
    }
    private fun processName(): String = if (Build.VERSION.SDK_INT >= 28) Application.getProcessName()
        else runCatching { File("/proc/self/cmdline").readBytes().takeWhile { it != 0.toByte() }.toByteArray().toString(Charsets.UTF_8) }.getOrDefault("")

    companion object { const val CHANNEL_INSTALL = "install"; const val CHANNEL_RECORD = "record" }
}

/**
 * Process-wide object graph. Created in every process (launcher and ":game"); everything is lazy so the game
 * process only touches what it needs. Game data lives in app-specific external storage (visible to file managers,
 * removed on uninstall); runtimes/components/natives must be in internal storage because they are dlopen()ed.
 */
object Services {
    lateinit var app: Context; private set
    val abi: String get() = Build.SUPPORTED_ABIS.first()
    val platform by lazy { PlatformInfo.android(abi, Build.VERSION.RELEASE) }
    val dirs by lazy {
        val ext = app.getExternalFilesDir(null) ?: app.filesDir
        val internal = app.filesDir.toPath()
        LauncherDirs(ext.toPath().resolve("minecraft"), nativeRoot = internal.resolve("natives"),
            runtimeRoot = internal.resolve("runtimes"), componentRoot = internal.resolve("components")).also { it.createBase() }
    }
    val http by lazy { UrlConnectionTransport() }
    val settings by lazy { SettingsStore(dirs.config.resolve("settings.json")) }
    /** Advanced Android shortcuts: which actions exist where, which are on, which instances need an unlock. */
    val shortcuts by lazy { pro.cslauncher.core.shortcuts.ShortcutStore(dirs.config.resolve("shortcuts.json")) }
    /** Where the running game keeps its "I am here" beacon (shared by both processes, next to the settings). */
    val beaconDir by lazy { dirs.config }
    /** Playtime of finished sessions, for the daily/weekly widget and the shortcut settings. */
    val playtime by lazy { pro.cslauncher.core.shortcuts.PlaytimeLog(dirs.config.resolve("playtime.json")) }
    /** Control layouts: the visible `controlmap` folder (layouts from the old private folder are moved there once). */
    val controlsDir: java.nio.file.Path by lazy {
        pro.cslauncher.core.controls.ControlLayoutStore.migrate(dirs.config.resolve("controls"), dirs.controlMap)
        dirs.controlMap
    }
    val downloads by lazy { DownloadManager(http, maxConcurrency = settings.state.value.downloadConcurrency.coerceIn(1, 16), maxAttempts = settings.state.value.downloadAttempts.coerceIn(1, 6)) }
    val installer by lazy { Installer(dirs, http, downloads, platform) }
    val manifests by lazy { VersionManifestRepository(http, dirs.cache.resolve("version_manifest_v2.json")) }
    val secrets by lazy { KeystoreSecretStore(File(app.filesDir, "secrets.json")) }
    val accounts by lazy { AccountRepository(dirs.config.resolve("accounts.json"), secrets) }
    val profiles by lazy { ProfileStore(dirs.config.resolve("profiles.json"), dirs).also { it.canRenameFolders = { !otherGameProcessRunning() } } }

    /**
     * True when this is not the launcher process, or a game / CS Engine / Java task process of this app is alive:
     * instance folders may be in use then, so they are never renamed.
     */
    fun otherGameProcessRunning(): Boolean = runCatching {
        val me = android.os.Process.myPid()
        val procs = app.getSystemService(android.app.ActivityManager::class.java)?.runningAppProcesses.orEmpty()
        val mine = procs.firstOrNull { it.pid == me }?.processName ?: return@runCatching true
        if (mine.contains(':')) return@runCatching true
        procs.any { it.pid != me && (it.processName.endsWith(":game") || it.processName.endsWith(":horizon") || it.processName.endsWith(":jtask")) }
    }.getOrDefault(true)
    val activity by lazy { ActivityLog(dirs.config.resolve("activity.json")) }
    val components by lazy { ComponentManager(dirs) }
    val runtimes by lazy { RuntimeManager(dirs, platform) }
    /** The APK's native library directory: bundled executables such as `unpack200` live here (app-data ones cannot run). */
    val nativeLibraryDir: java.nio.file.Path by lazy { java.io.File(app.applicationInfo.nativeLibraryDir).toPath() }
    val renderers by lazy { RendererRegistry() }
    /** Fabric/Quilt/Forge/NeoForge installs; Forge-style installers run in the ":jtask" process. */
    val loaders by lazy { pro.cslauncher.core.content.LoaderInstaller(http, dirs, pro.cslauncher.app.jtask.AndroidJavaTaskRunner(app)) }
    val device by lazy { AndroidDevice(app) }
    val provisioner by lazy { AutoProvisioner(dirs, platform, runtimes, components, AssetBundleSource(app.assets, app.applicationInfo.sourceDir), http, downloads, nativeLibraryDir) }
    val coordinator by lazy { LaunchCoordinator(dirs, platform, installer, runtimes, renderers, components, provisioner) }
    /** CS Friends (the backend CS Launcher Plus uses): short timeouts, the sync poll must never hang. */
    val friendsHttp by lazy { UrlConnectionTransport(connectTimeoutMs = 12_000, readTimeoutMs = 15_000) }
    val friendsApi by lazy { pro.cslauncher.core.friends.FriendsApi(friendsHttp) }
    val friendsStore by lazy { pro.cslauncher.core.friends.FriendsStore(dirs.config.resolve("friends"), secrets) }
    val remoteSkins by lazy { pro.cslauncher.core.friends.RemoteSkins(friendsApi) }
    val crossVersion by lazy { pro.cslauncher.core.friends.CrossVersion(http) }
    val launcherLogFile: File get() = File(app.filesDir, "logs/launcher.log")
    val lastCrashFile: File get() = File(app.filesDir, "logs/last-crash.txt")

    fun init(ctx: Context) {
        app = ctx.applicationContext
        launcherLogFile.parentFile?.mkdirs()
        CsLog.minLevel = LogLevel.INFO
        CsLog.addSink { r ->
            android.util.Log.println(when (r.level) { LogLevel.DEBUG -> 3; LogLevel.INFO -> 4; LogLevel.WARN -> 5; LogLevel.ERROR -> 6 }, "CS/" + r.tag, r.message)
            runCatching { launcherLogFile.appendText("${r.time} ${r.level} ${r.tag}: ${r.message}\n") }
        }
        // Record uncaught crashes (both processes) so they are visible in Logs & diagnostics after a restart.
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching {
                val proc = if (Build.VERSION.SDK_INT >= 28) Application.getProcessName() else "?"
                val text = "=== ${java.time.Instant.now()} crash in process $proc, thread ${t.name}\n" + android.util.Log.getStackTraceString(e) + "\n"
                launcherLogFile.appendText(text); File(launcherLogFile.parentFile, "last-crash.txt").writeText(text)
            }
            previous?.uncaughtException(t, e)
        }
        // Keep the launcher log bounded.
        if (launcherLogFile.length() > 2_000_000) runCatching { launcherLogFile.renameTo(File(launcherLogFile.parentFile, "launcher.old.log")) }
    }
}
