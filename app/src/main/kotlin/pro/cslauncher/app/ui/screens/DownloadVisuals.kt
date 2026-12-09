package pro.cslauncher.app.ui.screens

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import pro.cslauncher.app.install.InstallJob
import pro.cslauncher.app.install.JobStatus
import pro.cslauncher.app.ui.theme.*
import kotlin.math.PI
import kotlin.math.sin

enum class DlPhase { ACTIVE, DONE, FAILED, IDLE }

fun InstallJob.phase(): DlPhase = when (status) {
    JobStatus.QUEUED, JobStatus.RUNNING -> DlPhase.ACTIVE
    JobStatus.DONE -> DlPhase.DONE
    JobStatus.FAILED -> DlPhase.FAILED
    JobStatus.CANCELLED -> DlPhase.IDLE
}

private fun phaseTint(phase: DlPhase) = when (phase) { DlPhase.ACTIVE -> Tint.MINT; DlPhase.DONE -> Tint.MINT; DlPhase.FAILED -> Tint.RED; DlPhase.IDLE -> Tint.SLATE }

/** Capsule download bar coloured by phase (accent while running, green when done, red when failed). */
@Composable
fun FlowProgress(fraction: Float?, phase: DlPhase, modifier: Modifier = Modifier, height: Dp = 10.dp) {
    val t = phaseTint(phase)
    GlassProgress(if (phase == DlPhase.DONE) 1f else fraction, modifier.semantics { contentDescription = fraction?.let { "${(it * 100).toInt()} percent" } ?: "In progress" },
        height = height, brush = Brush.horizontalGradient(listOf(t.a, t.b)))
}

/**
 * Circular download indicator: an accent ring fills with progress (a short arc spins only when the size is unknown)
 * around a glass core with a glyph. The check mark pops once when a job finishes. Motion is read in the draw phase
 * only, so a running download never recomposes this every frame.
 */
@Composable
fun DownloadOrb(fraction: Float?, phase: DlPhase, modifier: Modifier = Modifier, size: Dp = 64.dp, showPercent: Boolean = false) {
    val p = LocalPalette.current
    val still = LocalReduceMotion.current || LocalInspectionMode.current
    val ring = when (phase) { DlPhase.FAILED -> p.danger; DlPhase.IDLE -> p.textMuted; else -> p.accent }
    val f = animateFloatAsState(if (phase == DlPhase.DONE) 1f else (fraction ?: 0f).coerceIn(0f, 1f), if (still) snap() else tween(450, easing = FastOutSlowInEasing), label = "orb")
    val spin: State<Float> = if (!still && phase == DlPhase.ACTIVE)
        rememberInfiniteTransition(label = "orb").animateFloat(0f, 360f, infiniteRepeatable(tween(1150, easing = LinearEasing)), label = "spin")
        else remember { mutableFloatStateOf(0f) }
    val pop = remember { Animatable(1f) }
    LaunchedEffect(phase) {
        if (still) return@LaunchedEffect
        when (phase) {
            DlPhase.DONE -> { pop.snapTo(0.7f); pop.animateTo(1f, spring(0.45f, 500f)) }
            DlPhase.FAILED -> { repeat(2) { pop.animateTo(1.06f, tween(60)); pop.animateTo(0.95f, tween(60)) }; pop.animateTo(1f, tween(60)) }
            else -> pop.snapTo(1f)
        }
    }
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val sw = (this.size.minDimension * 0.09f).coerceAtLeast(2.5f)
            val inset = sw / 2
            val arcSize = Size(this.size.width - sw, this.size.height - sw)
            drawArc(Color(0x1FFFFFFF), 0f, 360f, false, Offset(inset, inset), arcSize, style = Stroke(sw))
            if (phase == DlPhase.ACTIVE && fraction == null) {
                rotate(spin.value) { drawArc(ring, 0f, 100f, false, Offset(inset, inset), arcSize, style = Stroke(sw, cap = StrokeCap.Round)) }
            } else if (phase != DlPhase.IDLE && f.value > 0f) {
                rotate(-90f) { drawArc(ring, 0f, 360f * f.value, false, Offset(inset, inset), arcSize, style = Stroke(sw, cap = StrokeCap.Round)) }
                if (!still && phase == DlPhase.ACTIVE) {
                    rotate(spin.value) {
                        drawArc(Color.White.copy(alpha = 0.45f), 0f, 32f, false, Offset(inset, inset), arcSize, style = Stroke(sw * 0.7f, cap = StrokeCap.Round))
                    }
                }
            }
        }
        val core = size * 0.68f
        Box(Modifier.size(core).graphicsLayer { scaleX = pop.value; scaleY = pop.value }.background(Color(0x14FFFFFF), androidx.compose.foundation.shape.CircleShape),
            contentAlignment = Alignment.Center) {
            if (showPercent && phase == DlPhase.ACTIVE && fraction != null)
                Text("${(fraction * 100).toInt()}%", color = p.text, fontFamily = AppFont, fontWeight = FontWeight.Bold, fontSize = (size.value * 0.17f).sp, lineHeight = (size.value * 0.2f).sp, maxLines = 1)
            else {
                val icon = when (phase) { DlPhase.DONE -> "check"; DlPhase.FAILED -> "warning"; else -> "download" }
                AppIcon(icon, size = core * 0.48f, tint = when (phase) { DlPhase.DONE -> p.accent; DlPhase.FAILED -> p.danger; DlPhase.IDLE -> p.textSecondary; else -> p.text })
            }
        }
    }
}

