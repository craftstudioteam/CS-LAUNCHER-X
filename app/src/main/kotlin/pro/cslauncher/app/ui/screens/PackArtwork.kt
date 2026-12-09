package pro.cslauncher.app.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import pro.cslauncher.app.Services
import pro.cslauncher.app.content.CurseForgeKey
import pro.cslauncher.app.ui.theme.*
import pro.cslauncher.core.content.*
import pro.cslauncher.core.util.Hashing
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap

/** Only visible cards load artwork; cap catalog requests and never infer a project from its name. */
private object PackArtworkLookup {
    val gate = Semaphore(3)
    val resolved = ConcurrentHashMap<String, String>()
}

private data class PackArt(val embedded: ImageBitmap? = null, val url: String? = null)

@Composable
internal fun PackArtwork(path: Path, indexed: IndexedContent?, revision: Int, size: Dp, shader: Boolean) {
    val px = with(LocalDensity.current) { size.roundToPx().coerceAtLeast(1) }
    val fileKey = "pack-art:$path:$revision:$px"
    val result by produceState(PackArt(), path, indexed, revision, px) {
        value = withContext(Dispatchers.IO) {
            val stamp = runCatching { Files.getLastModifiedTime(path).toMillis() }.getOrDefault(0L)
            val bytes = PackInspector.iconBytes(path)
            val embedded = bytes?.let { ImageCache.decodeInto("$fileKey:$stamp", it, px) }
            if (embedded != null) PackArt(embedded = embedded)
            else {
                val remembered = indexed?.iconUrl?.takeIf { it.startsWith("https://") }
                val cacheKey = if (indexed != null) "${indexed.source}:${indexed.projectId}" else "$fileKey:hash"
                val url = remembered ?: PackArtworkLookup.resolved[cacheKey] ?: PackArtworkLookup.gate.withPermit {
                    runCatching {
                        when {
                            indexed?.source == "modrinth" -> ModrinthCatalog(Services.http).projectById(indexed.projectId)?.iconUrl
                            indexed?.source == "curseforge" -> CurseForgeCatalog(Services.http, CurseForgeKey.effective()).takeIf { it.available }?.projectIcon(indexed.projectId)
                            // Hash match only: never show an unrelated image for similarly named files.
                            Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) && Files.size(path) <= 256L * 1024 * 1024 ->
                                ModrinthCatalog(Services.http).projectIconForFile(Hashing.sha1(path))
                            else -> null
                        }
                    }.getOrNull()?.also {
                        if (PackArtworkLookup.resolved.size >= 512) PackArtworkLookup.resolved.clear()
                        PackArtworkLookup.resolved[cacheKey] = it
                    }
                }
                PackArt(url = url)
            }
        }
    }
    val art = result.embedded
    if (art != null) Image(art, contentDescription = null, modifier = Modifier.size(size), contentScale = ContentScale.Fit,
        filterQuality = if (art.width <= 64) FilterQuality.None else FilterQuality.Low)
    else RemoteImage(result.url, size, fallbackIcon = if (shader) "sun" else "painting")
}
