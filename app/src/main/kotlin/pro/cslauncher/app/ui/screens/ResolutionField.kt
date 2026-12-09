package pro.cslauncher.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import pro.cslauncher.app.ui.theme.*
import pro.cslauncher.core.settings.Resolutions

/**
 * Resolution setting, MJ-Launcher style: a 25–100 % slider with 5 % steps. The percentage is a *render* scale — the game
 * draws that share of the screen's pixels and the picture is stretched to the whole screen, so a lower value raises the
 * frame rate instead of adding black bars. An exact width × height can still be chosen for players who want a specific
 * size; it then overrides the percentage.
 *
 * [percent] is the stored render scale as a percentage (25..100) and [width]/[height] the optional exact override.
 */
@Composable
fun ResolutionField(
    title: String,
    percent: Int,
    width: Int?,
    height: Int?,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onPercent: (Int) -> Unit,
    onExact: (Int?, Int?) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val p = LocalPalette.current
    val exact = Resolutions.sanitize(width, height)
    val pct = Resolutions.snapPercent(percent)
    val (devW, devH) = devicePixels()
    val value = when {
        exact != null -> "Exact ${exact.label}${if (exact.aspect.isNotEmpty()) " · ${exact.aspect}" else ""}"
        pct >= Resolutions.PERCENT_MAX -> "Native ${Resolutions.sizeFor(pct, devW, devH).label}"
        else -> "${Resolutions.percentLabel(pct)} · ${Resolutions.sizeFor(pct, devW, devH).label}"
    }
    Row(modifier.fillMaxWidth().padding(vertical = 4.dp)
        .glass(SquircleShape(16.dp), fill = p.text.copy(alpha = 0.06f))
        .pressable(scaleTo = 0.97f, onClick = { open = true })
        .semantics { contentDescription = "$title: $value" }
        .padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(34.dp).clip(SquircleShape(11.dp)).background(p.accent.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
            AppIcon(if (exact != null) "image" else "layers", size = 18.dp, tint = p.accent)
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = p.textMuted, fontSize = 9.sp, lineHeight = 11.sp)
            Text(value, color = p.text, fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            subtitle?.let { Text(it, color = p.textSecondary, fontSize = 10.sp, lineHeight = 12.sp, maxLines = 1) }
        }
        Spacer(Modifier.width(6.dp))
        if (exact == null) {
            Box(Modifier.popOnChange(pct, 1.12f).background(p.accent.copy(alpha = 0.16f), PillShape)
                .border(1.dp, p.accent.copy(alpha = 0.34f), PillShape).padding(horizontal = 9.dp, vertical = 3.dp)) {
                Text(Resolutions.percentLabel(pct), color = p.accent, fontWeight = FontWeight.Bold, fontSize = 12.sp, lineHeight = 14.sp)
            }
        } else {
            GlassBadge("EXACT", p.accent)
        }
        Spacer(Modifier.width(6.dp))
        AppIcon("arrow_right", size = 18.dp, tint = p.textSecondary)
    }
    if (open) {
        ResolutionDialog(title, pct, width, height, devW, devH, onDismiss = { open = false }) { newPercent, w, h ->
            if (w != null && h != null) onExact(w, h) else onPercent(newPercent)
            open = false
        }
    }
}

/** Largest and smallest side of this device in pixels (orientation independent, so the preview is stable). */
@Composable
private fun devicePixels(): Pair<Int, Int> {
    val dm = LocalContext.current.resources.displayMetrics
    return maxOf(dm.widthPixels, dm.heightPixels) to minOf(dm.widthPixels, dm.heightPixels)
}

