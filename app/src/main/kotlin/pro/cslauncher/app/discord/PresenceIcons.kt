package pro.cslauncher.app.discord

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import androidx.core.graphics.PathParser
import org.json.JSONObject
import pro.cslauncher.app.ui.screens.LOADER_LOGOS
import pro.cslauncher.app.ui.screens.isPixelLogo
import pro.cslauncher.app.ui.screens.profileIcon
import pro.cslauncher.app.ui.theme.SimpleIconDataAccess
import pro.cslauncher.core.presence.PresenceInfo
import pro.cslauncher.core.profile.LoaderType
import pro.cslauncher.core.util.CsLog
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Discord only shows images behind a public https URL, while a profile icon is a local picture or built-in art. This
 * renders the icon the way the launcher shows it (256 px PNG), and uploads it once to a public, write-once storage
 * bucket. The object name is the SHA-1 of the bytes, so the same icon is never uploaded twice and nothing can be
 * overwritten. URLs are cached in `files/discord_presence_icons.json` and shared by the launcher and game processes.
 *
 * The optional image-upload service is unconfigured in this distribution.
 */
class PresenceIcons(context: Context) {
    private val app = context.applicationContext
    private val cacheFile = File(app.filesDir, "discord_presence_icons.json")
    private val urlBySha = HashMap<String, String>()
    private val failed = HashSet<String>()
    private var loaded = false

    /** Public URL of the profile's icon, or null when it can't be published (the composer falls back to loader art). */
    fun profileIconUrl(info: PresenceInfo): String? {
        // A modpack's own Modrinth icon is already public (kept only while the picture is that icon).
        if (info.iconImage != null && info.iconUrl != null) return info.iconUrl
        val png = runCatching { render(info) }.onFailure { CsLog.w("Discord", "Icon render failed: ${it.message}") }.getOrNull() ?: return info.iconUrl
        return publish(png) ?: info.iconUrl
    }

    /** A saved server's 64×64 icon, scaled up without smoothing so Discord keeps it sharp. */
    fun serverIconUrl(png: ByteArray): String? {
        val src = BitmapFactory.decodeByteArray(png, 0, png.size) ?: return null
        val big = Bitmap.createScaledBitmap(src, SIZE, SIZE, false)
        return publish(encode(big))
    }

    /**
     * The player's face (head + hat layer) from a skin, scaled up without smoothing. [skin] is an https URL or an
     * absolute file path (offline skins live in the launcher's own files).
     */
    fun playerHeadUrl(skin: String): String? {
        val bytes = if (skin.startsWith("/")) File(skin).takeIf { it.isFile && it.length() in 1..(1 shl 20) }?.readBytes()
            else if (skin.startsWith("https://")) download(skin) else null
        bytes ?: return null
        val src = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        val k = src.width / 64
        if (k < 1 || src.width % 64 != 0 || (src.height != src.width && src.height * 2 != src.width)) return null
        val out = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(out)
        val paint = android.graphics.Paint().apply { isFilterBitmap = false; isAntiAlias = false }
        val dst = android.graphics.Rect(0, 0, SIZE, SIZE)
        canvas.drawBitmap(src, android.graphics.Rect(8 * k, 8 * k, 16 * k, 16 * k), dst, paint)
        canvas.drawBitmap(src, android.graphics.Rect(40 * k, 8 * k, 48 * k, 16 * k), dst, paint)   // hat / outer layer
        return publish(encode(out))
    }

    private fun download(url: String): ByteArray? = runCatching {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 8000; c.readTimeout = 8000; c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", "CSLauncherX")
        try {
            if (c.responseCode != 200 || c.url.protocol != "https") return null
            c.inputStream.use { input ->
                val out = ByteArrayOutputStream(); val buf = ByteArray(8192)
                while (true) { val n = input.read(buf); if (n < 0) break; out.write(buf, 0, n); if (out.size() > (1 shl 20)) return null }
                out.toByteArray()
            }
        } finally { c.disconnect() }
    }.getOrNull()

