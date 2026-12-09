package pro.cslauncher.app.ui.theme

import android.content.Context
import android.graphics.BitmapFactory
import android.os.Build
import coil.ImageLoader
import coil.compose.SubcomposeAsyncImage
import coil.decode.GifDecoder
import coil.decode.ImageDecoderDecoder
import coil.request.ImageRequest
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import pro.cslauncher.core.util.Hashing
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Small image loader for catalog icons: memory LRU + disk cache, HTTPS only, size-capped, at most 4 parallel downloads. */
object ImageCache {
    private val mem = LruCache<String, ImageBitmap>(96)
    private val missing = LruCache<String, Boolean>(256)
    private val gate = Semaphore(4)
    private const val MAX_BYTES = 3 * 1024 * 1024

    fun peek(key: String?): ImageBitmap? = key?.let { mem.get(it) }

    suspend fun load(ctx: Context, url: String, targetPx: Int): ImageBitmap? = withContext(Dispatchers.IO) {
        mem.get(url)?.let { return@withContext it }
        if (missing.get(url) == true || !url.startsWith("https://")) return@withContext null
        val dir = File(ctx.cacheDir, "img")
        val file = File(dir, Hashing.sha1(url.toByteArray()))
        val bytes = if (file.isFile) runCatching { file.readBytes() }.getOrNull() else gate.withPermit { download(url) }?.also { b ->
            dir.mkdirs(); runCatching { file.writeBytes(b) }; trim(dir)
        }
        val img = bytes?.let { decode(it, targetPx) }
        if (img == null) missing.put(url, true) else mem.put(url, img)
        img
    }

    /** Original encoded bytes, so animated GIF/WebP are not reduced to a single Bitmap frame. */
    suspend fun loadEncodedFile(ctx: Context, url: String): File? = withContext(Dispatchers.IO) {
        if (!url.startsWith("https://")) return@withContext null
        val dir = File(ctx.cacheDir, "img")
        val file = File(dir, Hashing.sha1(url.toByteArray()))
        if (file.isFile && file.length() in 1..MAX_BYTES.toLong()) return@withContext file
        gate.withPermit {
            if (file.isFile && file.length() in 1..MAX_BYTES.toLong()) return@withPermit file
            val bytes = download(url) ?: return@withPermit null
            dir.mkdirs()
            val tmp = File.createTempFile("icon-", ".part", dir)
            try {
                tmp.writeBytes(bytes)
                if (!tmp.renameTo(file)) { tmp.delete(); return@withPermit null }
                trim(dir)
                file
            } catch (_: Exception) { tmp.delete(); null }
        }
    }

    /** Puts an already-decoded image (e.g. a mod's embedded icon) into the memory cache. */
    fun decodeInto(key: String, bytes: ByteArray, targetPx: Int): ImageBitmap? =
        mem.get(key) ?: decode(bytes, targetPx)?.also { mem.put(key, it) }

    private fun decode(b: ByteArray, targetPx: Int): ImageBitmap? = runCatching {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(b, 0, b.size, o)
        if (o.outWidth <= 0 || o.outHeight <= 0) return null
        var sample = 1
        while (o.outWidth / (sample * 2) >= targetPx && o.outHeight / (sample * 2) >= targetPx) sample *= 2
        BitmapFactory.decodeByteArray(b, 0, b.size, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
    }.getOrNull()

    private fun download(url: String): ByteArray? = runCatching {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000; c.readTimeout = 15_000; c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", "CSLauncherX (Android launcher; icons)")
        try {
            if (c.responseCode != 200) return null
            c.inputStream.use { inp ->
                val out = ByteArrayOutputStream(); val buf = ByteArray(16 * 1024); var total = 0
                while (true) { val n = inp.read(buf); if (n < 0) break; total += n; if (total > MAX_BYTES) return null; out.write(buf, 0, n) }
                out.toByteArray()
            }
        } finally { c.disconnect() }
    }.getOrNull()

    private fun trim(dir: File) {
        val files = dir.listFiles() ?: return
        if (files.size <= 800) return
        files.sortedBy { it.lastModified() }.take(files.size - 600).forEach { it.delete() }
    }
}

/** Shared, lifecycle-aware animated decoder for all catalog/browser project icons. */
internal object CatalogImageLoader {
    @Volatile private var instance: ImageLoader? = null
    fun get(context: Context): ImageLoader = instance ?: synchronized(this) {
        instance ?: ImageLoader.Builder(context.applicationContext)
            .components {
                if (Build.VERSION.SDK_INT >= 28) add(ImageDecoderDecoder.Factory())
                else add(GifDecoder.Factory())
            }.build().also { instance = it }
    }
}

/** HTTPS-only, bounded disk cache and visible-only animation. Reduced motion uses a still image. */
@Composable
fun RemoteImage(url: String?, size: Dp, modifier: Modifier = Modifier, fallbackIcon: String = "image") {
    val ctx = LocalContext.current
    val px = with(LocalDensity.current) { size.roundToPx() }.coerceAtLeast(1)
    val reduce = LocalReduceMotion.current
    if (reduce) {
        val img by produceState(ImageCache.peek(url), url, px) {
            if (url != null && value == null) value = ImageCache.load(ctx.applicationContext, url, px)
        }
        val b = img
        if (b != null) Image(b, null, modifier.size(size), contentScale = ContentScale.Crop,
            filterQuality = if (b.width <= 64) FilterQuality.None else FilterQuality.Low)
        else ArtIcon(fallbackIcon, modifier, size = size * 0.7f)
    } else {
        val file by produceState<File?>(null, url) {
            value = url?.let { ImageCache.loadEncodedFile(ctx.applicationContext, it) }
        }
        if (file == null) ArtIcon(fallbackIcon, modifier, size = size * 0.7f)
        else SubcomposeAsyncImage(
            model = ImageRequest.Builder(ctx).data(file).size(px).build(),
            imageLoader = remember(ctx.applicationContext) { CatalogImageLoader.get(ctx.applicationContext) },
            contentDescription = null,
            modifier = modifier.size(size), contentScale = ContentScale.Crop,
            loading = { ArtIcon(fallbackIcon, size = size * 0.7f) },
            error = { ArtIcon(fallbackIcon, size = size * 0.7f) },
        )
    }
}

/** Image from bytes already in memory (e.g. a mod jar's icon), cached under [key]. */
@Composable
fun BytesImage(key: String, bytes: () -> ByteArray?, size: Dp, modifier: Modifier = Modifier, fallbackIcon: String = "pickaxe") {
    val px = with(LocalDensity.current) { size.roundToPx() }
    val img by produceState(ImageCache.peek(key), key) {
        if (value == null) value = withContext(Dispatchers.IO) { bytes()?.let { ImageCache.decodeInto(key, it, px) } }
    }
    val b = img
    if (b != null) Image(b, null, modifier.size(size), contentScale = ContentScale.Fit, filterQuality = if (b.width <= 64) FilterQuality.None else FilterQuality.Low)
    else ArtIcon(fallbackIcon, modifier, size = size * 0.7f)
}
