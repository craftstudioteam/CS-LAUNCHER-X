package pro.cslauncher.app.ui.screens

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.Dp
import kotlin.math.cos
import kotlin.math.sin

/** World units match the player's skin model; y increases upwards. */
internal data class WorldPoint(val x: Float, val y: Float, val z: Float)
internal data class WorldProjected(val x: Float, val y: Float, val depth: Float)
internal fun projectWorld(point: WorldPoint, yaw: Float, pitch: Float): WorldProjected {
    val cy = cos(yaw); val sy = sin(yaw); val cp = cos(pitch); val sp = sin(pitch)
    val x = point.x * cy + point.z * sy
    val z = -point.x * sy + point.z * cy
    return WorldProjected(x, -point.y * cp - z * sp, -point.y * sp + z * cp)
}
internal fun groundAnchor(modelTop: Float, modelHeight: Float, modelWidth: Float, pitch: Float): Float {
    val scale = minOf(modelWidth / 31f, modelHeight / 41f)
    return modelTop + modelHeight / 2f + 16f * cos(pitch) * scale
}

private data class Voxel(val x: Float, val z: Float, val width: Float, val depth: Float, val bottom: Float, val top: Float,
                         val topColor: Color, val frontColor: Color, val sideColor: Color, val texture: Boolean = false)
private data class ProjectedFace(val points: List<WorldProjected>, val color: Color, val depth: Float, val textured: Boolean, val seed: Int)

/** Deterministic authored 3D cubes, not an image. Coordinates stay stable across animation frames. */
private fun buildWorld(): List<Voxel> {
    val voxels = mutableListOf<Voxel>()
    // A broad, solid stepped island underneath the character.
    for (x in -1..1) for (z in -1..1) {
        val warm = (x + z + 4) % 3
        val grass = listOf(Color(0xFF80934A), Color(0xFF6F8740), Color(0xFF96A656))[warm]
        voxels += Voxel(x * 9f, z * 9f, 9f, 9f, -5.4f, 0f, grass, Color(0xFF6B4B35), Color(0xFF4A352B), true)
    }
    // Terraced terrain recedes towards the vanishing area; no billboard or background bitmap.
    for (row in 0..8) for (column in -7..7) {
        if (row < 2 && column in -2..2) continue
        val x = column * 10f + if (row % 2 == 0) 0f else 5f
        val z = 19f + row * 9f
        val h = -7.5f + ((column * 7 + row * 11 + 120) % 4) * 1.9f
        val tone = (column * 13 + row * 17 + 400) % 3
        val top = listOf(Color(0xFF514B3D), Color(0xFF625745), Color(0xFF46503B))[tone]
        voxels += Voxel(x, z, 9.7f, 8.7f, -14f, h, top, Color(0xFF302B25), Color(0xFF25231F))
    }
    // Irregular block columns build the cavern's depth on the edges.
    for (row in 0..6) for (side in listOf(-1, 1)) for (col in 0..2) {
        val x = side * (31f + col * 9f + (row % 2) * 3f)
        val z = 8f + row * 12f
        val height = 9f + ((row * 11 + col * 7 + if (side < 0) 3 else 0) % 21)
        val top = if ((row + col) % 4 == 0) Color(0xFF6F654C) else Color(0xFF4D483E)
        voxels += Voxel(x, z, 9.5f, 10f, -10f, height, top, Color(0xFF38332C), Color(0xFF292721), true)
    }
    // Small grass tufts rise from the island's outer corners, not from a flat image.
    for (x in listOf(-11f, 11f)) for (z in listOf(-7f, 7f)) {
        voxels += Voxel(x, z, 1.1f, 1.1f, 0f, 2.3f, Color(0xFFB4C765), Color(0xFF6F8439), Color(0xFF596C30))
        voxels += Voxel(x + .9f, z + .5f, .7f, .7f, 0f, 1.4f, Color(0xFFC2CE71), Color(0xFF7F9342), Color(0xFF617333))
    }
    // Two short stone plinths and little luminous amber cubes flank the island.
    for (x in listOf(-25f, 25f)) {
        voxels += Voxel(x, 4f, 5f, 5f, -8f, 3f, Color(0xFF716750), Color(0xFF443C31), Color(0xFF302B26), true)
        voxels += Voxel(x, 4f, 2.8f, 2.8f, 3f, 6f, Color(0xFFFFE99A), Color(0xFFFFC459), Color(0xFFC7832B), true)
    }
    // Gold ore blocks are geometry too, placed among the cliffs.
    listOf(Triple(-35f, 35f, 14f), Triple(37f, 49f, 20f), Triple(-48f, 64f, 24f), Triple(42f, 18f, 11f)).forEach { (x,z,y) ->
        voxels += Voxel(x, z, 3.4f, 3.4f, y, y + 3.4f, Color(0xFFFFD777), Color(0xFFBF8129), Color(0xFF8E5C20), true)
    }
    return voxels
}

