package pro.cslauncher.app.friends

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import pro.cslauncher.app.Services
import pro.cslauncher.core.friends.FriendsApi
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.Collections

/**
 * Photos in CS Friends chats, stored exactly where CS Launcher Plus stores them (the public `cs-chat` bucket of the
 * friends backend, `<account id>/<ms>-<hex>.jpg`), so photos travel between both launchers. Outgoing pictures are
 * re-encoded as JPEG: longest side 1280 px, at most ~700 KB, camera rotation applied.
 */
object ChatMedia {
    const val MAX_SIDE = 1280
    const val MAX_BYTES = 700 * 1024
    private const val MAX_INPUT = 40 * 1024 * 1024

    class PhotoException(message: String) : IOException(message)

    private val cache = object : LruCache<String, ImageBitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
    }
    private val failed: MutableSet<String> = Collections.synchronizedSet(HashSet())
    private val gate = Semaphore(2)

    // ---------------------------------------------------------------- send

    /** Encodes and uploads a picked picture; returns its public URL. */
    suspend fun upload(ctx: Context, uri: Uri): String = withContext(Dispatchers.IO) {
        val raw = ctx.contentResolver.openInputStream(uri)?.use { readCapped(it) } ?: throw PhotoException("The picture could not be opened")
        uploadJpeg(encode(raw))
    }

    suspend fun upload(file: File): String = withContext(Dispatchers.IO) { uploadJpeg(encode(file.inputStream().use { readCapped(it) })) }

    private fun readCapped(i: java.io.InputStream): ByteArray {
        val out = ByteArrayOutputStream(); val buf = ByteArray(16 * 1024); var total = 0
        while (true) { val n = i.read(buf); if (n < 0) break; total += n; if (total > MAX_INPUT) throw PhotoException("This picture is too large"); out.write(buf, 0, n) }
        return out.toByteArray()
    }

    private fun uploadJpeg(jpeg: ByteArray): String {
        if (FriendsApi.ANON_KEY.isBlank()) throw IOException("CS Friends photo upload is not configured in this build")
        val me = Services.friendsStore.profile().id.ifEmpty { "anon" }
        val name = "$me/${System.currentTimeMillis()}-${Integer.toHexString((Math.random() * 0x7fffffff).toInt())}.jpg"
        val headers = mapOf("apikey" to FriendsApi.ANON_KEY, "Authorization" to "Bearer ${FriendsApi.ANON_KEY}",
            "Content-Type" to "image/jpeg", "Cache-Control" to "public, max-age=31536000")
        Services.friendsHttp.open(FriendsApi.CHAT_UPLOAD + name, headers, "POST", jpeg).use { r ->
            if (r.code / 100 != 2) throw IOException("Photo upload failed (${r.code}): " + r.body.readBytes().decodeToString().take(200))
        }
        return FriendsApi.CHAT_PUBLIC + name
    }

    /** JPEG for the chat (same limits as CS Launcher Plus). */
    internal fun encode(raw: ByteArray): ByteArray {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(raw, 0, raw.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw PhotoException("This file is not a picture")
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_SIDE) sample *= 2
        var bmp = BitmapFactory.decodeByteArray(raw, 0, raw.size, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: throw PhotoException("This picture could not be read")
        val scale = minOf(1f, MAX_SIDE.toFloat() / maxOf(bmp.width, bmp.height))
        val rotation = exifRotation(raw)
        if (scale < 1f || rotation != 0) {
            val m = Matrix(); if (scale < 1f) m.postScale(scale, scale); if (rotation != 0) m.postRotate(rotation.toFloat())
            val t = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
            if (t !== bmp) { bmp.recycle(); bmp = t }
        }
        var quality = 86; var out: ByteArray
        do {
            out = ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray()
            quality -= 12
        } while (out.size > MAX_BYTES && quality >= 40)
        bmp.recycle()
        return out
    }

    private fun exifRotation(raw: ByteArray): Int = try {
        when (android.media.ExifInterface(ByteArrayInputStream(raw)).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, android.media.ExifInterface.ORIENTATION_NORMAL)) {
            android.media.ExifInterface.ORIENTATION_ROTATE_90 -> 90
            android.media.ExifInterface.ORIENTATION_ROTATE_180 -> 180
            android.media.ExifInterface.ORIENTATION_ROTATE_270 -> 270
            else -> 0
        }
    } catch (_: Exception) { 0 }

    // ---------------------------------------------------------------- screenshots

    /** Newest game screenshots of every instance, newest first. */
    fun screenshots(max: Int = 60): List<File> {
        val seen = HashSet<String>(); val out = ArrayList<File>()
        val dirs = runCatching { Services.profiles.load().profiles.map { it.gameDir(Services.dirs).resolve("screenshots").toFile() } }.getOrDefault(emptyList()) +
            Services.dirs.sharedGameDir.resolve("screenshots").toFile()
        for (d in dirs) {
            if (!seen.add(d.absolutePath)) continue
            d.listFiles()?.forEach { f -> val n = f.name.lowercase(); if (f.isFile && f.length() > 0 && (n.endsWith(".png") || n.endsWith(".jpg") || n.endsWith(".jpeg"))) out += f }
        }
        return out.sortedByDescending { it.lastModified() }.take(max)
    }

    suspend fun thumbnail(f: File, sidePx: Int): ImageBitmap? = withContext(Dispatchers.IO) {
        cache.get("thumb:" + f.absolutePath)?.let { return@withContext it }
        val b = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.absolutePath, b)
        if (b.outWidth <= 0) return@withContext null
        var sample = 1
        while (minOf(b.outWidth, b.outHeight) / (sample * 2) >= sidePx) sample *= 2
        BitmapFactory.decodeFile(f.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.RGB_565 })
            ?.asImageBitmap()?.also { cache.put("thumb:" + f.absolutePath, it) }
    }

    // ---------------------------------------------------------------- receive

    fun peek(url: String): ImageBitmap? = cache.get(url)

    /** A chat photo (cached); null when it cannot be loaded. */
    suspend fun load(url: String): ImageBitmap? = withContext(Dispatchers.IO) {
        cache.get(url)?.let { return@withContext it }
        if (url in failed || !url.startsWith("https://")) return@withContext null
        val img = gate.withPermit {
            runCatching {
                Services.friendsHttp.open(url, mapOf("apikey" to FriendsApi.ANON_KEY)).use { r ->
                    if (r.code != 200) null else {
                        val raw = readCapped(r.body)
                        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeByteArray(raw, 0, raw.size, bounds)
                        var sample = 1
                        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 1600) sample *= 2
                        BitmapFactory.decodeByteArray(raw, 0, raw.size, BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.RGB_565 })?.asImageBitmap()
                    }
                }
            }.getOrNull()
        }
        if (img == null) failed += url else cache.put(url, img)
        img
    }

    /**
     * Saves a received photo: Pictures/CS Launcher X through MediaStore on Android 10+; on older versions the app's own
     * Pictures folder (no storage permission is requested). Returns where it went.
     */
    suspend fun save(ctx: Context, url: String): String = withContext(Dispatchers.IO) {
        val bytes = Services.friendsHttp.open(url, mapOf("apikey" to FriendsApi.ANON_KEY)).use { r ->
            if (r.code != 200) throw IOException("Download failed (${r.code})"); readCapped(r.body)
        }
        val name = "cs-chat-${System.currentTimeMillis()}.jpg"
        if (Build.VERSION.SDK_INT >= 29) {
            val v = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name); put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/CS Launcher X")
            }
            val item = ctx.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v) ?: throw IOException("The gallery refused the picture")
            ctx.contentResolver.openOutputStream(item)?.use { it.write(bytes) } ?: throw IOException("The gallery refused the picture")
            "Pictures/CS Launcher X"
        } else {
            val dir = File(ctx.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: ctx.filesDir, "CS Launcher X").apply { mkdirs() }
            File(dir, name).writeBytes(bytes)
            dir.absolutePath
        }
    }
}
