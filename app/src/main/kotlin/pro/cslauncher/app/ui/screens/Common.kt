package pro.cslauncher.app.ui.screens

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pro.cslauncher.app.ui.theme.*
import java.io.File

/** Compact screen header: round glass back button, bold title that slides in, and right-aligned actions that scroll if needed. */
@Composable fun ScreenHeader(title: String, onBack: (() -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {}) {
    val still = LocalReduceMotion.current || LocalInspectionMode.current
    val a = remember(title) { Animatable(if (still) 1f else 0f) }
    LaunchedEffect(title, still) { if (still) a.snapTo(1f) else a.animateTo(1f, spring(0.8f, 300f)) }
    Row(Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, top = 8.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) { GlassIconButton("back", "Back", onBack, size = 36.dp); Spacer(Modifier.width(10.dp)) }
        GlassTitle(title, Modifier.weight(1f, fill = false).padding(end = 10.dp).graphicsLayer { alpha = a.value.coerceIn(0f, 1f); translationX = (1f - a.value) * -18.dp.toPx() }, fontSize = 17.sp)
        Spacer(Modifier.weight(0.001f))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically, content = actions)
    }
}

/** Header action sized for phones: 36dp pill with icon and short label (icon only when [compact]). */
@Composable fun HeaderAction(text: String, icon: String, onClick: () -> Unit, style: GlassStyle = GlassStyle.GLASS, compact: Boolean = false, enabled: Boolean = true) {
    if (compact) GlassIconButton(icon, text, onClick, style = style, enabled = enabled, size = 36.dp)
    else GlassButton(text, onClick, style = style, enabled = enabled, icon = icon, height = 36.dp, fontSize = 11.sp)
}

@Composable fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    Text(text.uppercase(), color = p.textMuted, fontFamily = AppFont, fontWeight = FontWeight.Bold, fontSize = 10.sp, lineHeight = 12.sp, letterSpacing = 1.sp,
        modifier = modifier.padding(start = 4.dp, top = 12.dp, bottom = 6.dp))
}

/** A glass card with its own header line (icon chip + title + optional trailing content). */
@Composable fun PanelSection(title: String, icon: String? = null, modifier: Modifier = Modifier, trailing: @Composable RowScope.() -> Unit = {}, content: @Composable ColumnScope.() -> Unit) {
    GlassCard(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) { IconChip(icon, tintFor(icon), 24.dp); Spacer(Modifier.width(8.dp)) }
            GlassTitle(title, Modifier.weight(1f), fontSize = 13.sp)
            trailing()
        }
        content()
    }
}

/** Small secondary action. */
@Composable fun LinkButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: String? = null, style: GlassStyle = GlassStyle.GLASS, enabled: Boolean = true) =
    GlassButton(text, onClick, modifier, style, enabled, icon, height = 32.dp, fontSize = 11.sp)

@Composable fun AppButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, style: GlassStyle = GlassStyle.GLASS, enabled: Boolean = true, icon: String? = null) =
    GlassButton(text, onClick, modifier, style, enabled, icon)

@Composable fun AppTextField(value: String, onChange: (String) -> Unit, label: String, modifier: Modifier = Modifier, placeholder: String = "", singleLine: Boolean = true) =
    GlassTextField(value, onChange, modifier.fillMaxWidth(), placeholder = placeholder, singleLine = singleLine, label = label)

/** Progress bar (null = indeterminate). */
@Composable fun AppProgress(fraction: Float? = null, modifier: Modifier = Modifier) = GlassProgress(fraction, modifier.padding(vertical = 4.dp))

@Composable fun Chip(text: String, color: Color = LocalPalette.current.textSecondary) {
    Box(Modifier.glass(PillShape, fill = Color(0x14FFFFFF)).padding(horizontal = 9.dp, vertical = 3.dp)) {
        Text(text, color = color, fontSize = 10.sp, lineHeight = 13.sp, fontFamily = AppFont, maxLines = 1)
    }
}

@Composable fun Badge(text: String, color: Color = LocalPalette.current.success, icon: String? = null) = GlassBadge(text, color, icon)

@Composable fun InfoRow(label: String, value: String) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
        Text(label, color = p.textSecondary, fontSize = 11.sp, lineHeight = 15.sp, maxLines = 1, modifier = Modifier.padding(end = 8.dp))
        Text(value, color = p.text, fontWeight = FontWeight.Bold, fontSize = 11.sp, lineHeight = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
    }
}

@Composable fun ClickRow(title: String, subtitle: String? = null, onClick: () -> Unit, trailing: @Composable () -> Unit = {}) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().pressable(scaleTo = 0.98f, onClick = onClick).padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = p.text, fontSize = 12.sp, lineHeight = 16.sp)
            if (subtitle != null) Text(subtitle, color = p.textSecondary, fontSize = 10.sp, lineHeight = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        trailing()
    }
}

