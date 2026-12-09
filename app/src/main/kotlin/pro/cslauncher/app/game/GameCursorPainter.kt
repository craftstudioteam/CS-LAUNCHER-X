package pro.cslauncher.app.game

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.PointerIcon
import pro.cslauncher.core.controls.GameCursorShape

/**
 * Draws the cursor shapes a game asks for (dynamic cursor), modelled on the default desktop (PC) cursors: a body in the
 * user's cursor colour (white by default) with a solid black border. (x, y) is always the hotspot, the exact click
 * point: the outer tip of the arrow, the tip of the hand's finger, the centre of the text beam, crosshair and arrows.
 */
class GameCursorPainter(private val density: Float) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val border = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.MITER; strokeMiter = 6f; color = BLACK }
    private val path = Path()
    private val rect = RectF()
    private val matrix = android.graphics.Matrix()

    /** Custom cursor image set by the game (glfwCreateCursor), with its hotspot. */
    var custom: Bitmap? = null; private set
    private var customHx = 0; private var customHy = 0
    fun setCustom(argb: IntArray?, w: Int, h: Int, hx: Int, hy: Int) {
        custom?.recycle(); custom = null
        if (argb != null && w > 0 && h > 0 && argb.size >= w * h) {
            custom = Bitmap.createBitmap(argb, w, h, Bitmap.Config.ARGB_8888); customHx = hx; customHy = hy
        }
    }

    fun draw(c: Canvas, shape: GameCursorShape, x: Float, y: Float, sizePx: Float, color: Int, alpha: Int) {
        custom?.let { bmp ->
            // Game cursor images are in window pixels; show them at a comfortable touch size.
            val scale = sizePx / maxOf(16f, maxOf(bmp.width, bmp.height).toFloat())
            c.save(); c.translate(x - customHx * scale, y - customHy * scale); c.scale(scale, scale)
            fill.alpha = alpha; c.drawBitmap(bmp, 0f, 0f, fill); c.restore(); return
        }
        fill.color = color; fill.alpha = alpha
        border.alpha = alpha; line.alpha = alpha
        val s = sizePx
        when (shape) {
            GameCursorShape.ARROW -> {
                // Classic desktop arrow. The mitred border's outer tip sits exactly on the hotspot (the click point).
                val w = borderWidth(s)
                val ox = x + 0.5f * w; val oy = y + 1.25f * w
                path.reset()
                for (i in ARROW.indices step 2) { val px = ox + ARROW[i] * s; val py = oy + ARROW[i + 1] * s; if (i == 0) path.moveTo(px, py) else path.lineTo(px, py) }
                path.close()
                outlined(c, path, s, Paint.Join.MITER)
            }
            GameCursorShape.HAND -> {
                // PC "link" hand: index finger up (its tip is the hotspot), three folded fingers, thumb, palm.
                val u = s / 24f; val ox = x - 7f * u; val oy = y + borderWidth(s) / 2f
                if (handSize != s) { buildHand(handPath, u); handSize = s }
                c.save(); c.translate(ox, oy)
                outlined(c, handPath, s, Paint.Join.ROUND)
                line.color = BLACK; line.alpha = alpha; line.strokeWidth = maxOf(1f, s * 0.045f)
                for (i in 0..2) { val kx = KNUCKLE_X[i] * u; c.drawLine(kx, KNUCKLE_TOP[i] * u, kx, 13.4f * u, line) }
                c.restore()
            }
            GameCursorShape.IBEAM -> {
                // Thin text beam with curved serifs, centred on the hotspot.
                val h = s * 0.36f; val hw = s * 0.14f; val dip = hw * 0.55f
                path.reset()
                path.moveTo(x - hw, y - h); path.quadTo(x - hw * 0.2f, y - h, x, y - h + dip); path.quadTo(x + hw * 0.2f, y - h, x + hw, y - h)
                path.moveTo(x, y - h + dip); path.lineTo(x, y + h - dip)
                path.moveTo(x - hw, y + h); path.quadTo(x - hw * 0.2f, y + h, x, y + h - dip); path.quadTo(x + hw * 0.2f, y + h, x + hw, y + h)
                twoTone(c, color, alpha, s, maxOf(1.2f, s * 0.05f))
            }
            GameCursorShape.CROSSHAIR -> {
                val r = s * 0.36f
                path.reset(); path.moveTo(x - r, y); path.lineTo(x + r, y); path.moveTo(x, y - r); path.lineTo(x, y + r)
                twoTone(c, color, alpha, s, maxOf(1.2f, s * 0.05f))
            }
            GameCursorShape.RESIZE_EW -> doubleArrow(c, x, y, s, 0f)
            GameCursorShape.RESIZE_NS -> doubleArrow(c, x, y, s, 90f)
            GameCursorShape.RESIZE_NWSE -> doubleArrow(c, x, y, s, 45f)
            GameCursorShape.RESIZE_NESW -> doubleArrow(c, x, y, s, -45f)
            GameCursorShape.RESIZE_ALL -> {
                path.reset()
                for (i in MOVE.indices step 2) { val px = x + MOVE[i] * s; val py = y + MOVE[i + 1] * s; if (i == 0) path.moveTo(px, py) else path.lineTo(px, py) }
                path.close()
                outlined(c, path, s, Paint.Join.MITER)
            }
            GameCursorShape.NOT_ALLOWED -> {
                val r = s * 0.34f; val ring = maxOf(2f, s * 0.1f); val edge = maxOf(1f, s * 0.04f); val d = r * 0.7071f
                path.reset(); path.addCircle(x, y, r, Path.Direction.CW); path.moveTo(x - d, y - d); path.lineTo(x + d, y + d)
                line.strokeCap = Paint.Cap.BUTT
                line.color = BLACK; line.alpha = alpha; line.strokeWidth = ring + 2 * edge; c.drawPath(path, line)
                line.color = 0xFFE5484D.toInt(); line.alpha = alpha; line.strokeWidth = ring; c.drawPath(path, line)
                line.strokeCap = Paint.Cap.ROUND
            }
        }
    }

    private val handPath = Path()
    private var handSize = -1f
    /** The hand outline at the origin (the fingertip is at x = 7u, y = 0), rebuilt only when the size changes. */
    private fun buildHand(out: Path, u: Float) {
        fun rr(l: Float, t: Float, r: Float, b: Float, rad: Float) = Path().apply { rect.set(l * u, t * u, r * u, b * u); addRoundRect(rect, rad * u, rad * u, Path.Direction.CW) }
        out.reset(); out.set(rr(5f, 0f, 9f, 14f, 2f))
        out.op(rr(9f, 6.5f, 12.6f, 14f, 1.8f), Path.Op.UNION)
        out.op(rr(12.6f, 7.5f, 16.2f, 14f, 1.8f), Path.Op.UNION)
        out.op(rr(16.2f, 9f, 19.4f, 15f, 1.6f), Path.Op.UNION)
        val palm = Path().apply {
            moveTo(5f * u, 12f * u); lineTo(19.4f * u, 12f * u); lineTo(19.4f * u, 17f * u)
            quadTo(19.4f * u, 19f * u, 17.6f * u, 21.5f * u); lineTo(8.2f * u, 21.5f * u)
            quadTo(6f * u, 19.5f * u, 5f * u, 17f * u); close()
        }
        out.op(palm, Path.Op.UNION)
        val thumb = Path().apply { rect.set(-1.8f * u, -5f * u, 1.8f * u, 2.2f * u); addRoundRect(rect, 1.8f * u, 1.8f * u, Path.Direction.CW) }
        matrix.reset(); matrix.setRotate(-42f); matrix.postTranslate(5.4f * u, 15.8f * u); thumb.transform(matrix)
        out.op(thumb, Path.Op.UNION)
    }

    private fun borderWidth(s: Float) = maxOf(1.5f, s * 0.075f)

    /** Black border (the outer half of the stroke) under the body colour: the PC cursor look. */
    private fun outlined(c: Canvas, p: Path, s: Float, join: Paint.Join) {
        border.strokeJoin = join; border.strokeWidth = borderWidth(s)
        c.drawPath(p, border); c.drawPath(p, fill)
    }

    /** Thin line shape ([path]): a black halo under a line in the cursor colour. */
    private fun twoTone(c: Canvas, color: Int, alpha: Int, s: Float, core: Float) {
        line.strokeCap = Paint.Cap.ROUND
        line.color = BLACK; line.alpha = alpha; line.strokeWidth = core + 2 * maxOf(1f, s * 0.03f); c.drawPath(path, line)
        line.color = color; line.alpha = alpha; line.strokeWidth = core; c.drawPath(path, line)
    }

    private fun doubleArrow(c: Canvas, x: Float, y: Float, s: Float, degrees: Float) {
        val r = s * 0.4f; val head = s * 0.2f; val hh = s * 0.16f; val sh = s * 0.05f
        path.reset()
        path.moveTo(x - r, y); path.lineTo(x - r + head, y - hh); path.lineTo(x - r + head, y - sh); path.lineTo(x + r - head, y - sh)
        path.lineTo(x + r - head, y - hh); path.lineTo(x + r, y); path.lineTo(x + r - head, y + hh); path.lineTo(x + r - head, y + sh)
        path.lineTo(x - r + head, y + sh); path.lineTo(x - r + head, y + hh); path.close()
        c.save(); c.rotate(degrees, x, y); outlined(c, path, s, Paint.Join.MITER); c.restore()
    }

    companion object {
        /** Arrow outline as fractions of the cursor box (x, y pairs): tip, left edge, notch, tail, notch, right wing. */
        private val ARROW = floatArrayOf(0f, 0f, 0f, 0.75f, 0.175f, 0.585f, 0.275f, 0.80f, 0.37f, 0.76f, 0.27f, 0.545f, 0.51f, 0.535f)
        private const val BLACK = 0xFF000000.toInt()
        private val KNUCKLE_X = floatArrayOf(9f, 12.6f, 16.2f)
        private val KNUCKLE_TOP = floatArrayOf(9.6f, 10.4f, 11.6f)
        /** Four-way "move" arrow around the hotspot (fractions of the cursor box). */
        private val MOVE = run {
            val r = 0.46f; val hd = 0.16f; val hh = 0.12f; val sh = 0.045f
            floatArrayOf(r, 0f, r - hd, hh, r - hd, sh, sh, sh, sh, r - hd, hh, r - hd, 0f, r, -hh, r - hd, -sh, r - hd, -sh, sh, -r + hd, sh, -r + hd, hh,
                -r, 0f, -r + hd, -hh, -r + hd, -sh, -sh, -sh, -sh, -r + hd, -hh, -r + hd, 0f, -r, hh, -r + hd, sh, -r + hd, sh, -sh, r - hd, -sh, r - hd, -hh)
        }

        /** System pointer for a physical mouse (Android 7+ pointer icons). */
        fun pointerIconType(shape: GameCursorShape): Int = when (shape) {
            GameCursorShape.ARROW -> PointerIcon.TYPE_ARROW
            GameCursorShape.IBEAM -> PointerIcon.TYPE_TEXT
            GameCursorShape.CROSSHAIR -> PointerIcon.TYPE_CROSSHAIR
            GameCursorShape.HAND -> PointerIcon.TYPE_HAND
            GameCursorShape.RESIZE_EW -> PointerIcon.TYPE_HORIZONTAL_DOUBLE_ARROW
            GameCursorShape.RESIZE_NS -> PointerIcon.TYPE_VERTICAL_DOUBLE_ARROW
            GameCursorShape.RESIZE_NWSE -> PointerIcon.TYPE_TOP_LEFT_DIAGONAL_DOUBLE_ARROW
            GameCursorShape.RESIZE_NESW -> PointerIcon.TYPE_TOP_RIGHT_DIAGONAL_DOUBLE_ARROW
            GameCursorShape.RESIZE_ALL -> PointerIcon.TYPE_ALL_SCROLL
            GameCursorShape.NOT_ALLOWED -> PointerIcon.TYPE_NO_DROP
        }
    }
}
