package pro.cslauncher.app.ui.media

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.util.LruCache
import android.widget.ImageView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.viewinterop.AndroidView
import coil.ImageLoader
import coil.compose.SubcomposeAsyncImage
import coil.decode.GifDecoder
import coil.decode.ImageDecoderDecoder
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import pro.cslauncher.app.ui.theme.LocalReduceMotion
import java.io.File
import java.io.InputStream

/**
 * Profile icon / background pictures, stored by the launcher in `files/profile_media/<profileId>/`.
 * Any common image type works: PNG, JPEG, GIF (animated), WebP (animated), HEIF/AVIF (Android 9+), BMP.
 */
object ProfileMedia {
    enum class Kind(val prefix: String) { ICON("icon"), BACKGROUND("background") }

    const val MAX_BYTES = 30L * 1024 * 1024

    /** File extension for the image type detected from its first bytes; null = not a supported image. */
    fun sniff(head: ByteArray): String? {
        fun at(o: Int, vararg b: Int) = head.size >= o + b.size && b.indices.all { head[o + it].toInt() and 0xFF == b[it] }
        fun ascii(o: Int, s: String) = head.size >= o + s.length && s.indices.all { head[o + it].toInt().toChar() == s[it] }
        return when {
            at(0, 0x89, 0x50, 0x4E, 0x47) -> "png"
            at(0, 0xFF, 0xD8, 0xFF) -> "jpg"
            ascii(0, "GIF87a") || ascii(0, "GIF89a") -> "gif"
            ascii(0, "RIFF") && ascii(8, "WEBP") -> "webp"
            ascii(0, "BM") -> "bmp"
            ascii(4, "ftyp") -> when {
                ascii(8, "avif") || ascii(8, "avis") -> "avif"
                ascii(8, "heic") || ascii(8, "heix") || ascii(8, "mif1") || ascii(8, "msf1") -> "heic"
                ascii(8, "isom") || ascii(8, "iso2") || ascii(8, "mp41") || ascii(8, "mp42") || ascii(8, "avc1") -> "mp4"
                else -> null
            }
            else -> null
        }
    }

    private fun dir(root: File, profileId: String): File {
        require(profileId.isNotBlank() && profileId.all { it.isLetterOrDigit() || it == '-' || it == '_' }) { "Invalid profile id" }
        return File(root, profileId)
    }

    /** Copies [input] (closed afterwards) as the profile's icon/background and removes the previous one. */
    fun store(root: File, profileId: String, kind: Kind, input: InputStream): File = input.use { ins ->
        val d = dir(root, profileId).apply { mkdirs() }
        val tmp = File(d, ".${kind.prefix}.part")
        var total = 0L
        val head = ByteArray(32); var headLen = 0
        tmp.outputStream().use { out ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = ins.read(buf); if (n < 0) break
                if (headLen < head.size) { val c = minOf(n, head.size - headLen); System.arraycopy(buf, 0, head, headLen, c); headLen += c }
                total += n
                if (total > MAX_BYTES) { out.close(); tmp.delete(); throw IllegalArgumentException("Media must be at most ${MAX_BYTES / 1024 / 1024} MB") }
                out.write(buf, 0, n)
            }
        }
        val ext = sniff(head.copyOf(headLen)) ?: run { tmp.delete(); throw IllegalArgumentException("Unsupported media (images or MP4 wallpapers)") }
        if (ext == "mp4" && kind != Kind.BACKGROUND) { tmp.delete(); throw IllegalArgumentException("MP4 is supported for wallpapers only") }
        if ((ext == "heic" || ext == "avif") && Build.VERSION.SDK_INT < 28) { tmp.delete(); throw IllegalArgumentException("HEIF/AVIF images need Android 9 or newer") }
        // A new name each time so caches never show the old picture.
        val dest = File(d, "${kind.prefix}-${System.currentTimeMillis()}.$ext")
        if (!tmp.renameTo(dest)) { tmp.delete(); throw IllegalStateException("Could not save the image") }
        dest
    }

    /** Deletes stored pictures of [profileId] that the saved profile no longer uses (e.g. replaced or removed ones). */
    fun prune(root: File, profileId: String, keep: Set<String?>) {
        val d = runCatching { dir(root, profileId) }.getOrNull()?.takeIf { it.isDirectory } ?: return
        val keepPaths = keep.filterNotNull().mapNotNull { runCatching { File(it).canonicalPath }.getOrNull() }.toSet()
        d.listFiles()?.filter { it.isFile && it.canonicalPath !in keepPaths }?.forEach { it.delete() }
        ImageCache.evictDir(d)
    }

    /** Removes the stored file for [path] if it belongs to the launcher's media folder. */
    fun deleteFile(root: File, path: String?) {
        val f = path?.let(::File) ?: return
        if (f.canonicalPath.startsWith(root.canonicalPath + File.separator)) { f.delete(); ImageCache.evictDir(f.parentFile ?: return) }
    }

    fun deleteAll(root: File, profileId: String) {
        runCatching { dir(root, profileId).takeIf { it.isDirectory }?.let { d -> d.listFiles()?.forEach { it.delete() }; d.delete(); ImageCache.evictDir(d) } }
    }
}

