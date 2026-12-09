package pro.cslauncher.app.ui.theme

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

private val vectorCache = HashMap<String, ImageVector>()

/** Names of every icon the UI can draw. Unknown names fall back to "info". */
val iconNames: Set<String> get() = SimpleIconData.paths.keys

/** Builds (once) the vector for an icon name; the 960-unit Material Symbols viewport is shifted so y runs 0..960. */
fun iconVector(name: String): ImageVector = synchronized(vectorCache) {
    vectorCache.getOrPut(name) {
        val d = SimpleIconData.paths[name] ?: SimpleIconData.paths.getValue("info")
        ImageVector.Builder(name, 24.dp, 24.dp, 960f, 960f)
            .addGroup(translationY = 960f)
            .addPath(addPathNodes(d), fill = SolidColor(Color.White))
            .clearGroup()
            .build()
    }
}

/** Simple single-colour line icon, used on buttons, chips, tiles, the dock and lists. */
@Composable
fun AppIcon(name: String, modifier: Modifier = Modifier, size: Dp = 18.dp, tint: Color = Color.White, contentDescription: String? = null) =
    Image(rememberVectorPainter(iconVector(name)), contentDescription, modifier.size(size), colorFilter = ColorFilter.tint(tint))

/**
 * Larger icon for instance, content and empty-state slots (formerly colour pixel art). Same simple icon set, drawn
 * in the primary text colour so it reads as a clean symbol on its glass tile.
 */
@Composable
fun ArtIcon(name: String, modifier: Modifier = Modifier, size: Dp = 24.dp, contentDescription: String? = null) =
    AppIcon(name, modifier, size, LocalPalette.current.text, contentDescription)

/** Consistent chip colour per icon, so the same action always has the same colour everywhere. */
fun tintFor(icon: String): Tint = when (icon) {
    "play", "grass", "check", "shield" -> Tint.GRASS
    "pickaxe", "download", "refresh", "chat", "info" -> Tint.SKY
    "painting", "hand" -> Tint.PINK
    "world", "chart", "eye", "upload" -> Tint.TEAL
    "chest", "bolt", "folder", "sun", "star", "warning" -> Tint.AMBER
    "gamepad", "mouse", "music" -> Tint.VIOLET
    "record", "trash", "stop" -> Tint.RED
    "image", "camera", "door" -> Tint.PEACH
    "settings", "terminal", "keyboard", "more" -> Tint.SLATE
    else -> Tint.INDIGO
}
