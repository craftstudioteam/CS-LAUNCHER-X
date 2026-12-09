package pro.cslauncher.core.controls

/**
 * Converts Android's uncaptured absolute mouse coordinates into deltas. The Android pointer cannot be warped when
 * the game warps its own cursor, so assigning event.x/y directly would jump back to Android's old pointer position.
 * Captured motion already is relative and invalidates the absolute baseline; each device has its own baseline.
 */
class PhysicalPointerMotion {
    private val last = mutableMapOf<Int, Pair<Float, Float>>()

    fun absolute(deviceId: Int, x: Float, y: Float): Pair<Float, Float>? {
        if (!x.isFinite() || !y.isFinite()) { last.remove(deviceId); return null }
        val previous = last.put(deviceId, x to y) ?: return null
        return (x - previous.first) to (y - previous.second)
    }
    fun captured(deviceId: Int, dx: Float, dy: Float): Pair<Float, Float>? {
        last.remove(deviceId)
        return if (dx.isFinite() && dy.isFinite()) dx to dy else null
    }
    fun removeDevice(deviceId: Int) { last.remove(deviceId) }
    fun reset() { last.clear() }
}