/** Decoded pictures: static ones as bitmaps (size-capped LRU), animated ones as drawables. */
private object ImageCache {
    sealed interface Img { class Still(val bmp: Bitmap) : Img; class Animated(val drawable: Drawable, val still: Bitmap?) : Img }

    private val cache = object : LruCache<String, Img>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Img) = when (value) {
            is Img.Still -> value.bmp.allocationByteCount
            is Img.Animated -> 1
        }
    }

    fun get(key: String): Img? = cache.get(key)
    fun put(key: String, img: Img) { cache.put(key, img) }
    fun evictDir(d: File) { val p = d.absolutePath; cache.snapshot().keys.filter { it.startsWith(p) }.forEach { cache.remove(it) } }

    fun decode(file: File, maxPx: Int, animated: Boolean): Img? {
        if (!file.isFile) return null
        val key = "${file.absolutePath}|$maxPx|$animated"
        get(key)?.let { return it }
        val img = if (Build.VERSION.SDK_INT >= 28) decode28(file, maxPx, animated) else decodeLegacy(file, maxPx)?.let { Img.Still(it) }
        // Animated drawables are never shared between views (a drawable has one callback), so only stills are cached.
        if (img is Img.Still) put(key, img)
        return img
    }

    private fun sampleFor(w: Int, h: Int, maxPx: Int): Int { var s = 1; while (maxOf(w, h) / (s * 2) >= maxPx) s *= 2; return s }

    @androidx.annotation.RequiresApi(28)
    private fun decode28(file: File, maxPx: Int, animated: Boolean): Img? {
        val src = ImageDecoder.createSource(file)
        val format = file.inputStream().use { sniffStream -> val head = ByteArray(32); val n = sniffStream.read(head); ProfileMedia.sniff(head.copyOf(n.coerceAtLeast(0))) }
        if (animated && (format == "gif" || format == "webp")) {
            val d = runCatching { ImageDecoder.decodeDrawable(src) { dec, info, _ -> dec.setTargetSampleSize(sampleFor(info.size.width, info.size.height, maxPx)) } }.getOrNull()
            if (d is AnimatedImageDrawable) return Img.Animated(d, null)
            if (d != null) return Img.Still(drawableToBitmap(d))
        }
        val bmp = runCatching {
            ImageDecoder.decodeBitmap(src) { dec, info, _ ->
                dec.setTargetSampleSize(sampleFor(info.size.width, info.size.height, maxPx))
                dec.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        }.getOrNull() ?: decodeLegacy(file, maxPx)
        return bmp?.let { Img.Still(it) }
    }

    private fun drawableToBitmap(d: Drawable): Bitmap {
        val w = d.intrinsicWidth.coerceAtLeast(1); val h = d.intrinsicHeight.coerceAtLeast(1)
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { b -> d.setBounds(0, 0, w, h); d.draw(android.graphics.Canvas(b)) }
    }

    private fun decodeLegacy(file: File, maxPx: Int): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, o)
        if (o.outWidth <= 0) return null
        return BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sampleFor(o.outWidth, o.outHeight, maxPx) })
    }
}

