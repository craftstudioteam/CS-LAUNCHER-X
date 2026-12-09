package pro.cslauncher.core.controls

import pro.cslauncher.core.settings.CursorMode
import pro.cslauncher.core.settings.TapAction
import pro.cslauncher.core.settings.TouchSettings
import kotlin.math.hypot

data class Geometry(
    val widthPx: Int, val heightPx: Int, val density: Float,
    val insetLeft: Int = 0, val insetTop: Int = 0, val insetRight: Int = 0, val insetBottom: Int = 0, val paddingPx: Int = 0,
    /** User "controls size" factor already folded into [density]; imported expressions need it separately. */
    val controlsScale: Float = 1f,
) {
    /** Real screen density (px per dp) without the controls-size factor. */
    val baseDensity get() = density / controlsScale.coerceAtLeast(0.05f)
    val safeLeft get() = insetLeft + paddingPx
    val safeTop get() = insetTop + paddingPx
    val safeWidth get() = (widthPx - insetLeft - insetRight - 2 * paddingPx).coerceAtLeast(1)
    val safeHeight get() = (heightPx - insetTop - insetBottom - 2 * paddingPx).coerceAtLeast(1)

    fun rectOf(e: ControlElement): Rect {
        LayoutResolver.dynamicRect(e, this)?.let { return it }
        val w = e.widthDp * density; val h = e.heightDp * density
        // When a control is larger than the area (tiny window, first layout pass) centre it instead of throwing on an empty range.
        val cx = clampCentre(safeLeft + e.x * safeWidth, safeLeft.toFloat(), safeWidth.toFloat(), w)
        val cy = clampCentre(safeTop + e.y * safeHeight, safeTop.toFloat(), safeHeight.toFloat(), h)
        return Rect(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2)
    }
    private fun clampCentre(v: Float, start: Float, size: Float, extent: Float): Float =
        if (extent >= size) start + size / 2 else v.coerceIn(start + extent / 2, start + size - extent / 2)

    /** Inverse of [rectOf] for the editor: pixel centre → normalised position. */
    fun normalised(cxPx: Float, cyPx: Float): Pair<Float, Float> =
        ((cxPx - safeLeft) / safeWidth).coerceIn(0f, 1f) to ((cyPx - safeTop) / safeHeight).coerceIn(0f, 1f)
}

data class Rect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val cx get() = (left + right) / 2; val cy get() = (top + bottom) / 2
    val width get() = right - left; val height get() = bottom - top
    fun contains(x: Float, y: Float) = x in left..right && y in top..bottom
}

/** Visual state for the overlay renderer (read on the UI thread after events). */
data class JoystickVisual(val centerX: Float, val centerY: Float, val knobX: Float, val knobY: Float, val radius: Float, val locked: Boolean = false)

/**
 * Original multi-touch translation engine. Every pointer is owned by exactly one handler from DOWN to UP/CANCEL,
 * so moving one finger never affects another finger's joystick, button or camera gesture.
 * Not thread-safe: call from one thread (the Android UI thread).
 */
