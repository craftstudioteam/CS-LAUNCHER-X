package pro.cslauncher.app.shortcut
import android.os.Handler
import android.os.Looper
import java.nio.file.Path
import pro.cslauncher.app.Services
import pro.cslauncher.app.game.GameActivity
import pro.cslauncher.app.record.RecorderService
import pro.cslauncher.core.controls.InputAction
import pro.cslauncher.core.launch.LaunchPlan
import pro.cslauncher.core.shortcuts.GameBeacon
import pro.cslauncher.core.shortcuts.GameCommand
import pro.cslauncher.core.shortcuts.GameCommandApi
import pro.cslauncher.core.shortcuts.GameCommands
import pro.cslauncher.core.util.CsLog
/**
 * The game side of the shortcut system, in the ":game" process.
 *
 * Two jobs, both cheap:
 *  * publish [GameBeacon] every few seconds so a Quick Settings tile, a widget, the notification and Tasker can say
 *    "Minecraft is running on instance X" without asking the launcher for anything;
 *  * drain the small command file that [ShortcutHost] writes, so a tile tap can start a recording, switch the
 *    pointer or close the game while the game owns the whole screen.
 *
 * Recording the session in [PlaytimeLog] happens here too: this is the one place that knows both when the game
 * really started and when it stopped, including a crash. The pump stops when the activity is paused, so a game in
 * the background costs nothing.
 */
class GameShortcutLink(private val activity: GameActivity, private val plan: LaunchPlan) {
    private val main = Handler(Looper.getMainLooper())
    private val seen = mutableSetOf<String>()
    private var started = false

    private val pump: Runnable = Runnable {
        if (!started) return@Runnable
        publish()
        drain()
        main.postDelayed(this.pump, PERIOD_MS)
    }

    fun onStart() {
        if (started) return
        started = true
        runCatching { Services.playtime.start(plan.profileId, System.currentTimeMillis()) }
        publish(); drain()
        main.postDelayed(pump, PERIOD_MS)
        maybeAutoRecord()
    }

    fun onStop() {
        started = false
        main.removeCallbacks(pump)
        GameCommands.clear(dir)
    }

    /** Called from the game's own exit path: the beacon must not outlive the process. */
    /** Push the beacon now (a tile asked for it right after a state change). */
    fun publishNow() { main.post { publish() } }

    fun onFinish() {
        onStop()
        runCatching { GameBeacon.clear(dir) }
        runCatching { Services.playtime.finish(plan.profileId, System.currentTimeMillis()) }
        WidgetRefresh.all(activity)
    }

    /** The shared folder both processes can see: same place as the settings and the command queue. */
    private val dir: Path get() = Services.dirs.config

    private fun publish() {
        val fps = runCatching { activity.fpsNow() }.getOrDefault(-1)
        val rec = runCatching { RecorderService.state.value.recording }.getOrDefault(false)
        val heap = runCatching {
            val rt = Runtime.getRuntime(); ((rt.totalMemory() - rt.freeMemory()) / (1024 * 1024)).toInt()
        }.getOrDefault(-1)
        val scale = runCatching { (activity.renderScalePercent() ).toInt() }.getOrDefault(100)
        val sharing = runCatching { pro.cslauncher.app.hosting.WorldHost.state.value.published }.getOrDefault(false)
        val address = runCatching { pro.cslauncher.app.hosting.WorldHost.state.value.address }.getOrNull()
        val b = GameBeacon(
            profileId = plan.profileId, profileName = plan.profileName, versionId = plan.versionId,
            sessionDir = plan.sessionDir, pid = android.os.Process.myPid(), startedAtMs = plan.createdAtMs,
            atMs = System.currentTimeMillis(), process = "game", recording = rec, rendererId = plan.rendererId,
            fps = fps, heapMb = heap, renderScalePercent = scale, serverAddress = address,
            worldFolder = runCatching { activity.openWorldFolder() }.getOrNull(), sharingWorld = sharing,
        )
        runCatching { pro.cslauncher.core.util.FsUtil.writeAtomic(GameBeacon.fileFor(dir), GameBeacon.json(b)) }
            .onFailure { CsLog.d("Shortcut", "beacon: ${it.message}") }
    }

    private fun drain() {
        val cmds = runCatching { GameCommands.drain(dir, System.currentTimeMillis(), seen) }.getOrDefault(emptyList())
        if (cmds.isEmpty()) return
        seen += cmds.map { it.id }
        while (seen.size > 256) seen.remove(seen.first())
        cmds.forEach { apply(it) }
    }

    /**
     * Every command runs through the game's own input funnel ([GameActivity.shortcutCommand] is what an on-screen
     * control button uses), so a tile and a HUD button go down exactly the same road.
     */
    private fun apply(cmd: GameCommand) {
        CsLog.i("Shortcut", "game command ${cmd.api}")
        val ok = when (cmd.api) {
            GameCommandApi.TOGGLE_RECORD, GameCommandApi.ARM_RECORD_ON_READY -> activity.shortcutCommand(InputAction.ToggleRecording)
            GameCommandApi.TOGGLE_MOUSE -> activity.shortcutCommand(InputAction.ToggleVirtualMouse)
            GameCommandApi.TOGGLE_HUD -> activity.shortcutCommand(InputAction.ToggleOverlay)
            GameCommandApi.OPEN_MENU -> activity.shortcutCommand(InputAction.LauncherMenu)
            GameCommandApi.SAVE_REPLAY -> activity.saveClipFromShortcut().let { true }
            GameCommandApi.TOGGLE_LAN -> activity.toggleWorldShareFromShortcut().let { true }
            GameCommandApi.CLOSE_GAME -> activity.quitGame().let { true }
            else -> false
        }
        if (!ok) CsLog.i("Shortcut", "no game window to run ${cmd.api} on")
    }

    /**
     * "Record from the start": only ever honoured once, and only when the player asked for it. Skipped when the
     * renderer cannot record (Vulkan), because starting a capture there would fail mid-session.
     */
    private fun maybeAutoRecord() {
        val cfg = Services.shortcuts.also { it.reload() }.let { it.state.value }
        if (!cfg.armRecord) return
        Services.shortcuts.update { it.consumedArm() }
        if (plan.vulkan) { CsLog.i("Shortcut", "record-from-start skipped: Vulkan has no capture"); return }
        main.postDelayed({ activity.shortcutCommand(InputAction.ToggleRecording) }, 6_000)
    }

    companion object { const val PERIOD_MS = 3_000L }
}
