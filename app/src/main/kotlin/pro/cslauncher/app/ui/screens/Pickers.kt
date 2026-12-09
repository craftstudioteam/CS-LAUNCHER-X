package pro.cslauncher.app.ui.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pro.cslauncher.app.ui.theme.*

/** One choice in a [PickerDialog]. */
data class PickOption<T>(
    val value: T,
    val title: String,
    val subtitle: String? = null,
    /** Short status pill, e.g. "Available" or "Not for 1.21". */
    val badge: String? = null,
    val badgeColor: Color? = null,
    val enabled: Boolean = true,
    /** Simple icon name for the leading tile. */
    val icon: String = "tune",
    val recommended: Boolean = false,
    /** Extra line under the subtitle (e.g. why an option cannot be used). */
    val note: String? = null,
)

/**
 * A setting row that shows the current choice and opens a popup selector when tapped: the leading icon tile, the
 * label above the value, and a chevron that nudges right on press.
 */
@Composable
fun PickerField(label: String, value: String, modifier: Modifier = Modifier, detail: String? = null, icon: String = "tune",
                badge: String? = null, badgeColor: Color? = null, onClick: () -> Unit) {
    val p = LocalPalette.current
    Row(modifier.fillMaxWidth().padding(vertical = 4.dp)
        .glass(SquircleShape(16.dp), fill = p.text.copy(alpha = 0.06f))
        .pressable(scaleTo = 0.97f, onClick = onClick).semantics { contentDescription = "$label: $value" }
        .padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(34.dp).clip(SquircleShape(11.dp)).background(p.accent.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
            AppIcon(icon, size = 18.dp, tint = p.accent)
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(label, color = p.textMuted, fontSize = 9.sp, lineHeight = 11.sp)
            Text(value, color = p.text, fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            detail?.let { Text(it, color = p.textSecondary, fontSize = 10.sp, lineHeight = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        badge?.let { Spacer(Modifier.width(6.dp)); Badge(it, badgeColor ?: p.success) }
        Spacer(Modifier.width(6.dp))
        AppIcon("arrow_right", size = 18.dp, tint = p.textSecondary)
    }
}

/**
 * Popup selector: every option is a glass card (icon, title, description, status pill) that cascades in; the chosen
 * one has an accent rim and a filled radio dot. Options that cannot work are shown but disabled, with the reason.
 */
@Composable
fun <T> PickerDialog(title: String, options: List<PickOption<T>>, selected: T, onPick: (T) -> Unit, onDismiss: () -> Unit,
                     icon: String = "tune", footer: String? = null) {
    val p = LocalPalette.current
    GlassDialog(onDismiss, title, widthFraction = 0.62f, icon = icon, buttons = { GlassButton("Close", onDismiss) }) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            options.forEachIndexed { i, o ->
                PickerCard(o, o.value == selected, Modifier.staggerIn(i)) { onPick(o.value); onDismiss() }
            }
            footer?.let { Text(it, color = p.textMuted, fontSize = 10.sp, lineHeight = 13.sp, modifier = Modifier.padding(top = 4.dp)) }
        }
    }
}

@Composable
private fun <T> PickerCard(o: PickOption<T>, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val p = LocalPalette.current
    val k by animateFloatAsState(if (selected) 1f else 0f, spring(0.6f, 420f), label = "pick")
    val alpha = if (o.enabled) 1f else 0.5f
    Row(modifier.fillMaxWidth().graphicsLayer { this.alpha = alpha }
        .glass(SquircleShape(16.dp), elevation = (1 + 3 * k).dp, fill = lerp(p.glass, p.accent.copy(alpha = 0.16f), k))
        .border(1.5.dp, p.accent.copy(alpha = 0.85f * k), SquircleShape(16.dp))
        .pressable(enabled = o.enabled, role = Role.RadioButton, scaleTo = 0.97f, onClick = onClick)
        .semantics { this.selected = selected }
        .padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(38.dp).graphicsLayer { val s = 1f + 0.08f * k; scaleX = s; scaleY = s }
            .clip(RoundedCornerShape(12.dp)).background(lerp(p.text.copy(alpha = 0.08f), p.accent.copy(alpha = 0.22f), k)), contentAlignment = Alignment.Center) {
            AppIcon(o.icon, size = 20.dp, tint = lerp(p.textSecondary, p.accent, k))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(o.title, color = p.text, fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (o.recommended) { Spacer(Modifier.width(6.dp)); Badge("RECOMMENDED", p.accent, icon = "star") }
            }
            o.subtitle?.let { Text(it, color = p.textSecondary, fontSize = 10.sp, lineHeight = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            o.note?.let { Text(it, color = if (o.enabled) p.textMuted else p.warning, fontSize = 10.sp, lineHeight = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        }
        o.badge?.let { Spacer(Modifier.width(8.dp)); Badge(it, o.badgeColor ?: p.success) }
        Spacer(Modifier.width(10.dp))
        // Radio dot: ring always, filled centre grows in when selected.
        Box(Modifier.size(18.dp).border(2.dp, lerp(p.textMuted, p.accent, k), CircleShape), contentAlignment = Alignment.Center) {
            Box(Modifier.size(10.dp).graphicsLayer { scaleX = k; scaleY = k }.background(p.accent, CircleShape))
        }
    }
}
