package pro.cslauncher.core.controls

import pro.cslauncher.core.settings.GyroSettings
import kotlin.math.abs

/**
 * Integrates calibrated angular velocity into relative mouse input with ZalithLauncher2's
 * sliding ring-buffer moving-average smoothing and low-pass deadzone threshold filtering.
 * Rotation is Android's 0/90/180/270.
 */
class GyroAim {
    private var previous = 0L
    private var windowSize = 0
    private val ringX = FloatArray(10)
    private val ringY = FloatArray(10)
    private var histIdx = -1
    private var totalX = 0f
    private var totalY = 0f
    private var filled = 0

    fun reset() {
        previous = 0L
        histIdx = -1
        totalX = 0f
        totalY = 0f
        filled = 0
        ringX.fill(0f)
        ringY.fill(0f)
    }

    fun sample(timeNanos: Long, x: Float, y: Float, rotation: Int, settings: GyroSettings): Pair<Float, Float>? {
        if (!settings.enabled || !x.isFinite() || !y.isFinite()) {
            reset()
            return null
        }
        val old = previous
        previous = timeNanos
        val dt = (timeNanos - old) / 1_000_000_000f

        val targetWindow = if (settings.smoothing && settings.smoothingMs > 0f) settings.smoothingWindow.coerceIn(2, 10) else 1
        if (targetWindow != windowSize) {
            windowSize = targetWindow
            histIdx = -1; totalX = 0f; totalY = 0f; filled = 0
            ringX.fill(0f); ringY.fill(0f)
        }
        if (old == 0L || dt <= 0f || dt > 0.1f) {
            histIdx = -1; totalX = 0f; totalY = 0f; filled = 0
            ringX.fill(0f); ringY.fill(0f)
            return null
        }

        // Sensor axes are fixed to the natural device orientation; convert to screen coordinates.
        val (screenX, screenY) = when (rotation) {
            1 -> y to -x
            2 -> -x to -y
            3 -> -y to x
            else -> x to y
        }

        // ZalithLauncher2 sliding ring-buffer smoothing window (averages recent samples)
        val (smoothX, smoothY) = if (windowSize > 1) {
            histIdx++
            if (histIdx >= windowSize) histIdx = 0
            totalX -= ringX[histIdx]
            totalY -= ringY[histIdx]
            ringX[histIdx] = screenX
            ringY[histIdx] = screenY
            totalX += screenX
            totalY += screenY
            if (filled < windowSize) filled++
            (totalX / filled) to (totalY / filled)
        } else {
            screenX to screenY
        }

        val dead = if (settings.deadZone > 0f) maxOf(settings.deadZone, settings.threshold).coerceIn(0f, 0.2f) else 0f
        fun zone(v: Float) = if (abs(v) <= dead) 0f else v - kotlin.math.sign(v) * dead
        val yaw = zone(smoothY)
        val pitch = zone(smoothX)

        // Pixels per radian; game mouse sensitivity remains in control of the final camera angle.
        val dx = yaw * dt * 500f * settings.sensitivityX.coerceIn(0.1f, 5f) * if (settings.invertX) -1f else 1f
        val dy = pitch * dt * 500f * settings.sensitivityY.coerceIn(0.1f, 5f) * if (settings.invertY) -1f else 1f
        return dx to dy
    }
}
