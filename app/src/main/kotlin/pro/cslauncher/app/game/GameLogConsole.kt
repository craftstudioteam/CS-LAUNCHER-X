package pro.cslauncher.app.game

import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.view.Window
import android.view.WindowManager
import androidx.annotation.RequiresApi
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import pro.cslauncher.app.ui.theme.*
import java.io.File

/** What the full-screen log console needs from the game screen. */
interface GameLogHost {
    val gameLog: File
    val rendererLog: File?
    /** True until the game presents its first frames. */
    val starting: Boolean
    /** Writes all Java threads' stacks into the game log (for reports when the game seems stuck). */
    fun dumpThreads(onDone: (Int) -> Unit)
}

private enum class ConsoleSource(val label: String) { GAME("Minecraft"), RENDERER("GPU Driver") }

/**
 * Cyber-Terminal Holographic Game Log Console.
 * Displays streaming Minecraft console output line-by-line with rich syntax highlighting,
 * live stage indicators, and smooth animations.
 */
@Composable
fun GameLogConsole(
    host: GameLogHost,
    onClose: () -> Unit,
    onUserAction: () -> Unit = {},
    useDialog: Boolean = true
) {
    if (useDialog) {
        Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
            val view = LocalView.current
            val window = (view.parent as? DialogWindowProvider)?.window
            var blurred by remember { mutableStateOf(false) }
            val density = LocalContext.current.resources.displayMetrics.density
            DisposableEffect(window) {
                if (window != null) blurred = ConsoleWindow.setUp(window, (16 * density).toInt())
                onDispose {}
            }
            ConsoleContent(host, blurred, onClose, onUserAction)
        }
    } else {
        ConsoleContent(host, blurred = false, onClose = onClose, onUserAction = onUserAction)
    }
}

