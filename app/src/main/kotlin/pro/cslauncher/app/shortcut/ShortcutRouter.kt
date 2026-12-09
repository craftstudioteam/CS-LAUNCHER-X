package pro.cslauncher.app.shortcut

import android.content.Context
import android.content.Intent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import pro.cslauncher.app.Services
import pro.cslauncher.app.friends.FriendsLaunch
import pro.cslauncher.app.ui.LauncherViewModel
import pro.cslauncher.app.ui.Overlay
import pro.cslauncher.app.ui.screens.ContentSection
import pro.cslauncher.app.ui.Tab
import pro.cslauncher.core.activity.ActivityItem
import pro.cslauncher.core.activity.ActivityKind
import pro.cslauncher.core.shortcuts.ShortcutId
import pro.cslauncher.core.shortcuts.ShortcutRequest
import pro.cslauncher.core.util.CsLog
import java.nio.file.StandardCopyOption

/**
 * The launcher window's half of the shortcut system: everything that needs a screen.
 *
 * A request from a tile, a widget, a long-press shortcut or a `cslauncher://` link that cannot be finished in the
 * background lands in [pending]; the app shell collects it, moves to the right tab or overlay and runs the same
 * view-model action the on-screen button runs (`vm.play()`, `vm.installModpack(file)`, …). It is cleared the moment
 * it is applied, so a rotation or a re-presented intent cannot launch the game twice.
 */
object ShortcutRouter {
    private val _pending = MutableStateFlow<ShortcutRequest?>(null)
    val pending: StateFlow<ShortcutRequest?> = _pending.asStateFlow()

