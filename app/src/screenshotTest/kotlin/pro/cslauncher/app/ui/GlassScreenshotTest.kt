package pro.cslauncher.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import com.android.resources.ScreenOrientation
import org.junit.Rule
import org.junit.Test
import pro.cslauncher.app.ui.screens.*
import pro.cslauncher.app.ui.theme.*

/**
 * Renders the glass kit (every control in every state), the icon set and the real in-game menu on a phone-landscape
 * canvas, so the look can be reviewed without a device. Run: ./gradlew :app:recordPaparazziDebug -Ppaparazzi
 */
class GlassScreenshotTest {
    @get:Rule
    val paparazzi = Paparazzi(
        deviceConfig = DeviceConfig.PIXEL_5.copy(screenWidth = 2340, screenHeight = 1080, orientation = ScreenOrientation.LANDSCAPE, softButtons = false),
        theme = "android:Theme.Material.NoActionBar",
        maxPercentDifference = 100.0,
    )

    private fun shot(content: @Composable () -> Unit) = paparazzi.snapshot {
        CompositionLocalProvider(androidx.compose.ui.platform.LocalInspectionMode provides true) {
            CsTheme(reduceTransparency = false, reduceMotion = true) {
                GlassBackdrop(animated = false) { content() }
            }
        }
    }

