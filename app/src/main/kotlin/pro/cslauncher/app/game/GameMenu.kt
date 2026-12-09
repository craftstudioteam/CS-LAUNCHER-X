package pro.cslauncher.app.game

import androidx.compose.animation.*
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import pro.cslauncher.app.ui.screens.ChoiceRow
import pro.cslauncher.app.ui.screens.InfoRow
import pro.cslauncher.app.ui.screens.SliderRow
import pro.cslauncher.app.ui.screens.SwitchRow
import pro.cslauncher.app.ui.theme.*
import pro.cslauncher.core.controls.ControlLayout
import pro.cslauncher.core.controls.Glfw
import pro.cslauncher.core.settings.*
import java.io.File
import java.io.RandomAccessFile

/** What the in-game menu needs from the running game (implemented by [GameActivity]). */
interface GameMenuHost {
    val settings: State<LauncherSettings>
    /** Applies immediately to the running controls; saved shortly after the last change. */
    fun applySettings(s: LauncherSettings)
    fun closeMenu()
    fun controlsHidden(): Boolean
    fun toggleControls()
    fun showKeyboard()
    fun editControls()
    fun tapKey(key: Int)
    fun recording(): Boolean
    fun recordingPaused(): Boolean
    fun togglePause()
    fun toggleRecording()
    fun layouts(): List<ControlLayout>
    fun currentLayoutId(): String
    fun switchLayout(id: String)
    /** The layout new games start with (this instance's layout). */
    fun defaultLayoutId(): String
    /** Makes [id] the default: saved to this instance and used for new instances. */
    fun setDefaultLayout(id: String)
    fun quitGame()
    fun forceStop()
    val gameLog: File
    val rendererLog: File?
    /** Lines for the Info tab (frame rate, memory, renderer…), refreshed while it is visible. */
    fun infoLines(): List<Pair<String, String>>
    /** Opens the full-screen game log (closes this menu). */
    fun openLog()
    /** Version, loader and folder of the running instance for the Content tab (null when unknown). */
    fun contentContext(): pro.cslauncher.core.content.GameContentContext? = null
    /** The player's in-game name (Friends tab head). */
    fun playerName(): String? = null
    /** Live render scale of this session (25..100 %). */
    fun renderScalePercent(): Int = 100
    /** Changes the render scale of the running session (25..100 %, 5 % steps) and re-applies the surface. */
    fun setRenderScale(percent: Int) {}
    /** The pixels the game is drawing at right now, e.g. `810×1800` (null while the surface is not up). */
    fun renderSizeLabel(): String? = null
}

enum class GameMenuTab(val label: String, val icon: String) {
    QUICK("Quick", "bolt"),
    HOSTING("World Host", "broadcast"),
    CONTENT("Content", "download"),
    FRIENDS("Friends", "group"),
    CONTROLS("Controls", "settings"),
    LOG("Log", "terminal"),
    INFO("Stats", "chart")
}

/** Tabs shown in the top bar (the log opens from the header, not as a tab). */
private val menuTabs = listOf(GameMenuTab.QUICK, GameMenuTab.HOSTING, GameMenuTab.FRIENDS, GameMenuTab.CONTROLS, GameMenuTab.CONTENT, GameMenuTab.INFO)

/**
 * In-game menu: one calm glass panel with the CS Launcher X mark, a single row of tabs and a clear Resume footer.
 * The panel stays composed while hidden, so opening it only animates the GPU layer and never blocks the game.
 */