    /** Where the widget's "Open" button and the trampoline send a UI request. */
    fun toLauncher(ctx: Context, req: ShortcutRequest) {
        _pending.value = req
        runCatching {
            ctx.startActivity(Intent(ctx, pro.cslauncher.app.ui.MainActivity::class.java)
                .putExtra(ShortcutIntents.EXTRA_REQUEST, pro.cslauncher.core.shortcuts.ShortcutLinks.uri(req))
                .putExtra(ShortcutIntents.EXTRA_SOURCE, req.source)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        }.onFailure { CsLog.w("Shortcut", "could not open the launcher: ${it.message}") }
    }

    /** MainActivity, for both onCreate and onNewIntent. Returns true when the intent was a shortcut for the UI. */
    fun accept(intent: Intent?): Boolean {
        // The Assist gesture (hold Home, or the mic key on a remote). No link comes with it, so the request is
        // built here and goes through exactly the same queue as a widget tap.
        if (intent?.action == Intent.ACTION_ASSIST) {
            if (!Services.shortcuts.state.value.assistQuickPlay) return false
            _pending.value = ShortcutRequest(ShortcutId.QUICK_PLAY, source = "assist")
            return true
        }
        val req = ShortcutIntents.requestOf(intent) ?: return false
        if (!ShortcutIntents.needsUi(req.id)) return false
        _pending.value = req
        intent?.removeExtra(ShortcutIntents.EXTRA_REQUEST)
        return true
    }

    fun consume(): ShortcutRequest? = _pending.value.also { _pending.value = null }

    /**
     * Runs one request inside the open launcher. [go] is the shell's own navigation, so the request ends up on the
     * page the player would have tapped their way into - no parallel navigation system.
     */
    fun applyTo(vm: LauncherViewModel, req: ShortcutRequest, go: (Tab?, Overlay?) -> Unit, openDownloads: () -> Unit) {
        when (req.id) {
            ShortcutId.QUICK_PLAY -> { go(Tab.HOME, null); vm.play() }
            // "Speedrun start" = the same launch with the recorder armed, so the first frame is in the clip.
            ShortcutId.SPEEDRUN_START -> { Services.shortcuts.update { it.copy(armRecord = true) }; go(Tab.HOME, null); vm.play() }
            ShortcutId.PLAY_PROFILE -> {
                val p = runCatching { Services.profiles.load().profiles.firstOrNull { it.id == req.profileId } }.getOrNull()
                if (p == null) vm.toast("That instance is not on this phone")
                else { vm.select(p.id); go(Tab.HOME, null); vm.play() }
            }
            ShortcutId.FIX_AND_LAUNCH -> { go(Tab.HOME, null); vm.play(skipModCheck = true) }
            ShortcutId.NEW_PROFILE -> { go(Tab.PROFILES, null); vm.toast("Tap New instance at the top of this page") }
            ShortcutId.OPEN_WORLDS -> go(Tab.HOME, Overlay.Worlds)
            ShortcutId.OPEN_MOD_BROWSER -> go(Tab.BROWSE, null)
            ShortcutId.OPEN_MODS_INSTALLED -> go(Tab.HOME, Overlay.Content(ContentSection.MODS))
            ShortcutId.OPEN_SETTINGS -> go(Tab.SETTINGS, null)
            ShortcutId.OPEN_SHORTCUTS -> go(Tab.SETTINGS, Overlay.AdvancedShortcuts)
            ShortcutId.OPEN_SKINS -> {
                val acc = runCatching { Services.accounts.load() }.getOrNull()
                val id = acc?.activeId ?: acc?.accounts?.firstOrNull()?.id
                if (id == null) { go(Tab.SETTINGS, Overlay.Accounts); vm.toast("Add an account first") } else go(Tab.HOME, Overlay.Skin(id))
            }
            ShortcutId.OPEN_CONTROLS -> go(Tab.HOME, Overlay.Controls)
            ShortcutId.OPEN_ABOUT -> go(Tab.SETTINGS, Overlay.About)
            ShortcutId.OPEN_GALLERY -> go(Tab.HOME, Overlay.Content(ContentSection.RECORDINGS))
            ShortcutId.OPEN_SCREENSHOTS -> go(Tab.HOME, Overlay.Content(ContentSection.RECORDINGS))
            ShortcutId.OPEN_DOWNLOADS -> { go(Tab.HOME, null); openDownloads() }
            ShortcutId.OPEN_LOGS -> go(Tab.HOME, Overlay.Logs)
            ShortcutId.OPEN_ACCOUNTS -> go(Tab.SETTINGS, Overlay.Accounts)
            ShortcutId.OPEN_FRIENDS -> go(Tab.FRIENDS, null)
            ShortcutId.OPEN_PERF_DASHBOARD -> go(Tab.SETTINGS, null)
            ShortcutId.JOIN_WORLD -> join(vm, req, go)
            ShortcutId.INSTALL_MODPACK, ShortcutId.INSTALL_MOD, ShortcutId.IMPORT_WORLD -> import(vm, req, go)
            else -> vm.toast("${req.id.title}: open it from the launcher")
        }
    }

    /** A link from a friend: the address is remembered and the next launch joins it, exactly like the panel does. */
    private fun join(vm: LauncherViewModel, req: ShortcutRequest, go: (Tab?, Overlay?) -> Unit) {
        val code = req.code?.trim().orEmpty()
        if (code.isEmpty()) { go(Tab.FRIENDS, null); vm.toast("This link has no address to join"); return }
        FriendsLaunch.setPendingJoin(code, null, null)
        go(Tab.FRIENDS, null)
        vm.toast("Friend world remembered - press Play to join it")
    }

    /**
     * Files handed to the launcher from outside ("Open with", a share, a widget). Only a file the sender may
     * actually read is accepted, and only the formats this launcher really installs; anything else says so.
     */
    private fun import(vm: LauncherViewModel, req: ShortcutRequest, go: (Tab?, Overlay?) -> Unit) {
        val src = req.file?.let { java.io.File(it) }?.takeIf { it.isFile && it.canRead() }
        if (src == null) {
            go(Tab.BROWSE, if (req.id == ShortcutId.IMPORT_WORLD) Overlay.Worlds else Overlay.Content(ContentSection.MODS))
            vm.toast(if (req.id == ShortcutId.INSTALL_MODPACK) "This link needs a .mrpack file the launcher can read" else "Pick it in the launcher")
            return
        }
        when (req.id) {
            ShortcutId.INSTALL_MODPACK ->
                if (src.extension.equals("mrpack", true)) { vm.installModpack(src); go(Tab.HOME, null) }
                else vm.toast("${src.name} is not a Modrinth pack (.mrpack)")
            ShortcutId.INSTALL_MOD -> {
                if (!src.extension.equals("jar", true) && !src.extension.equals("litemod", true)) { vm.toast("A mod is a .jar file"); return }
                val pf = runCatching { Services.profiles.load() }.getOrNull()
                val p = pf?.profiles?.firstOrNull { it.id == req.profileId } ?: pf?.profiles?.firstOrNull()
                if (p == null) { vm.toast("Create an instance first"); return }
                val dest = p.gameDir(Services.dirs).resolve("mods").resolve(src.name)
                runCatching {
                    java.nio.file.Files.createDirectories(dest.parent)
                    java.nio.file.Files.copy(src.toPath(), dest, StandardCopyOption.REPLACE_EXISTING)
                    Services.activity.add(ActivityItem(ActivityKind.MOD_IMPORTED, "Imported ${src.name}", "Into ${p.name}", System.currentTimeMillis(), p.id), Services.settings.state.value.recentActivityEnabled)
                    vm.reload()
                    go(Tab.HOME, Overlay.Content(ContentSection.MODS))
                    vm.toast("${src.name} is in ${p.name}")
                }.onFailure { vm.toast("Could not copy that mod: ${it.message}") }
            }
            else -> { go(Tab.HOME, Overlay.Worlds); vm.toast("Import ${src.name} from the worlds page") }
        }
    }
}