/** Window set-up for the console dialog: full screen, immersive like the game, blur behind when the system allows it. */
internal object ConsoleWindow {
    fun setUp(w: Window, blurRadiusPx: Int): Boolean {
        w.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
        w.setBackgroundDrawable(ColorDrawable(android.graphics.Color.TRANSPARENT))
        w.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) w.attributes = w.attributes.apply {
            layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                                        else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        WindowCompat.setDecorFitsSystemWindows(w, false)
        WindowInsetsControllerCompat(w, w.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars()); systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Blur31.apply(w, blurRadiusPx) else false
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private object Blur31 {
        fun apply(w: Window, radius: Int): Boolean {
            if (!w.windowManager.isCrossWindowBlurEnabled) return false
            w.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
            w.attributes = w.attributes.apply { blurBehindRadius = radius }
            return true
        }
    }
}

@Composable
private fun ConsoleContent(
    host: GameLogHost,
    blurred: Boolean,
    onClose: () -> Unit,
    onUserAction: () -> Unit
) {
    val ctx = LocalContext.current
    val p = LocalPalette.current
    val reduce = LocalReduceMotion.current
    var source by remember { mutableStateOf(ConsoleSource.GAME) }
    var problemsOnly by remember { mutableStateOf(false) }
    var follow by remember { mutableStateOf(true) }
    var lines by remember { mutableStateOf(emptyList<String>()) }
    var starting by remember { mutableStateOf(host.starting) }
    var quietSec by remember { mutableIntStateOf(0) }
    var searchQuery by remember { mutableStateOf("") }
    val list = rememberLazyListState()
    val file = if (source == ConsoleSource.GAME) host.gameLog else host.rendererLog

    LaunchedEffect(file, problemsOnly) {
        while (isActive) {
            val all = withContext(Dispatchers.IO) { file?.let { tailLines(it, 250_000) } ?: emptyList() }
            lines = (if (problemsOnly) all.filter(::isLogProblem) else all).takeLast(1000)
            starting = host.starting
            quietSec = host.gameLog.lastModified().takeIf { it > 0 }?.let { ((System.currentTimeMillis() - it) / 1000).toInt() } ?: 0
            delay(500)
        }
    }

    val filteredLines = remember(lines, searchQuery) {
        if (searchQuery.isBlank()) lines
        else lines.filter { it.contains(searchQuery, ignoreCase = true) }
    }

    val errorCount = remember(lines) { lines.count { isLogError(it) } }
    val warnCount = remember(lines) { lines.count { isLogWarn(it) } }

    LaunchedEffect(filteredLines.size, follow) {
        if (follow && filteredLines.isNotEmpty()) {
            list.scrollToItem(filteredLines.size - 1)
        }
    }
    fun act(f: () -> Unit) { onUserAction(); f() }

    // Cyber-Glass Container
    Box(
        Modifier.fillMaxSize()
            .background(Color(if (blurred) 0xCC090C14 else 0xEA090C14))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
    ) {
        Column(
            Modifier.fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 10.dp, vertical = 8.dp)
        ) {
            // ==================== 1. CYBER TERMINAL HEADER ====================
            Row(
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0x350E121E))
                    .border(1.dp, Color(0x28FFFFFF), RoundedCornerShape(12.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier.size(28.dp).clip(CircleShape).background(p.accent.copy(alpha = 0.2f)),
                    contentAlignment = Alignment.Center
                ) {
                    AppIcon("terminal", size = 15.dp, tint = p.accent)
                }
                Spacer(Modifier.width(8.dp))
                Column {
                    Text("CS Live Terminal", color = Color.White, fontFamily = AppFont, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    Text(if (starting) "Booting Minecraft runtime…" else "Game session active", color = p.textMuted, fontSize = 9.sp)
                }
                Spacer(Modifier.width(10.dp))
                CyberStatusPill(if (starting) "STARTING" else "ONLINE", if (starting) p.warning else p.accent, pulse = starting && !reduce)
                Spacer(Modifier.weight(1f))

                // Stats badges
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    BadgeChip("${lines.size} lines", Color(0x30FFFFFF), Color.White)
                    if (errorCount > 0) BadgeChip("$errorCount ERR", Color(0x35FF453A), Color(0xFFFF453A))
                    if (warnCount > 0) BadgeChip("$warnCount WARN", Color(0x30FF9F0A), Color(0xFFFF9F0A))
                }

                Spacer(Modifier.width(8.dp))
                GlassSegmented(
                    ConsoleSource.entries,
                    source,
                    { it.label },
                    { act { source = it } },
                    enabled = { it == ConsoleSource.GAME || host.rendererLog != null },
                    icon = { if (it == ConsoleSource.GAME) "grass" else "bolt" },
                    height = 28.dp
                )
                Spacer(Modifier.width(6.dp))
                GlassIconButton("close", "Close log", onClose, size = 30.dp)
            }

            Spacer(Modifier.height(6.dp))

            // ==================== 2. QUICK TOOLBAR & FILTER ====================
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Filter bar
                Box(Modifier.weight(1f).height(32.dp)) {
                    GlassTextField(searchQuery, { searchQuery = it }, placeholder = "Filter output…", leadingIcon = "search")
                }

                GlassButton(
                    if (problemsOnly) "Problems" else "All",
                    { act { problemsOnly = !problemsOnly } },
                    style = if (problemsOnly) GlassStyle.SELECTED else GlassStyle.GLASS,
                    height = 32.dp,
                    fontSize = 10.sp,
                    icon = "warning"
                )
                GlassButton(
                    if (follow) "Auto-scroll" else "Paused",
                    { act { follow = !follow } },
                    style = if (follow) GlassStyle.PRIMARY else GlassStyle.GLASS,
                    height = 32.dp,
                    fontSize = 10.sp,
                    icon = if (follow) "play" else "pause"
                )
                GlassButton(
                    "Copy",
                    {
                        act {
                            ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Minecraft log", lines.joinToString("\n")))
                            android.widget.Toast.makeText(ctx, "Copied ${lines.size} lines", android.widget.Toast.LENGTH_SHORT).show()
                        }
                    },
                    height = 32.dp,
                    fontSize = 10.sp,
                    icon = "copy"
                )
                GlassButton(
                    "Threads",
                    {
                        act {
                            host.dumpThreads { n -> android.widget.Toast.makeText(ctx, if (n >= 0) "Dumped $n threads" else "Game not running", android.widget.Toast.LENGTH_SHORT).show() }
                        }
                    },
                    height = 32.dp,
                    fontSize = 10.sp,
                    icon = "list"
                )
            }

            if (starting) {
                Spacer(Modifier.height(6.dp))
                CyberLoadingScanline(reduce)
            }

            if (starting && quietSec >= 30) {
                Spacer(Modifier.height(4.dp))
                Text(
                    "No new output for ${quietSec}s. Big modpacks load silently for a few minutes on Android; please wait before closing.",
                    color = p.warning,
                    fontSize = 10.sp
                )
            }

            Spacer(Modifier.height(6.dp))

            // ==================== 3. LINE-BY-LINE STREAMING TERMINAL ====================
            Box(
                Modifier.weight(1f)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xD906080F))
                    .border(1.dp, Color(0x1FFFFFFF), RoundedCornerShape(10.dp))
                    .padding(horizontal = 8.dp, vertical = 6.dp)
            ) {
                if (filteredLines.isEmpty()) {
                    Text(
                        if (file?.isFile == true) "No matching lines" else "Connecting to Minecraft process stdout/stderr…",
                        color = p.textMuted,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.align(Alignment.Center)
                    )
                }

                LazyColumn(state = list, modifier = Modifier.fillMaxSize()) {
                    itemsIndexed(filteredLines, key = { index, _ -> index }) { idx, line ->
                        AnimatedLogLine(idx + 1, line)
                    }
                }
            }
        }
    }
}

