package pro.cslauncher.app.ui

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import pro.cslauncher.app.ui.media.LauncherVideo
import pro.cslauncher.app.ui.theme.pressable

/** User-supplied opening film, replacing the old rings/chime loading animation. */
@Composable
fun IntroSplash(reduceMotion: Boolean, onReveal: (Float) -> Unit, onFinished: () -> Unit) {
    val context = LocalContext.current
    var ended by remember { mutableStateOf(false) }
    val reveal by rememberUpdatedState(onReveal)
    val finish by rememberUpdatedState(onFinished)
    fun complete() { ended = true }
    LaunchedEffect(ended) { if (ended) { reveal(1f); finish() } }
    // Never trap startup on an unsupported decoder or damaged resource.
    LaunchedEffect(Unit) { delay(if (reduceMotion) 150L else 8000L); complete() }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (!reduceMotion) LauncherVideo(
            Uri.parse("android.resource://${context.packageName}/${pro.cslauncher.app.R.raw.csx_intro}"),
            Modifier.fillMaxSize(), muted = false, onFinished = { complete() }, onError = { complete() })
        Text("Skip intro", color = Color.White, modifier = Modifier.align(Alignment.BottomEnd)
            .padding(20.dp).pressable { complete() }.padding(12.dp))
    }
}
