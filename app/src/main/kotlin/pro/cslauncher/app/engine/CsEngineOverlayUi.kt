package pro.cslauncher.app.engine

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import pro.cslauncher.app.ui.screens.SwitchRow
import pro.cslauncher.app.ui.theme.*

/** What the CS Engine's in-game menu and Skin & Cape panel need from the engine activity. */
interface CsEngineMenuHost {
    val menuOpen: MutableState<Boolean>
    val skinOpen: MutableState<Boolean>
    val skinVersion: MutableState<Int>
    val virtualMouse: MutableState<Boolean>
    val controlsHidden: MutableState<Boolean>
    val gyroSettings: MutableState<pro.cslauncher.core.settings.GyroSettings>
    /** State of the floating CS Launcher X logo button, changeable without leaving the game. */
    val showMenuHandle: MutableState<Boolean>
    val menuHandleSizeDp: MutableState<Float>
    fun updateMenuHandle(show: Boolean, sizeDp: Float)
    fun updateGyro(value: pro.cslauncher.core.settings.GyroSettings)
    fun closeOverlays()
    fun showKeyboard()
    fun toggleControls()
    fun toggleVirtualMouse()
    fun editControls()
    fun hudEditor()
    fun openSkin()
    fun exitGame()
    fun forceCloseGame()
    fun report()
    fun engineLabel(): String
    fun profileName(): String
    fun skinSelection(): CsEngineSkins.Selection?
    fun pickSkin(cape: Boolean)
    fun editSkin(action: (CsEngineSkins) -> Unit)
}

/**
 * Layer of the CS control window above the touch controls: the in-game menu and the Skin & Cape panel, drawn in this
 * window (a scrim + glass panel, no extra dialog windows over the engine). Draws nothing and takes no touches while
 * both are closed; the panel only fades/scales its layer, so opening it does not recompose the game overlay.
 */
@Composable
fun CsEngineOverlayUi(host: CsEngineMenuHost) {
    val menu by host.menuOpen
    val skin by host.skinOpen
    if (menu) EngineMenu(host)
    if (skin) SkinPanel(host)
}

@Composable
private fun Scrim(onDismiss: () -> Unit, content: @Composable BoxScope.(progress: Float) -> Unit) {
    val reduce = LocalReduceMotion.current
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val prog by animateFloatAsState(if (shown) 1f else 0f, if (reduce) snap() else tween(170, easing = FastOutSlowInEasing), label = "engineScrim")
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = prog }.background(Color(0x99000000))
            .clickable(remember { MutableInteractionSource() }, null, onClick = onDismiss))
        content(prog)
    }
}

@Composable
private fun BoxScope.Panel(progress: Float, widthDp: Int, content: @Composable ColumnScope.() -> Unit) {
    val screenW = LocalConfiguration.current.screenWidthDp
    Column(Modifier
        .align(Alignment.Center)
        .graphicsLayer { alpha = progress; val sc = 0.94f + 0.06f * progress; scaleX = sc; scaleY = sc }
        .windowInsetsPadding(WindowInsets.safeDrawing)
        .padding(10.dp)
        .width(minOf(widthDp, (screenW * 0.8f).toInt()).coerceAtLeast(300).dp)
        .heightIn(max = (LocalConfiguration.current.screenHeightDp * 0.94f).dp)
        .glass(RoundedCornerShape(26.dp), strong = true, elevation = 10.dp)
        .clickable(remember { MutableInteractionSource() }, null) {}
        .padding(12.dp), content = content)
}