@Composable
fun GameMenu(host: GameMenuHost, open: Boolean, initialTab: GameMenuTab = GameMenuTab.QUICK) {
    val reduce = LocalReduceMotion.current || LocalInspectionMode.current
    val p = LocalPalette.current
    var tab by remember { mutableStateOf(if (initialTab == GameMenuTab.LOG) GameMenuTab.QUICK else initialTab) }
    LaunchedEffect(open, initialTab) {
        if (open && initialTab != GameMenuTab.LOG) tab = initialTab
    }
    var stats by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    LaunchedEffect(open) {
        while (open && isActive) {
            stats = withContext(Dispatchers.Default) { runCatching { host.infoLines() }.getOrDefault(emptyList()) }
            delay(2000)
        }
    }
    var confirmStop by remember { mutableStateOf(false) }
    LaunchedEffect(open) {
        if (!open) { confirmStop = false; pro.cslauncher.app.hosting.WorldHost.dismissHostChoice() }
    }

    // Pure GPU layer progress: no recomposition while the game renders underneath.
    val prog by animateFloatAsState(
        targetValue = if (open) 1f else 0f,
        animationSpec = when {
            reduce -> snap()
            open -> tween(90)
            else -> tween(90)
        },
        label = "gameMenu"
    )

    val cfg = LocalConfiguration.current
    val compact = cfg.screenHeightDp < 380 || cfg.screenWidthDp < 700
    val wide = cfg.screenWidthDp >= 560
    val panelW = minOf(900, (cfg.screenWidthDp * 0.96f).toInt()).coerceAtLeast(1).dp
    val fps = stats.firstOrNull { it.first == "Frame rate" }?.second
    val fpsN = fps?.substringBefore(' ')?.toIntOrNull()
    val ram = stats.firstOrNull { it.first == "Game process memory" }?.second

    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier.fillMaxSize()
                .graphicsLayer { alpha = prog }
                .background(Color(0xA8070A10))
                .clickable(remember { MutableInteractionSource() }, null) { if (open) host.closeMenu() }
        )

        Column(
            Modifier.align(Alignment.Center)
                .graphicsLayer {
                    val c = prog.coerceIn(0f, 1f)
                    alpha = c
                    val s = 0.965f + 0.035f * c
                    scaleX = s
                    scaleY = s
                    translationY = (1f - c) * 18f
                }
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 10.dp, vertical = 8.dp)
                .width(panelW)
                .fillMaxHeight(if (compact) 0.97f else 0.92f)
                .clip(RoundedCornerShape(22.dp))
                .background(Brush.verticalGradient(listOf(Color(0xFA182B35), Color(0xFA0B1822))))
                .border(1.dp, Color(0x357FD7B0), RoundedCornerShape(22.dp))
                .clickable(remember { MutableInteractionSource() }, null) {}
                .padding(if (compact) 12.dp else 16.dp)
        ) {
            MenuHeader(host, fps, fpsN, ram, compact)
            Spacer(Modifier.height(if (compact) 7.dp else 10.dp))
            if (!wide) {
                MenuTabBar(tab, compact) { tab = it }
                Spacer(Modifier.height(7.dp))
            }
            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (wide) MenuSideBar(tab, compact, Modifier.width(if (compact) 112.dp else 138.dp).fillMaxHeight()) { tab = it }
                Box(Modifier.weight(1f).fillMaxHeight()
                    .clip(RoundedCornerShape(16.dp)).background(Color(0x26000000))
                    .border(1.dp, Color(0x16FFFFFF), RoundedCornerShape(16.dp)).padding(6.dp)) {
                    // Only the active content is composed, avoiding overlapping heavy game surfaces.
                    when (tab) {
                        GameMenuTab.QUICK -> QuickTab(host) { if (it == GameMenuTab.LOG) host.openLog() else tab = it }
                        GameMenuTab.HOSTING -> if (open) {
                            val ctx = LocalContext.current
                            pro.cslauncher.app.friends.WorldHostView(inGame = true,
                                toast = { android.widget.Toast.makeText(ctx, it, android.widget.Toast.LENGTH_SHORT).show() })
                        } else Box(Modifier.fillMaxSize())
                        GameMenuTab.CONTENT -> ContentTab(host) {}
                        GameMenuTab.FRIENDS -> if (open) {
                            val ctx = LocalContext.current
                            pro.cslauncher.app.friends.FriendsPanel(
                                inGame = true,
                                toast = { android.widget.Toast.makeText(ctx, it, android.widget.Toast.LENGTH_SHORT).show() },
                                myHead = { size -> pro.cslauncher.app.friends.FriendHeads.Head(host.playerName(), size) }
                            )
                        } else Box(Modifier.fillMaxSize())
                        GameMenuTab.CONTROLS -> ControlsTab(host)
                        GameMenuTab.INFO -> InfoTab(host, stats)
                        GameMenuTab.LOG -> QuickTab(host) { if (it == GameMenuTab.LOG) host.openLog() else tab = it }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                GlassButton(
                    "Resume", { host.closeMenu() }, Modifier.weight(1f),
                    style = GlassStyle.PRIMARY, icon = "play",
                    height = if (compact) 38.dp else 42.dp, fontSize = 12.sp,
                )
                GlassButton(
                    "Quit", { host.quitGame() },
                    icon = "logout", height = if (compact) 38.dp else 42.dp, fontSize = 11.sp,
                )
                GlassButton(
                    "Force stop", { confirmStop = true },
                    style = GlassStyle.DANGER, icon = "stop",
                    height = if (compact) 38.dp else 42.dp, fontSize = 11.sp,
                )
            }
        }
    }

    if (confirmStop) {
        GlassDialog(
            { confirmStop = false },
            "Force stop game?",
            widthFraction = 0.48f,
            icon = "stop",
            tint = Tint.RED,
            buttons = {
                GlassButton("Cancel", { confirmStop = false }, height = 34.dp)
                GlassButton("Force stop", { confirmStop = false; host.forceStop() }, style = GlassStyle.DANGER, height = 34.dp)
            }
        ) {
            Text("The game stops immediately. Progress since the last autosave may be lost.", color = p.textSecondary, fontSize = 11.sp, lineHeight = 15.sp)
        }
    }
}

