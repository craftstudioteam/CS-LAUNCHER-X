package pro.cslauncher.core.controls

/**
 * Turns layout elements into screen rectangles. Normal controls use their normalised centre inside the safe area;
 * imported controls with dynamic positions evaluate their expressions against the whole overlay (the same frame of
 * reference the Pojav-family launchers use); drawer children are placed next to their drawer.
 */
object LayoutResolver {
    /** Variables an expression may use. */
    val VARIABLES = setOf("top", "left", "right", "bottom", "width", "height", "screen_width", "screen_height", "margin", "preferred_scale")

    fun margin(g: Geometry): Float = (2f * g.baseDensity).toInt().toFloat()

    /** Rect of a control with a dynamic position, or null when it has none or the expression fails. */
    fun dynamicRect(e: ControlElement, g: Geometry): Rect? {
        if (!e.isDynamic) return null
        val w = e.widthDp * g.density; val h = e.heightDp * g.density
        val vars = mapOf(
            "top" to 0.0, "left" to 0.0,
            "right" to (g.widthPx - w).toDouble(), "bottom" to (g.heightPx - h).toDouble(),
            "width" to w.toDouble(), "height" to h.toDouble(),
            "screen_width" to g.widthPx.toDouble(), "screen_height" to g.heightPx.toDouble(),
            "margin" to margin(g).toDouble(), "preferred_scale" to (g.controlsScale * 100.0),
        )
        val fn = Expr.Functions(g.baseDensity.toDouble())
        return try {
            val x = Expr.eval(e.dynamicX!!, vars, fn).toFloat(); val y = Expr.eval(e.dynamicY!!, vars, fn).toFloat()
            // Keep it reachable: a layout made on a bigger screen must not push controls off this one.
            val l = if (w >= g.widthPx) 0f else x.coerceIn(0f, g.widthPx - w)
            val t = if (h >= g.heightPx) 0f else y.coerceIn(0f, g.heightPx - h)
            Rect(l, t, l + w, t + h)
        } catch (_: Exception) { null }
    }

    /**
     * Resolves [elements] in order. Children of aligned drawers take the drawer's size and sit beside it, one slot per
     * child; FREE drawers leave children where they are. [includeChild] decides whether a child is part of the result
     * (closed drawers hide their children in game; the editor shows them all).
     */
    fun resolve(elements: List<ControlElement>, g: Geometry, includeChild: (ControlElement) -> Boolean = { true }): List<Pair<ControlElement, Rect>> {
        val rects = HashMap<String, Rect>()
        val out = ArrayList<Pair<ControlElement, Rect>>(elements.size)
        for (e in elements) if (e.parentId == null) rects[e.id] = g.rectOf(e)
        val childIndex = HashMap<String, Int>()
        for (e in elements) {
            val pid = e.parentId
            if (pid == null) { out += e to rects.getValue(e.id); continue }
            val parent = elements.firstOrNull { it.id == pid }
            val pr = rects[pid]
            val i = childIndex.getOrDefault(pid, 0); childIndex[pid] = i + 1
            val r = if (parent?.drawer == null || pr == null || parent.drawer.orientation == DrawerOrientation.FREE) g.rectOf(e) else {
                val m = margin(g); val n = i + 1
                val dx = (pr.width + m) * n; val dy = (pr.height + m) * n
                when (parent.drawer.orientation) {
                    DrawerOrientation.RIGHT -> Rect(pr.left + dx, pr.top, pr.right + dx, pr.bottom)
                    DrawerOrientation.LEFT -> Rect(pr.left - dx, pr.top, pr.right - dx, pr.bottom)
                    DrawerOrientation.UP -> Rect(pr.left, pr.top - dy, pr.right, pr.bottom - dy)
                    else -> Rect(pr.left, pr.top + dy, pr.right, pr.bottom + dy)
                }
            }
            if (includeChild(e)) out += e to r
        }
        return out
    }
}

/** Expands a [InputAction.Command] into chat lines; the game activity types them with short pauses. */
object CommandScript {
    const val MAX_LINES = 16
    const val MAX_LINE = 256
    const val MAX_TEXT = 8192

    fun lines(text: String, autoSlash: Boolean): List<String> = text.lineSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() && !it.startsWith("#") }
        .map { if (autoSlash && !it.startsWith("/")) "/$it" else it }
        .map { it.take(MAX_LINE) }
        .take(MAX_LINES).toList()

    sealed interface Step {
        data class Tap(val key: Int) : Step
        data class Type(val text: String) : Step
        data class Wait(val ms: Long) : Step
    }

    /** Open chat (T), wait for the screen, type, wait, send (Enter), wait for the server before the next line. */
    fun steps(text: String, autoSlash: Boolean): List<Step> = lines(text, autoSlash).flatMap {
        listOf(Step.Tap(Glfw.KEY_T), Step.Wait(140), Step.Type(it), Step.Wait(90), Step.Tap(Glfw.KEY_ENTER), Step.Wait(260))
    }
}