@Composable
private fun ResolutionDialog(
    title: String,
    percent: Int,
    width: Int?,
    height: Int?,
    deviceWidth: Int,
    deviceHeight: Int,
    onDismiss: () -> Unit,
    onApply: (Int, Int?, Int?) -> Unit,
) {
    val p = LocalPalette.current
    var exact by remember { mutableStateOf(Resolutions.sanitize(width, height) != null) }
    var pct by remember { mutableIntStateOf(Resolutions.snapPercent(percent)) }
    var w by remember { mutableStateOf(width?.toString().orEmpty()) }
    var h by remember { mutableStateOf(height?.toString().orEmpty()) }
    var advanced by remember { mutableStateOf(Resolutions.sanitize(width, height) != null) }
    val typed = w.isNotBlank() || h.isNotBlank()
    val custom = Resolutions.sanitize(w.toIntOrNull(), h.toIntOrNull())
    fun digits(s: String) = s.filter(Char::isDigit).take(4)
    val exactValid = !typed || custom != null
    val shownPct = if (exact && custom != null) Resolutions.percentFor(custom.width, custom.height, deviceWidth, deviceHeight) else pct
    val preview = Resolutions.sizeFor(shownPct, deviceWidth, deviceHeight)

    GlassDialog(onDismiss, title, widthFraction = 0.64f, icon = "layers", buttons = {
        GlassButton("Cancel", onDismiss)
        GlassButton("Apply", {
            when {
                exact && typed && custom != null -> onApply(pct, custom.width, custom.height)
                exact && !typed -> onApply(pct, null, null)
                else -> onApply(pct, null, null)
            }
        }, style = GlassStyle.PRIMARY, enabled = exactValid, icon = "check")
    }) {
        // ---------------------------------------------------------------- big animated read-out + screen preview
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.Bottom) {
                    val shown by animateIntAsState(shownPct,
                        if (LocalReduceMotion.current) snap() else spring(0.55f, 380f), label = "bigPct")
                    Text("$shown", color = p.accent, fontWeight = FontWeight.Bold, fontSize = 42.sp, lineHeight = 44.sp)
                    Text("%", color = p.textSecondary, fontSize = 17.sp, lineHeight = 20.sp, modifier = Modifier.padding(bottom = 7.dp, start = 1.dp))
                }
                Text("Render scale", color = p.textSecondary, fontSize = 11.sp, lineHeight = 14.sp)
                Text("Draws ${preview.label} on a ${deviceWidth}×${deviceHeight} screen", color = p.textMuted, fontSize = 10.sp, lineHeight = 13.sp)
            }
            Spacer(Modifier.width(10.dp))
            ScreenPreview(shownPct)
        }
        Spacer(Modifier.height(10.dp))

        // ---------------------------------------------------------------- the slider itself
        Column(Modifier.fillMaxWidth().glass(SquircleShape(18.dp), fill = p.text.copy(alpha = 0.05f)).padding(horizontal = 12.dp, vertical = 10.dp)) {
            PercentSlider(pct, enabled = !exact) { pct = it }
            Row(Modifier.fillMaxWidth().padding(top = 2.dp)) {
                listOf(25, 50, 75, 100).forEach { v ->
                    Text("$v%", color = if (pct == v && !exact) p.accent else p.textMuted, fontSize = 9.sp, lineHeight = 11.sp,
                        textAlign = if (v == 25) TextAlign.Start else if (v == 100) TextAlign.End else TextAlign.Center,
                        modifier = Modifier.weight(1f))
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        FlowRowCompat {
            listOf(25, 50, 75, 100).forEach { v ->
                GlassButton("$v%", { advanced = false; exact = false; pct = v },
                    style = if (!exact && pct == v) GlassStyle.PRIMARY else GlassStyle.GLASS, height = 30.dp, fontSize = 10.sp)
            }
            GlassButton(if (advanced) "Exact size ▴" else "Exact size ▾", { advanced = !advanced },
                style = if (advanced) GlassStyle.SELECTED else GlassStyle.GLASS, height = 30.dp, fontSize = 10.sp, icon = "image")
        }
        AnimatedVisibility(advanced, enter = expandVertically(spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow)) + fadeIn(tween(180)),
            exit = shrinkVertically(tween(160)) + fadeOut(tween(100))) {
            Column {
                Spacer(Modifier.height(8.dp))
                Text("An exact size overrides the percentage on every screen.", color = p.textMuted, fontSize = 10.sp, lineHeight = 13.sp)
                Spacer(Modifier.height(6.dp))
                FlowRowCompat {
                    Resolutions.PRESETS.forEach { preset ->
                        GlassButton(preset.label, { exact = true; w = preset.width.toString(); h = preset.height.toString() },
                            style = if (exact && custom != null && custom.width == preset.width && custom.height == preset.height) GlassStyle.PRIMARY else GlassStyle.GLASS,
                            height = 28.dp, fontSize = 9.sp)
                    }
                }
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    GlassTextField(w, { w = digits(it); exact = true }, Modifier.width(104.dp), label = "Width", placeholder = "1280")
                    Text("×", color = p.textSecondary, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 7.dp))
                    GlassTextField(h, { h = digits(it); exact = true }, Modifier.width(104.dp), label = "Height", placeholder = "720")
                    Spacer(Modifier.width(8.dp))
                    GlassButton("Use %", { exact = false; w = ""; h = "" }, style = if (!exact) GlassStyle.SELECTED else GlassStyle.GLASS,
                        height = 30.dp, fontSize = 10.sp, icon = "layers")
                }
                Spacer(Modifier.height(4.dp))
                when {
                    !typed -> Text("Nothing typed: Apply keeps the percentage.", color = p.textMuted, fontSize = 10.sp, lineHeight = 13.sp)
                    custom == null -> Text("Both sides must be between ${Resolutions.MIN_SIDE} and ${Resolutions.MAX_SIDE} pixels.",
                        color = p.warning, fontSize = 10.sp, lineHeight = 13.sp)
                    else -> Text("${custom.label} · ${custom.aspect}${if (Resolutions.preset(custom.width, custom.height) == null) " · custom" else ""}" +
                        if (custom.width != (w.toIntOrNull() ?: custom.width) || custom.height != (h.toIntOrNull() ?: custom.height)) " · odd side rounded down" else "",
                        color = p.accent, fontSize = 10.sp, lineHeight = 13.sp)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text("Fewer pixels means a higher frame rate. The picture always fills the whole screen — there are no black bars.",
            color = p.textMuted, fontSize = 10.sp, lineHeight = 13.sp)
    }
}

/** Small phone-shaped preview with an animated inner rectangle showing how many pixels the game draws. */
@Composable
private fun ScreenPreview(percent: Int) {
    val p = LocalPalette.current
    val still = LocalReduceMotion.current
    val f by animateFloatAsState(Resolutions.snapPercent(percent) / 100f, if (still) snap() else spring(0.6f, 340f), label = "previewFill")
    val glow by animateFloatAsState(if (percent >= 100) 1f else 0f, if (still) snap() else tween(220), label = "previewGlow")
    Box(Modifier.size(58.dp, 46.dp).glass(SquircleShape(10.dp), fill = Color(0x22000000))
        .border(1.dp, Color(0x33FFFFFF), SquircleShape(10.dp)), contentAlignment = Alignment.Center) {
        Box(Modifier.fillMaxSize(f.coerceIn(0.18f, 1f)).padding(3.dp)
            .background(Brush.verticalGradient(listOf(p.accent.copy(alpha = 0.5f + 0.25f * glow), p.accent2.copy(alpha = 0.34f))), SquircleShape(6.dp)))
    }
}

/**
 * 25–100 % slider with 5 % stops: a thick accent track, a soft moving glow and a glass thumb. The fill is animated on a
 * spring, the thumb grows while it is dragged and every stop gives one short haptic tick.
 */
@Composable
private fun PercentSlider(percent: Int, enabled: Boolean = true, onChange: (Int) -> Unit) {
    val p = LocalPalette.current
    val still = LocalReduceMotion.current
    val haptic = LocalHapticFeedback.current
    var dragging by remember { mutableStateOf(false) }
    var widthPx by remember { mutableFloatStateOf(1f) }
    var lastStep by remember { mutableIntStateOf(Resolutions.snapPercent(percent)) }
    val range = (Resolutions.PERCENT_MAX - Resolutions.PERCENT_MIN).toFloat()
    val fill by animateFloatAsState((Resolutions.snapPercent(percent) - Resolutions.PERCENT_MIN) / range,
        if (still) snap() else spring(0.52f, 360f), label = "pctFill")
    val thumbScale by animateFloatAsState(if (dragging && !still) 1.18f else 1f, if (still) snap() else spring(0.6f, 480f), label = "pctThumb")
    val glow by animateFloatAsState(if (dragging && !still) 1f else 0f, if (still) snap() else tween(160), label = "pctGlow")
    val thumbPx = with(LocalDensity.current) { 26.dp.toPx() }
    val current = Resolutions.snapPercent(percent)
    val change by rememberUpdatedState(onChange)

    fun emit(x: Float) {
        val f = ((x - thumbPx / 2f) / (widthPx - thumbPx).coerceAtLeast(1f)).coerceIn(0f, 1f)
        val v = Resolutions.snapPercent(Resolutions.PERCENT_MIN + (f * range).roundToInt())
        if (v != lastStep) { lastStep = v; haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
        if (v != current) change(v)
    }

    Canvas(Modifier.fillMaxWidth().height(48.dp).alpha(if (enabled) 1f else 0.42f)
        .onSizeChanged { widthPx = it.width.toFloat() }
        .semantics {
            progressBarRangeInfo = ProgressBarRangeInfo(current.toFloat(), Resolutions.PERCENT_MIN.toFloat()..Resolutions.PERCENT_MAX.toFloat(), Resolutions.PERCENT_STOPS)
            contentDescription = "Render scale ${Resolutions.percentLabel(current)}"
        }
        .pointerInput(enabled, thumbPx) { if (enabled) detectTapGestures { emit(it.x) } }
        .pointerInput(enabled, thumbPx) {
            if (enabled) detectHorizontalDragGestures(
                onDragStart = { dragging = true; emit(it.x) },
                onDragEnd = { dragging = false }, onDragCancel = { dragging = false }) { ch, _ -> ch.consume(); emit(ch.position.x) }
        }) {
        val th = 9.dp.toPx()
        val cy = size.height / 2f
        val shown = if (dragging) (current - Resolutions.PERCENT_MIN) / range else fill
        val cx = thumbPx / 2f + (size.width - thumbPx) * shown.coerceIn(0f, 1f)
        val r = CornerRadius(th / 2f)
        drawRoundRect(Color(0x26FFFFFF), Offset(0f, cy - th / 2f), Size(size.width, th), r)
        if (cx > th / 2f) drawRoundRect(Brush.horizontalGradient(listOf(p.accent2, p.accent, Color(0xFFB9F7D4)), 0f, size.width),
            Offset(0f, cy - th / 2f), Size(cx, th), r)
        // Stop marks: small dots every 5 %, longer and brighter at the quarter points.
        var v = Resolutions.PERCENT_MIN
        while (v <= Resolutions.PERCENT_MAX) {
            val x = thumbPx / 2f + (size.width - thumbPx) * (v - Resolutions.PERCENT_MIN) / range
            val major = v % 25 == 0
            val passed = x <= cx + 0.5f
            drawCircle(if (passed) Color(0xDDFFFFFF) else Color(0x4DFFFFFF), (if (major) 2.2f else 1.4f).dp.toPx(), Offset(x, cy))
            v += Resolutions.PERCENT_STEP
        }
        // Soft accent halo around the thumb grows while dragging.
        drawCircle(p.accent.copy(alpha = 0.18f + 0.22f * glow), thumbPx * (0.78f + 0.22f * glow), Offset(cx, cy))
        drawCircle(Color.Black.copy(alpha = 0.22f), thumbPx / 2f * thumbScale, Offset(cx, cy + 1.dp.toPx()))
        drawCircle(Color.White, thumbPx / 2f * thumbScale, Offset(cx, cy))
        drawCircle(p.accent.copy(alpha = 0.9f), thumbPx / 5f * thumbScale, Offset(cx, cy))
        drawCircle(Color.White.copy(alpha = 0.6f), thumbPx / 9f, Offset(cx - thumbPx * 0.14f, cy - thumbPx * 0.16f))
        // A thin accent ring on the track edge gives the whole control a crisp, lit outline.
        drawRoundRect(p.accent.copy(alpha = 0.22f), Offset(0f, cy - th / 2f), Size(size.width, th), r, style = Stroke(1.dp.toPx()))
    }
}
