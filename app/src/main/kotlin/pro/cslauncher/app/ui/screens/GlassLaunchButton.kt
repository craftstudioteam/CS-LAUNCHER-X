package pro.cslauncher.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pro.cslauncher.app.ui.theme.*

/** Smoky glass launch capsule. Palette-driven; no yellow fill, metal plate or baked-in bitmap texture. */
@Composable
internal fun GlassLaunchButton(label: String, icon: String, enabled: Boolean, danger: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val p = LocalPalette.current
    val tint = if (danger) p.danger else p.accent
    val shape = RoundedCornerShape(20.dp)
    Box(modifier.height(56.dp).graphicsLayer { alpha = if (enabled) 1f else .6f }
        .clip(shape).glass(shape, strong = true)
        .drawBehind {
            if (!p.reduceTransparency) {
                // A soft, cool refracted light under transparent glass, not a solid coloured panel.
                drawRect(Brush.linearGradient(listOf(tint.copy(alpha = .13f), Color.Transparent, tint.copy(alpha = .07f))))
                drawLine(Color.White.copy(alpha = .22f), Offset(22.dp.toPx(), 1.dp.toPx()), Offset(size.width * .72f, 1.dp.toPx()), 1.dp.toPx())
                drawCircle(Brush.radialGradient(listOf(tint.copy(alpha = .13f), Color.Transparent), Offset(40.dp.toPx(), size.height / 2), size.height),
                    size.height, Offset(40.dp.toPx(), size.height / 2))
            }
        }
        .border(1.dp, Brush.verticalGradient(listOf(tint.copy(alpha = .62f), Color.White.copy(alpha = .12f), tint.copy(alpha = .22f))), shape)
        .pressable(enabled = enabled, scaleTo = .98f, onClick = onClick)
        .semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        Row(Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(13.dp)) {
            Box(Modifier.size(36.dp).background(tint.copy(alpha = .12f), CircleShape).border(1.dp, tint.copy(alpha = .32f), CircleShape), contentAlignment = Alignment.Center) {
                AppIcon(icon, size = 17.dp, tint = tint)
            }
            Column(Modifier.weight(1f)) {
                Text(label, color = p.text, fontWeight = FontWeight.Bold, fontSize = 14.sp, letterSpacing = 1.2.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("CS LAUNCHER X", color = p.textMuted, fontSize = 7.sp, letterSpacing = 1.6.sp)
            }
            // Tiny chevron is part of the affordance, not an extra clickable target.
            Text("›", color = tint, fontSize = 26.sp, fontWeight = FontWeight.Normal, modifier = Modifier.padding(end = 7.dp))
        }
    }
}