/** Individual animated log line with monospaced line number and syntax coloring. */
@Composable
private fun AnimatedLogLine(lineNum: Int, line: String) {
    val isErr = remember(line) { isLogError(line) }
    val isWrn = remember(line) { isLogWarn(line) }
    val isMcStage = remember(line) { isMinecraftStage(line) }

    val bgColor = when {
        isErr -> Color(0x22FF453A)
        isWrn -> Color(0x18FF9F0A)
        isMcStage -> Color(0x1400E5FF)
        else -> Color.Transparent
    }

    val textColor = when {
        isErr -> Color(0xFFFF6961)
        isWrn -> Color(0xFFFFB340)
        isMcStage -> Color(0xFF64D2FF)
        else -> Color(0xFFD6D9E0)
    }

    Row(
        Modifier.fillMaxWidth()
            .then(if (bgColor != Color.Transparent) Modifier.background(bgColor, RoundedCornerShape(3.dp)) else Modifier)
            .padding(vertical = 1.dp, horizontal = 2.dp),
        verticalAlignment = Alignment.Top
    ) {
        // Line number
        Text(
            "%03d".format(lineNum % 1000),
            color = Color(0x40FFFFFF),
            fontSize = 9.sp,
            lineHeight = 12.sp,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.width(26.dp)
        )
        Spacer(Modifier.width(4.dp))
        // Content
        Text(
            line,
            color = textColor,
            fontSize = 10.sp,
            lineHeight = 13.sp,
            fontFamily = FontFamily.Monospace,
            softWrap = true
        )
    }
}

@Composable
private fun CyberStatusPill(text: String, color: Color, pulse: Boolean) {
    val a = if (pulse) rememberInfiniteTransition(label = "pulse").animateFloat(0.4f, 1f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "a").value else 1f
    Row(
        Modifier.clip(RoundedCornerShape(6.dp))
            .background(color.copy(alpha = 0.16f))
            .border(1.dp, color.copy(alpha = 0.5f), RoundedCornerShape(6.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(5.dp).clip(CircleShape).background(color.copy(alpha = a)))
        Spacer(Modifier.width(4.dp))
        Text(text, color = color, fontFamily = AppFont, fontWeight = FontWeight.Bold, fontSize = 9.sp)
    }
}

@Composable
private fun BadgeChip(label: String, bg: Color, fg: Color) {
    Box(
        Modifier.clip(RoundedCornerShape(4.dp))
            .background(bg)
            .padding(horizontal = 5.dp, vertical = 2.dp)
    ) {
        Text(label, color = fg, fontSize = 9.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
    }
}

@Composable
private fun CyberLoadingScanline(reduce: Boolean) {
    val accent = LocalPalette.current.accent
    val t = if (reduce) 0.5f else rememberInfiniteTransition(label = "load").animateFloat(0f, 1f, infiniteRepeatable(tween(1400, easing = LinearEasing)), label = "t").value
    Box(
        Modifier.fillMaxWidth().height(2.5.dp)
            .clip(RoundedCornerShape(1.dp))
            .background(Color(0x18FFFFFF))
            .drawBehind {
                val barW = size.width * 0.35f
                val x = (size.width + barW) * t - barW
                drawRoundRect(
                    Brush.horizontalGradient(
                        listOf(Color.Transparent, accent, Color.White, accent, Color.Transparent),
                        startX = x,
                        endX = x + barW
                    ),
                    topLeft = Offset(x, 0f),
                    size = androidx.compose.ui.geometry.Size(barW, size.height)
                )
            }
    )
}

internal fun isLogError(l: String): Boolean {
    val u = l.uppercase()
    return "ERROR" in u || "FATAL" in u || "EXCEPTION" in u || l.trimStart().startsWith("at ") || "CAUSED BY" in u
}

internal fun isLogWarn(l: String): Boolean {
    val u = l.uppercase()
    return "WARN" in u && !isLogError(l)
}

internal fun isMinecraftStage(l: String): Boolean {
    return l.contains("[Render thread") || l.contains("Minecraft") || l.contains("FabricLoader") || l.contains("Forge") || l.contains("LWJGL")
}

internal fun isLogProblem(l: String): Boolean = isLogError(l) || isLogWarn(l)

internal fun logLineColor(l: String): Color {
    return when {
        isLogError(l) -> Color(0xFFFF6961)
        isLogWarn(l) -> Color(0xFFFFB340)
        isMinecraftStage(l) -> Color(0xFF64D2FF)
        else -> Color(0xFFD6D9E0)
    }
}