@androidx.annotation.RequiresApi(28)
private object Anim {
    fun run(d: Drawable, play: Boolean) { (d as? AnimatedImageDrawable)?.let { if (play) it.start() else it.stop() } }
}

/**
 * Shows a stored profile picture. Animated GIF/WebP play (Android 9+) unless reduced motion is on or [animate] is false,
 * in which case the first frame is shown. Decoding happens off the main thread; [fallback] shows meanwhile or on error.
 */
@Composable
fun ProfileImage(path: String?, modifier: Modifier = Modifier, maxPx: Int = 512, animate: Boolean = true, contentScale: ContentScale = ContentScale.Crop,
                 fallback: @Composable () -> Unit = {}) {
    if (path == null || LocalInspectionMode.current) { Box(modifier) { fallback() }; return }
    val play = animate && !LocalReduceMotion.current
    val img by produceState<ImageCache.Img?>(null, path, maxPx, play) { value = withContext(Dispatchers.IO) { runCatching { ImageCache.decode(File(path), maxPx, play) }.getOrNull() } }
    when (val i = img) {
        null -> Box(modifier) { fallback() }
        is ImageCache.Img.Still -> Image(remember(i) { i.bmp.asImageBitmap() }, null, modifier, contentScale = contentScale)
        is ImageCache.Img.Animated -> {
            val scale = when (contentScale) { ContentScale.Fit -> ImageView.ScaleType.FIT_CENTER; ContentScale.FillBounds -> ImageView.ScaleType.FIT_XY; else -> ImageView.ScaleType.CENTER_CROP }
            Box(modifier) {
                AndroidView({ ctx -> ImageView(ctx).apply { scaleType = scale } }, Modifier.fillMaxSize(), update = { v ->
                    if (v.drawable !== i.drawable) v.setImageDrawable(i.drawable)
                })
            }
            // Runs only while on screen: started here, stopped when this picture leaves composition.
            DisposableEffect(i) {
                if (Build.VERSION.SDK_INT >= 28) Anim.run(i.drawable, true)
                onDispose { if (Build.VERSION.SDK_INT >= 28) Anim.run(i.drawable, false) }
            }
        }
    }
}

/** The launcher's built-in background picture (animated GIF), used for every instance that has no picture of its own. */
@Composable
fun DefaultBackdrop(modifier: Modifier = Modifier) {
    if (LocalInspectionMode.current) {
        Box(modifier.fillMaxSize().background(Color(0xFF0B0D12)))
        return
    }
    val ctx = LocalContext.current
    val reduce = LocalReduceMotion.current
    val imageLoader = remember(ctx.applicationContext) {
        ImageLoader.Builder(ctx.applicationContext)
            .components {
                if (Build.VERSION.SDK_INT >= 28) add(ImageDecoderDecoder.Factory())
                else add(GifDecoder.Factory())
            }
            .respectCacheHeaders(false)
            .build()
    }
    SubcomposeAsyncImage(
        model = ImageRequest.Builder(ctx)
            .data(pro.cslauncher.app.R.drawable.default_background)
            .crossfade(!reduce)
            .build(),
        imageLoader = imageLoader,
        contentDescription = null,
        modifier = modifier.fillMaxSize(),
        contentScale = ContentScale.Crop,
        loading = {
            Box(Modifier.fillMaxSize().background(Color(0xFF0B0D12)))
        },
        error = {
            Box(Modifier.fillMaxSize().background(Color(0xFF0B0D12)))
        }
    )
}

/** An instance's background picture (animated GIF/WebP play), or the built-in default when it has none. */
@Composable
fun ProfileBackdrop(path: String?, modifier: Modifier = Modifier, maxPx: Int = 1280) {
    if (path?.endsWith(".mp4", ignoreCase = true) == true) {
        Box(modifier.background(Color(0xFF0B0D12))) {
            LauncherVideo(android.net.Uri.fromFile(File(path)), Modifier.fillMaxSize(), loop = true, muted = true,
                play = !LocalReduceMotion.current && maxPx >= 1000)
        }
    } else if (path == null) DefaultBackdrop(modifier) else ProfileImage(path, modifier, maxPx = maxPx, fallback = { DefaultBackdrop(Modifier.fillMaxSize()) })
}