@Composable fun SwitchRow(title: String, subtitle: String? = null, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    val p = LocalPalette.current
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, color = if (enabled) p.text else p.textMuted, fontSize = 12.sp, lineHeight = 16.sp)
            if (subtitle != null) Text(subtitle, color = p.textSecondary, fontSize = 10.sp, lineHeight = 13.sp)
        }
        GlassSwitch(checked, onChange, enabled = enabled)
    }
}

@Composable fun SliderRow(title: String, value: Float, range: ClosedFloatingPointRange<Float>, steps: Int = 0, format: (Float) -> String, onChange: (Float) -> Unit) {
    val p = LocalPalette.current
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = p.text, fontSize = 12.sp, lineHeight = 16.sp, modifier = Modifier.weight(1f))
            Text(format(value), color = p.accent, fontWeight = FontWeight.Bold, fontSize = 11.sp, lineHeight = 16.sp)
        }
        GlassSlider(value, onChange, range, modifier = Modifier.semantics { contentDescription = title }, steps = steps)
    }
}

@Composable fun <T> ChoiceRow(title: String, options: List<T>, selected: T, label: (T) -> String, enabled: (T) -> Boolean = { true }, onSelect: (T) -> Unit) {
    val p = LocalPalette.current
    Column(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
        Text(title, color = p.text, fontSize = 12.sp, lineHeight = 16.sp)
        Spacer(Modifier.height(6.dp))
        GlassSegmented(options, selected, label, onSelect, enabled = enabled, height = 32.dp)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable fun FlowRowCompat(content: @Composable () -> Unit) =
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { content() }

@Composable fun ConfirmDialog(title: String, text: String, confirm: String, destructive: Boolean = false, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val p = LocalPalette.current
    GlassDialog(onDismiss, title, widthFraction = 0.5f, icon = if (destructive) "warning" else "info", tint = if (destructive) Tint.RED else Tint.INDIGO, buttons = {
        GlassButton("Cancel", onDismiss)
        GlassButton(confirm, { onConfirm(); onDismiss() }, style = if (destructive) GlassStyle.DANGER else GlassStyle.PRIMARY)
    }) { Text(text, color = p.textSecondary, fontSize = 12.sp, lineHeight = 16.sp) }
}

/** Centered empty state with floating colour pixel art. */
@Composable fun EmptyState(icon: String, title: String, text: String? = null, modifier: Modifier = Modifier, action: @Composable () -> Unit = {}) {
    val p = LocalPalette.current
    Column(modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        ArtSlot(72.dp, Modifier.floating()) { ArtIcon(icon, size = 44.dp) }
        Spacer(Modifier.height(14.dp))
        GlassTitle(title, fontSize = 15.sp)
        if (text != null) Text(text, color = p.textMuted, fontSize = 11.sp, lineHeight = 15.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp).widthIn(max = 420.dp))
        Spacer(Modifier.height(12.dp))
        action()
    }
}

fun formatBytes(b: Long): String = when {
    b >= 1L shl 30 -> "%.1f GB".format(b / 1073741824.0)
    b >= 1L shl 20 -> "%.1f MB".format(b / 1048576.0)
    b >= 1024 -> "%.0f KB".format(b / 1024.0)
    else -> "$b B"
}

fun relativeTime(ms: Long): String {
    val d = (System.currentTimeMillis() - ms) / 1000
    return when { d < 60 -> "just now"; d < 3600 -> "${d / 60} min ago"; d < 86400 -> "${d / 3600} h ago"; else -> "${d / 86400} d ago" }
}

/** Copies a document picked through the system file picker into the cache, keeping its display name. */
fun copyToCache(ctx: Context, uri: Uri): File {
    val name = ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        ?.replace(Regex("[^A-Za-z0-9._ -]"), "_") ?: "import.bin"
    val dir = File(ctx.cacheDir, "imports").apply { mkdirs() }
    val out = File(dir, name)
    ctx.contentResolver.openInputStream(uri)?.use { i -> out.outputStream().use { i.copyTo(it) } } ?: error("Cannot read the selected file")
    return out
}


/** "3072 MB (3 GB)". */
fun memoryLabel(mb: Int): String = if (mb >= 1024) "$mb MB (${"%.1f".format(java.util.Locale.US, mb / 1024f).removeSuffix(".0")} GB)" else "$mb MB"

/** Memory slider note: the phone's limit, and a warning when the choice is above the recommended amount. */
@Composable fun MemoryHint(chosenMb: Int?, recommendedMaxMb: Int, phoneMaxMb: Int) {
    val p = LocalPalette.current
    val over = chosenMb != null && chosenMb > recommendedMaxMb
    Text(if (over) "Above the recommended ${memoryLabel(recommendedMaxMb)}. Allowed, but Android may close the game (or other apps) if the phone runs out of memory."
         else "You can choose up to ${memoryLabel(phoneMaxMb)} (this phone's RAM). Recommended up to ${memoryLabel(recommendedMaxMb)}, which leaves room for Android and the renderer.",
        color = if (over) p.warning else p.textMuted, fontSize = 11.sp, lineHeight = 14.sp)
}
