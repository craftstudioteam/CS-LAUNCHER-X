package pro.cslauncher.app.controls

import android.content.Context
import kotlinx.serialization.json.*
import pro.cslauncher.app.BuildConfig
import pro.cslauncher.app.Services
import pro.cslauncher.core.controls.ControlLayoutStore
import pro.cslauncher.core.net.HttpTransport
import pro.cslauncher.core.util.CsJson
import pro.cslauncher.core.util.FsUtil
import pro.cslauncher.core.util.arr
import pro.cslauncher.core.util.bool
import pro.cslauncher.core.util.int
import pro.cslauncher.core.util.long
import pro.cslauncher.core.util.obj
import pro.cslauncher.core.util.parseJsonObject
import pro.cslauncher.core.util.str
import java.io.File
import java.net.URLEncoder

/**
 * CS Controls Browser (https://control.craftstudios.site), the official control-pack marketplace of Craft Studio &
 * CS Launcher X. Everything here is read-only catalog access plus the download counter; the site needs no changes.
 *
 * Attribution is part of the API terms: every control shows its creator and links to their profile.
 */
object ControlsBrowser {
    const val BASE = "https://control.craftstudios.site/api/launcher/v1"
    const val SITE = "https://control.craftstudios.site"
    const val CDN_FILES = "https://control.craftstudios.site/api/v1/cdn/files"
    const val FOOTER = "Powered by CS Controls Browser · Craft Studio × CS Launcher X"

    val CATEGORIES = listOf("PvP", "Clutch", "Bridging", "Bedwars", "Crystal", "Survival", "Speedrun", "Parkour", "Building", "Custom")
    val DEVICES = listOf("Phone", "Tablet", "Universal")

    /** The pack JSON the launcher can import (Pojav/Mojo `mControlDataList` format). */
    fun cdnUrl(id: String) = "$CDN_FILES/$id.json"
    fun webUrl(slug: String, id: String) = "$SITE/controls/${slug.ifBlank { id }}"
}

data class ControlAuthor(val username: String, val displayName: String, val avatarUrl: String?)

data class ControlItem(
    val id: String,
    val slug: String,
    val title: String,
    val category: String?,
    val deviceType: String?,
    val shortDescription: String,
    val description: String,
    val downloads: Long,
    val ratingAvg: Double,
    val ratingCount: Int,
    val featured: Boolean,
    val iconUrl: String?,
    val previewUrl: String?,
    val screenshots: List<String>,
    val externalDownloadUrl: String?,
    val downloadSourceType: String?,
    val createdAt: String?,
    val author: ControlAuthor?,
) {
    /** 16:9 hero, falling back to the square icon. */
    val heroUrl: String? get() = previewUrl ?: iconUrl
    val webUrl: String get() = ControlsBrowser.webUrl(slug, id)

    /**
     * Where the pack file lives. `file` is the public CDN; `link`/`both` prefer the creator's verified link.
     * There is no download_url field in the API payload, by design.
     */
    val packUrl: String
        get() = when (downloadSourceType?.lowercase()) {
            "link", "both" -> externalDownloadUrl?.takeIf { it.startsWith("https://") } ?: ControlsBrowser.cdnUrl(id)
            else -> ControlsBrowser.cdnUrl(id)
        }
}

data class ControlsPage(val items: List<ControlItem>, val total: Int, val attribution: String?, val raw: JsonArray)

data class CreatorStats(val publishedControls: Int, val totalDownloads: Long)

data class CreatorProfile(
    val username: String,
    val displayName: String,
    val avatarUrl: String?,
    val bio: String,
    val role: String?,
    val createdAt: String?,
    val stats: CreatorStats,
)

/** A failed call, with enough detail for the UI to say what really happened. */
class ControlsApiException(val code: Int, val serverMessage: String? = null, val retryAfterSeconds: Long? = null) :
    Exception(serverMessage?.takeIf { it.isNotBlank() } ?: "HTTP $code")

