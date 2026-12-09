package pro.cslauncher.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import pro.cslauncher.app.Services
import pro.cslauncher.app.shortcut.DynamicShortcuts
import pro.cslauncher.app.shortcut.LauncherNotice
import pro.cslauncher.app.shortcut.ShortcutHost
import pro.cslauncher.app.shortcut.WidgetRefresh
import pro.cslauncher.app.ui.LauncherViewModel
import pro.cslauncher.app.ui.theme.*
import pro.cslauncher.core.shortcuts.AutomationContract
import pro.cslauncher.core.shortcuts.ShortcutConfig
import pro.cslauncher.core.shortcuts.ShortcutGroup
import pro.cslauncher.core.shortcuts.ShortcutId
import pro.cslauncher.core.shortcuts.ShortcutLinks
import pro.cslauncher.core.shortcuts.ShortcutPolicy
import pro.cslauncher.core.shortcuts.ShortcutRequest

/**
 * Settings → Advanced shortcuts: everything the launcher can do from outside its own window, on one page.
 *
 * The page is a view onto a single table - the [ShortcutId] catalog plus the player's own
 * [ShortcutConfig] - which is the whole point of building it that way: a row here, a Quick Settings tile, a widget
 * button, a notification action, a deep link, a keyboard chord and a Tasker broadcast all describe the same switch,
 * so nothing can be "on" in one place and dead in another. A row that cannot run right now states the reason, in the
 * same words a tile shows, because both come from [ShortcutPolicy.verdict].
 */