    @Test fun kitSheet() = shot {
        Row(Modifier.fillMaxSize().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                GradientText("Glass kit", fontSize = 22.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassButton("Glass", {}, icon = "list")
                    GlassButton("Primary", {}, style = GlassStyle.PRIMARY, icon = "check")
                    GlassButton("Play", {}, style = GlassStyle.SUCCESS, icon = "play")
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassButton("Delete", {}, style = GlassStyle.DANGER, icon = "trash")
                    GlassButton("Selected", {}, style = GlassStyle.SELECTED)
                    GlassButton("Disabled", {}, enabled = false)
                    GlassIconButton("settings", "Settings", {})
                }
                GlassSegmented(listOf("Mods", "Packs", "Shaders", "Modpacks"), "Packs", { it }, {}, icon = { mapOf("Mods" to "pickaxe", "Packs" to "painting", "Shaders" to "sun", "Modpacks" to "chest")[it] })
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    GlassSwitch(true, {}); GlassSwitch(false, {}); GlassSwitch(true, {}, enabled = false)
                    GlassBadge("READY"); GlassBadge("OFFLINE", DarkGlass.warning); GlassBadge("FAILED", DarkGlass.danger, icon = "warning")
                }
                GlassSlider(0.62f, {}, 0f..1f, Modifier.fillMaxWidth())
                GlassTextField("", {}, Modifier.fillMaxWidth(), placeholder = "Search mods", leadingIcon = "search")
                GlassTextField("hunter2", {}, Modifier.fillMaxWidth(), label = "Password", secret = true)
                GlassProgress(0.42f, Modifier.fillMaxWidth())
                GlassProgress(null, Modifier.fillMaxWidth())
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                GlassCard(Modifier.fillMaxWidth(), strong = true) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ArtSlot(48.dp) { ArtIcon("bolt", size = 30.dp) }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            GlassTitle("OptiFine 1.21.11", fontSize = 14.sp)
                            Text("1.21.11 · OptiFine HD_U_J9", color = DarkGlass.textSecondary, fontSize = 10.sp)
                        }
                        GlassIconButton("edit", "Edit", {}, size = 34.dp)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    DownloadOrb(0.64f, DlPhase.ACTIVE, size = 64.dp, showPercent = true)
                    DownloadOrb(1f, DlPhase.DONE, size = 48.dp)
                    DownloadOrb(0.3f, DlPhase.FAILED, size = 48.dp)
                    DownloadOrb(null, DlPhase.IDLE, size = 48.dp)
                    Column(Modifier.weight(1f)) { FlowProgress(0.64f, DlPhase.ACTIVE); Spacer(Modifier.height(8.dp)); FlowProgress(null, DlPhase.ACTIVE) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    listOf("pickaxe" to "Mods", "painting" to "Packs", "world" to "Worlds", "chest" to "Modpacks", "record" to "Videos").forEachIndexed { i, (ic, l) ->
                        GlassTile(ic, l, {}, Modifier.weight(1f), tint = tintFor(ic), active = i == 2)
                    }
                }
                EmptyState("download", "Nothing downloading", "Installs and repairs show their progress here.")
            }
        }
    }

    /**
     * UV check for the 2D skin renderer: every body part of a synthetic skin has its own colour, so a part taken from the
     * wrong place or drawn on the wrong side shows up. Front: viewer's left arm green, right arm yellow, left leg cyan,
     * right leg magenta. Back: left arm olive, right arm dark green, left leg purple, right leg teal, orange cape.
     */
    @Test fun skinRender() = shot {
        fun skin(slim: Boolean): androidx.compose.ui.graphics.ImageBitmap {
            val b = android.graphics.Bitmap.createBitmap(64, 64, android.graphics.Bitmap.Config.ARGB_8888)
            val c = android.graphics.Canvas(b); val pt = android.graphics.Paint()
            val aw = if (slim) 3 else 4
            fun r(x: Int, y: Int, w: Int, h: Int, col: Long) { pt.color = col.toInt(); c.drawRect(x.toFloat(), y.toFloat(), (x + w).toFloat(), (y + h).toFloat(), pt) }
            r(8, 8, 8, 8, 0xFFE53935); r(40, 11, 8, 2, 0xFF212121)                 // face + hat band (overlay)
            r(20, 20, 8, 12, 0xFF1E88E5); r(44, 20, aw, 12, 0xFF43A047); r(36, 52, aw, 12, 0xFFFDD835)
            r(4, 20, 4, 12, 0xFF00ACC1); r(20, 52, 4, 12, 0xFFD81B60)
            r(24, 8, 8, 8, 0xFF7F0000); r(32, 20, 8, 12, 0xFF0D2A6B)
            r(if (slim) 51 else 52, 20, aw, 12, 0xFF1B5E20); r(if (slim) 43 else 44, 52, aw, 12, 0xFF827717)
            r(12, 20, 4, 12, 0xFF00695C); r(28, 52, 4, 12, 0xFF6A1B9A)
            return b.asImageBitmap()
        }
        val cape = android.graphics.Bitmap.createBitmap(64, 32, android.graphics.Bitmap.Config.ARGB_8888).also { b ->
            android.graphics.Canvas(b).drawRect(1f, 1f, 11f, 17f, android.graphics.Paint().apply { color = 0xFFFB8C00.toInt() })
        }.asImageBitmap()
        Row(Modifier.fillMaxSize().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            SkinFace(skin(false), 72.dp)
            listOf(false, true).forEach { slim ->
                SkinBody2D(skin(slim), slim, cape, back = false, modifier = Modifier.width(110.dp).fillMaxHeight())
                SkinBody2D(skin(slim), slim, cape, back = true, modifier = Modifier.width(110.dp).fillMaxHeight())
            }
        }
    }

    /** The owner's MojoLauncher layout (c.json, format v9) imported and drawn by the real in-game overlay view at 800×360 dp. */
    @Test fun importedMojoLayoutInGame() {
        val json = java.io.File("../core/src/test/resources/fixtures/mojo-layout-v9.json").readText()
        val layout = pro.cslauncher.core.controls.ControlLayoutCodec.decodeWithReport(json, "c", "c.json").layout
        val sink = object : pro.cslauncher.core.controls.InputSink {
            override fun key(key: Int, action: Int, mods: Int) {}
            override fun mouseButton(button: Int, pressed: Boolean, mods: Int) {}
            override fun scroll(dx: Double, dy: Double) {}
            override fun cursorDelta(dx: Float, dy: Float) {}
            override fun cursorAbsolute(x: Float, y: Float) {}
            override fun command(action: pro.cslauncher.core.controls.InputAction) {}
        }
        val engine = pro.cslauncher.core.controls.TouchEngine(layout, pro.cslauncher.core.controls.Geometry(2400, 1080, 3f), pro.cslauncher.core.settings.TouchSettings(), sink)
        val cursor = pro.cslauncher.core.controls.DynamicCursor(pro.cslauncher.core.settings.CursorSettings())
        val view = pro.cslauncher.app.game.TouchOverlayView(paparazzi.context, engine, cursor).apply { fps = 58; setBackgroundColor(0xFF3B5B2E.toInt()) }
        paparazzi.snapshot(view)
    }

    /** Default touch controls drawn by the real Android overlay over the studio's landscape artwork. */
    @Test fun gameDefaultControls() {
        val layout = pro.cslauncher.core.controls.DefaultLayouts.defaultTouch()
        val sink = object : pro.cslauncher.core.controls.InputSink {
            override fun key(key: Int, action: Int, mods: Int) {}
            override fun mouseButton(button: Int, pressed: Boolean, mods: Int) {}
            override fun scroll(dx: Double, dy: Double) {}
            override fun cursorDelta(dx: Float, dy: Float) {}
            override fun cursorAbsolute(x: Float, y: Float) {}
            override fun command(action: pro.cslauncher.core.controls.InputAction) {}
        }
        val engine = pro.cslauncher.core.controls.TouchEngine(layout, pro.cslauncher.core.controls.Geometry(2340, 1080, 3f), pro.cslauncher.core.settings.TouchSettings(), sink)
        val cursor = pro.cslauncher.core.controls.DynamicCursor(pro.cslauncher.core.settings.CursorSettings())
        val view = pro.cslauncher.app.game.TouchOverlayView(paparazzi.context, engine, cursor).apply {
            background = androidx.core.content.ContextCompat.getDrawable(paparazzi.context, pro.cslauncher.app.R.drawable.control_studio_scene)
            showMenuHandle = false
        }
        paparazzi.snapshot(view)
    }

    @Test fun dialog() = shot {
        Box(Modifier.fillMaxSize()) {
            GlassDialog({}, "Delete profile?", icon = "trash", tint = Tint.RED, widthFraction = 0.5f, buttons = {
                GlassButton("Cancel", {}, height = 34.dp)
                GlassButton("Delete", {}, style = GlassStyle.DANGER, icon = "trash", height = 34.dp)
            }) {
                Text("The profile is removed from the list. Its worlds, mods and settings stay in the game folder.", color = DarkGlass.textSecondary, fontSize = 11.sp, lineHeight = 15.sp)
            }
        }
    }

    @Test fun iconSheet() = shot {
        Column(Modifier.padding(16.dp)) {
            GradientText("Icons", fontSize = 18.sp)
            iconNames.chunked(14).forEach { row ->
                Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEach { n ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            ArtSlot(44.dp) { ArtIcon(n, size = 28.dp) }
                            IconChip(n, tintFor(n), 26.dp, Modifier.padding(top = 4.dp))
                            Text(n, color = DarkGlass.textSecondary, fontSize = 8.sp)
                        }
                    }
                }
            }
        }
    }

    internal class FakeGame : pro.cslauncher.app.game.GameMenuHost {
        override val settings = androidx.compose.runtime.mutableStateOf(pro.cslauncher.core.settings.LauncherSettings())
        override fun applySettings(s: pro.cslauncher.core.settings.LauncherSettings) { settings.value = s }
        override fun closeMenu() {}
        override fun controlsHidden() = false
        override fun toggleControls() {}
        override fun showKeyboard() {}
        override fun editControls() {}
        override fun tapKey(key: Int) {}
        override fun recording() = true
        override fun recordingPaused() = false
        override fun togglePause() {}
        override fun toggleRecording() {}
        override fun layouts() = pro.cslauncher.core.controls.DefaultLayouts.all()
        override fun currentLayoutId() = "default-touch"
        override fun switchLayout(id: String) {}
        override fun defaultLayoutId() = "default-touch"
        override fun setDefaultLayout(id: String) {}
        override fun openLog() {}
        override fun quitGame() {}
        override fun forceStop() {}
        override val gameLog = java.io.File("/nonexistent")
        override val rendererLog: java.io.File? = null
        override fun infoLines() = listOf("Frame rate" to "58 FPS", "Game process memory" to "1630 MB", "Device memory free" to "2.1 GB",
            "Renderer" to "MobileGlues", "Java" to "25", "Render resolution" to "1755x810")
    }

    private fun gameShot(tab: pro.cslauncher.app.game.GameMenuTab) = paparazzi.snapshot {
        CompositionLocalProvider(androidx.compose.ui.platform.LocalInspectionMode provides true) {
            CsTheme(reduceTransparency = false, reduceMotion = true) {
                // Stand-in for the live game surface: sky over grass.
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF7FB6FF), Color(0xFFB5D8FF), Color(0xFF5DAA3C), Color(0xFF3F7F2A))))) {
                    pro.cslauncher.app.game.GameMenu(FakeGame(), open = true, initialTab = tab)
                }
            }
        }
    }

    @Test fun gameMenuQuick() = gameShot(pro.cslauncher.app.game.GameMenuTab.QUICK)
    @Test fun gameWorldHost() {
        val h = pro.cslauncher.app.hosting.WorldHost
        h.prepare("1.20.4")
        h.onLogLine("[cs-host] published=true port=43117")
        try { gameShot(pro.cslauncher.app.game.GameMenuTab.HOSTING) } finally { h.prepare(null) }
    }
    @Test fun gameMenuControls() = gameShot(pro.cslauncher.app.game.GameMenuTab.CONTROLS)
    @Test fun gameMenuLog() = gameShot(pro.cslauncher.app.game.GameMenuTab.LOG)
    @Test fun gameMenuInfo() = gameShot(pro.cslauncher.app.game.GameMenuTab.INFO)
}

/** Smaller landscape canvas catches clipped navigation and host actions. */
class SmallGameMenuScreenshotTest {
    @get:Rule val paparazzi = Paparazzi(
        deviceConfig = DeviceConfig.PIXEL_5.copy(screenWidth = 1280, screenHeight = 720,
            orientation = ScreenOrientation.LANDSCAPE, softButtons = false),
        theme = "android:Theme.Material.NoActionBar", maxPercentDifference = 100.0,
    )
    @Test fun smallWorldHost() {
        val h = pro.cslauncher.app.hosting.WorldHost
        h.prepare("1.20.4")
        h.onLogLine("[cs-host] published=true port=43117")
        try {
            paparazzi.snapshot {
                CompositionLocalProvider(androidx.compose.ui.platform.LocalInspectionMode provides true) {
                    CsTheme(reduceTransparency = false, reduceMotion = true) {
                        Box(Modifier.fillMaxSize().background(Color(0xFF41615A))) {
                            pro.cslauncher.app.game.GameMenu(GlassScreenshotTest.FakeGame(), open = true,
                                initialTab = pro.cslauncher.app.game.GameMenuTab.HOSTING)
                        }
                    }
                }
            }
        } finally { h.prepare(null) }
    }
}