/** Measured transfer rate (bytes/s, files/s) over the last few seconds; null until there is at least a second of data. */
data class TransferRate(val bytesPerSec: Double, val filesPerSec: Double)

@Composable
fun rememberTransferRate(key: String, bytes: Long, files: Int, active: Boolean): TransferRate? {
    val samples = remember(key) { ArrayDeque<Triple<Long, Long, Int>>() }
    var rate by remember(key) { mutableStateOf<TransferRate?>(null) }
    var tick by remember(key) { mutableIntStateOf(0) }
    LaunchedEffect(key, active) { while (active) { delay(1000); tick++ } }
    LaunchedEffect(key, bytes, files, active, tick) {
        if (!active) { rate = null; samples.clear(); return@LaunchedEffect }
        val now = System.nanoTime() / 1_000_000
        samples.addLast(Triple(now, bytes, files))
        while (samples.size > 2 && now - samples.first().first > 6000) samples.removeFirst()
        val f = samples.first(); val dt = (now - f.first) / 1000.0
        if (dt >= 1.0) rate = TransferRate(((bytes - f.second) / dt).coerceAtLeast(0.0), ((files - f.third) / dt).coerceAtLeast(0.0))
    }
    return rate
}

fun formatEta(seconds: Long): String = when {
    seconds < 60 -> "${seconds}s"
    seconds < 3600 -> "${seconds / 60}m ${"%02d".format(seconds % 60)}s"
    else -> "${seconds / 3600}h ${"%02d".format((seconds % 3600) / 60)}m"
}

/** Progress block shared by Home and Downloads: flowing bar, files, size, speed and remaining time. */
@Composable
fun JobProgress(job: InstallJob, modifier: Modifier = Modifier, compact: Boolean = false) {
    val p = LocalPalette.current
    val phase = job.phase()
    val rate = rememberTransferRate(job.versionId, job.bytes, job.finishedFiles, phase == DlPhase.ACTIVE)
    Column(modifier) {
        FlowProgress(job.fraction, phase, height = if (compact) 8.dp else 10.dp)
        Spacer(Modifier.height(5.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            val files = if (job.totalFiles > 0) "${job.finishedFiles}/${job.totalFiles} files" else job.stage
            Text(listOfNotNull(files, job.bytes.takeIf { it > 0 }?.let(::formatBytes), job.failedFiles.takeIf { it > 0 }?.let { "$it failed" }).joinToString(" · "),
                color = p.textSecondary, fontSize = 10.sp, lineHeight = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (phase == DlPhase.ACTIVE && rate != null) {
                val eta = if (rate.filesPerSec > 0.05 && job.totalFiles > job.finishedFiles) ((job.totalFiles - job.finishedFiles) / rate.filesPerSec).toLong() else null
                Text(listOfNotNull(if (rate.bytesPerSec >= 1024) "${formatBytes(rate.bytesPerSec.toLong())}/s" else null, eta?.let { "~${formatEta(it)} left" }).joinToString(" · "),
                    color = p.accent, fontFamily = AppFont, fontWeight = FontWeight.Bold, fontSize = 10.sp, lineHeight = 13.sp, maxLines = 1, modifier = Modifier.padding(start = 8.dp))
            }
        }
    }
}