/** Parses one control object from a catalog, detail or cached response. Unknown fields are ignored. */
internal fun parseControlItem(o: JsonObject): ControlItem? {
    val id = o.str("id")?.takeIf { it.isNotBlank() } ?: return null
    val author = o.obj("author")?.let { a ->
        val username = a.str("username")?.takeIf { it.isNotBlank() } ?: return@let null
        ControlAuthor(username, a.str("display_name")?.ifBlank { username } ?: username, a.str("avatar_url"))
    }
    return ControlItem(
        id = id,
        slug = o.str("slug").orEmpty(),
        title = o.str("title")?.ifBlank { id } ?: id,
        category = o.str("category")?.takeIf { it.isNotBlank() },
        deviceType = o.str("device_type")?.takeIf { it.isNotBlank() },
        shortDescription = o.str("short_description").orEmpty(),
        description = o.str("description").orEmpty(),
        downloads = o.long("downloads") ?: 0,
        ratingAvg = (o["rating_avg"] as? JsonPrimitive)?.doubleOrNull ?: 0.0,
        ratingCount = o.int("rating_count") ?: 0,
        featured = o.bool("is_featured") ?: false,
        iconUrl = o.str("icon_url")?.takeIf { it.startsWith("https://") },
        previewUrl = o.str("preview_url")?.takeIf { it.startsWith("https://") },
        screenshots = o.arr("screenshots")?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
            ?.filter { it.startsWith("https://") } ?: emptyList(),
        externalDownloadUrl = o.str("external_download_url")?.takeIf { it.startsWith("https://") },
        downloadSourceType = o.str("download_source_type"),
        createdAt = o.str("created_at"),
        author = author,
    )
}

/**
 * Client for the launcher API. The key is sent as the literal `x-api-key` header (not a Bearer token), and it is
 * never written to the log. Calls run on a background thread by the caller.
 */
class ControlsBrowserClient(
    private val http: HttpTransport,
    private val apiKey: String?,
    private val base: String = ControlsBrowser.BASE,
) {
    private val key: String get() = apiKey?.trim().orEmpty()

    fun list(limit: Int = 20, offset: Int = 0, category: String? = null, featured: Boolean = false): ControlsPage {
        val query = buildList {
            add("limit=${limit.coerceIn(1, 50)}")
            add("offset=${offset.coerceAtLeast(0)}")
            category?.takeIf { it.isNotBlank() }?.let { add("category=${enc(it)}") }
            if (featured) add("featured=1")
        }.joinToString("&")
        val root = request("/controls?$query")
        val data = root.arr("data") ?: JsonArray(emptyList())
        val meta = root.obj("meta")
        return ControlsPage(
            items = data.mapNotNull { (it as? JsonObject)?.let(::parseControlItem) },
            total = meta?.int("total") ?: data.size,
            attribution = meta?.str("attribution"),
            raw = data,
        )
    }

    fun control(idOrSlug: String): ControlItem {
        val root = request("/controls/${segment(idOrSlug)}")
        val data = root.obj("data") ?: throw ControlsApiException(404, "Control not found")
        return parseControlItem(data) ?: throw ControlsApiException(404, "Control not found")
    }

    fun profile(username: String): CreatorProfile {
        val root = request("/profile/${segment(username)}")
        val data = root.obj("data") ?: throw ControlsApiException(404, "Creator not found")
        val stats = data.obj("stats")
        return CreatorProfile(
            username = data.str("username") ?: username,
            displayName = data.str("display_name")?.ifBlank { data.str("username") ?: username } ?: username,
            avatarUrl = data.str("avatar_url")?.takeIf { it.startsWith("https://") },
            bio = data.str("bio").orEmpty(),
            role = data.str("role")?.takeIf { it.isNotBlank() },
            createdAt = data.str("created_at"),
            stats = CreatorStats(stats?.int("published_controls") ?: 0, stats?.long("total_downloads") ?: 0),
        )
    }

    /** Counts a download. Only call after the pack file is saved on the device. Returns the new counter. */
    fun registerDownload(idOrSlug: String): Long? {
        val root = request("/controls/${segment(idOrSlug)}/download", method = "POST")
        return root.obj("data")?.long("downloads")
    }

    /** The pack JSON: the creator's external link when the control uses one, otherwise the public CDN. No key is sent. */
    fun packBytes(control: ControlItem): ByteArray {
        val url = control.packUrl
        require(url.startsWith("https://")) { "The pack URL is not HTTPS" }
        http.open(url, mapOf("Accept" to "application/json")).use { r ->
            if (r.code !in 200..299) throw ControlsApiException(r.code, "The pack file could not be downloaded")
            val bytes = r.body.readBytes()
            require(bytes.isNotEmpty()) { "The pack file is empty" }
            require(bytes.size <= MAX_PACK_BYTES) { "The pack file is too large" }
            return bytes
        }
    }

    private fun request(path: String, method: String = "GET"): JsonObject {
        if (key.isEmpty()) throw ControlsApiException(401, "No API key configured")
        var attempt = 0
        while (true) {
            val response = try {
                http.open(base + path, mapOf("x-api-key" to key, "Accept" to "application/json"), method)
            } catch (e: Exception) {
                if (++attempt >= MAX_ATTEMPTS) throw e
                Thread.sleep(350L * attempt * attempt)
                continue
            }
            try {
                val text = response.body.readBytes().decodeToString()
                if (response.code in 200..299) return parseJsonObject(text, "Controls Browser response")
                if (response.code in 500..599 && ++attempt < MAX_ATTEMPTS) {
                    Thread.sleep(350L * attempt * attempt)
                    continue
                }
                throw ControlsApiException(
                    response.code,
                    serverMessage(text),
                    response.header("Retry-After")?.trim()?.toLongOrNull(),
                )
            } finally {
                response.close()
            }
        }
    }

    private fun serverMessage(text: String): String? = runCatching {
        val o = CsJson.parseToJsonElement(text) as? JsonObject ?: return@runCatching null
        o.str("message") ?: o.str("error") ?: o.obj("error")?.str("message")
    }.getOrNull()?.takeIf { it.isNotBlank() }

    private fun segment(value: String): String {
        val v = value.trim()
        require(SAFE_SEGMENT.matches(v)) { "Invalid id or username" }
        return URLEncoder.encode(v, "UTF-8").replace("+", "%20")
    }

    private fun enc(value: String) = URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    private companion object {
        const val MAX_ATTEMPTS = 3
        const val MAX_PACK_BYTES = 8 * 1024 * 1024
        val SAFE_SEGMENT = Regex("^[A-Za-z0-9._~-]{1,128}$")
    }
}