@Composable
private fun EngineMenu(host: CsEngineMenuHost) {
    val p = LocalPalette.current
    var confirmExit by remember { mutableStateOf(false) }
    val mouse by host.virtualMouse
    val hidden by host.controlsHidden
    Scrim({ host.closeOverlays() }) { prog ->
        Panel(prog, 620) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                pro.cslauncher.app.game.CsMenuLogo(36.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        host.profileName().ifBlank { "Game menu" },
                        color = p.text, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                        fontSize = 15.sp, lineHeight = 18.sp, maxLines = 1,
                    )
                    Text(
                        host.engineLabel().ifEmpty { "CS Engine" } + " · game paused",
                        color = p.textMuted, fontSize = 9.5.sp, lineHeight = 12.sp, maxLines = 1,
                    )
                }
                GlassIconButton("close", "Resume", { host.closeOverlays() }, size = 34.dp)
            }
            Spacer(Modifier.height(10.dp))
            if (!confirmExit) {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        pro.cslauncher.app.game.InGameActionCard("keyboard", "Keyboard", "Type in the game", { host.showKeyboard() }, Modifier.weight(1f))
                        pro.cslauncher.app.game.InGameActionCard(
                            "mouse", if (mouse) "Virtual mouse" else "Direct touch",
                            if (mouse) "On · slide to look" else "Off · tap where you aim",
                            { host.toggleVirtualMouse() }, Modifier.weight(1f), active = mouse,
                        )
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        pro.cslauncher.app.game.InGameActionCard(
                            "eye", if (hidden) "Show controls" else "Hide controls",
                            if (hidden) "Overlay is hidden" else "Overlay is visible",
                            { host.toggleControls(); host.closeOverlays() }, Modifier.weight(1f), active = hidden,
                        )
                        pro.cslauncher.app.game.InGameActionCard("edit", "Edit controls", "Touch layout editor", { host.editControls() }, Modifier.weight(1f))
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        pro.cslauncher.app.game.InGameActionCard("layers", "HUD editor", "Move the HUD", { host.hudEditor() }, Modifier.weight(1f))
                        pro.cslauncher.app.game.InGameActionCard("head", "Skin & cape", "Player appearance", { host.openSkin() }, Modifier.weight(1f))
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        pro.cslauncher.app.game.InGameActionCard("send", "Report", "Send a problem report", { host.report() }, Modifier.weight(1f))
                        pro.cslauncher.app.game.InGameActionCard("stop", "Force close", "Stop the engine", { confirmExit = true }, Modifier.weight(1f), danger = true)
                    }
                    pro.cslauncher.app.game.InGameGroup("Gyroscope", "tune") {
                        pro.cslauncher.app.game.GyroSettingsUi(host.gyroSettings.value) { host.updateGyro(it) }
                    }
                    pro.cslauncher.app.game.InGameGroup("Floating menu button", "settings") {
                        SwitchRow(
                            "Show CS Launcher X button", "Drag it anywhere, tap to open this menu",
                            host.showMenuHandle.value,
                        ) { v -> host.updateMenuHandle(v, host.menuHandleSizeDp.value) }
                        if (host.showMenuHandle.value) {
                            Spacer(Modifier.height(10.dp))
                            Text("Button size", color = p.textSecondary, fontSize = 10.sp, lineHeight = 12.sp)
                            Spacer(Modifier.height(6.dp))
                            GlassSegmented(
                                pro.cslauncher.app.game.menuHandleSizes, host.menuHandleSizeDp.value,
                                { pro.cslauncher.app.game.menuHandleSizeLabel(it) },
                                { v -> host.updateMenuHandle(host.showMenuHandle.value, v) },
                                height = 34.dp,
                            )
                        }
                    }
                    Text(
                        if (mouse) "Virtual mouse: drag anywhere in menus to move the pointer, tap to click."
                        else "Direct touch: tap buttons and slots where they are. In the world, tap a hotbar slot to select it.",
                        color = p.textMuted, fontSize = 9.sp, lineHeight = 12.sp,
                    )
                    Spacer(Modifier.height(2.dp))
                    GlassButton("Resume", { host.closeOverlays() }, Modifier.fillMaxWidth(), style = GlassStyle.PRIMARY, icon = "play", height = 40.dp, fontSize = 12.sp)
                }
            } else {
                Text("Force close the CS Engine?", color = p.text, fontSize = 13.sp)
                Spacer(Modifier.height(4.dp))
                Text("The engine stops immediately. Progress since the last autosave may be lost.", color = p.textSecondary, fontSize = 11.sp, lineHeight = 15.sp)
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassButton("Cancel", { confirmExit = false }, height = 34.dp)
                    GlassButton("Force close", { host.forceCloseGame() }, style = GlassStyle.DANGER, icon = "stop", height = 34.dp)
                }
            }
        }
    }
}

