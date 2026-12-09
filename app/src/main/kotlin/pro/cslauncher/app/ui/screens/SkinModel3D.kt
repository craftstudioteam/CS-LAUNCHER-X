package pro.cslauncher.app.ui.screens

import android.graphics.Bitmap
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path as AndroidPath
import android.graphics.Shader
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.isActive
import pro.cslauncher.app.R
import pro.cslauncher.app.ui.theme.LocalReduceMotion
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private fun emoteCycleMs(emote: PlayerEmote): Float = when (emote) {
    PlayerEmote.IDLE -> 4200f
    PlayerEmote.ROCKET_HYPE -> 1950f
    PlayerEmote.DOWNLOADING -> 1850f
    PlayerEmote.WAVE, PlayerEmote.WAVE_BOTH -> 1750f
    PlayerEmote.SIX_SEVEN -> 1650f
    PlayerEmote.DANCE, PlayerEmote.SHUFFLE, PlayerEmote.CLAP,
    PlayerEmote.BOXING, PlayerEmote.PUNCH, PlayerEmote.JUMPING_JACK -> 1850f
    else -> 2500f
}

/**
 * Interactive textured cuboid model, projected from real 3D coordinates onto Compose's canvas.
 * Bitmap faces are cached per skin, not recreated every animation frame. No WebView, network JS or GL surface is used.
 * Drag horizontally to rotate. The animation stops when the composable leaves composition or Reduce motion is on.
 */
