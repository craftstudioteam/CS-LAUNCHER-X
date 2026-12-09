package pro.cslauncher.app.partners

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import pro.cslauncher.app.ui.theme.ImageCache
import pro.cslauncher.core.partners.OptlPlayer
import pro.cslauncher.core.partners.OptlRankings
import java.io.File
import java.util.Base64
import java.util.concurrent.TimeUnit

internal data class RankingsUi(val players: List<OptlPlayer> = emptyList(), val loading: Boolean = false,
    val error: String? = null, val updatedAt: Long? = null, val cached: Boolean = false)

internal class PartnersViewModel(app: Application) : AndroidViewModel(app) {
    private val _state = MutableStateFlow(RankingsUi())
    val state: StateFlow<RankingsUi> = _state.asStateFlow()
    private var job: Job? = null
    private val cache get() = File(getApplication<Application>().cacheDir, "partners/optl-rankings.json")
    fun load(force: Boolean = false) {
        if (job?.isActive == true) return
        if (!force && _state.value.updatedAt?.let { System.currentTimeMillis() - it < 300000 } == true && !_state.value.cached) return
        job = viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            if (_state.value.players.isEmpty()) withContext(Dispatchers.IO) {
                runCatching {
                    val f = cache
                    if (f.isFile && f.length() <= OptlRankings.MAX_BYTES) {
                        val parsed = OptlRankings.parse(f.readText())
                        _state.update { it.copy(players = parsed, updatedAt = f.lastModified(), cached = true) }
                    }
                }
            }
            try {
                val text = withContext(Dispatchers.IO) { PartnerHttp.text(OptlRankings.ENDPOINT, OptlRankings.MAX_BYTES) }
                val players = withContext(Dispatchers.Default) { OptlRankings.parse(text) }
                val now = System.currentTimeMillis()
                withContext(Dispatchers.IO) {
                    runCatching { val f = cache; f.parentFile?.mkdirs(); val tmp = File(f.parentFile, "optl.part"); tmp.writeText(text); if (!tmp.renameTo(f)) tmp.delete() }
                }
                _state.value = RankingsUi(players, updatedAt = now)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { _state.update { it.copy(error = "Rankings could not be refreshed. Check your connection and retry.", cached = it.updatedAt != null) } }
            finally { _state.update { it.copy(loading = false) } }
        }
    }
}

private object PartnerHttp {
    private val client = OkHttpClient.Builder().connectTimeout(6, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS)
        .callTimeout(15, TimeUnit.SECONDS).followRedirects(false).build()
    fun text(url: String, limit: Int): String = client.newCall(Request.Builder().url(url).header("Accept", "application/json").build()).execute().use { r ->
        check(r.isSuccessful) { "HTTP ${r.code}" }
        val body = r.body ?: error("Empty response")
        check(body.contentLength() <= limit)
        body.byteStream().use { input ->
            val out = java.io.ByteArrayOutputStream(); val buf = ByteArray(8192)
            while (true) { val n = input.read(buf); if (n < 0) break; check(out.size() + n <= limit); out.write(buf, 0, n) }
            out.toString("UTF-8")
        }
    }
}

internal data class PartnerSkin(val skin: ImageBitmap, val head: ImageBitmap, val slim: Boolean)

/** Resolve actual Java identity/skin, not a renderer's generic Steve fallback. No login token is sent. */
internal object PartnerSkins {
    private val gate = Semaphore(3)
    private data class Entry(val skin: PartnerSkin?, val at: Long)
    private val cache = object : android.util.LruCache<String, Entry>(64) {}
    suspend fun load(context: android.content.Context, name: String): PartnerSkin? = withContext(Dispatchers.IO) {
        if (!OptlRankings.validMinecraftName(name)) return@withContext null
        val key = name.lowercase(java.util.Locale.ROOT)
        cache.get(key)?.takeIf { System.currentTimeMillis() - it.at < 600000 }?.let { return@withContext it.skin }
        gate.withPermit {
            cache.get(key)?.takeIf { System.currentTimeMillis() - it.at < 600000 }?.let { return@withPermit it.skin }
            val value = try {
                val identity = JSONObject(PartnerHttp.text("https://api.mojang.com/users/profiles/minecraft/$name", 65536))
                val uuid = identity.getString("id")
                check(uuid.matches(Regex("[0-9a-fA-F]{32}")))
                currentCoroutineContext().ensureActive()
                val profile = JSONObject(PartnerHttp.text("https://sessionserver.mojang.com/session/minecraft/profile/$uuid", 131072))
                check(profile.getString("id").equals(uuid, true))
                val properties = profile.getJSONArray("properties")
                val encoded = (0 until properties.length()).map { properties.getJSONObject(it) }
                    .first { it.optString("name") == "textures" }.getString("value")
                check(encoded.length <= 65536)
                val textures = JSONObject(String(Base64.getDecoder().decode(encoded), Charsets.UTF_8))
                    .getJSONObject("textures").getJSONObject("SKIN")
                val uri = android.net.Uri.parse(textures.getString("url"))
                check(uri.host == "textures.minecraft.net" && uri.scheme in listOf("http", "https"))
                val url = uri.buildUpon().scheme("https").build().toString()
                currentCoroutineContext().ensureActive()
                val bitmap = ImageCache.load(context.applicationContext, url, 64)?.asAndroidBitmap() ?: error("No skin")
                check(bitmap.width == 64 && bitmap.height in listOf(32, 64))
                val head = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(head); val paint = Paint().apply { isFilterBitmap = false }
                canvas.drawBitmap(bitmap, android.graphics.Rect(8, 8, 16, 16), android.graphics.Rect(0, 0, 8, 8), paint)
                canvas.drawBitmap(bitmap, android.graphics.Rect(40, 8, 48, 16), android.graphics.Rect(0, 0, 8, 8), paint)
                PartnerSkin(bitmap.asImageBitmap(), head.asImageBitmap(), textures.optJSONObject("metadata")?.optString("model") == "slim")
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { null }
            cache.put(key, Entry(value, System.currentTimeMillis()))
            value
        }
    }
}
