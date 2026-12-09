package pro.cslauncher.app.game

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.sp
import pro.cslauncher.app.control.gyroscope.isGyroscopeAvailable
import pro.cslauncher.app.ui.theme.LocalPalette
import pro.cslauncher.app.ui.screens.SliderRow
import pro.cslauncher.app.ui.screens.SwitchRow
import pro.cslauncher.core.settings.GyroSettings

@Composable
fun GyroSettingsUi(g: GyroSettings, update: (GyroSettings) -> Unit) {
    val context = LocalContext.current
    val available = isGyroscopeAvailable(context)
    SwitchRow("Gyroscope Control", "Control the camera by rotating the device during gameplay.", g.enabled) { update(g.copy(enabled = it)) }
    if (!available) Text("Device gyroscope unavailable on this hardware.", color = LocalPalette.current.textMuted, fontSize = 11.sp)
    if (g.enabled) {
        SliderRow("Gyro horizontal sensitivity", g.sensitivityX.coerceIn(0.25f, 3f), 0.25f..3f, format = { "${(it * 100).toInt()}%" }) { update(g.copy(sensitivityX = it)) }
        SliderRow("Gyro vertical sensitivity", g.sensitivityY.coerceIn(0.25f, 3f), 0.25f..3f, format = { "${(it * 100).toInt()}%" }) { update(g.copy(sensitivityY = it)) }
        val ms = if (g.sampleRate in 5..50) g.sampleRate else 16
        SliderRow("Gyroscope sampling rate", ms.toFloat(), 5f..50f, format = { "${it.toInt()} ms" }) { update(g.copy(sampleRate = it.toInt())) }
        SwitchRow("Gyroscope value smoothing", "Averages recent sensor samples with Zalith 2 sliding window to remove jitter.", g.smoothing) { update(g.copy(smoothing = it)) }
        if (g.smoothing) {
            SliderRow("Smoothing window size", g.smoothingWindow.coerceIn(2, 10).toFloat(), 2f..10f, format = { "${it.toInt()} samples" }) { update(g.copy(smoothingWindow = it.toInt())) }
        }
        SwitchRow("Invert X-axis", null, g.invertX) { update(g.copy(invertX = it)) }
        SwitchRow("Invert Y-axis", null, g.invertY) { update(g.copy(invertY = it)) }
        SliderRow("Deadzone threshold", g.threshold.coerceIn(0f, 0.08f), 0f..0.08f, format = { "%.3f rad/s".format(it) }) { update(g.copy(threshold = it, deadZone = it)) }
    }
}