@Composable
internal fun SkinModel3D(
    skin: ImageBitmap?,
    slim: Boolean,
    modifier: Modifier = Modifier,
    emote: PlayerEmote = PlayerEmote.IDLE,
    cape: ImageBitmap? = null,
    tilt: Offset = Offset.Zero,
    pitch: Float = .14f,
    interactive: Boolean = true,
    launchingAura: Boolean = false,
    downloadingActive: Boolean = false,
    downloadFraction: Float? = null,
) {
    val fallback = ImageBitmap.imageResource(R.drawable.free_player)
    val image = skin?.takeIf { it.width == 64 && (it.height == 64 || it.height == 32) } ?: fallback
    val effectiveSlim = if (skin == null) pro.cslauncher.core.account.OfflineSkinStore.DEFAULT_SLIM else slim
    val bitmap = remember(image) { image.asAndroidBitmap() }
    val capeBitmap = remember(cape) {
        cape?.asAndroidBitmap()?.takeIf {
            (it.width == 22 && it.height == 17) || (it.width >= 64 && it.width % 64 == 0 && it.height >= it.width / 2)
        }
    }
    val cache = remember(bitmap, capeBitmap) { mutableMapOf<Pair<Int, SkinUv>, Bitmap>() }
    val glowPaint = remember { Paint().apply { isAntiAlias = true } }
    val badgePaint = remember { Paint().apply { isAntiAlias = true } }
    val rimPaint = remember { Paint().apply { isAntiAlias = true; style = Paint.Style.STROKE } }
    val badgePath = remember { AndroidPath() }
    val digitPaint = remember {
        Paint().apply {
            isAntiAlias = true
            isFakeBoldText = true
            textAlign = Paint.Align.CENTER
            typeface = android.graphics.Typeface.create("sans-serif-black", android.graphics.Typeface.BOLD)
            setShadowLayer(4f, 0f, 1.5f, android.graphics.Color.argb(170, 0, 0, 0))
        }
    }
    val paint = remember { Paint().apply { isFilterBitmap = false; isAntiAlias = false } }
    val lighting = remember {
        (68..100).associate { pct ->
            val level = pct / 100f
            val channel = (255 * level).toInt()
            pct to android.graphics.LightingColorFilter(android.graphics.Color.rgb(channel, channel, channel), 0)
        }
    }

    val reduce = LocalReduceMotion.current || LocalInspectionMode.current
    var phase by remember { mutableFloatStateOf(0f) }
    val currentEmote by rememberUpdatedState(emote)
    if (!reduce) {
        LaunchedEffect(Unit) {
            var lastNs = 0L
            while (isActive) {
                withFrameNanos { now ->
                    if (lastNs != 0L) {
                        val dtMs = ((now - lastNs) / 1_000_000f).coerceIn(0f, 64f)
                        val speed = ((PI * 2.0).toFloat() / emoteCycleMs(currentEmote))
                        phase = (phase + dtMs * speed) % (PI * 2.0).toFloat()
                    }
                    lastNs = now
                }
            }
        }
    } else {
        phase = 0f
    }

    var dragYaw by remember { mutableFloatStateOf(0f) }
    val dragMod = if (interactive) {
        modifier.semantics { contentDescription = "3D player skin preview; drag to rotate" }
            .pointerInput(Unit) { detectDragGestures { change, drag -> change.consume(); dragYaw += drag.x * 0.01f } }
    } else modifier

    Canvas(dragMod) {
        val yaw = -0.22f + dragYaw + (if (reduce) 0f else sin(phase) * 0.06f) + tilt.x * .24f
        val faces = skinFaces3D(yaw, pitch, phase, effectiveSlim, bitmap.height >= 64, emote, capeBitmap != null)
        val scale = minOf(size.width / 31f, size.height / 41f)
        val cx = size.width / 2f
        val cy = size.height / 2f
        val groundY = cy + scale * (16f * cos(pitch))

        // Energetic Minecraft Beacon-style launch aura & rising energy sparks when Play is launching
        if (launchingAura && !reduce) {
            val pulse = 0.5f + 0.5f * sin(phase * 3f)
            // Vertical Beacon light beam behind the player
            drawRect(
                Brush.horizontalGradient(
                    listOf(Color.Transparent, Color(0x28B7D7F2), Color(0x4055FFFF), Color(0x28B7D7F2), Color.Transparent),
                    startX = cx - scale * 7.5f,
                    endX = cx + scale * 7.5f
                ),
                topLeft = Offset(cx - scale * 7.5f, 0f),
                size = androidx.compose.ui.geometry.Size(scale * 15f, groundY)
            )
            drawCircle(
                Brush.radialGradient(
                    listOf(Color(0x66B7D7F2), Color(0x2E55FFFF), Color.Transparent),
                    center = Offset(cx, cy),
                    radius = scale * (16f + pulse * 2.4f)
                ),
                radius = scale * (16f + pulse * 2.4f),
                center = Offset(cx, cy)
            )
            // Expanding twin magic rings on the ground
            drawOval(
                Brush.radialGradient(
                    listOf(Color(0xBBFFE27A), Color(0x4855FFFF), Color.Transparent),
                    center = Offset(cx, groundY),
                    radius = scale * 10.5f
                ),
                topLeft = Offset(cx - scale * (7.8f + pulse * 1.2f), groundY - scale * 1.4f),
                size = androidx.compose.ui.geometry.Size(scale * (15.6f + pulse * 2.4f), scale * 2.8f)
            )
            drawOval(
                color = Color(0xDDB7D7F2),
                topLeft = Offset(cx - scale * (6.4f + pulse * 1.6f), groundY - scale * 1.05f),
                size = androidx.compose.ui.geometry.Size(scale * (12.8f + pulse * 3.2f), scale * 2.1f),
                style = Stroke(width = (scale * 0.22f).coerceAtLeast(1.4f))
            )
            drawOval(
                color = Color(0x9955FFFF),
                topLeft = Offset(cx - scale * (8.2f - pulse * 0.9f), groundY - scale * 1.3f),
                size = androidx.compose.ui.geometry.Size(scale * (16.4f - pulse * 1.8f), scale * 2.6f),
                style = Stroke(width = (scale * 0.16f).coerceAtLeast(1.1f))
            )
            // Swirling Minecraft enchanting / beacon particles rising from feet
            val normT = (phase / (PI * 2.0).toFloat())
            for (i in 0 until 18) {
                val u = (normT * 2f + i / 18f) % 1f
                val ang = i * 1.37f + phase * 1.2f
                val sx = cx + cos(ang) * scale * (4.8f + (i % 4) * 1.8f)
                val sy = groundY - u * scale * 28f
                val alpha = (1f - u) * 0.90f
                val pSize = scale * (0.40f + (1f - u) * 0.36f)
                val col = when (i % 3) {
                    0 -> Color(0xFFB7D7F2)
                    1 -> Color(0xFF55FFFF)
                    else -> Color(0xFFFF8A2B)
                }
                drawRect(
                    color = col.copy(alpha = alpha),
                    topLeft = Offset(sx - pSize / 2f, sy - pSize / 2f),
                    size = androidx.compose.ui.geometry.Size(pSize, pSize)
                )
            }
        }

        // Grounding shadow
        drawOval(
            Color(0x66000000),
            topLeft = Offset(cx - scale * 5f, groundY - scale * 0.7f),
            size = androidx.compose.ui.geometry.Size(scale * 10f, scale * 1.4f)
        )

        // Active download visual: ground progress halo + falling Minecraft data cubes toward the player's hands
        if (downloadingActive && !reduce) {
            val normT = (phase / (PI * 2.0).toFloat())
            val ringTopLeft = Offset(cx - scale * 7.2f, groundY - scale * 1.25f)
            val ringSize = androidx.compose.ui.geometry.Size(scale * 14.4f, scale * 2.5f)
            drawArc(
                color = Color(0x36FFFFFF),
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = ringTopLeft,
                size = ringSize,
                style = Stroke(width = (scale * 0.24f).coerceAtLeast(1.5f))
            )
            val sweep = ((downloadFraction ?: 0.35f).coerceIn(0.06f, 1f)) * 360f
            val startAng = if (downloadFraction == null) normT * 360f else -90f
            drawArc(
                color = Color(0xEEB7D7F2),
                startAngle = startAng,
                sweepAngle = sweep,
                useCenter = false,
                topLeft = ringTopLeft,
                size = ringSize,
                style = Stroke(width = (scale * 0.30f).coerceAtLeast(2f), cap = androidx.compose.ui.graphics.StrokeCap.Round)
            )
            // Falling voxel download cubes spiraling gently into the character's hands
            for (i in 0 until 8) {
                val u = (normT * 1.5f + i / 8f) % 1f
                val radius = scale * (7.4f - u * 4.2f)
                val ang = i * 0.785f + phase * 0.8f
                val dx = cx + cos(ang) * radius
                val dy = cy - scale * 16f + u * scale * 20f
                val alpha = kotlin.math.sin(u * PI.toFloat()).coerceIn(0f, 1f) * 0.85f
                val cubeSz = scale * (0.55f + (1f - u) * 0.35f)
                val col = if (i % 2 == 0) Color(0xFFB7D7F2) else Color(0xFFE4E6EC)
                drawRect(
                    color = col.copy(alpha = alpha),
                    topLeft = Offset(dx - cubeSz / 2f, dy - cubeSz / 2f),
                    size = androidx.compose.ui.geometry.Size(cubeSz, cubeSz)
                )
            }
        }

        drawIntoCanvas { canvas ->
            for (face in faces) {
                if (face.material >= 2) continue
                val uv = face.uv
                val source = if (face.material == 1) capeBitmap else bitmap
                if (source == null) continue
                val k = if (face.material == 1) (source.width / 64).coerceAtLeast(1) else 1
                if (uv.x < 0 || uv.y < 0 || (uv.x + uv.width) * k > source.width || (uv.y + uv.height) * k > source.height) continue
                val tile = cache.getOrPut(face.material to uv) { Bitmap.createBitmap(source, uv.x * k, uv.y * k, uv.width * k, uv.height * k) }
                val vertices = FloatArray(8)
                face.corners.forEachIndexed { i, p -> vertices[2 * i] = cx + p.x * scale; vertices[2 * i + 1] = cy + p.y * scale }
                val pct = (face.light * 100f).toInt().coerceIn(68, 100)
                paint.colorFilter = lighting[pct]
                canvas.nativeCanvas.drawBitmapMesh(tile, 1, 1, vertices, 0, null, 0, paint)
            }
            // Sleek floating diamond tokens for 6-7 above the animated palms (keeps 3D hands clearly visible)
            faces.filter { it.material == 2 || it.material == 3 }.forEach { face ->
                val isSix = face.material == 2
                val hand = face.corners.first()
                val x = cx + hand.x * scale
                val y = cy + hand.y * scale - scale * 2.1f
                val pulse = 1f + 0.10f * (if (isSix) sin(phase) else -sin(phase))
                val r = scale * 1.65f * pulse

                glowPaint.color = if (isSix) android.graphics.Color.argb(110, 64, 224, 255) else android.graphics.Color.argb(120, 255, 212, 81)
                canvas.nativeCanvas.drawCircle(x, y, r * 1.45f, glowPaint)

                badgePath.reset()
                badgePath.moveTo(x, y - r * 1.15f)
                badgePath.lineTo(x + r, y)
                badgePath.lineTo(x, y + r * 1.15f)
                badgePath.lineTo(x - r, y)
                badgePath.close()

                val topCol = if (isSix) android.graphics.Color.rgb(42, 206, 255) else android.graphics.Color.rgb(255, 212, 81)
                val botCol = if (isSix) android.graphics.Color.rgb(18, 92, 186) else android.graphics.Color.rgb(194, 110, 18)
                badgePaint.shader = LinearGradient(x, y - r, x, y + r, topCol, botCol, Shader.TileMode.CLAMP)
                canvas.nativeCanvas.drawPath(badgePath, badgePaint)
                badgePaint.shader = null

                rimPaint.color = if (isSix) android.graphics.Color.rgb(190, 248, 255) else android.graphics.Color.rgb(255, 244, 185)
                rimPaint.strokeWidth = (scale * 0.22f).coerceAtLeast(1.1f)
                canvas.nativeCanvas.drawPath(badgePath, rimPaint)

                digitPaint.color = android.graphics.Color.WHITE
                digitPaint.textSize = scale * 2.55f * pulse
                val baseline = y - (digitPaint.ascent() + digitPaint.descent()) / 2f
                canvas.nativeCanvas.drawText(if (isSix) "6" else "7", x, baseline, digitPaint)
            }
        }
    }
}