private fun faces(voxels: List<Voxel>, yaw: Float, pitch: Float): List<ProjectedFace> {
    val all = ArrayList<ProjectedFace>(voxels.size * 3)
    val sy = sin(yaw); val cy = cos(yaw); val sp = sin(pitch); val cp = cos(pitch)
    voxels.forEachIndexed { index, v ->
        val x0 = v.x - v.width / 2; val x1 = v.x + v.width / 2
        val z0 = v.z - v.depth / 2; val z1 = v.z + v.depth / 2
        val y0 = v.bottom; val y1 = v.top
        fun add(nx: Float, ny: Float, nz: Float, color: Color, p: List<WorldPoint>, faceId: Int) {
            val normalDepth = -ny * sp + (-nx * sy + nz * cy) * cp
            if (normalDepth >= 0f) return
            val points = p.map { projectWorld(it, yaw, pitch) }
            all += ProjectedFace(points, color, points.sumOf { it.depth.toDouble() }.toFloat() / 4f, v.texture, index * 7 + faceId)
        }
        fun p(x: Float, y: Float, z: Float) = WorldPoint(x, y, z)
        add(0f,1f,0f,v.topColor,listOf(p(x0,y1,z0),p(x1,y1,z0),p(x1,y1,z1),p(x0,y1,z1)),0)
        add(0f,0f,-1f,v.frontColor,listOf(p(x0,y1,z0),p(x1,y1,z0),p(x1,y0,z0),p(x0,y0,z0)),1)
        add(0f,0f,1f,v.frontColor,listOf(p(x1,y1,z1),p(x0,y1,z1),p(x0,y0,z1),p(x1,y0,z1)),2)
        add(-1f,0f,0f,v.sideColor,listOf(p(x0,y1,z1),p(x0,y1,z0),p(x0,y0,z0),p(x0,y0,z1)),3)
        add(1f,0f,0f,v.sideColor,listOf(p(x1,y1,z0),p(x1,y1,z1),p(x1,y0,z1),p(x1,y0,z0)),4)
    }
    return all.sortedByDescending { it.depth }
}

private fun DrawScope.drawWorldFace(face: ProjectedFace, centerX: Float, groundY: Float, scale: Float) {
    val p = face.points.map { Offset(centerX + it.x * scale, groundY + it.y * scale) }
    val fog = ((face.depth - 15f) / 145f).coerceIn(0f, .52f)
    val base = lerp(face.color, Color(0xFF201C19), fog)
    fun quad(points: List<Offset>, color: Color) {
        val path = Path().apply { moveTo(points[0].x, points[0].y); points.drop(1).forEach { lineTo(it.x, it.y) }; close() }
        drawPath(path, color)
    }
    quad(p, base)
    // Pixel geometry lies directly on each face, so texture shares its perspective.
    if (face.textured) {
        fun mix(a: Offset, b: Offset, t: Float) = a + (b - a) * t
        fun at(u: Float, v: Float): Offset = mix(mix(p[0], p[1], u), mix(p[3], p[2], u), v)
        for (j in 0..3) for (i in 0..3) {
            val n = ((face.seed * 97 + i * 61 + j * 43) and 15)
            if (n % 3 == 0) continue
            val color = if (n % 2 == 0) Color.White.copy(alpha = .035f) else Color.Black.copy(alpha = .08f)
            quad(listOf(at(i/4f,j/4f), at((i+1)/4f,j/4f), at((i+1)/4f,(j+1)/4f), at(i/4f,(j+1)/4f)), color)
        }
    }
    val outline = Path().apply { moveTo(p[0].x,p[0].y); p.drop(1).forEach { lineTo(it.x,it.y) }; close() }
    drawPath(outline, Color(0x260D0B08), style = Stroke(width = .45f * density))
}

/** Actual projected cuboids, independently rendered each frame as the virtual camera changes. */
@Composable
internal fun VoxelWorldScene(tilt: Offset, reduceMotion: Boolean, modelWidth: Dp, modelHeight: Dp, modelTop: Dp, pitch: Float) {
    val world = remember { buildWorld() }
    val yaw = -.22f + tilt.x * .24f
    val projected = remember(yaw, pitch) { faces(world, yaw, pitch) }
    Box(Modifier.fillMaxSize()) {
    Canvas(Modifier.fillMaxSize()) {
        val w = modelWidth.toPx(); val h = modelHeight.toPx(); val top = modelTop.toPx()
        val scale = minOf(w / 31f, h / 41f)
        val ground = groundAnchor(top, h, w, pitch)
        drawRect(Brush.verticalGradient(listOf(Color(0xFF111015), Color(0xFF332A23), Color(0xFF141719))))
        drawRect(Brush.radialGradient(listOf(Color(0x99D49B4B), Color(0x334E3929), Color.Transparent),
            center = Offset(size.width * (.50f - tilt.x * .015f), size.height * .22f), radius = size.width * .55f))
        // Soft pool of light is placed at each torch's actual projected 3D position.
        for (x in listOf(-25f, 25f)) {
            val pt = projectWorld(WorldPoint(x, 5f, 4f), yaw, pitch)
            val center = Offset(size.width / 2f + pt.x * scale, ground + pt.y * scale)
            drawCircle(Brush.radialGradient(listOf(Color(0x66FFBA4B), Color.Transparent), center, scale * 8f), radius = scale * 8f, center = center)
        }
        projected.forEach { drawWorldFace(it, size.width / 2f, ground, scale) }
        drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Transparent, Color(0x660C0A09))))
    }
    EmberField(tilt, reduceMotion)
    }
}

/** Animate only this small overlay; the more expensive geometry redraws only when the camera moves. */
@Composable
private fun EmberField(tilt: Offset, reduceMotion: Boolean) {
    val still = reduceMotion || LocalInspectionMode.current
    val time = if (still) 0f else {
        val transition = rememberInfiniteTransition(label = "voxelAtmosphere")
        val value by transition.animateFloat(0f, 1f, infiniteRepeatable(tween(11000, easing = LinearEasing), RepeatMode.Restart), label = "voxelTime")
        value
    }
    Canvas(Modifier.fillMaxSize()) {
        for (i in 0 until 16) {
            val x = (((i * 47 + 9) % 100) / 100f + tilt.x * .01f) * size.width
            val y = ((((i * 29 + 7) % 100) / 100f - time * .13f + 1f) % 1f) * size.height
            drawCircle(Color(0xFFFFCC78).copy(alpha = .15f + (i % 3) * .06f), radius = (.6f + (i % 3) * .35f) * density, center = Offset(x,y))
        }
    }
}
