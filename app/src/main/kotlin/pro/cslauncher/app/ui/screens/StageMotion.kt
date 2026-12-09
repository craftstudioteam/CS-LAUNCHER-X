package pro.cslauncher.app.ui.screens

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Surface
import android.view.WindowManager
import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

/** Soft bounded gravity parallax, calibrated when Home becomes visible. Pure math is testable. */
internal class StageMotionFilter {
    private var x0: Float? = null
    private var y0: Float? = null
    private var x = 0f
    private var y = 0f
    private var lastRotation: Int? = null
    fun sample(rawX: Float, rawY: Float, rotation: Int): Offset {
        if (!rawX.isFinite() || !rawY.isFinite()) return Offset(x, y)
        if (lastRotation != rotation) { x0 = null; y0 = null; x = 0f; y = 0f; lastRotation = rotation }
        val (sx, sy) = when (rotation) {
            Surface.ROTATION_90 -> -rawY to rawX
            Surface.ROTATION_180 -> -rawX to -rawY
            Surface.ROTATION_270 -> rawY to -rawX
            else -> rawX to rawY
        }
        if (x0 == null) { x0 = sx; y0 = sy }
        val targetX = ((sx - x0!!) / 4f).coerceIn(-1f, 1f)
        val targetY = ((sy - y0!!) / 4f).coerceIn(-1f, 1f)
        x += (targetX - x) * .12f
        y += (targetY - y) * .12f
        return Offset(x, y)
    }
}

/** Only register while the screen is resumed. Devices without an accelerometer remain still. */
@Composable
internal fun rememberStageMotion(enabled: Boolean): Offset {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val inspection = LocalInspectionMode.current
    var result by remember { mutableStateOf(Offset.Zero) }
    DisposableEffect(enabled, owner, context, inspection) {
        if (!enabled || inspection) {
            result = Offset.Zero
            onDispose { }
        } else {
            val manager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
            val sensor = manager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
            var filter = StageMotionFilter()
            var registered = false
            val listener = object : SensorEventListener {
                override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
                override fun onSensorChanged(event: SensorEvent) {
                    if (event.values.size >= 2) {
                        @Suppress("DEPRECATION") val rotation = wm?.defaultDisplay?.rotation ?: Surface.ROTATION_0
                        result = filter.sample(event.values[0], event.values[1], rotation)
                    }
                }
            }
            fun start() {
                if (!registered && sensor != null && manager != null) {
                    filter = StageMotionFilter()
                    registered = manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
                }
            }
            fun stop() { if (registered) manager?.unregisterListener(listener); registered = false; result = Offset.Zero }
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) start()
                if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) stop()
            }
            owner.lifecycle.addObserver(observer)
            if (owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) start()
            onDispose { owner.lifecycle.removeObserver(observer); stop() }
        }
    }
    return if (enabled) result else Offset.Zero
}