class TouchEngine(
    layout: ControlLayout,
    geometry: Geometry,
    var settings: TouchSettings,
    private val sink: InputSink,
    val tracker: InputStateTracker = InputStateTracker(sink),
    val cursor: DynamicCursor? = null,
) {
    var layout = layout; private set
    var geometry = geometry; private set
    var mode: String = layout.defaultMode; private set
    var cursorGrabbed = true; private set
    /** Hides the controls (except the ones that bring them back); hidden controls also stop receiving touches. */
    var overlayHidden = false
        set(v) { if (v != field) { field = v; if (v) releaseHiddenControls(); invalidate() } }
    private val openDrawers = HashSet<String>()
    private val pointers = HashMap<Int, PointerHandler>()
    private val toggled = HashSet<String>()
    private val lastTap = HashMap<String, Long>()
    private val pendingElementReleases = ArrayList<Pair<ControlElement, Long>>()
    private val pressedElements = HashMap<String, Int>()
    private var cache: List<Pair<ControlElement, Rect>>? = null
    val joystickVisuals = HashMap<String, JoystickVisual>()
    // A forward lock owns its own key references after the finger is lifted.
    private val lockedJoystickKeys = HashMap<String, Set<Int>>()
    private fun releaseJoystickLock(id: String) {
        lockedJoystickKeys.remove(id)?.forEach { tracker.releaseKey(it) }
        joystickVisuals.remove(id)
    }
    private fun releaseAllJoystickLocks() { lockedJoystickKeys.keys.toList().forEach(::releaseJoystickLock) }
    var onChanged: () -> Unit = {}
    /**
     * A touch that starts on no control while the pointer is captured (in the world) is offered here first; returning
     * true consumes the whole touch (the CS Engine selects a hotbar slot this way instead of starting a camera drag).
     */
    var freeTouchFilter: ((x: Float, y: Float) -> Boolean)? = null
    /** Optional game-native HUD hit testing; a started hotbar touch remains owned while the finger slides. */
    var hotbarTouch: HotbarTouch? = null
        set(value) { field = value; invalidate() }
    private val slopPx get() = 9f * geometry.density

    fun setLayout(l: ControlLayout) { cancelAll(); layout = l; mode = l.defaultMode; toggled.clear(); lastTap.clear(); openDrawers.clear(); invalidate() }
    fun setGeometry(g: Geometry) { if (g != geometry) { cancelAll(); geometry = g; cursor?.setBounds(g.widthPx, g.heightPx); invalidate() } }
    private fun invalidate() { cache = null; onChanged() }

    private fun shown(e: ControlElement) = (!overlayHidden || e.survivesHide) &&
        when (e.visibility) { Visibility.ALWAYS -> true; Visibility.IN_GAME -> cursorGrabbed; Visibility.IN_MENU -> !cursorGrabbed; Visibility.HIDDEN -> false }

    /** Controls on screen right now with their rectangles, in draw order (later = on top). Children of closed drawers are excluded. */
    fun visibleElements(): List<Pair<ControlElement, Rect>> = cache ?: run {
        val els = layout.elements(mode)
        val shownRoots = els.asSequence().filter { it.parentId == null && shown(it) }.map { it.id }.toHashSet()
        LayoutResolver.resolve(els, geometry) { c -> c.parentId in openDrawers && c.parentId in shownRoots }
            .filter { (e, _) -> (if (e.parentId == null) e.id in shownRoots else shown(e)) &&
                !(hotbarTouch != null && isLegacyHotbarPlaceholder(e)) }
    }.also { cache = it }

    /** Built-in invisible fixed-position hotbar buttons are obsolete when the real HUD is being hit-tested.
     * Do not remove explicitly styled / customised / imported controls. */
    private fun isLegacyHotbarPlaceholder(e: ControlElement): Boolean {
        val slot = e.id.removePrefix("hotbar").toIntOrNull() ?: return false
        return slot in 1..9 && e.id == "hotbar$slot" && e.kind == ElementKind.BUTTON && e.opacity == 0f &&
            e.x == 0.5f + (slot - 5) * 0.046f && e.y == 0.955f && e.widthDp == 40f && e.heightDp == 40f &&
            !e.isDynamic && e.behavior == ButtonBehavior.TAP && e.visibility == Visibility.IN_GAME && e.swipeable &&
            e.actions == listOf(InputAction.Key(Glfw.KEY_0 + slot))
    }

    private fun rectFor(e: ControlElement): Rect? = visibleElements().firstOrNull { it.first.id == e.id }?.second

    fun isElementActive(id: String) = (pressedElements[id] ?: 0) > 0 || id in toggled || id in openDrawers
    fun isDrawerOpen(id: String) = id in openDrawers

    /** Releases presses held by controls that just disappeared (overlay hidden). */
    private fun releaseHiddenControls() {
        releaseAllJoystickLocks()
        val gone = pointers.entries.filter { (_, h) -> h.element?.survivesHide == false }.map { it.key }
        gone.forEach { pointers.remove(it)?.cancel() }
        toggled.toList().forEach { id -> layout.elements(mode).firstOrNull { it.id == id && !it.survivesHide }?.let { toggled.remove(id); releaseActions(it) } }
        lastTap.clear()
    }
    val activePointerCount get() = pointers.size

    fun switchMode(m: String) {
        if (m == mode || m !in layout.modes) return
        // Release everything owned by controls of the old mode; keep nothing half-pressed.
        pointers.values.toList().forEach { it.cancel() }; pointers.clear()
        flushAllElementReleases()
        releaseAllJoystickLocks()
        toggled.toList().forEach { id -> layout.elements(mode).firstOrNull { it.id == id }?.let { releaseActions(it) } }
        toggled.clear(); pressedElements.clear(); joystickVisuals.clear(); openDrawers.clear(); lastTap.clear()
        mode = m; invalidate()
    }

    /** Called when the game grabs/releases the pointer (glfwSetInputMode CURSOR_DISABLED / NORMAL). */
    fun setCursorGrabbed(grabbed: Boolean) {
        if (grabbed == cursorGrabbed) return
        flushAllReleases()
        cursorGrabbed = grabbed
        if (!grabbed) releaseAllJoystickLocks()
        // Gestures started in the other context must not continue (a menu drag must not become a camera turn).
        pointers.entries.filter { it.value is CameraHandler || it.value is MenuHandler || it.value is SecondaryClickHandler || it.value is HotbarHandler }.map { it.key }.forEach { pointers.remove(it)?.cancel() }
        cursor?.onGrabChanged(grabbed)
        if (layout.autoModes) {
            if (!grabbed && mode == layout.defaultMode && "inventory" in layout.modes) switchMode("inventory")
            else if (grabbed && mode != layout.defaultMode) switchMode(layout.defaultMode)
        }
        invalidate()
    }

    // ---------------- pointer events ----------------
    fun onPointerDown(id: Int, x: Float, y: Float, t: Long) {
        pointers.remove(id)?.cancel()  // stale pointer id: never leave it holding keys
        val hit = visibleElements().lastOrNull { (e, r) -> e.kind != ElementKind.FPS && r.contains(x, y) && modifierOk(e) }
        val hotbar = if (hit == null && cursorGrabbed) hotbarTouch else null
        val hotbarSlot = hotbar?.slotAt(x, y)
        val h: PointerHandler = when {
            hit != null -> handlerFor(hit.first, hit.second)
            hotbar != null && hotbarSlot != null -> HotbarHandler(hotbar, hotbarSlot)
            cursorGrabbed && freeTouchFilter?.invoke(x, y) == true -> ConsumedHandler()
            cursorGrabbed -> CameraHandler()
            pointers.values.any { it is MenuHandler } -> SecondaryClickHandler(pointers.values.filterIsInstance<MenuHandler>().first())
            else -> MenuHandler()
        }
        pointers[id] = h
        h.down(x, y, t)
        onChanged()
    }
    fun onPointerMove(id: Int, x: Float, y: Float, t: Long) { pointers[id]?.move(x, y, t) }
    fun onPointerUp(id: Int, x: Float, y: Float, t: Long) { pointers.remove(id)?.up(x, y, t); onChanged() }
    fun onPointerCancel(id: Int) { pointers.remove(id)?.cancel(); onChanged() }

    /** Focus loss, pause, surface destruction, rotation, game exit: release every simulated input. */
    fun cancelAll() {
        pointers.values.toList().forEach { it.cancel() }; pointers.clear()
        flushAllElementReleases()
        lockedJoystickKeys.clear()
        toggled.clear(); pressedElements.clear(); joystickVisuals.clear(); lastTap.clear()
        pendingReleases.clear(); tracker.releaseAll(); onChanged()
    }

    fun tick(t: Long) { flushElementReleases(t); flushReleases(t); pointers.values.toList().forEach { it.tick(t) } }
    val needsTicks get() = pendingReleases.isNotEmpty() || pendingElementReleases.isNotEmpty() || pointers.values.any { it.wantsTicks }

    /**
     * Virtual-mouse taps: the button goes down now and up [CLICK_RELEASE_MS] later (about two frames), so every game
     * sees a complete click even if it polls the button state once per frame instead of reading the event queue.
     */
    private val pendingReleases = ArrayList<Pair<Int, Long>>()
    private fun tapButton(b: Int, t: Long) {
        releaseNow(b)
        tracker.pressButton(b); pendingReleases += b to (t + CLICK_RELEASE_MS)
    }
    private fun releaseNow(b: Int) { if (pendingReleases.removeAll { it.first == b }) tracker.releaseButton(b) }
    private fun flushReleases(t: Long) {
        if (pendingReleases.isEmpty()) return
        val due = pendingReleases.filter { it.second <= t }
        pendingReleases.removeAll(due); due.forEach { tracker.releaseButton(it.first) }
    }
    private fun flushAllReleases() { val all = pendingReleases.toList(); pendingReleases.clear(); all.forEach { tracker.releaseButton(it.first) } }

    /** Double-tap actions hold their keys for ~2 frames, like virtual-mouse clicks: games polling once per frame see them. */
    private fun flushElementReleases(t: Long) {
        if (pendingElementReleases.isEmpty()) return
        val due = pendingElementReleases.filter { it.second <= t }
        pendingElementReleases.removeAll(due); due.forEach { releaseActions(it.first) }
    }
    private fun flushAllElementReleases() {
        val all = pendingElementReleases.map { it.first }.distinct()
        pendingElementReleases.clear(); all.forEach { releaseActions(it) }
    }

    private fun modifierOk(e: ControlElement) = e.requiresModifier?.let { tracker.isKeyDown(it) } ?: true
    private fun handlerFor(e: ControlElement, r: Rect): PointerHandler {
        val main = when (e.kind) {
            ElementKind.BUTTON, ElementKind.FPS -> if (e.drawer != null) DrawerHandler(e) else ButtonHandler(e)
            ElementKind.JOYSTICK -> JoystickHandler(e, r)
            ElementKind.TOUCHPAD -> TouchpadHandler(e)
        }
        return if (e.passThrough && e.kind == ElementKind.BUTTON && cursorGrabbed) PassThroughHandler(main, CameraHandler(passive = true)) else main
    }

    // ---------------- action helpers ----------------
    private fun pressActions(e: ControlElement) {
        pressedElements[e.id] = (pressedElements[e.id] ?: 0) + 1
        for (a in e.actions) when (a) {
            is InputAction.Key -> tracker.pressKey(a.key)
            is InputAction.Mouse -> tracker.pressButton(a.button)
            is InputAction.Scroll -> sink.scroll(0.0, a.dy.toDouble())
            is InputAction.SwitchMode -> {}
            else -> sink.command(a)
        }
        e.actions.filterIsInstance<InputAction.SwitchMode>().firstOrNull()?.let { switchMode(it.mode) }
    }
    private fun releaseActions(e: ControlElement) {
        val c = pressedElements[e.id] ?: 0
        if (c <= 1) pressedElements.remove(e.id) else pressedElements[e.id] = c - 1
        for (a in e.actions) when (a) {
            is InputAction.Key -> tracker.releaseKey(a.key)
            is InputAction.Mouse -> tracker.releaseButton(a.button)
            else -> {}
        }
    }
    private fun repeatActions(e: ControlElement) {
        for (a in e.actions) when (a) {
            is InputAction.Key -> tracker.repeatKey(a.key)
            is InputAction.Mouse -> { tracker.releaseButton(a.button); tracker.pressButton(a.button) }
            is InputAction.Scroll -> sink.scroll(0.0, a.dy.toDouble())
            else -> {}
        }
    }

    private fun applyLook(dx: Float, dy: Float, sx: Float, sy: Float, dtMs: Long, state: FloatArray) {
        val s = settings
        var mx = dx * s.lookSensitivityX * sx; var my = dy * s.lookSensitivityY * sy * (if (s.invertY) -1 else 1)
        if (s.acceleration > 0f && dtMs > 0) {
            val speed = hypot(dx, dy) / dtMs / geometry.density   // dp per ms
            val f = 1f + s.acceleration * (speed / 2f).coerceAtMost(2f); mx *= f; my *= f
        }
        if (s.smoothing > 0f) { // state = [sx, sy]; single-pole low-pass, alpha ≤ 0.8 keeps latency low
            val a = s.smoothing.coerceIn(0f, 0.8f)
            state[0] = state[0] * a + mx * (1 - a); state[1] = state[1] * a + my * (1 - a); mx = state[0]; my = state[1]
        }
        sink.cursorDelta(mx, my)
    }

    // ---------------- handlers ----------------
    private abstract inner class PointerHandler {
        open val wantsTicks = false
        open val element: ControlElement? get() = null
        abstract fun down(x: Float, y: Float, t: Long)
        open fun move(x: Float, y: Float, t: Long) {}
        abstract fun up(x: Float, y: Float, t: Long)
        abstract fun cancel()
        open fun tick(t: Long) {}
    }

    /** A touch someone else handled ([freeTouchFilter]): nothing more happens until it lifts. */
    private inner class ConsumedHandler : PointerHandler() {
        override fun down(x: Float, y: Float, t: Long) {}
        override fun up(x: Float, y: Float, t: Long) {}
        override fun cancel() {}
    }

    private inner class HotbarHandler(val target: HotbarTouch, private var slot: Int?) : PointerHandler() {
        override fun down(x: Float, y: Float, t: Long) { slot?.let(target::select) }
        override fun move(x: Float, y: Float, t: Long) {
            val next = target.slotAt(x, y)
            if (next != null && next != slot) target.select(next)
            slot = next
        }
        override fun up(x: Float, y: Float, t: Long) = move(x, y, t)
        override fun cancel() {}
    }

    private inner class ButtonHandler(var e: ControlElement) : PointerHandler() {
        private var nextRepeat = Long.MAX_VALUE
        private var holding = false
        override val element get() = e
        override val wantsTicks get() = e.behavior == ButtonBehavior.REPEAT
        override fun down(x: Float, y: Float, t: Long) = engage(t)
        private fun engage(t: Long) {
            when (e.behavior) {
                ButtonBehavior.HOLD -> { pressActions(e); holding = true }
                ButtonBehavior.REPEAT -> { pressActions(e); holding = true; nextRepeat = t + e.repeatDelayMs }
                ButtonBehavior.TAP -> { pressActions(e); releaseActions(e) }
                ButtonBehavior.TOGGLE -> if (e.id in toggled) { toggled.remove(e.id); releaseActions(e) } else { toggled.add(e.id); pressActions(e) }
                ButtonBehavior.DOUBLE_TAP -> {
                    val last = lastTap[e.id]
                    if (last != null && t - last <= e.doubleTapMs) {
                        lastTap.remove(e.id)
                        pressActions(e); pendingElementReleases += e to (t + CLICK_RELEASE_MS)
                    } else lastTap[e.id] = t
                }
            }
        }
        private fun disengage() { if (holding) { holding = false; releaseActions(e) }; nextRepeat = Long.MAX_VALUE }
        override fun move(x: Float, y: Float, t: Long) {
            if (!e.swipeable || rectFor(e)?.contains(x, y) != false) return
            val next = visibleElements().lastOrNull { (o, r) -> o.swipeable && o.kind == ElementKind.BUTTON && o.drawer == null && o.id != e.id && r.contains(x, y) && modifierOk(o) }?.first ?: return
            disengage(); e = next; engage(t); onChanged()
        }
        override fun up(x: Float, y: Float, t: Long) = disengage()
        override fun cancel() = disengage()
        override fun tick(t: Long) {
            if (holding && t >= nextRepeat) { repeatActions(e); nextRepeat = t + e.repeatIntervalMs.coerceAtLeast(16) }
        }
    }

    /** Drawer button: each tap opens or closes its children (and presses its own keys, if it has any). */
    private inner class DrawerHandler(val e: ControlElement) : PointerHandler() {
        override val element get() = e
        override fun down(x: Float, y: Float, t: Long) {
            if (!openDrawers.remove(e.id)) openDrawers.add(e.id)
            if (e.actions.isNotEmpty()) pressActions(e)
            invalidate()
        }
        override fun up(x: Float, y: Float, t: Long) = cancel()
        override fun cancel() { if (e.actions.isNotEmpty() && (pressedElements[e.id] ?: 0) > 0) releaseActions(e) }
    }

    /** A pass-through button: the button works and the same finger also turns the camera. */
    private inner class PassThroughHandler(val a: PointerHandler, val b: PointerHandler) : PointerHandler() {
        override val wantsTicks get() = a.wantsTicks || b.wantsTicks
        override val element get() = a.element
        override fun down(x: Float, y: Float, t: Long) { a.down(x, y, t); b.down(x, y, t) }
        override fun move(x: Float, y: Float, t: Long) { a.move(x, y, t); b.move(x, y, t) }
        override fun up(x: Float, y: Float, t: Long) { a.up(x, y, t); b.up(x, y, t) }
        override fun cancel() { a.cancel(); b.cancel() }
        override fun tick(t: Long) { a.tick(t); b.tick(t) }
    }

    private inner class JoystickHandler(val e: ControlElement, val r: Rect) : PointerHandler() {
        override val element get() = e
        private val cfg = e.joystick ?: JoystickConfig()
        private var cx = r.cx; private var cy = r.cy
        private val radius = r.width / 2
        private val held = HashSet<Int>()
        private val resolver = DirectionResolver()
        private var vx = 0f; private var vy = 0f; private var lastTick = 0L
        private var forwardLocked = false
        override val wantsTicks get() = cfg.role == JoystickRole.LOOK
        override fun down(x: Float, y: Float, t: Long) {
            // Touching the stick again releases a previously latched auto-run.
            releaseJoystickLock(e.id)
            if (cfg.floating) { cx = x; cy = y }
            lastTick = t; update(x, y)
        }
        override fun move(x: Float, y: Float, t: Long) = update(x, y)
        private fun update(x: Float, y: Float) {
            var dx = (x - cx) / radius; var dy = (y - cy) / radius
            val mag = hypot(dx, dy)
            if (mag > 1f) { dx /= mag; dy /= mag }   // clamp: finger outside the ring keeps a stable direction
            vx = dx * cfg.sensitivity; vy = dy * cfg.sensitivity
            var locked = false
            if (cfg.role == JoystickRole.MOVEMENT) {
                // Pojav forward lock is a LATCH: push past the upper line and W + sprint stay down
                // until the finger is pulled back past the (lower) release line. Near-full deflection
                // alone is not enough — fat fingers / small rings never reach a 94 % threshold.
                if (cfg.forwardLock) {
                    if (!forwardLocked && dy < -0.8f) forwardLocked = true
                    else if (forwardLocked && dy > -0.35f) forwardLocked = false
                    locked = forwardLocked
                }
                val sector = resolver.sector(dx, dy, cfg.deadZone)
                val f = DirectionResolver.flags(sector)
                val want = HashSet<Int>()
                if (f[0]) want += cfg.forward; if (f[1]) want += cfg.back; if (f[2]) want += cfg.left; if (f[3]) want += cfg.right
                if (cfg.sprintThreshold > 0f && f[0] && minOf(1f, mag) >= cfg.sprintThreshold) want += cfg.sprintKey
                if (locked) { want += cfg.forward; want += cfg.sprintKey }
                (held - want).forEach { tracker.releaseKey(it) }
                (want - held).forEach { tracker.pressKey(it) }
                held.clear(); held.addAll(want)
            }
            joystickVisuals[e.id] = JoystickVisual(cx, cy, cx + dx * radius, cy + dy * radius, radius, locked)
            onChanged()
        }
        override fun tick(t: Long) {
            val dt = (t - lastTick).coerceIn(0, 50); lastTick = t
            if (cfg.role == JoystickRole.LOOK && hypot(vx, vy) > cfg.deadZone) {
                val speed = 0.9f * geometry.density * dt // px per tick at full deflection
                sink.cursorDelta(vx * speed * settings.lookSensitivityX, vy * speed * settings.lookSensitivityY * (if (settings.invertY) -1 else 1))
            }
        }
        private fun reset() { forwardLocked = false; held.forEach { tracker.releaseKey(it) }; held.clear(); resolver.reset(); vx = 0f; vy = 0f; joystickVisuals.remove(e.id); onChanged() }
        override fun up(x: Float, y: Float, t: Long) {
            if (forwardLocked && cfg.forwardLock && cfg.role == JoystickRole.MOVEMENT) {
                val keys = setOf(cfg.forward, cfg.sprintKey)
                // Acquire the persistent references before releasing the gesture's references.
                keys.forEach { tracker.pressKey(it) }
                lockedJoystickKeys[e.id] = keys
                held.forEach { tracker.releaseKey(it) }; held.clear()
                joystickVisuals[e.id] = JoystickVisual(cx, cy, cx, cy - radius * 0.66f, radius, true)
                onChanged()
            } else reset()
        }
        override fun cancel() { releaseJoystickLock(e.id); reset() }
    }

    /** Gameplay camera on empty screen space: drag = look, tap = use/place, long press = attack/break. */
    private inner class CameraHandler(private val passive: Boolean = false) : PointerHandler() {
        private var lx = 0f; private var ly = 0f; private var sx = 0f; private var sy = 0f
        private var downAt = 0L; private var lastAt = 0L
        private var moved = false; private var longPress = false
        private val smooth = FloatArray(2)
        override val wantsTicks get() = !passive && !moved && !longPress
        override fun down(x: Float, y: Float, t: Long) { lx = x; ly = y; sx = x; sy = y; downAt = t; lastAt = t }
        override fun move(x: Float, y: Float, t: Long) {
            if (!moved && hypot(x - sx, y - sy) > slopPx) moved = true
            if (moved || longPress) applyLook(x - lx, y - ly, 1f, 1f, t - lastAt, smooth)
            lx = x; ly = y; lastAt = t
        }
        override fun tick(t: Long) {
            if (settings.longPressBreak && !moved && !longPress && t - downAt >= settings.longPressMs) { longPress = true; tracker.pressButton(Glfw.MOUSE_LEFT) }
        }
        override fun up(x: Float, y: Float, t: Long) {
            if (longPress) { tracker.releaseButton(Glfw.MOUSE_LEFT); return }
            if (passive) return
            if (!moved && t - downAt < settings.longPressMs) when (settings.tapAction) {
                TapAction.MOUSE_LEFT -> tracker.clickButton(Glfw.MOUSE_LEFT)
                TapAction.MOUSE_RIGHT -> tracker.clickButton(Glfw.MOUSE_RIGHT)
                TapAction.NONE -> {}
            }
        }
        override fun cancel() { if (longPress) tracker.releaseButton(Glfw.MOUSE_LEFT); longPress = false }
    }

    /** Wheel steps accumulate across motion events so slow swipes work on GLFW and SDL alike. */
    private inner class ScrollMotion {
        private var remainder = 0f
        fun add(deltaY: Float) {
            remainder += deltaY / (24f * geometry.baseDensity.coerceAtLeast(0.5f))
            val steps = remainder.toInt().coerceIn(-12, 12)
            if (steps != 0) { sink.scroll(0.0, steps.toDouble()); remainder -= steps }
        }
    }

    /**
     * Direct touch: tap to click, swipe vertically to scroll, drag horizontally for sliders, or hold then
     * drag in any direction (inventory items / vertical sliders). Delaying the click prevents a scroll swipe
     * from accidentally activating the button underneath. Virtual mouse keeps relative pointer movement.
     */
    private inner class MenuHandler : PointerHandler() {
        private val relative = cursor?.settings?.mode == CursorMode.TOUCHPAD
        private var lx = 0f; private var ly = 0f; private var sx = 0f; private var sy = 0f; private var downAt = 0L
        private var pressed = false; private var dragging = false; private var holding = false
        private var scrolling = false; private var suppressed = false; private val wheel = ScrollMotion()
        override val wantsTicks get() = !dragging && !holding && !scrolling && !suppressed
        override fun down(x: Float, y: Float, t: Long) {
            lx = x; ly = y; sx = x; sy = y; downAt = t
            if (!relative) place(x, y)
        }
        private fun place(x: Float, y: Float) { val c = cursor; if (c != null) { c.moveAbsolute(x, y); sink.cursorAbsolute(c.x, c.y) } else sink.cursorAbsolute(x, y) }
        private fun press(t: Long) {
            releaseNow(Glfw.MOUSE_LEFT); tracker.pressButton(Glfw.MOUSE_LEFT); pressed = true; cursor?.click(t)
        }
        fun secondaryDown() {
            // If the first finger is merely resting, it must not also click or scroll while finger two gestures.
            if (!pressed && !holding) suppressed = true
        }
        override fun move(x: Float, y: Float, t: Long) {
            if (suppressed) return
            if (relative) {
                if (!dragging && !holding) {
                    tick(t)
                    if (!holding && hypot(x - sx, y - sy) > slopPx) dragging = true
                }
                if (dragging || holding) { val c = cursor; if (c != null) { c.moveRelative(x - lx, y - ly); sink.cursorAbsolute(c.x, c.y) } }
            } else {
                if (!scrolling && !dragging && !holding) {
                    // A long hold owns the left button before a later drag; quick vertical movement scrolls.
                    tick(t)
                    val dx = x - sx; val dy = y - sy
                    if (!holding && hypot(dx, dy) > slopPx) {
                        if (kotlin.math.abs(dy) > kotlin.math.abs(dx)) {
                            scrolling = true
                            place(x, y)
                            wheel.add(dy)
                        } else {
                            dragging = true
                            place(sx, sy); press(t); place(x, y)
                        }
                    } else place(x, y)
                } else if (scrolling) { place(x, y); wheel.add(y - ly) }
                else place(x, y)
            }
            lx = x; ly = y
        }
        override fun tick(t: Long) {
            if (!dragging && !holding && !scrolling && !suppressed && t - downAt >= settings.longPressMs.coerceIn(150, 1000)) {
                if (relative) cursor?.let { sink.cursorAbsolute(it.x, it.y) } else place(lx, ly)
                holding = true; press(t)
            }
        }
        override fun up(x: Float, y: Float, t: Long) {
            if (suppressed) return
            if (!relative) move(x, y, t)
            when {
                pressed -> { tracker.releaseButton(Glfw.MOUSE_LEFT); pressed = false; holding = false }
                !dragging && !scrolling -> {
                    if (relative) cursor?.let { sink.cursorAbsolute(it.x, it.y) } else place(x, y)
                    tapButton(Glfw.MOUSE_LEFT, t); cursor?.click(t)
                }
            }
        }
        override fun cancel() { if (pressed) tracker.releaseButton(Glfw.MOUSE_LEFT); pressed = false; holding = false }
    }

    /** Second finger: tap for right-click, vertical swipe for wheel scroll (including virtual-mouse mode). */
    private inner class SecondaryClickHandler(private val primary: MenuHandler) : PointerHandler() {
        private var sx = 0f; private var sy = 0f; private var ly = 0f
        private var moved = false; private var scrolling = false; private val wheel = ScrollMotion()
        override fun down(x: Float, y: Float, t: Long) {
            sx = x; sy = y; ly = y; primary.secondaryDown()
            val c = cursor
            if (c != null && c.settings.mode == CursorMode.TOUCHPAD) sink.cursorAbsolute(c.x, c.y)
        }
        override fun move(x: Float, y: Float, t: Long) {
            if (!moved && hypot(x - sx, y - sy) > slopPx) {
                moved = true
                if (kotlin.math.abs(y - sy) > kotlin.math.abs(x - sx)) { scrolling = true; wheel.add(y - sy) }
            } else if (scrolling) wheel.add(y - ly)
            ly = y
        }
        override fun up(x: Float, y: Float, t: Long) {
            move(x, y, t)
            if (!moved) { tapButton(Glfw.MOUSE_RIGHT, t); cursor?.click(t) }
        }
        override fun cancel() {}
    }

    private inner class TouchpadHandler(val e: ControlElement) : PointerHandler() {
        override val element get() = e
        private val cfg = e.touchpad ?: TouchpadConfig()
        private var lx = 0f; private var ly = 0f; private var sx = 0f; private var sy = 0f; private var downAt = 0L; private var lastAt = 0L
        private var moved = false; private val smooth = FloatArray(2)
        override fun down(x: Float, y: Float, t: Long) { lx = x; ly = y; sx = x; sy = y; downAt = t; lastAt = t; pressedElements[e.id] = 1 }
        override fun move(x: Float, y: Float, t: Long) {
            if (hypot(x - sx, y - sy) > slopPx) moved = true
            val dx = (x - lx) * cfg.sensitivity; val dy = (y - ly) * cfg.sensitivity
            if (cursorGrabbed) applyLook(dx, dy, 1f, 1f, t - lastAt, smooth)
            else { val c = cursor; if (c != null) { c.moveRelative(dx, dy); sink.cursorAbsolute(c.x, c.y) } }
            lx = x; ly = y; lastAt = t
        }
        override fun up(x: Float, y: Float, t: Long) {
            pressedElements.remove(e.id)
            if (cfg.tapToClick && !moved && t - downAt < 250) {
                if (!cursorGrabbed) cursor?.let { sink.cursorAbsolute(it.x, it.y) }
                tapButton(if (cursorGrabbed) Glfw.MOUSE_RIGHT else Glfw.MOUSE_LEFT, t); cursor?.click(t)
            }
        }
        override fun cancel() { pressedElements.remove(e.id) }
    }

    companion object {
        /** Down-to-up time of a virtual-mouse tap (~2 frames at 60 fps). */
        const val CLICK_RELEASE_MS = 35L
    }
}
