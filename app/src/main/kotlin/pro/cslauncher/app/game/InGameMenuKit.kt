package pro.cslauncher.app.game

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pro.cslauncher.app.R
import pro.cslauncher.app.ui.theme.*

/** Floating logo sizes offered inside both in-game menus (dp). */
internal val menuHandleSizes = listOf(28f, 38f, 50f)

/** Short, readable label for a floating-logo size. */
internal fun menuHandleSizeLabel(dp: Float): String = when (dp.toInt()) {
    28 -> "Small"
    38 -> "Default"
    50 -> "Large"
    else -> "${dp.toInt()} dp"
}

/** CS Launcher X mark used in both in-game menus (the Java game and the CS Engine). */
@Composable
internal fun CsMenuLogo(size: Dp = 36.dp, modifier: Modifier = Modifier) {
    Box(
        modifier.size(size).clip(CircleShape).background(Color(0xFF0A0C11)).border(1.dp, Color(0x3DFFFFFF), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painterResource(R.drawable.cs_logo),
            contentDescription = "CS Launcher X",
            modifier = Modifier.fillMaxSize().clip(CircleShape),
        )
    }
}

/**
 * Compact icon + title + subtitle card for in-game quick actions. Deliberately roomy (56 dp) with one line of
 * supporting text, so it reads as a launcher action instead of a cramped game HUD button.
 */
@Composable
internal fun InGameActionCard(
    icon: String,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    danger: Boolean = false,
) {
    val p = LocalPalette.current
    val tone = when {
        danger -> p.danger
        active -> p.accent
        else -> p.textSecondary
    }
    GlassCard(modifier.heightIn(min = 56.dp), selected = active, padding = 9.dp, onClick = onClick) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(32.dp).clip(CircleShape)
                    .background(tone.copy(alpha = if (active || danger) 0.20f else 0.08f)),
                contentAlignment = Alignment.Center,
            ) {
                AppIcon(icon, size = 16.dp, tint = if (active || danger) tone else p.text)
            }
            Spacer(Modifier.width(9.dp))
            Column(Modifier.weight(1f)) {
                Text(title, color = p.text, fontWeight = FontWeight.SemiBold, fontSize = 11.5.sp, lineHeight = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(subtitle, color = p.textMuted, fontSize = 9.sp, lineHeight = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Small section label above a glass card, used by the in-game settings tabs. */
@Composable
internal fun InGameGroup(
    title: String,
    icon: String,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val p = LocalPalette.current
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 4.dp, top = 10.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            AppIcon(icon, size = 12.dp, tint = p.textMuted)
            Spacer(Modifier.width(6.dp))
            Text(
                title.uppercase(), color = p.textMuted, fontWeight = FontWeight.Bold,
                fontSize = 9.5.sp, lineHeight = 11.sp, letterSpacing = 0.8.sp,
            )
        }
        GlassCard(Modifier.fillMaxWidth(), padding = 12.dp) { content() }
    }
}
