package pro.cslauncher.app.ui.screens

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

internal fun emoteTagline(emote: PlayerEmote): String = when (emote) {
    PlayerEmote.IDLE -> "Relaxed Stance"
    PlayerEmote.SIX_SEVEN -> "6-7 Scale Juggle"
    PlayerEmote.WAVE -> "Friendly Wave"
    PlayerEmote.WAVE_BOTH -> "Double Hello Greeting"
    PlayerEmote.DANCE -> "Rhythm Groove"
    PlayerEmote.WALK -> "Explorer Stride"
    PlayerEmote.JUMP -> "High Leap"
    PlayerEmote.CHEER -> "Victory Hype"
    PlayerEmote.BOW -> "Respectful Bow"
    PlayerEmote.NOD -> "Yes / Agree"
    PlayerEmote.SHAKE -> "No / Disagree"
    PlayerEmote.GROOVE -> "Chill Beat"
    PlayerEmote.SPIN -> "360° Twirl"
    PlayerEmote.PUNCH -> "Power Strike"
    PlayerEmote.SALUTE -> "Honor Salute"
    PlayerEmote.STRETCH -> "Sky Reach"
    PlayerEmote.SWAY -> "Smooth Sway"
    PlayerEmote.JUMPING_JACK -> "Star Jump"
    PlayerEmote.CLAP -> "Applause"
    PlayerEmote.DAB -> "Classic Dab"
    PlayerEmote.POINT -> "Lead Ahead"
    PlayerEmote.SHUFFLE -> "Footwork Shuffle"
    PlayerEmote.BOXING -> "Sparring Stance"
    PlayerEmote.SHRUG -> "Who Knows?"
    PlayerEmote.FLOAT -> "Zero Gravity"
    PlayerEmote.VICTORY -> "Champion Pose"
    PlayerEmote.SIDE_STEP -> "Quick Dodge"
    PlayerEmote.LOOK_AROUND -> "Area Scout"
    PlayerEmote.BOUNCE -> "Spring Hop"
    PlayerEmote.ROCKET_HYPE -> "Launch Takeoff!"
    PlayerEmote.DOWNLOADING -> "Receiving Data"
}

/**
 * Custom-drawn crisp vector glyphs for every [PlayerEmote] so the radial wheel displays
 * recognizable game-grade icons instead of plain fallback Unicode text characters.
 */
