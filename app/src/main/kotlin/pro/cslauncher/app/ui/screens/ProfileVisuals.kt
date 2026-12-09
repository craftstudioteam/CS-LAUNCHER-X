package pro.cslauncher.app.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import pro.cslauncher.app.R
import pro.cslauncher.app.ui.isOptiFine
import pro.cslauncher.app.ui.media.ProfileImage
import pro.cslauncher.app.ui.theme.ArtIcon
import pro.cslauncher.app.ui.theme.ArtSlot
import pro.cslauncher.core.profile.LoaderType
import pro.cslauncher.core.profile.Profile

private val PROFILE_ICONS = setOf("grass", "chest", "bolt", "pickaxe", "world", "book", "star", "shield", "gamepad", "sun", "painting", "head")

/** The loaders' own logos (Fabric, Quilt, Forge, NeoForge, OptiFine) and the modpack mark, shown as instance icons. */
val LOADER_LOGOS: Map<String, Int> = linkedMapOf(
    "fabric" to R.drawable.loader_fabric, "quilt" to R.drawable.loader_quilt, "forge" to R.drawable.loader_forge,
    "neoforge" to R.drawable.loader_neoforge, "optifine" to R.drawable.loader_optifine, "modpack" to R.drawable.loader_modpack,
)
/** Pixel-art logos are scaled without smoothing so they stay crisp. */
private val PIXEL_LOGOS = setOf("neoforge", "optifine", "fabric")

val PROFILE_ICON_CHOICES = LOADER_LOGOS.keys.toList() + PROFILE_ICONS.toList()

/** Default icon for a new instance of a loader type (its logo; plain Minecraft keeps the grass block). */
fun defaultIconFor(loader: LoaderType?, optiFine: Boolean = false): String = when {
    optiFine -> "optifine"
    loader == LoaderType.FABRIC -> "fabric"
    loader == LoaderType.QUILT -> "quilt"
    loader == LoaderType.FORGE -> "forge"
    loader == LoaderType.NEOFORGE -> "neoforge"
    else -> "grass"
}

/**
 * Stored when the user explicitly picks the grass block. Plain "grass" is the old default every profile carried, which
 * means "automatic" (the loader's logo), so an explicit choice needs its own key or it would fall back to the logo.
 */
const val GRASS_CHOSEN = "grass-block"

/** The key to store for a symbol picked in an icon grid. */
fun storedIconKey(picked: String): String = if (picked == "grass") GRASS_CHOSEN else picked

/** Icon key for a profile: the user's explicit choice, else the logo of its loader / OptiFine. */
fun profileIcon(p: Profile): String = profileIcon(p.iconKey, p.loader?.type, p.isOptiFine)

/** Same as [profileIcon] from the stored parts (the game process only has the launch plan's copy of them). */
fun profileIcon(iconKey: String, loader: LoaderType?, optiFine: Boolean): String = when {
    iconKey == GRASS_CHOSEN -> "grass"
    iconKey == pro.cslauncher.core.engine.CsEngineSpec.ICON_KEY -> iconKey
    iconKey in LOADER_LOGOS -> iconKey
    optiFine && iconKey == "grass" -> "optifine"
    iconKey != "grass" && iconKey in PROFILE_ICONS -> iconKey
    else -> defaultIconFor(loader)
}

/** Pixel-art logos must be scaled without smoothing. */
fun isPixelLogo(key: String) = key in PIXEL_LOGOS

fun profileSubtitle(p: Profile): String = if (p.isStarlingEngine) "26.3 · Starling Preview · not playable yet" else if (p.isCsEngine) "${pro.cslauncher.core.engine.CsEngineSpec.MINECRAFT_VERSION} · ${pro.cslauncher.core.engine.CsEngineSpec.DISPLAY_NAME}" else listOfNotNull(
    p.versionId,
    p.loader?.takeIf { it.type != LoaderType.VANILLA }?.let { "${loaderName(it.type)} ${pro.cslauncher.core.content.LoaderVersion(it.version, true).display(p.versionId)}".trim() },
    if (p.isOptiFine) "OptiFine ${p.launchVersionId!!.substringAfter("-OptiFine_")}" else null,
).joinToString(" · ")

fun loaderName(t: LoaderType): String = when (t) {
    LoaderType.NEOFORGE -> "NeoForge"
    else -> t.name.lowercase().replaceFirstChar(Char::uppercase)
}

/** A profile icon glyph: a loader logo picture or one of the simple symbols. */
@Composable
fun ProfileGlyph(key: String, size: Dp, modifier: Modifier = Modifier) {
    val logo = LOADER_LOGOS[key]
    if (logo != null) Image(androidx.compose.ui.graphics.ImageBitmap.imageResource(logo), contentDescription = key, contentScale = ContentScale.Fit,
        filterQuality = if (key in PIXEL_LOGOS) FilterQuality.None else FilterQuality.Medium,
        modifier = modifier.size(size * 1.25f).clip(RoundedCornerShape(size * 0.3f)))
    else ArtIcon(key, modifier, size = size)
}

/** Instance art: the profile's own picture (animated GIF/WebP play) or its icon, on the standard glass tile. */
@Composable
fun ProfileArt(p: Profile, size: Dp, iconSize: Dp, modifier: Modifier = Modifier) = ArtSlot(size, modifier) {
    val img = p.iconImage
    if (img == null) ProfileGlyph(profileIcon(p), iconSize)
    else {
        val px = with(LocalDensity.current) { size.roundToPx() } * 2
        ProfileImage(img, Modifier.fillMaxSize().clip(RoundedCornerShape(size * 0.28f)), maxPx = px.coerceIn(64, 512)) { ProfileGlyph(profileIcon(p), iconSize) }
    }
}

/** The running install job of a profile: CS Engine profiles share the engine's resource install. */
fun profileJob(jobs: Map<String, pro.cslauncher.app.install.InstallJob>, pr: Profile): pro.cslauncher.app.install.InstallJob? =
    (if (pr.isStarlingEngine) null else if (pr.isCsEngine) jobs[pro.cslauncher.app.engine.CsEngineInstaller.JOB_KEY] else jobs["task:profile-${pr.id}"] ?: jobs[pr.effectiveVersionId])?.takeIf { it.active }

/** True when the profile can start: its version is installed (Java) or the engine resources are (CS Engine). */
fun profileReady(pr: Profile, ui: pro.cslauncher.app.ui.UiState): Boolean =
    if (pr.isStarlingEngine) false else if (pr.isCsEngine) ui.engineInstalled else pr.effectiveVersionId in ui.installed && pr.installationState !in listOf("pending", "installing", "incomplete")