    // ------------------------------------------------------------------ rendering
    private fun render(info: PresenceInfo): ByteArray? {
        info.iconImage?.let { path ->
            val f = File(path)
            if (f.isFile) decodeSquare(f)?.let { return encode(it) }
        }
        val loader = when (info.loader) {
            "fabric" -> LoaderType.FABRIC; "quilt" -> LoaderType.QUILT; "forge" -> LoaderType.FORGE; "neoforge" -> LoaderType.NEOFORGE
            else -> LoaderType.VANILLA
        }
        val key = profileIcon(info.iconKey, loader, info.loader == "optifine")
        val out = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val logo = LOADER_LOGOS[key]
        if (logo != null) {
            val src = BitmapFactory.decodeResource(app.resources, logo, BitmapFactory.Options().apply { inScaled = false }) ?: return null
            val paint = Paint().apply { isFilterBitmap = !isPixelLogo(key); isAntiAlias = true }
            c.drawBitmap(src, Rect(0, 0, src.width, src.height), fitRect(src.width, src.height, SIZE.toFloat()), paint)
        } else {
            // Built-in symbol on the launcher's dark tile.
            val tile = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF1A1C21.toInt() }
            c.drawRoundRect(RectF(0f, 0f, SIZE.toFloat(), SIZE.toFloat()), SIZE * 0.24f, SIZE * 0.24f, tile)
            val path = PathParser.createPathFromPathData(SimpleIconDataAccess.path(key))
            val glyph = SIZE * 0.6f
            path.transform(Matrix().apply { setTranslate(0f, 960f); postScale(glyph / 960f, glyph / 960f); postTranslate((SIZE - glyph) / 2, (SIZE - glyph) / 2) })   // Material 960-unit viewport, y in -960..0
            c.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(0xF4, 0xF5, 0xF7) })
        }
        return encode(out)
    }

    private fun fitRect(w: Int, h: Int, size: Float): RectF {
        val s = size / maxOf(w, h)
        val dw = w * s; val dh = h * s
        return RectF((size - dw) / 2, (size - dh) / 2, (size + dw) / 2, (size + dh) / 2)
    }

    /** Centre-cropped square of a picture (first frame of a GIF/WebP), decoded at a small size. */
    private fun decodeSquare(f: File): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (minOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= SIZE) sample *= 2
        val src = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val side = minOf(src.width, src.height)
        val out = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val from = Rect((src.width - side) / 2, (src.height - side) / 2, (src.width + side) / 2, (src.height + side) / 2)
        Canvas(out).drawBitmap(src, from, Rect(0, 0, SIZE, SIZE), Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        return out
    }

    private fun encode(b: Bitmap): ByteArray = ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()

    // ------------------------------------------------------------------ publishing
    @Synchronized
    fun publish(png: ByteArray): String? {
        if (png.size > MAX_BYTES) return null
        loadCache()
        val sha = MessageDigest.getInstance("SHA-1").digest(png).joinToString("") { "%02x".format(it) }
        urlBySha[sha]?.let { return it }
        if (sha in failed) return null
        val url = "$STORAGE_BASE/object/public/$BUCKET/$sha.png"
        val ok = exists(url) || upload(sha, png) || exists(url)
        if (!ok) { failed += sha; return null }
        urlBySha[sha] = url
        saveCache()
        return url
    }

    private fun exists(url: String): Boolean = runCatching {
        val c = URL(url).openConnection() as HttpURLConnection
        try { c.requestMethod = "HEAD"; c.connectTimeout = 6000; c.readTimeout = 6000; c.responseCode == 200 } finally { c.disconnect() }
    }.getOrDefault(false)

    private fun upload(sha: String, png: ByteArray): Boolean = runCatching {
        if (ANON_KEY.isBlank()) return false
        val c = URL("$STORAGE_BASE/object/$BUCKET/$sha.png").openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 8000; c.readTimeout = 12000
            c.setRequestProperty("apikey", ANON_KEY)
            c.setRequestProperty("Authorization", "Bearer $ANON_KEY")
            c.setRequestProperty("Content-Type", "image/png")
            c.setRequestProperty("Cache-Control", "max-age=31536000")
            c.setFixedLengthStreamingMode(png.size)
            c.outputStream.use { it.write(png) }
            val code = c.responseCode
            if (code == 200 || code == 201) true
            else {
                val body = runCatching { c.errorStream?.bufferedReader()?.use { it.readText().take(300) } }.getOrNull().orEmpty()
                // Another device published the same icon first: fine as well.
                (body.contains("Duplicate") || body.contains("KeyAlreadyExists")).also { if (!it) CsLog.w("Discord", "Icon upload HTTP $code") }
            }
        } finally { c.disconnect() }
    }.getOrDefault(false)

    private fun loadCache() {
        if (loaded) return
        loaded = true
        runCatching {
            if (!cacheFile.isFile) return
            val o = JSONObject(cacheFile.readText())
            for (k in o.keys()) o.optString(k).takeIf { it.startsWith("https://") }?.let { urlBySha[k] = it }
        }
    }

    private fun saveCache() {
        runCatching {
            val tmp = File(cacheFile.path + ".tmp")
            tmp.writeText(JSONObject(urlBySha as Map<*, *>).toString())
            tmp.renameTo(cacheFile)
        }
    }

    companion object {
        const val SIZE = 256
        private const val MAX_BYTES = 256 * 1024
        private const val STORAGE_BASE = "https://ygteavpkursyeyfthlxm.supabase.co/storage/v1"
        private const val BUCKET = "presence-icons"
        private const val ANON_KEY = ""
    }
}