@Composable
internal fun EmoteGlyph(
    emote: PlayerEmote,
    tint: Color,
    accent: Color = Color(0xCCFFFFFF),
    size: Dp = 24.dp,
    modifier: Modifier = Modifier
) {
    val digitPaint = remember {
        Paint().apply {
            isAntiAlias = true
            isFakeBoldText = true
            textAlign = Paint.Align.CENTER
            typeface = android.graphics.Typeface.create("sans-serif-black", android.graphics.Typeface.BOLD)
        }
    }
    Canvas(modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val s = minOf(w, h)
        val stroke = Stroke(width = (s * 0.085f).coerceAtLeast(1.4f), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val thin = Stroke(width = (s * 0.065f).coerceAtLeast(1.1f), cap = StrokeCap.Round, join = StrokeJoin.Round)

        when (emote) {
            PlayerEmote.SIX_SEVEN -> {
                // Monochrome glass-styled 6-7 balance scale beam + crisp badges
                drawLine(accent.copy(alpha = 0.65f), Offset(s * 0.22f, s * 0.62f), Offset(s * 0.78f, s * 0.42f), strokeWidth = s * 0.08f, cap = StrokeCap.Round)
                drawCircle(Color(0x33FFFFFF), radius = s * 0.19f, center = Offset(s * 0.28f, s * 0.44f))
                drawCircle(accent.copy(alpha = 0.28f), radius = s * 0.19f, center = Offset(s * 0.72f, s * 0.28f))
                drawCircle(tint, radius = s * 0.19f, center = Offset(s * 0.28f, s * 0.44f), style = thin)
                drawCircle(accent, radius = s * 0.19f, center = Offset(s * 0.72f, s * 0.28f), style = thin)
                digitPaint.color = android.graphics.Color.WHITE
                digitPaint.textSize = s * 0.25f
                val dOff = -(digitPaint.ascent() + digitPaint.descent()) / 2f
                drawContext.canvas.nativeCanvas.drawText("6", s * 0.28f, s * 0.44f + dOff, digitPaint)
                drawContext.canvas.nativeCanvas.drawText("7", s * 0.72f, s * 0.28f + dOff, digitPaint)
                // Open palm bases underneath
                drawLine(tint, Offset(s * 0.15f, s * 0.76f), Offset(s * 0.41f, s * 0.76f), strokeWidth = s * 0.09f, cap = StrokeCap.Round)
                drawLine(tint, Offset(s * 0.59f, s * 0.62f), Offset(s * 0.85f, s * 0.62f), strokeWidth = s * 0.09f, cap = StrokeCap.Round)
            }

            PlayerEmote.WAVE -> {
                drawHandIcon(Offset(s * 0.48f, s * 0.54f), s * 0.48f, -14f, tint)
                // Curved motion wave arcs
                drawArc(accent, startAngle = -65f, sweepAngle = 60f, useCenter = false,
                    topLeft = Offset(s * 0.50f, s * 0.14f), size = Size(s * 0.36f, s * 0.36f), style = thin)
                drawArc(accent.copy(alpha = 0.7f), startAngle = -65f, sweepAngle = 60f, useCenter = false,
                    topLeft = Offset(s * 0.56f, s * 0.06f), size = Size(s * 0.44f, s * 0.44f), style = thin)
            }

            PlayerEmote.WAVE_BOTH -> {
                drawHandIcon(Offset(s * 0.27f, s * 0.54f), s * 0.36f, -18f, tint)
                drawHandIcon(Offset(s * 0.73f, s * 0.54f), s * 0.36f, 18f, accent)
                // Joyful sparkle crest between raised hands
                drawStarBurst(Offset(s * 0.50f, s * 0.22f), s * 0.12f, accent)
            }

            PlayerEmote.DANCE -> {
                // Dynamic dancing silhouette + music note pulse
                drawFigure(s, tint, head = Offset(0.46f, 0.22f), shoulder = Offset(0.48f, 0.38f),
                    hip = Offset(0.52f, 0.58f), lHand = Offset(0.22f, 0.28f), rHand = Offset(0.76f, 0.46f),
                    lFoot = Offset(0.32f, 0.84f), rFoot = Offset(0.72f, 0.78f), stroke = stroke)
                drawCircle(accent, radius = s * 0.065f, center = Offset(s * 0.78f, s * 0.24f))
                drawLine(accent, Offset(s * 0.83f, s * 0.24f), Offset(s * 0.83f, s * 0.10f), strokeWidth = s * 0.06f, cap = StrokeCap.Round)
            }

            PlayerEmote.WALK -> {
                drawFigure(s, tint, head = Offset(0.52f, 0.20f), shoulder = Offset(0.50f, 0.36f),
                    hip = Offset(0.48f, 0.56f), lHand = Offset(0.30f, 0.52f), rHand = Offset(0.70f, 0.48f),
                    lFoot = Offset(0.28f, 0.84f), rFoot = Offset(0.70f, 0.84f), stroke = stroke)
                drawLine(accent, Offset(s * 0.18f, s * 0.90f), Offset(s * 0.82f, s * 0.90f), strokeWidth = s * 0.06f, cap = StrokeCap.Round)
            }

            PlayerEmote.JUMP -> {
                drawFigure(s, tint, head = Offset(0.50f, 0.18f), shoulder = Offset(0.50f, 0.34f),
                    hip = Offset(0.50f, 0.52f), lHand = Offset(0.24f, 0.22f), rHand = Offset(0.76f, 0.22f),
                    lFoot = Offset(0.35f, 0.70f), rFoot = Offset(0.65f, 0.68f), stroke = stroke)
                drawChevronUp(Offset(s * 0.50f, s * 0.85f), s * 0.34f, accent, stroke)
            }

            PlayerEmote.CHEER -> {
                drawFigure(s, tint, head = Offset(0.50f, 0.26f), shoulder = Offset(0.50f, 0.42f),
                    hip = Offset(0.50f, 0.62f), lHand = Offset(0.24f, 0.20f), rHand = Offset(0.76f, 0.20f),
                    lFoot = Offset(0.36f, 0.86f), rFoot = Offset(0.64f, 0.86f), stroke = stroke)
                drawStarBurst(Offset(s * 0.22f, s * 0.16f), s * 0.08f, accent)
                drawStarBurst(Offset(s * 0.78f, s * 0.16f), s * 0.08f, accent)
            }

            PlayerEmote.BOW -> {
                drawFigure(s, tint, head = Offset(0.68f, 0.44f), shoulder = Offset(0.56f, 0.48f),
                    hip = Offset(0.34f, 0.56f), lHand = Offset(0.60f, 0.64f), rHand = Offset(0.46f, 0.66f),
                    lFoot = Offset(0.28f, 0.84f), rFoot = Offset(0.42f, 0.84f), stroke = stroke)
                drawArc(accent, startAngle = -35f, sweepAngle = 80f, useCenter = false,
                    topLeft = Offset(s * 0.46f, s * 0.16f), size = Size(s * 0.36f, s * 0.36f), style = thin)
            }

            PlayerEmote.NOD -> {
                drawCircle(tint, radius = s * 0.17f, center = Offset(s * 0.48f, s * 0.44f), style = stroke)
                drawCircle(tint, radius = s * 0.04f, center = Offset(s * 0.54f, s * 0.41f))
                // Up/down nod arrow beside head
                drawLine(accent, Offset(s * 0.76f, s * 0.28f), Offset(s * 0.76f, s * 0.66f), strokeWidth = s * 0.07f, cap = StrokeCap.Round)
                drawChevronDown(Offset(s * 0.76f, s * 0.68f), s * 0.20f, accent, thin)
            }

            PlayerEmote.SHAKE -> {
                drawCircle(tint, radius = s * 0.17f, center = Offset(s * 0.50f, s * 0.44f), style = stroke)
                drawLine(accent, Offset(s * 0.20f, s * 0.74f), Offset(s * 0.80f, s * 0.74f), strokeWidth = s * 0.07f, cap = StrokeCap.Round)
                drawLine(accent, Offset(s * 0.20f, s * 0.74f), Offset(s * 0.30f, s * 0.65f), strokeWidth = s * 0.07f, cap = StrokeCap.Round)
                drawLine(accent, Offset(s * 0.80f, s * 0.74f), Offset(s * 0.70f, s * 0.65f), strokeWidth = s * 0.07f, cap = StrokeCap.Round)
            }

            PlayerEmote.GROOVE -> {
                // Equalizer / beat bars + tilted head
                listOf(0.28f to 0.36f, 0.43f to 0.58f, 0.58f to 0.44f, 0.73f to 0.66f).forEachIndexed { idx, (xp, hp) ->
                    drawLine(if (idx % 2 == 0) accent else tint, Offset(s * xp, s * 0.82f), Offset(s * xp, s * (0.82f - hp)), strokeWidth = s * 0.09f, cap = StrokeCap.Round)
                }
            }

            PlayerEmote.SPIN -> {
                drawFigure(s, tint, head = Offset(0.50f, 0.22f), shoulder = Offset(0.50f, 0.38f),
                    hip = Offset(0.50f, 0.56f), lHand = Offset(0.26f, 0.42f), rHand = Offset(0.74f, 0.42f),
                    lFoot = Offset(0.40f, 0.78f), rFoot = Offset(0.60f, 0.78f), stroke = stroke)
                drawArc(accent, startAngle = 15f, sweepAngle = 290f, useCenter = false,
                    topLeft = Offset(s * 0.16f, s * 0.62f), size = Size(s * 0.68f, s * 0.24f), style = thin)
            }

            PlayerEmote.PUNCH -> {
                // Minecraft blocky fist punch + impact burst
                drawRoundRect(tint, Offset(s * 0.16f, s * 0.38f), Size(s * 0.38f, s * 0.26f), CornerRadius(s * 0.07f, s * 0.07f), style = stroke)
                drawStarBurst(Offset(s * 0.74f, s * 0.50f), s * 0.16f, accent)
            }

            PlayerEmote.SALUTE -> {
                drawCircle(tint, radius = s * 0.15f, center = Offset(s * 0.48f, s * 0.34f), style = stroke)
                val p = Path().apply {
                    moveTo(s * 0.34f, s * 0.80f)
                    lineTo(s * 0.48f, s * 0.54f)
                    lineTo(s * 0.74f, s * 0.48f)
                    lineTo(s * 0.62f, s * 0.30f)
                }
                drawPath(p, accent, style = stroke)
            }

            PlayerEmote.STRETCH -> {
                drawFigure(s, tint, head = Offset(0.50f, 0.28f), shoulder = Offset(0.50f, 0.42f),
                    hip = Offset(0.50f, 0.62f), lHand = Offset(0.38f, 0.14f), rHand = Offset(0.62f, 0.14f),
                    lFoot = Offset(0.42f, 0.86f), rFoot = Offset(0.58f, 0.86f), stroke = stroke)
                drawChevronUp(Offset(s * 0.50f, s * 0.10f), s * 0.24f, accent, thin)
            }

            PlayerEmote.SWAY -> {
                val wave = Path().apply {
                    moveTo(s * 0.18f, s * 0.62f)
                    cubicTo(s * 0.35f, s * 0.24f, s * 0.65f, s * 0.82f, s * 0.82f, s * 0.36f)
                }
                drawPath(wave, accent, style = stroke)
                drawCircle(tint, radius = s * 0.09f, center = Offset(s * 0.50f, s * 0.28f))
            }

            PlayerEmote.JUMPING_JACK -> {
                drawFigure(s, tint, head = Offset(0.50f, 0.22f), shoulder = Offset(0.50f, 0.38f),
                    hip = Offset(0.50f, 0.56f), lHand = Offset(0.20f, 0.20f), rHand = Offset(0.80f, 0.20f),
                    lFoot = Offset(0.26f, 0.84f), rFoot = Offset(0.74f, 0.84f), stroke = stroke)
                drawCircle(accent, radius = s * 0.055f, center = Offset(s * 0.20f, s * 0.20f))
                drawCircle(accent, radius = s * 0.055f, center = Offset(s * 0.80f, s * 0.20f))
            }

            PlayerEmote.CLAP -> {
                drawHandIcon(Offset(s * 0.35f, s * 0.56f), s * 0.36f, 22f, tint)
                drawHandIcon(Offset(s * 0.65f, s * 0.56f), s * 0.36f, -22f, accent)
                drawLine(accent, Offset(s * 0.50f, s * 0.14f), Offset(s * 0.50f, s * 0.26f), strokeWidth = s * 0.06f, cap = StrokeCap.Round)
                drawLine(accent, Offset(s * 0.36f, s * 0.18f), Offset(s * 0.42f, s * 0.28f), strokeWidth = s * 0.06f, cap = StrokeCap.Round)
                drawLine(accent, Offset(s * 0.64f, s * 0.18f), Offset(s * 0.58f, s * 0.28f), strokeWidth = s * 0.06f, cap = StrokeCap.Round)
            }

            PlayerEmote.DAB -> {
                // Iconic diagonal dab arm + bent elbow head-tuck
                drawCircle(tint, radius = s * 0.12f, center = Offset(s * 0.44f, s * 0.36f), style = stroke)
                drawLine(accent, Offset(s * 0.16f, s * 0.62f), Offset(s * 0.82f, s * 0.20f), strokeWidth = s * 0.095f, cap = StrokeCap.Round)
                val tuck = Path().apply { moveTo(s * 0.44f, s * 0.48f); lineTo(s * 0.62f, s * 0.46f); lineTo(s * 0.46f, s * 0.34f) }
                drawPath(tuck, tint, style = stroke)
                drawLine(tint, Offset(s * 0.44f, s * 0.48f), Offset(s * 0.40f, s * 0.84f), strokeWidth = s * 0.09f, cap = StrokeCap.Round)
            }

            PlayerEmote.POINT -> {
                drawLine(tint, Offset(s * 0.18f, s * 0.52f), Offset(s * 0.78f, s * 0.52f), strokeWidth = s * 0.095f, cap = StrokeCap.Round)
                val tip = Path().apply {
                    moveTo(s * 0.58f, s * 0.32f); lineTo(s * 0.82f, s * 0.52f); lineTo(s * 0.58f, s * 0.72f)
                }
                drawPath(tip, accent, style = stroke)
            }

            PlayerEmote.SHUFFLE -> {
                drawFigure(s, tint, head = Offset(0.50f, 0.20f), shoulder = Offset(0.50f, 0.36f),
                    hip = Offset(0.50f, 0.54f), lHand = Offset(0.28f, 0.46f), rHand = Offset(0.72f, 0.46f),
                    lFoot = Offset(0.24f, 0.82f), rFoot = Offset(0.76f, 0.72f), stroke = stroke)
                drawLine(accent, Offset(s * 0.24f, s * 0.88f), Offset(s * 0.76f, s * 0.88f), strokeWidth = s * 0.06f, cap = StrokeCap.Round)
            }

            PlayerEmote.BOXING -> {
                drawRoundRect(tint, Offset(s * 0.16f, s * 0.38f), Size(s * 0.28f, s * 0.30f), CornerRadius(s * 0.10f, s * 0.10f), style = stroke)
                drawRoundRect(accent, Offset(s * 0.56f, s * 0.28f), Size(s * 0.28f, s * 0.30f), CornerRadius(s * 0.10f, s * 0.10f), style = stroke)
            }

            PlayerEmote.SHRUG -> {
                drawCircle(tint, radius = s * 0.12f, center = Offset(s * 0.50f, s * 0.34f), style = stroke)
                drawLine(tint, Offset(s * 0.50f, s * 0.48f), Offset(s * 0.50f, s * 0.78f), strokeWidth = s * 0.085f, cap = StrokeCap.Round)
                val arms = Path().apply {
                    moveTo(s * 0.20f, s * 0.44f); lineTo(s * 0.30f, s * 0.60f)
                    lineTo(s * 0.70f, s * 0.60f); lineTo(s * 0.80f, s * 0.44f)
                }
                drawPath(arms, accent, style = stroke)
            }

            PlayerEmote.FLOAT -> {
                drawFigure(s, tint, head = Offset(0.50f, 0.18f), shoulder = Offset(0.50f, 0.34f),
                    hip = Offset(0.50f, 0.52f), lHand = Offset(0.26f, 0.40f), rHand = Offset(0.74f, 0.40f),
                    lFoot = Offset(0.38f, 0.70f), rFoot = Offset(0.62f, 0.68f), stroke = stroke)
                drawArc(accent, startAngle = 10f, sweepAngle = 160f, useCenter = false,
                    topLeft = Offset(s * 0.24f, s * 0.68f), size = Size(s * 0.52f, s * 0.18f), style = thin)
            }

            PlayerEmote.VICTORY -> {
                // V-sign / Crown trophy flare
                val crown = Path().apply {
                    moveTo(s * 0.20f, s * 0.70f)
                    lineTo(s * 0.24f, s * 0.34f)
                    lineTo(s * 0.40f, s * 0.50f)
                    lineTo(s * 0.50f, s * 0.24f)
                    lineTo(s * 0.60f, s * 0.50f)
                    lineTo(s * 0.76f, s * 0.34f)
                    lineTo(s * 0.80f, s * 0.70f)
                    close()
                }
                drawPath(crown, accent, style = stroke)
                drawLine(tint, Offset(s * 0.22f, s * 0.80f), Offset(s * 0.78f, s * 0.80f), strokeWidth = s * 0.08f, cap = StrokeCap.Round)
            }

            PlayerEmote.SIDE_STEP -> {
                drawCircle(tint, radius = s * 0.13f, center = Offset(s * 0.50f, s * 0.32f), style = stroke)
                drawLine(accent, Offset(s * 0.16f, s * 0.62f), Offset(s * 0.84f, s * 0.62f), strokeWidth = s * 0.08f, cap = StrokeCap.Round)
                drawLine(accent, Offset(s * 0.16f, s * 0.62f), Offset(s * 0.28f, s * 0.50f), strokeWidth = s * 0.08f, cap = StrokeCap.Round)
                drawLine(accent, Offset(s * 0.16f, s * 0.62f), Offset(s * 0.28f, s * 0.74f), strokeWidth = s * 0.08f, cap = StrokeCap.Round)
                drawLine(accent, Offset(s * 0.84f, s * 0.62f), Offset(s * 0.72f, s * 0.50f), strokeWidth = s * 0.08f, cap = StrokeCap.Round)
                drawLine(accent, Offset(s * 0.84f, s * 0.62f), Offset(s * 0.72f, s * 0.74f), strokeWidth = s * 0.08f, cap = StrokeCap.Round)
            }

            PlayerEmote.LOOK_AROUND -> {
                drawArc(tint, startAngle = 200f, sweepAngle = 140f, useCenter = false,
                    topLeft = Offset(s * 0.16f, s * 0.32f), size = Size(s * 0.68f, s * 0.44f), style = stroke)
                drawArc(tint, startAngle = 20f, sweepAngle = 140f, useCenter = false,
                    topLeft = Offset(s * 0.16f, s * 0.24f), size = Size(s * 0.68f, s * 0.44f), style = stroke)
                drawCircle(accent, radius = s * 0.11f, center = Offset(s * 0.50f, s * 0.50f))
            }

            PlayerEmote.BOUNCE -> {
                drawFigure(s, tint, head = Offset(0.50f, 0.22f), shoulder = Offset(0.50f, 0.36f),
                    hip = Offset(0.50f, 0.52f), lHand = Offset(0.28f, 0.30f), rHand = Offset(0.72f, 0.30f),
                    lFoot = Offset(0.40f, 0.68f), rFoot = Offset(0.60f, 0.68f), stroke = stroke)
                drawArc(accent, startAngle = 0f, sweepAngle = 180f, useCenter = false,
                    topLeft = Offset(s * 0.28f, s * 0.74f), size = Size(s * 0.44f, s * 0.14f), style = thin)
            }

            PlayerEmote.ROCKET_HYPE -> {
                // Clean monochrome firework rocket glyph
                rotate(35f, pivot = Offset(s * 0.50f, s * 0.50f)) {
                    val tip = Path().apply {
                        moveTo(s * 0.50f, s * 0.14f)
                        lineTo(s * 0.64f, s * 0.32f)
                        lineTo(s * 0.36f, s * 0.32f)
                        close()
                    }
                    drawPath(tip, accent)
                    drawRect(tint, Offset(s * 0.38f, s * 0.32f), Size(s * 0.24f, s * 0.36f))
                    drawRect(accent.copy(alpha = 0.65f), Offset(s * 0.38f, s * 0.44f), Size(s * 0.24f, s * 0.10f))
                    drawLine(tint, Offset(s * 0.50f, s * 0.68f), Offset(s * 0.50f, s * 0.88f), strokeWidth = s * 0.08f, cap = StrokeCap.Round)
                }
                drawStarBurst(Offset(s * 0.24f, s * 0.26f), s * 0.09f, accent)
            }

            PlayerEmote.DOWNLOADING -> {
                drawLine(accent, Offset(s * 0.50f, s * 0.16f), Offset(s * 0.50f, s * 0.66f), strokeWidth = stroke.width, cap = StrokeCap.Round)
                drawChevronDown(Offset(s * 0.50f, s * 0.62f), s * 0.36f, accent, stroke)
                drawLine(tint, Offset(s * 0.22f, s * 0.84f), Offset(s * 0.78f, s * 0.84f), strokeWidth = stroke.width, cap = StrokeCap.Round)
            }

            PlayerEmote.IDLE -> {
                drawFigure(s, tint, head = Offset(0.50f, 0.22f), shoulder = Offset(0.50f, 0.38f),
                    hip = Offset(0.50f, 0.58f), lHand = Offset(0.36f, 0.56f), rHand = Offset(0.64f, 0.56f),
                    lFoot = Offset(0.42f, 0.84f), rFoot = Offset(0.58f, 0.84f), stroke = stroke)
            }
        }
    }
}

private fun DrawScope.drawFigure(
    s: Float,
    color: Color,
    head: Offset,
    shoulder: Offset,
    hip: Offset,
    lHand: Offset,
    rHand: Offset,
    lFoot: Offset,
    rFoot: Offset,
    stroke: Stroke
) {
    fun pt(o: Offset) = Offset(o.x * s, o.y * s)
    drawCircle(color, radius = s * 0.095f, center = pt(head))
    drawLine(color, pt(shoulder), pt(hip), strokeWidth = stroke.width, cap = StrokeCap.Round)
    drawLine(color, pt(shoulder), pt(lHand), strokeWidth = stroke.width * 0.85f, cap = StrokeCap.Round)
    drawLine(color, pt(shoulder), pt(rHand), strokeWidth = stroke.width * 0.85f, cap = StrokeCap.Round)
    drawLine(color, pt(hip), pt(lFoot), strokeWidth = stroke.width * 0.9f, cap = StrokeCap.Round)
    drawLine(color, pt(hip), pt(rFoot), strokeWidth = stroke.width * 0.9f, cap = StrokeCap.Round)
}

private fun DrawScope.drawHandIcon(center: Offset, size: Float, angleDeg: Float, color: Color) {
    rotate(angleDeg, pivot = center) {
        val w = size * 0.56f
        val h = size * 0.48f
        val left = center.x - w / 2f
        val top = center.y - h * 0.25f
        drawRoundRect(color, Offset(left, top), Size(w, h), CornerRadius(size * 0.14f, size * 0.14f))
        val fingerW = w * 0.17f
        for (i in 0..3) {
            val fx = left + w * (0.06f + i * 0.24f)
            val fh = size * (if (i == 1 || i == 2) 0.34f else 0.26f)
            drawRoundRect(color, Offset(fx, top - fh * 0.82f), Size(fingerW, fh), CornerRadius(fingerW / 2f, fingerW / 2f))
        }
    }
}

private fun DrawScope.drawStarBurst(center: Offset, radius: Float, color: Color) {
    for (i in 0 until 4) {
        val a = i * (PI / 2.0)
        val dx = (cos(a) * radius).toFloat()
        val dy = (sin(a) * radius).toFloat()
        drawLine(color, Offset(center.x - dx, center.y - dy), Offset(center.x + dx, center.y + dy), strokeWidth = (radius * 0.32f).coerceAtLeast(1.3f), cap = StrokeCap.Round)
    }
}

private fun DrawScope.drawChevronUp(center: Offset, width: Float, color: Color, stroke: Stroke) {
    val p = Path().apply {
        moveTo(center.x - width * 0.5f, center.y + width * 0.22f)
        lineTo(center.x, center.y - width * 0.22f)
        lineTo(center.x + width * 0.5f, center.y + width * 0.22f)
    }
    drawPath(p, color, style = stroke)
}

private fun DrawScope.drawChevronDown(center: Offset, width: Float, color: Color, stroke: Stroke) {
    val p = Path().apply {
        moveTo(center.x - width * 0.5f, center.y - width * 0.22f)
        lineTo(center.x, center.y + width * 0.22f)
        lineTo(center.x + width * 0.5f, center.y - width * 0.22f)
    }
    drawPath(p, color, style = stroke)
}
