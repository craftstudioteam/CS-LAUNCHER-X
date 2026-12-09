package pro.cslauncher.app.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.isActive
import pro.cslauncher.app.audio.MinecraftSound
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

private data class FireworkSpark(
    val angle: Float,
    val speed: Float,
    val color: Color,
    val sizeScale: Float,
    val ring: Int,
    val twinkleOffset: Float,
    val hasCrossGlint: Boolean,
)

/**
 * Authentic Minecraft Firework Rocket launch & star-burst finale played right before entering the game:
 * 1. Plays `entity.firework_rocket.launch` (`MinecraftSound.playFireworkLaunch()`).
 * 2. Launches a pixel-art Minecraft Firework Rocket (diagonal red/white striped tube + oak stick + fuse sparks)
 *    that curves gracefully upward into the sky with blocky white/gray smoke & ember trails.
 * 3. Detonates at the apex with `entity.firework_rocket.blast` + `twinkle` (`MinecraftSound.playFireworkBlast()`),
 *    Minecraft firework star trails, and flickering `+` twinkle glints before starting the game.
 */
@Composable
internal fun FireworkLaunchOverlay(
    onFinished: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val sparks = remember {
        val rng = Random(6721)
        val palette = listOf(
            Color(0xFFB7D7F2), // Gold
            Color(0xFFFF4040), // Crimson Red
            Color(0xFF55FF55), // Minecraft Lime/Emerald
            Color(0xFF55FFFF), // Diamond Aqua
            Color(0xFFFFFFFF), // Star White
            Color(0xFFFFAA00), // Gold-Orange
        )
        List(84) { i ->
            val ring = if (i < 48) 0 else if (i < 70) 1 else 2
            val ringCount = if (ring == 0) 48f else if (ring == 1) 22f else 14f
            val baseAngle = (i.toFloat() / ringCount) * (PI * 2.0).toFloat()
            FireworkSpark(
                angle = baseAngle + (rng.nextFloat() - 0.5f) * 0.22f,
                speed = when (ring) {
                    0 -> 0.88f + rng.nextFloat() * 0.42f
                    1 -> 0.54f + rng.nextFloat() * 0.28f
                    else -> 0.28f + rng.nextFloat() * 0.22f
                },
                color = palette[i % palette.size],
                sizeScale = 0.85f + rng.nextFloat() * 0.60f,
                ring = ring,
                twinkleOffset = rng.nextFloat() * 6.28f,
                hasCrossGlint = i % 3 == 0,
            )
        }
    }

    var elapsedMs by remember { mutableFloatStateOf(0f) }
    var launchPlayed by remember { mutableStateOf(false) }
    var blastPlayed by remember { mutableStateOf(false) }
    var twinklePlayed by remember { mutableStateOf(false) }
    var finishedCalled by remember { mutableStateOf(false) }
    val currentOnFinished by rememberUpdatedState(onFinished)
    val conePath = remember { Path() }

    val ascentMs = 680f
    val twinkleMs = 900f
    val totalMs = 1720f

    DisposableEffect(Unit) {
        onDispose {
            if (!finishedCalled) {
                finishedCalled = true
                currentOnFinished()
            }
        }
    }

    LaunchedEffect(Unit) {
        if (!launchPlayed) {
            launchPlayed = true
            MinecraftSound.playFireworkLaunch()
        }
        var lastNs = 0L
        while (isActive && elapsedMs < totalMs) {
            withFrameNanos { now ->
                if (lastNs != 0L) {
                    val dt = ((now - lastNs) / 1_000_000f).coerceIn(0f, 50f)
                    elapsedMs += dt
                    if (!blastPlayed && elapsedMs >= ascentMs) {
                        blastPlayed = true
                        MinecraftSound.playFireworkBlast()
                    }
                    if (!twinklePlayed && elapsedMs >= twinkleMs) {
                        twinklePlayed = true
                        MinecraftSound.playFireworkTwinkle()
                    }
                }
                lastNs = now
            }
        }
        if (!finishedCalled) {
            finishedCalled = true
            currentOnFinished()
        }
    }

    Box(
        modifier.fillMaxSize().background(Color(0x5A07080B))
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val unit = minOf(w, h)

            // Curved ascent trajectory: ignites at Play deck, arcs outward, turns upward to sky apex!
            val p0 = Offset(w * 0.50f, h * 0.90f)
            val p1 = Offset(w * 0.64f, h * 0.68f)
            val p2 = Offset(w * 0.42f, h * 0.42f)
            val p3 = Offset(w * 0.50f, h * 0.23f)

            fun bezier(u: Float): Offset {
                val inv = 1f - u
                val b0 = inv * inv * inv
                val b1 = 3f * inv * inv * u
                val b2 = 3f * inv * u * u
                val b3 = u * u * u
                return Offset(
                    b0 * p0.x + b1 * p1.x + b2 * p2.x + b3 * p3.x,
                    b0 * p0.y + b1 * p1.y + b2 * p2.y + b3 * p3.y
                )
            }

            if (elapsedMs < ascentMs) {
                val u = (elapsedMs / ascentMs).coerceIn(0f, 1f)
                val pos = bezier(u)
                val prev = bezier((u - 0.03f).coerceAtLeast(0f))
                val dirDeg = (atan2(pos.y - prev.y, pos.x - prev.x) * 180.0 / PI).toFloat() + 90f

                // Classic Minecraft firework smoke & spark particles (`ParticleTypes.FIREWORK`)
                for (step in 1..22) {
                    val tu = u - step * 0.021f
                    if (tu <= 0f) continue
                    val tp = bezier(tu)
                    val fade = 1f - step / 23f
                    val jitterX = sin(step * 4.7f + u * 18f) * unit * 0.011f
                    val jitterY = cos(step * 3.1f) * unit * 0.008f
                    val px = tp.x + jitterX
                    val py = tp.y + jitterY
                    val pSz = unit * (0.013f + (1f - fade) * 0.010f)
                    // Blocky Minecraft white/gray smoke puff
                    drawRect(
                        color = Color(0xFFEDEDED).copy(alpha = fade * 0.55f),
                        topLeft = Offset(px - pSz / 2f, py - pSz / 2f),
                        size = Size(pSz, pSz)
                    )
                    // Cross-shaped white/gold spark glint on alternating particles
                    if (step <= 12 && step % 2 == 0) {
                        val spSz = unit * 0.014f * fade
                        val sparkColor = if (step <= 5) Color(0xFFFFF099) else Color(0xFFFFFFFF)
                        drawLine(sparkColor.copy(alpha = fade), Offset(px - spSz, py), Offset(px + spSz, py), strokeWidth = (spSz * 0.35f).coerceAtLeast(1.2f))
                        drawLine(sparkColor.copy(alpha = fade), Offset(px, py - spSz), Offset(px, py + spSz), strokeWidth = (spSz * 0.35f).coerceAtLeast(1.2f))
                    }
                }

                // Warm fuse glow around rocket tail
                drawCircle(
                    Brush.radialGradient(listOf(Color(0xAAFFE27A), Color(0x33FF6B2B), Color.Transparent), pos, unit * 0.09f),
                    radius = unit * 0.09f,
                    center = pos
                )

                // Pixel-art Minecraft Firework Rocket (oak stick + diagonal-striped red/white paper body + shaded pixel tip)
                val rw = unit * 0.044f
                val rh = unit * 0.10f
                val px = rw / 4f
                rotate(dirDeg, pivot = pos) {
                    // Oak wood fuse stick (Minecraft dark + light wood pixels)
                    drawRect(Color(0xFF6B4423), Offset(pos.x - px * 0.6f, pos.y + rh * 0.36f), Size(px * 1.2f, rh * 0.48f))
                    drawRect(Color(0xFF9C6B3B), Offset(pos.x - px * 0.2f, pos.y + rh * 0.36f), Size(px * 0.6f, rh * 0.44f))

                    // Rocket paper cylinder (pixelated white + crimson diagonal bands + right-edge shadow)
                    val bodyTop = pos.y - rh * 0.28f
                    val bodyH = rh * 0.64f
                    drawRect(Color(0xFFF3F4F6), Offset(pos.x - rw * 0.5f, bodyTop), Size(rw, bodyH))
                    // Pixel crimson stripes
                    drawRect(Color(0xFFD92B2B), Offset(pos.x - rw * 0.5f, bodyTop + bodyH * 0.15f), Size(rw * 0.72f, bodyH * 0.22f))
                    drawRect(Color(0xFFD92B2B), Offset(pos.x - rw * 0.22f, bodyTop + bodyH * 0.55f), Size(rw * 0.72f, bodyH * 0.22f))
                    // Right-side voxel shading strip
                    drawRect(Color(0x30000000), Offset(pos.x + rw * 0.22f, bodyTop), Size(rw * 0.28f, bodyH))

                    // Pointed pixel rocket cap
                    conePath.reset()
                    conePath.moveTo(pos.x, pos.y - rh * 0.68f)
                    conePath.lineTo(pos.x + rw * 0.68f, bodyTop)
                    conePath.lineTo(pos.x - rw * 0.68f, bodyTop)
                    conePath.close()
                    drawPath(conePath, Color(0xFFD92B2B))
                    drawRect(Color(0xFFFF6B5B), Offset(pos.x - px * 0.8f, bodyTop - px * 1.2f), Size(px * 0.8f, px * 0.9f))

                    // Bright fuse ember pixel at bottom of stick
                    val fuse = Offset(pos.x, pos.y + rh * 0.86f)
                    drawRect(Color(0xFFFFF2A6), Offset(fuse.x - px * 0.7f, fuse.y - px * 0.7f), Size(px * 1.4f, px * 1.4f))
                }
            } else {
                // ==================== MINECRAFT FIREWORK STAR BURST + TWINKLE ====================
                val bt = ((elapsedMs - ascentMs) / (totalMs - ascentMs)).coerceIn(0f, 1f)
                val apex = p3

                // Bright sky detonation flash + shockwave ring
                if (bt < 0.32f) {
                    val flashAlpha = (1f - bt / 0.32f) * 0.88f
                    drawCircle(
                        Brush.radialGradient(listOf(Color.White.copy(alpha = flashAlpha), Color(0xFFB7D7F2).copy(alpha = flashAlpha * 0.5f), Color.Transparent), apex, unit * 0.40f),
                        radius = unit * 0.40f,
                        center = apex
                    )
                }
                if (bt < 0.62f) {
                    val ringU = bt / 0.62f
                    val ringR = unit * (0.05f + ringU * 0.36f)
                    drawCircle(
                        color = Color(0xFFFFE07A).copy(alpha = (1f - ringU) * 0.68f),
                        radius = ringR,
                        center = apex,
                        style = Stroke(width = unit * (0.011f * (1f - ringU * 0.7f)), cap = StrokeCap.Round)
                    )
                }

                // Minecraft square firework star particles with streak trails + twinkling cross glints
                val drag = 1f - (1f - bt).pow(2.45f)
                val maxSpread = unit * 0.44f
                val gravity = unit * 0.15f * bt * bt

                for (sp in sparks) {
                    val dist = maxSpread * sp.speed * drag
                    val sx = apex.x + cos(sp.angle) * dist
                    val sy = apex.y + sin(sp.angle) * dist + gravity
                    val fade = ((1f - bt) * 1.20f).coerceIn(0f, 1f)
                    val twinkle = if (bt > 0.35f) (0.35f + 0.65f * (0.5f + 0.5f * sin(bt * 34f + sp.twinkleOffset))) else 1f
                    val alpha = (fade * twinkle).coerceIn(0f, 1f)
                    if (alpha <= 0.02f) continue

                    val pSize = unit * 0.018f * sp.sizeScale * (0.68f + 0.32f * (1f - bt))
                    // Classic Minecraft "Trail" fading square dots behind each star
                    for (tr in 1..2) {
                        val trailDist = dist * (1f - tr * 0.12f)
                        val tx = apex.x + cos(sp.angle) * trailDist
                        val ty = apex.y + sin(sp.angle) * trailDist + gravity * (1f - tr * 0.15f)
                        val tAlpha = alpha * (if (tr == 1) 0.48f else 0.22f)
                        val tSz = pSize * (if (tr == 1) 0.72f else 0.48f)
                        drawRect(sp.color.copy(alpha = tAlpha), Offset(tx - tSz / 2f, ty - tSz / 2f), Size(tSz, tSz))
                    }

                    // Main firework star block
                    drawRect(sp.color.copy(alpha = alpha), Offset(sx - pSize / 2f, sy - pSize / 2f), Size(pSize, pSize))

                    // Minecraft "Twinkle" white cross glint flickering on sparks
                    if (sp.hasCrossGlint && bt > 0.30f && sin(bt * 40f + sp.twinkleOffset) > 0.2f) {
                        val gR = pSize * 0.95f
                        drawLine(Color.White.copy(alpha = alpha * 0.9f), Offset(sx - gR, sy), Offset(sx + gR, sy), strokeWidth = (pSize * 0.32f).coerceAtLeast(1.2f))
                        drawLine(Color.White.copy(alpha = alpha * 0.9f), Offset(sx, sy - gR), Offset(sx, sy + gR), strokeWidth = (pSize * 0.32f).coerceAtLeast(1.2f))
                    }
                }
            }
        }

        // Clean frosted glass status pill at the bottom center
        val p = pro.cslauncher.app.ui.theme.LocalPalette.current
        Box(
            Modifier.align(Alignment.BottomCenter)
                .padding(bottom = 18.dp)
                .clip(pro.cslauncher.app.ui.theme.PillShape)
                .background(if (p.reduceTransparency) p.glassStrong else Color(0x8812141C))
                .border(1.dp, Color(0x38FFFFFF), pro.cslauncher.app.ui.theme.PillShape)
                .padding(horizontal = 14.dp, vertical = 6.dp)
        ) {
            Text(
                if (elapsedMs < ascentMs) "IGNITING FIREWORK..." else "ENTERING MINECRAFT!",
                color = p.text,
                fontWeight = FontWeight.Bold,
                fontSize = 10.sp,
                letterSpacing = 1.0.sp
            )
        }
    }
}