/** The key to use: the one pasted in-app (Keystore-encrypted) first, then the build-time key. */
object ControlsApiKey {
    const val SECRET = "controls.apiKey"

    fun saved(): String? = Services.secrets.get(SECRET)?.trim()?.takeIf { it.isNotEmpty() }
    fun builtIn(): String? = BuildConfig.CONTROLS_API_KEY.trim().takeIf { it.isNotEmpty() }
    fun effective(): String? = saved() ?: builtIn()

    fun save(key: String?) {
        val v = key?.trim().orEmpty()
        if (v.isEmpty()) Services.secrets.remove(SECRET) else Services.secrets.put(SECRET, v)
    }
}

/** Last good catalog, so the screen still renders offline. Kept in the cache folder with a 60 s freshness check. */
object ControlsCatalogCache {
    private const val NAME = "controls-catalog.json"
    /** The server caches the list for ~30 s; keeping a minute locally is enough to render offline without polling. */
    private const val MAX_AGE_MS = 60_000L

    data class Snapshot(val savedAt: Long, val items: List<ControlItem>, val total: Int) {
        val fresh: Boolean get() = System.currentTimeMillis() - savedAt < MAX_AGE_MS
    }

    private fun file(ctx: Context) = File(ctx.cacheDir, NAME)

    fun save(ctx: Context, raw: JsonArray, total: Int) {
        runCatching {
            val root = buildJsonObject {
                put("savedAt", System.currentTimeMillis())
                put("total", total)
                put("data", raw)
            }
            FsUtil.writeAtomic(file(ctx).toPath(), root.toString())
        }
    }

    fun load(ctx: Context): Snapshot? = runCatching {
        val f = file(ctx)
        if (!f.isFile) return@runCatching null
        val root = CsJson.parseToJsonElement(f.readText()) as? JsonObject ?: return@runCatching null
        val data = root.arr("data") ?: return@runCatching null
        Snapshot(
            savedAt = root.long("savedAt") ?: 0L,
            items = data.mapNotNull { (it as? JsonObject)?.let(::parseControlItem) },
            total = root.int("total") ?: data.size,
        )
    }.getOrNull()
}

/** Downloads one pack, imports it into `controlmap` as a real control layout, then counts the download. */
object ControlsPackImporter {
    data class Result(val layoutId: String, val layoutName: String, val warnings: List<String>, val sourceFormat: String?, val countedDownloads: Long?)

    fun downloadAndImport(control: ControlItem, client: ControlsBrowserClient): Result {
        val bytes = client.packBytes(control)
        val text = bytes.decodeToString()
        val root = parseJsonObject(text, "control pack")
        val known = root["mControlDataList"] is JsonArray ||
            root["mJoystickDataList"] is JsonArray ||
            root["formatVersion"] != null
        require(known) { "This file is not a control layout" }

        // Import validates and writes <id>.json into the visible controlmap folder. If it throws, nothing is counted.
        // The store derives the display name from the file name, so dots/slashes in the title must not be read as an
        // extension or a path.
        val layoutName = control.title.replace('/', ' ').replace('.', ' ').trim()
        val report = ControlLayoutStore(Services.controlsDir).importWithReport(text, layoutName)
        // The file is safely on the device now, so the website counter may go up. A counter failure never fails the download.
        val counted = runCatching { client.registerDownload(control.id) }.getOrNull()
        return Result(report.layout.id, report.layout.name, report.warnings, report.sourceFormat, counted)
    }
}
