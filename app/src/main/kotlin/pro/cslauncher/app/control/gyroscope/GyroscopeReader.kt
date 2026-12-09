/*
 * CS Launcher X / Zalith Launcher 2 Gyroscope Engine
 * Full port of ZalithLauncher2's GyroscopeReader with ring-buffer smoothing and deadzone threshold filtering.
 */
package pro.cslauncher.app.control.gyroscope

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import kotlin.math.abs

/**
 * Checks whether the device hardware has a functioning gyroscope sensor.
 * Ported directly from ZalithLauncher2.
 */
fun isGyroscopeAvailable(context: Context): Boolean {
    val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager ?: return false
    val gyroscopeSensor: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    return gyroscopeSensor != null
}

/**
 * Reads gyroscope sensor data with sliding ring-buffer smoothing and low-pass threshold deadzone filtering.
 * Ported identically from Zalith Launcher 2:
 *
 * @param xEvent Horizontal rotation callback (yaw / delta X)
 * @param yEvent Vertical rotation callback (pitch / delta Y)
 * @param zEvent Roll rotation callback
 * @param sampleRate Sensor delay rate (e.g. SensorManager.SENSOR_DELAY_GAME)
 * @param smoothing Enables ring-buffer moving average
 * @param smoothingWindow Ring buffer size (default 4)
 * @param threshold Low-pass filter to prevent micro-tremors (default 0.02f)
 * @param sensitivity Multiplier scaling the rotation values
 */
@Composable
fun GyroscopeReader(
    xEvent: (Float) -> Unit = {},
    yEvent: (Float) -> Unit = {},
    zEvent: (Float) -> Unit = {},
    sampleRate: Int = SensorManager.SENSOR_DELAY_GAME,
    smoothing: Boolean = true,
    smoothingWindow: Int = 4,
    threshold: Float = 0.02f,
    sensitivity: Float = 1f,
) {
    key(
        xEvent, yEvent, zEvent,
        sampleRate, smoothing, smoothingWindow, threshold, sensitivity
    ) {
        GyroscopeReaderMain(
            xEvent = xEvent,
            yEvent = yEvent,
            zEvent = zEvent,
            sampleRate = sampleRate,
            smoothing = smoothing,
            smoothingWindow = smoothingWindow,
            threshold = threshold,
            sensitivity = sensitivity,
        )
    }
}

@Composable
private fun GyroscopeReaderMain(
    xEvent: (Float) -> Unit = {},
    yEvent: (Float) -> Unit = {},
    zEvent: (Float) -> Unit = {},
    sampleRate: Int = SensorManager.SENSOR_DELAY_GAME,
    smoothing: Boolean = true,
    smoothingWindow: Int = 4,
    threshold: Float = 0.02f,
    sensitivity: Float = 1f,
) {
    val context = LocalContext.current
    val sensorManager = remember {
        context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    }
    val gyroscopeSensor = remember {
        sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    }

    val windowSize = smoothingWindow.coerceIn(1, 16)
    val angleBuffer = remember(windowSize) { Array(windowSize) { FloatArray(3) } }
    var historyIndex = -1
    var xTotal = 0f
    var yTotal = 0f
    var zTotal = 0f

    fun resetBuffer() {
        historyIndex = -1
        xTotal = 0f
        yTotal = 0f
        zTotal = 0f
        angleBuffer.forEach { it.fill(0f) }
    }

    DisposableEffect(gyroscopeSensor, sampleRate, smoothing, windowSize, threshold, sensitivity) {
        if (gyroscopeSensor == null) return@DisposableEffect onDispose {}
        resetBuffer()
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                var x = event.values[0] * sensitivity
                var y = event.values[1] * sensitivity
                var z = event.values[2] * sensitivity

                if (smoothing) {
                    historyIndex++
                    if (historyIndex >= angleBuffer.size) historyIndex = 0

                    xTotal -= angleBuffer[historyIndex][0]
                    yTotal -= angleBuffer[historyIndex][1]
                    zTotal -= angleBuffer[historyIndex][2]

                    angleBuffer[historyIndex][0] = x
                    angleBuffer[historyIndex][1] = y
                    angleBuffer[historyIndex][2] = z

                    xTotal += x
                    yTotal += y
                    zTotal += z

                    x = xTotal / angleBuffer.size
                    y = yTotal / angleBuffer.size
                    z = zTotal / angleBuffer.size
                }

                // Threshold filtering prevents hand micro-tremor and drift
                if (abs(x) > threshold) xEvent(x)
                if (abs(y) > threshold) yEvent(y)
                if (abs(z) > threshold) zEvent(z)
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }

        sensorManager.registerListener(listener, gyroscopeSensor, sampleRate)

        onDispose {
            sensorManager.unregisterListener(listener)
        }
    }
}