@Composable
private fun MenuHeader(host: GameMenuHost, fps: String?, fpsN: Int?, ram: String?, compact: Boolean) {
    val p = LocalPalette.current
    val status = when {
        host.recording() && host.recordingPaused() -> "Recording paused"
        host.recording() -> "Recording gameplay"
        else -> host.playerName()?.takeIf { it.isNotBlank() }?.let { "Playing as $it" } ?: "Game paused"
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        CsMenuLogo(if (compact) 34.dp else 38.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text("Game menu", color = p.text, fontWeight = FontWeight.Bold, fontSize = if (compact) 15.sp else 16.sp, lineHeight = 18.sp, maxLines = 1)
            Text(status, color = p.textMuted, fontSize = 9.5.sp, lineHeight = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        fps?.let {
            LiveStat(it.replace(" FPS", ""), "FPS", when {
                fpsN == null -> p.textSecondary
                fpsN >= 45 -> p.success
                fpsN >= 25 -> p.warning
                else -> p.danger
            })
        }
        if (ram != null && !compact) {
            Spacer(Modifier.width(6.dp))
            LiveStat(ram.replace(" MB", ""), "MB", p.textSecondary)
        }
        Spacer(Modifier.width(8.dp))
        GlassIconButton("terminal", "Open game log", { host.openLog() }, size = if (compact) 32.dp else 34.dp)
        Spacer(Modifier.width(6.dp))
        GlassIconButton("close", "Resume game", { host.closeMenu() }, size = if (compact) 32.dp else 34.dp)
    }
}

@Composable
private fun LiveStat(value: String, unit: String, tint: Color) {
    Row(
        Modifier.clip(PillShape)
            .background(tint.copy(alpha = 0.12f))
            .border(1.dp, tint.copy(alpha = 0.30f), PillShape)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        Text(value, color = tint, fontWeight = FontWeight.Bold, fontSize = 11.sp, lineHeight = 12.sp, maxLines = 1)
        Spacer(Modifier.width(2.dp))
        Text(unit, color = tint.copy(alpha = 0.72f), fontSize = 8.sp, lineHeight = 10.sp, maxLines = 1)
    }
}

@Composable
private fun MenuSideBar(selected: GameMenuTab, compact: Boolean, modifier: Modifier = Modifier, onSelect: (GameMenuTab) -> Unit) {
    val p = LocalPalette.current
    Column(modifier.clip(RoundedCornerShape(16.dp)).background(Color(0x38000000))
        .padding(4.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        menuTabs.forEach { t ->
            val active = t == selected
            Row(Modifier.fillMaxWidth().height(if (compact) 30.dp else 33.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(if (active) p.accent.copy(alpha = 0.19f) else Color.Transparent)
                .border(1.dp, if (active) p.accent.copy(alpha = 0.4f) else Color.Transparent, RoundedCornerShape(11.dp))
                .pressable(scaleTo = 0.98f) { onSelect(t) }.padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                AppIcon(t.icon, size = 15.dp, tint = if (active) p.accent else p.textMuted)
                Spacer(Modifier.width(7.dp))
                Text(t.label, color = if (active) p.text else p.textSecondary, fontSize = 10.sp,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun MenuTabBar(selected: GameMenuTab, compact: Boolean, onSelect: (GameMenuTab) -> Unit) {
    val p = LocalPalette.current
    val reduce = LocalReduceMotion.current || LocalInspectionMode.current
    // The game runs in landscape, so there is usually room for the tab names; very narrow windows fall back to icons.
    val showLabels = true
    Row(
        Modifier.fillMaxWidth().clip(PillShape)
            .background(Color(0x33000000))
            .border(1.dp, Color(0x14FFFFFF), PillShape)
            .horizontalScroll(rememberScrollState()).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        menuTabs.forEach { t ->
            val sel = t == selected
            val k by animateFloatAsState(if (sel) 1f else 0f, if (reduce) snap() else tween(180), label = "menuTab")
            Row(
                Modifier.width(if (t == GameMenuTab.HOSTING) 104.dp else 86.dp).height(if (compact) 32.dp else 36.dp)
                    .clip(PillShape)
                    .background(lerp(Color.Transparent, p.accent.copy(alpha = 0.17f), k))
                    .border(1.dp, lerp(Color.Transparent, p.accent.copy(alpha = 0.48f), k), PillShape)
                    .pressable(scaleTo = 0.97f) { onSelect(t) }
                    .padding(horizontal = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                AppIcon(t.icon, size = if (compact) 13.dp else 14.dp, tint = lerp(p.textMuted, p.accent, k))
                if (showLabels) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        t.label, color = lerp(p.textMuted, p.text, k),
                        fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                        fontSize = 10.5.sp, lineHeight = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun QuickTab(host: GameMenuHost, goTo: (GameMenuTab) -> Unit) {
    val p = LocalPalette.current
    val s by host.settings
    val virtual = s.cursor.mode == CursorMode.TOUCHPAD
    val hidden = host.controlsHidden()
    val rec = host.recording()
    val world by pro.cslauncher.app.hosting.WorldHost.state.collectAsStateWithLifecycle()
    fun key(k: Int) { host.closeMenu(); host.tapKey(k) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        InGameActionCard("broadcast", "World Host",
            when { world.published -> "Live · ${world.guestCount} guest(s)"; world.port > 0 -> "LAN ready · tap to host"; else -> "Open a world to LAN first" },
            { goTo(GameMenuTab.HOSTING) }, Modifier.fillMaxWidth(), active = world.published || world.port > 0)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            InGameActionCard(
                "mouse",
                if (virtual) "Virtual mouse" else "Direct touch",
                if (virtual) "On · slide to look" else "Off · tap where you aim",
                { host.applySettings(s.copy(cursor = s.cursor.withVirtualMouse(!virtual))) },
                Modifier.weight(1f), active = virtual,
            )
            InGameActionCard(
                "eye",
                if (hidden) "Show controls" else "Hide controls",
                if (hidden) "Overlay is hidden" else "Overlay is visible",
                { host.toggleControls() },
                Modifier.weight(1f), active = hidden,
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            InGameActionCard("keyboard", "Keyboard", "Type in the game", { host.closeMenu(); host.showKeyboard() }, Modifier.weight(1f))
            InGameActionCard("edit", "Edit keys", "Touch layout editor", { host.closeMenu(); host.editControls() }, Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            InGameActionCard("camera", "Screenshot", "Save to gallery", { key(Glfw.KEY_F2) }, Modifier.weight(1f))
            InGameActionCard(
                "record",
                if (rec) "Stop recording" else "Record",
                if (rec) if (host.recordingPaused()) "Paused" else "Recording now" else "Capture gameplay",
                { host.closeMenu(); host.toggleRecording() },
                Modifier.weight(1f), active = rec, danger = rec,
            )
        }
        if (rec) {
            GlassButton(
                if (host.recordingPaused()) "Resume recording" else "Pause recording",
                { host.togglePause() }, Modifier.fillMaxWidth(),
                icon = if (host.recordingPaused()) "play" else "pause",
                height = 34.dp, fontSize = 10.5.sp,
            )
        }

        Text("EXPLORE", color = p.textMuted, fontWeight = FontWeight.Bold, fontSize = 9.sp, letterSpacing = 0.8.sp, modifier = Modifier.padding(start = 4.dp, top = 4.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            InGameActionCard("settings", "Controls", "Layout & sensitivity", { goTo(GameMenuTab.CONTROLS) }, Modifier.weight(1f))
            InGameActionCard("download", "Content", "Packs & worlds", { goTo(GameMenuTab.CONTENT) }, Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            InGameActionCard("group", "Friends", "Host & invites", { goTo(GameMenuTab.FRIENDS) }, Modifier.weight(1f))
            InGameActionCard("chart", "Performance", "FPS & memory", { goTo(GameMenuTab.INFO) }, Modifier.weight(1f))
        }
        Spacer(Modifier.height(2.dp))
    }
}

@Composable
private fun LayoutGroup(host: GameMenuHost) {
    val p = LocalPalette.current
    var layouts by remember { mutableStateOf<List<ControlLayout>>(emptyList()) }
    var layoutId by remember { mutableStateOf(host.currentLayoutId()) }
    var defaultId by remember { mutableStateOf(layoutId) }
    LaunchedEffect(host) {
        val data = withContext(Dispatchers.IO) { runCatching { host.layouts() to host.defaultLayoutId() }.getOrNull() }
        if (data != null) { layouts = data.first; defaultId = data.second }
    }
    if (layouts.isEmpty()) return
    InGameGroup("Touch layout", "gamepad") {
        Text("Current layout", color = p.textMuted, fontSize = 9.sp, lineHeight = 11.sp)
        Spacer(Modifier.height(6.dp))
        GlassSegmented(
            layouts.map { it.id }, layoutId,
            { id -> layouts.firstOrNull { it.id == id }?.name ?: id },
            { id -> layoutId = id; host.switchLayout(id) },
            height = 32.dp,
        )
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (layoutId == defaultId) "New games start with this layout" else "Use this layout for new games",
                color = p.textMuted, fontSize = 9.sp, lineHeight = 11.sp, modifier = Modifier.weight(1f),
            )
            if (layoutId == defaultId) {
                Box(
                    Modifier.background(p.accent.copy(alpha = 0.16f), PillShape)
                        .border(1.dp, p.accent.copy(alpha = 0.35f), PillShape)
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Text("Default", color = p.accent, fontWeight = FontWeight.Bold, fontSize = 9.sp)
                }
            } else {
                GlassButton("Set default", { host.setDefaultLayout(layoutId); defaultId = layoutId }, icon = "check", height = 28.dp, fontSize = 9.5.sp)
            }
        }
    }
}

/**
 * Live render scale for the running session: 25–100 % in 5 % steps with instant 1-tap preset pills.
 * Rendered as plain content so it can sit inside a grouped glass card.
 */
@Composable
private fun ResolutionQuickRow(host: GameMenuHost) {
    val p = LocalPalette.current
    var pct by remember { mutableIntStateOf(host.renderScalePercent()) }
    var applied by remember { mutableIntStateOf(pct) }
    LaunchedEffect(pct) {
        if (pct == applied) return@LaunchedEffect
        delay(240)
        applied = pct
        host.setRenderScale(pct)
    }
    val size = if (applied == pct) host.renderSizeLabel() else "…"
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Text("Render resolution", color = p.text, fontWeight = FontWeight.SemiBold, fontSize = 11.sp, modifier = Modifier.weight(1f))
            listOf(50, 75, 100).forEach { preset ->
                val active = pct == preset
                Text(
                    "$preset%",
                    color = if (active) p.onAccent else p.textSecondary,
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.clip(PillShape)
                        .background(if (active) p.accent else Color(0x1EFFFFFF))
                        .pressable(scaleTo = 0.92f) { pct = preset }
                        .padding(horizontal = 7.dp, vertical = 2.dp)
                )
            }
            Box(
                Modifier.background(p.accent.copy(alpha = 0.16f), PillShape)
                    .border(1.dp, p.accent.copy(alpha = 0.34f), PillShape)
                    .padding(horizontal = 7.dp, vertical = 2.dp)
            ) {
                Text("$pct%", color = p.accent, fontWeight = FontWeight.Bold, fontSize = 10.sp)
            }
        }
        Spacer(Modifier.height(2.dp))
        GlassSlider(
            pct.toFloat(),
            { v ->
                val n = Resolutions.snapPercent(v.toInt())
                if (n != pct) pct = n
            },
            Resolutions.PERCENT_MIN.toFloat()..Resolutions.PERCENT_MAX.toFloat(),
            steps = Resolutions.PERCENT_STOPS
        )
        Text(
            buildString {
                append("${pct}% of native")
                size?.let { append(" · $it") }
            },
            color = p.textMuted, fontSize = 9.sp, lineHeight = 11.sp,
        )
    }
}

@Composable
private fun ControlsTab(host: GameMenuHost) {
    val s by host.settings
    val t = s.touch; val c = s.cursor
    fun touch(f: (TouchSettings) -> TouchSettings) = host.applySettings(s.copy(touch = f(t)))
    fun cur(f: (CursorSettings) -> CursorSettings) = host.applySettings(s.copy(cursor = f(c)))
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        LayoutGroup(host)
        InGameGroup("Display", "chart") { ResolutionQuickRow(host) }
        InGameGroup("Mouse & touch", "mouse") {
            SwitchRow("Virtual mouse", "Slide to move the pointer, tap to click, two-finger scroll", c.mode == CursorMode.TOUCHPAD) { v -> cur { it.withVirtualMouse(v) } }
            SliderRow("Pointer speed", c.sensitivity, 0.3f..3f, format = { "%.1f×".format(it) }) { v -> cur { it.copy(sensitivity = v) } }
            SliderRow("Pointer size", c.sizeDp, 12f..40f, format = { "${it.toInt()} dp" }) { v -> cur { it.copy(sizeDp = v) } }
        }
        InGameGroup("Camera", "eye") {
            SliderRow("Look sensitivity", t.lookSensitivityX, 0.2f..3f, format = { "%.1f×".format(it) }) { v -> touch { it.copy(lookSensitivityX = v, lookSensitivityY = v) } }
            SwitchRow("Invert vertical look", null, t.invertY) { v -> touch { it.copy(invertY = v) } }
            ChoiceRow("Tap on game view", TapAction.entries, t.tapAction, label = { when (it) { TapAction.NONE -> "Nothing"; TapAction.MOUSE_LEFT -> "Attack"; TapAction.MOUSE_RIGHT -> "Use" } }) { v -> touch { it.copy(tapAction = v) } }
            SwitchRow("Long press to break", null, t.longPressBreak) { v -> touch { it.copy(longPressBreak = v) } }
        }
        InGameGroup("Gyroscope", "tune") {
            GyroSettingsUi(s.gyro) { g -> host.applySettings(s.copy(gyro = g)) }
        }
        InGameGroup("On-screen controls", "gamepad") {
            SliderRow("Opacity", t.controlsOpacity, 0.1f..1.5f, format = { "${(it * 100).toInt()}%" }) { v -> touch { it.copy(controlsOpacity = v) } }
            SliderRow("Size", t.controlsScale, 0.6f..1.6f, format = { "${(it * 100).toInt()}%" }) { v -> touch { it.copy(controlsScale = v) } }
            SwitchRow("Vibrate on button press", null, t.vibrateOnPress) { v -> touch { it.copy(vibrateOnPress = v) } }
        }
        InGameGroup("Floating menu button", "settings") {
            SwitchRow(
                "Show CS Launcher X button", "Drag it anywhere, tap to open this menu",
                t.showMenuHandle,
            ) { v -> touch { it.copy(showMenuHandle = v) } }
            if (t.showMenuHandle) {
                Spacer(Modifier.height(10.dp))
                Text("Button size", color = LocalPalette.current.textSecondary, fontSize = 10.sp, lineHeight = 12.sp)
                Spacer(Modifier.height(6.dp))
                GlassSegmented(
                    menuHandleSizes, t.menuHandleSizeDp, { menuHandleSizeLabel(it) },
                    { v -> touch { it.copy(menuHandleSizeDp = v) } },
                    height = 34.dp,
                )
            }
        }
        InGameGroup("Layout", "edit") {
            GlassButton("Open control editor", { host.closeMenu(); host.editControls() }, Modifier.fillMaxWidth(), icon = "edit", height = 36.dp, fontSize = 11.sp)
        }
        Spacer(Modifier.height(10.dp))
    }
}

/** Last [maxBytes] of a log file as lines (the first, possibly cut, line is dropped). */
internal fun tailLines(f: File, maxBytes: Int): List<String> {
    if (!f.isFile) return emptyList()
    return runCatching {
        RandomAccessFile(f, "r").use { raf ->
            val len = raf.length(); val start = maxOf(0L, len - maxBytes)
            val buf = ByteArray((len - start).toInt()); raf.seek(start); raf.readFully(buf)
            val text = String(buf, Charsets.UTF_8)
            val ls = text.split('\n').map { it.trimEnd('\r') }.filter { it.isNotEmpty() }
            if (start > 0 && ls.isNotEmpty()) ls.drop(1) else ls
        }
    }.getOrDefault(emptyList())
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InfoTab(host: GameMenuHost, stats: List<Pair<String, String>>) {
    val p = LocalPalette.current
    val info = stats
    val fps = info.firstOrNull { it.first == "Frame rate" }?.second
    val ram = info.firstOrNull { it.first == "Game process memory" }?.second
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatHero("Frame rate", fps ?: "—", Modifier.weight(1f), accent = true)
            StatHero("Memory", ram ?: "—", Modifier.weight(1f))
        }
        InGameGroup("Session", "info") {
            info.filterNot { it.first == "Frame rate" || it.first == "Game process memory" }.forEach { (k, v) ->
                InfoRow(k, v)
            }
        }
        Text(
            "Frame rate and memory update every second while this menu is open.",
            color = p.textMuted, fontSize = 9.sp, lineHeight = 12.sp,
        )
        Spacer(Modifier.height(2.dp))
    }
}

@Composable
private fun StatHero(label: String, value: String, modifier: Modifier = Modifier, accent: Boolean = false) {
    val p = LocalPalette.current
    GlassCard(modifier, padding = 12.dp) {
        Text(label, color = p.textMuted, fontSize = 9.sp, lineHeight = 11.sp, maxLines = 1)
        Spacer(Modifier.height(4.dp))
        Text(
            value, color = if (accent) p.accent else p.text,
            fontWeight = FontWeight.Bold, fontSize = 16.sp, lineHeight = 19.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Resident memory of this (game) process in MB, from /proc/self/statm. */
internal fun processRssMb(): Long = runCatching {
    val pages = File("/proc/self/statm").readText().trim().split(' ')[1].toLong()
    pages * android.system.Os.sysconf(android.system.OsConstants._SC_PAGESIZE) / (1024 * 1024)
}.getOrDefault(0L)