@Composable
fun AdvancedShortcutsScreen(vm: LauncherViewModel, onBack: () -> Unit) {
    val p = LocalPalette.current
    val ctx = LocalContext.current
    val cfg by Services.shortcuts.state.collectAsStateWithLifecycle()
    var gameRunning by remember { mutableStateOf(false) }
    var profiles by remember { mutableStateOf<List<pro.cslauncher.core.profile.Profile>>(emptyList()) }

    fun refresh() {
        gameRunning = ShortcutHost.liveGame(ctx) != null
        profiles = runCatching { Services.profiles.load().profiles.sortedByDescending { it.lastRun?.atMs ?: 0L } }.getOrDefault(emptyList())
    }
    LaunchedEffect(Unit) { Services.shortcuts.reload(); refresh() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh() }

    fun toast(s: String) = Toast.makeText(ctx, s, Toast.LENGTH_SHORT).show()
    fun copy(label: String, text: String) {
        runCatching { ctx.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(label, text)) }
            .onSuccess { toast("$label copied") }.onFailure { toast("Could not copy: ${it.message}") }
    }
    fun set(id: ShortcutId, on: Boolean) {
        Services.shortcuts.update { it.withEnabled(id, on) }
        DynamicShortcuts.publish(ctx)
        WidgetRefresh.now(ctx)
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader("Advanced shortcuts", onBack) {
            HeaderAction("Re-check", "refresh", { refresh(); DynamicShortcuts.publish(ctx); WidgetRefresh.now(ctx) })
            Spacer(Modifier.width(6.dp))
            HeaderAction("Copy API help", "copy", { copy("Shortcut help", AutomationContract.help()) }, style = GlassStyle.PRIMARY)
        }
        LazyColumn(Modifier.fillMaxSize().padding(start = 12.dp, end = 12.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                GlassCard(Modifier.fillMaxWidth(), padding = 12.dp) {
                    Text(
                        "Switch an action on and it appears in the icon's long-press list, on the tiles, on the widgets, in the notification, in the link API and on the keyboard at the same time; switch it off and it leaves all of them. " +
                            "A grey row says what is missing right now, in the same words a tile tells you.",
                        color = p.textMuted, fontSize = 10.sp, lineHeight = 14.sp)
                }
            }
            item { SectionTitle("Where they show up", Modifier.padding(top = 2.dp)) }
            item {
                GlassCard(Modifier.fillMaxWidth(), padding = 12.dp) {
                    Text("Quick Settings - pull the shade down twice, tap Edit, drag CS Play, CS FPS Boost, CS Record, CS Friends or CS Stop Game onto the panel.",
                        color = p.textSecondary, fontSize = 10.sp, lineHeight = 14.sp)
                    Spacer(Modifier.height(4.dp))
                    Text("Home screen - long-press the desktop, Widgets, CS Launcher X: nine sizes, from one Play button to a list of your instances.",
                        color = p.textSecondary, fontSize = 10.sp, lineHeight = 14.sp)
                    Spacer(Modifier.height(4.dp))
                    Text("Launcher icon - long-press it for the shortcuts, and drag any one of them onto the home screen as a button.",
                        color = p.textSecondary, fontSize = 10.sp, lineHeight = 14.sp)
                }
            }

            item { SectionTitle("Launcher-wide switches", Modifier.padding(top = 2.dp)) }
            item {
                GlassCard(Modifier.fillMaxWidth(), padding = 12.dp) {
                    SwitchRow("Open straight on the last instance", "Tapping the launcher icon goes to the instance you played last instead of Home.", cfg.openOnHomeTap) { on ->
                        Services.shortcuts.update { it.copy(openOnHomeTap = on) }
                    }
                    SwitchRow("Keep a ready notice", "A silent notice with Play, Worlds and Boost while no game is running. Off by default - a permanent notice is intrusive.", cfg.persistentNotification) { on ->
                        Services.shortcuts.update { it.copy(persistentNotification = on) }
                        LauncherNotice.syncPersistent(ctx)
                    }
                    SwitchRow("Let widgets follow the game", "Repaint the widgets when something really changed. Off leaves them on the system's own schedule, which costs a little less battery.", cfg.widgetLiveRefresh) { on ->
                        Services.shortcuts.update { it.copy(widgetLiveRefresh = on) }
                    }
                    SwitchRow("Keyboard chords", "Ctrl+P plays, Ctrl+Shift+P records, Ctrl+M the pointer, Ctrl+I the overlay, Ctrl+B boost, Ctrl+F friends, Ctrl+L the launch log, Ctrl+, settings, Ctrl+K this page, F5 the worlds. Keys are handled in the launcher window only - the game already gets every key from its own layout.", cfg.keyboardShortcuts) { on ->
                        Services.shortcuts.update { it.copy(keyboardShortcuts = on) }
                    }
                    SwitchRow("Assist gesture plays", "The system Assist gesture (hold Home) runs Quick Play. Android asks which app may handle Assist the first time you use it.", cfg.assistQuickPlay) { on ->
                        Services.shortcuts.update { it.copy(assistQuickPlay = on) }
                        set(ShortcutId.ASSIST_QUICKPLAY, on)
                    }
                    SwitchRow("Allow automation apps", "Tasker, MacroDroid and Termux may send the broadcasts listed at the bottom of this page. Everything from outside is refused while this is off.", cfg.automation) { on ->
                        Services.shortcuts.update { it.copy(automation = on) }
                        toast(if (on) "Automation allowed - the broadcast API is live" else "Automation blocked - broadcasts are refused")
                    }
                }
            }

            item { SectionTitle("Actions", Modifier.padding(top = 2.dp)) }
            ShortcutGroup.entries.forEach { group ->
                val ids = ShortcutId.ALL.filter { it.group == group }
                if (ids.isEmpty()) return@forEach
                item {
                    GlassCard(Modifier.fillMaxWidth(), padding = 12.dp) {
                        Text("${group.label} - ${group.blurb}", color = p.textMuted, fontSize = 9.sp, lineHeight = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        ids.forEach { id ->
                            val v = ShortcutPolicy.verdict(id, cfg, gameRunning = gameRunning, hasProfile = profiles.isNotEmpty())
                            val state = if (id.toggle) ShortcutPolicy.stateText(id, ShortcutHost.stateOf(ctx, id)) else null
                            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f).padding(end = 10.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(id.title, color = if (cfg.enabledFor(id)) p.text else p.textMuted, fontSize = 12.sp, fontWeight = FontWeight.Medium,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        if (state != null) {
                                            Spacer(Modifier.width(6.dp))
                                            Badge(state, if (ShortcutHost.stateOf(ctx, id)) p.accent else p.textMuted)
                                        }
                                    }
                                    Text(if (v.ok) id.hint else v.reason ?: id.hint, color = if (v.ok) p.textMuted else p.danger, fontSize = 9.sp, lineHeight = 12.sp,
                                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                                Switch(checked = cfg.enabledFor(id), onCheckedChange = { set(id, it) },
                                    colors = SwitchDefaults.colors(checkedTrackColor = p.accent))
                            }
                        }
                    }
                }
            }

            item { SectionTitle("Lock an instance", Modifier.padding(top = 2.dp)) }
            item {
                GlassCard(Modifier.fillMaxWidth(), padding = 12.dp) {
                    Text("A locked instance still opens normally inside the launcher. The lock only stops a tile, a widget, a link or a Tasker action launching it while the phone is locked - useful for the instance with your main account.",
                        color = p.textMuted, fontSize = 9.sp, lineHeight = 13.sp)
                    Spacer(Modifier.height(4.dp))
                    if (profiles.isEmpty()) Text("No instances yet.", color = p.textMuted, fontSize = 10.sp)
                    profiles.take(8).forEach { pf ->
                        SwitchRow(pf.name, "Minecraft ${pf.effectiveVersionId}", !cfg.isLocked(pf.id)) { free ->
                            Services.shortcuts.update { it.withLock(pf.id, !free) }
                            DynamicShortcuts.publish(ctx)
                            toast(if (free) "${pf.name} can be launched from outside" else "${pf.name} needs this unlock first")
                        }
                    }
                }
            }

            item { SectionTitle("Shareable links", Modifier.padding(top = 2.dp)) }
            item {
                GlassCard(Modifier.fillMaxWidth(), padding = 12.dp) {
                    val links = buildList {
                        add(ShortcutLinks.uri(ShortcutRequest(ShortcutId.QUICK_PLAY)))
                        profiles.firstOrNull()?.let { add(ShortcutLinks.uri(ShortcutRequest(ShortcutId.PLAY_PROFILE, it.id))) }
                        add(ShortcutLinks.uri(ShortcutRequest(ShortcutId.JOIN_WORLD, code = "play.example.net:25565")))
                        add(ShortcutLinks.uri(ShortcutRequest(ShortcutId.TOGGLE_RECORD)))
                    }
                    links.forEach { l ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(l, color = p.textSecondary, fontFamily = FontFamily.Monospace, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            Spacer(Modifier.width(6.dp))
                            GlassButton("Copy", { copy("Link", l) }, height = 26.dp, fontSize = 9.sp)
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text("The same links also work as https://cslauncher.pro/... so they can sit in a chat or a note. A link can only ever run what is switched on above, and nothing that reads accounts or files.",
                        color = p.textMuted, fontSize = 9.sp, lineHeight = 13.sp)
                }
            }

            item { SectionTitle("Tasker and MacroDroid", Modifier.padding(top = 2.dp)) }
            item {
                GlassCard(Modifier.fillMaxWidth(), padding = 12.dp) {
                    Text(AutomationContract.help(), color = p.textSecondary, fontFamily = FontFamily.Monospace, fontSize = 9.sp, lineHeight = 13.sp)
                    Spacer(Modifier.height(6.dp))
                    GlassButton("Copy the whole API", { copy("Shortcut help", AutomationContract.help()) }, height = 30.dp, fontSize = 10.sp, style = GlassStyle.PRIMARY)
                }
            }
        }
    }
}
