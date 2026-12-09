package pro.cslauncher.app.game

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.WindowManager
import pro.cslauncher.app.control.gyroscope.isGyroscopeAvailable
import pro.cslauncher.core.controls.GyroAim
import pro.cslauncher.core.settings.GyroSettings

/** Sensor callbacks run on the UI thread; registration stops whenever the game is not actively playable. */
class GyroController(private val context: Context, private val send: (Float, Float) -> Unit) : SensorEventListener {
    private val manager = context.getSystemService(SensorManager::class.java)
    private val window = context.getSystemService(WindowManager::class.java)
    private val sensor = manager?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    val available get() = sensor != null && isGyroscopeAvailable(context)
    private val aim = GyroAim()
    private var running = false
    private var activePeriodUs = -1
    private var settings = GyroSettings()

    private fun samplingPeriodUs(s: GyroSettings): Int =
        if (s.sampleRate in 0..3) s.sampleRate else s.sampleRate.coerceIn(5, 50) * 1000

    fun update(active: Boolean, newSettings: GyroSettings) {
        val shouldRun = active && newSettings.enabled && sensor != null
        val desiredPeriodUs = samplingPeriodUs(newSettings)
        val settingsChanged = settings != newSettings
        if (settingsChanged || shouldRun != running) aim.reset()
        settings = newSettings
        if (shouldRun == running && (!shouldRun || desiredPeriodUs == activePeriodUs)) return
        if (running) {
            manager?.unregisterListener(this)
            running = false
            activePeriodUs = -1
        }
        if (shouldRun) {
            running = manager?.registerListener(this, sensor, desiredPeriodUs) == true
            if (running) activePeriodUs = desiredPeriodUs
        }
    }

    fun stop() { update(false, settings) }

    @Suppress("DEPRECATION")
    override fun onSensorChanged(event: SensorEvent) {
        if (!running || event.values.size < 2) return
        val rotation = window?.defaultDisplay?.rotation ?: 0
        val delta = aim.sample(event.timestamp, event.values[0], event.values[1], rotation, settings) ?: return
        if (delta.first != 0f || delta.second != 0f) send(delta.first, delta.second)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}