@Composable
private fun SkinPanel(host: CsEngineMenuHost) {
    val p = LocalPalette.current
    val version by host.skinVersion
    var sel by remember { mutableStateOf<CsEngineSkins.Selection?>(null) }
    var loaded by remember { mutableStateOf(false) }
    LaunchedEffect(version) { sel = withContext(Dispatchers.IO) { host.skinSelection() }; loaded = true }
    val s = sel
    Scrim({ host.closeOverlays() }) { prog ->
        Panel(prog, 560) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                GlassTitle("Skin & cape", fontSize = 14.sp, modifier = Modifier.weight(1f))
                GlassIconButton("close", "Close", { host.closeOverlays() }, size = 32.dp)
            }
            Spacer(Modifier.height(8.dp))
            if (loaded && s == null) {
                Text("This profile's folder is not available.", color = p.textMuted, fontSize = 11.sp)
                return@Panel
            }
            Row(Modifier.verticalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SkinFace(s?.skin?.absolutePath, version, Modifier.size(84.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(when {
                        s == null -> ""
                        s.ownSkin -> "This profile uses its own skin."
                        s.skin != null -> "Using your account's skin (Accounts → skin)."
                        else -> "Default skin. Choose a 64×64 PNG for this profile."
                    }, color = p.textSecondary, fontSize = 10.sp, lineHeight = 13.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        GlassButton("Choose skin", { host.pickSkin(false) }, icon = "upload", height = 32.dp, fontSize = 10.sp)
                        if (s?.ownSkin == true) GlassButton("Use account skin", { host.editSkin { it.clearSkin() } }, icon = "refresh", height = 32.dp, fontSize = 10.sp)
                    }
                    if (s?.ownSkin == true) GlassSegmented(listOf(false, true), s.slim, { if (it) "Slim (Alex)" else "Classic (Steve)" },
                        { slim -> host.editSkin { it.setSlim(slim) } }, height = 30.dp)
                    Text(when {
                        s == null -> ""
                        s.capeOff -> "Capes are hidden for this profile."
                        s.ownCape -> "This profile has its own cape."
                        s.cape != null -> "Using your account's cape."
                        else -> "No cape. Choose a 64×32 PNG."
                    }, color = p.textSecondary, fontSize = 10.sp, lineHeight = 13.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        GlassButton("Choose cape", { host.pickSkin(true) }, icon = "upload", height = 32.dp, fontSize = 10.sp)
                        if (s?.ownCape == true) GlassButton("Remove", { host.editSkin { it.clearCape() } }, icon = "trash", height = 32.dp, fontSize = 10.sp)
                        Spacer(Modifier.weight(1f))
                        Text("Show cape", color = p.textSecondary, fontSize = 10.sp)
                        Spacer(Modifier.width(6.dp))
                        GlassSwitch(s?.capeOff != true, { on -> host.editSkin { it.setCapeOff(!on) } })
                    }
                    Text("Changes apply right away and on every launch of this profile. Microsoft accounts keep their official skin online.",
                        color = p.textMuted, fontSize = 9.sp, lineHeight = 12.sp)
                }
            }
        }
    }
}

/** The face (with hat layer) of a skin PNG, pixel-sharp. */
@Composable
private fun SkinFace(path: String?, version: Int, modifier: Modifier) {
    val p = LocalPalette.current
    var img by remember { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(path, version) {
        img = if (path == null) null else withContext(Dispatchers.IO) {
            runCatching {
                val b = BitmapFactory.decodeFile(path) ?: return@runCatching null
                val face = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
                val c = android.graphics.Canvas(face)
                c.drawBitmap(b, android.graphics.Rect(8, 8, 16, 16), android.graphics.Rect(0, 0, 8, 8), null)
                if (b.width >= 48) c.drawBitmap(b, android.graphics.Rect(40, 8, 48, 16), android.graphics.Rect(0, 0, 8, 8), null)
                b.recycle()
                face.asImageBitmap()
            }.getOrNull()
        }
    }
    Box(modifier.clip(RoundedCornerShape(16.dp)).background(p.text.copy(alpha = 0.06f)), contentAlignment = Alignment.Center) {
        val i = img
        if (i == null) AppIcon("head", size = 36.dp, tint = p.textMuted)
        else Canvas(Modifier.fillMaxSize().padding(10.dp)) {
            drawImage(i, srcOffset = IntOffset.Zero, srcSize = IntSize(8, 8), dstSize = IntSize(size.width.toInt(), size.height.toInt()), filterQuality = FilterQuality.None)
        }
    }
}
