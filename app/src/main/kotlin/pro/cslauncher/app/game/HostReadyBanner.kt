package pro.cslauncher.app.game

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import pro.cslauncher.app.hosting.WorldHost
import pro.cslauncher.app.ui.theme.*

/** A transient in-game prompt, not an Android notification and never an automatic publish. */
@Composable
fun HostReadyBanner(menuVisible: Boolean, onHost: () -> Unit) {
    val host by WorldHost.state.collectAsStateWithLifecycle()
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(host.port) {
        visible = host.port > 0
        if (visible) { delay(10000); visible = false }
    }
    LaunchedEffect(host.phase) {
        if (host.phase == WorldHost.Phase.STARTING || host.published) visible = false
    }
    val p = LocalPalette.current
    AnimatedVisibility(visible = visible && !menuVisible && host.port > 0 && !host.published,
        enter = slideInVertically { -it / 2 } + fadeIn(), exit = slideOutVertically { -it / 2 } + fadeOut()) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp).widthIn(max = 480.dp)
            .clip(RoundedCornerShape(18.dp)).background(Color(0xF01A3038))
            .border(1.dp, p.accent.copy(alpha = 0.5f), RoundedCornerShape(18.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconChip("broadcast", Tint.MINT, 34.dp)
            Spacer(Modifier.width(9.dp))
            Column(Modifier.weight(1f, fill = false)) {
                Text("Host your world?", color = p.text, fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1)
                Text("LAN is ready · share only when you choose", color = p.textSecondary, fontSize = 9.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(8.dp))
            GlassButton("Host", { visible = false; onHost() }, style = GlassStyle.PRIMARY, height = 34.dp, fontSize = 10.sp)
            Spacer(Modifier.width(4.dp))
            GlassIconButton("close", "Dismiss hosting prompt", { visible = false }, size = 30.dp)
        }
    }
}
