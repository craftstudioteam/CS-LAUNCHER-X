package pro.cslauncher.core.content

import kotlinx.serialization.json.*
import pro.cslauncher.core.account.SkinImages
import pro.cslauncher.core.net.HttpStatusException
import pro.cslauncher.core.net.HttpTransport
import pro.cslauncher.core.util.CsJson
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URLEncoder
import java.util.UUID

enum class SkinFilter(val api: String, val label: String) {
    SKINS("skin", "All skins"), STEVE("steve", "Classic"), ALEX("alex", "Slim"), CAPES("cape", "Capes")
}

enum class SkinSort(val api: String, val label: String) { POPULAR("likes", "Popular"), NEWEST("time", "Newest") }

/** One texture of a skin library. [type] is "steve" (classic arms), "alex" (slim arms) or "cape". */
data class SkinLibraryItem(val id: Long, val name: String, val type: String, val likes: Int, val uploader: String?) {
    val isCape: Boolean get() = type == "cape"
    val slim: Boolean get() = type == "alex"
}

data class SkinLibraryPage(val items: List<SkinLibraryItem>, val page: Int, val hasMore: Boolean)

class SkinLibraryException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * Client for the public skin library of LittleSkin (a Blessing Skin server): search, page, and download the raw PNG.
 * Only public, normal-resolution textures are listed, because Minecraft accepts only 64×64/64×32 skins. Every
 * download is checked against the sizes the game accepts before it is offered for use.
 */
class SkinLibrary(private val http: HttpTransport, val base: String = "https://littleskin.cn") {
    val name = "LittleSkin"

    fun search(filter: SkinFilter, keyword: String, sort: SkinSort, page: Int): SkinLibraryPage {
        val q = "filter=${filter.api}&sort=${sort.api}&page=${page.coerceAtLeast(1)}" +
            keyword.trim().takeIf { it.isNotEmpty() }?.let { "&keyword=" + URLEncoder.encode(it.take(64), "UTF-8") }.orEmpty()
        val text = try { http.getText("$base/skinlib/list?$q", HEADERS) }
        catch (e: HttpStatusException) { throw SkinLibraryException("$name answered HTTP ${e.code}", e) }
        return parsePage(text, filter)
    }

    /** The texture's PNG, validated for its kind. */
    fun download(item: SkinLibraryItem): ByteArray {
        val bytes = http.open("$base/raw/${item.id}", HEADERS).use { r ->
            if (r.code !in 200..299) throw SkinLibraryException("$name answered HTTP ${r.code} for “${item.name}”")
            val out = ByteArrayOutputStream(); val buf = ByteArray(16 * 1024); var total = 0
            while (true) {
                val n = r.body.read(buf); if (n < 0) break
                total += n; if (total > SkinImages.MAX_BYTES) throw SkinLibraryException("“${item.name}” is larger than 1 MB")
                out.write(buf, 0, n)
            }
            out.toByteArray()
        }
        val problem = if (item.isCape) SkinImages.capeProblem(bytes) else SkinImages.skinProblem(bytes)
        if (problem != null) throw SkinLibraryException("“${item.name}” cannot be used in Minecraft: $problem")
        return bytes
    }

    fun pageUrl(item: SkinLibraryItem) = "$base/skinlib/show/${item.id}"

    companion object {
        /** LittleSkin rejects requests without a browser-like user agent. */
        val HEADERS = mapOf("User-Agent" to "Mozilla/5.0 (Linux; Android) CSLauncherX", "Accept" to "application/json")

        fun parsePage(text: String, filter: SkinFilter): SkinLibraryPage {
            val o = runCatching { CsJson.parseToJsonElement(text).jsonObject }.getOrNull()
                ?: throw SkinLibraryException("The skin library sent an unexpected answer")
            val data = o["data"] as? JsonArray ?: throw SkinLibraryException("The skin library sent no results")
            val items = data.mapNotNull { el ->
                val it = el as? JsonObject ?: return@mapNotNull null
                val id = it["tid"]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null
                val type = it["type"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                if (type !in setOf("steve", "alex", "cape")) return@mapNotNull null
                if (it["public"]?.jsonPrimitive?.booleanOrNull == false) return@mapNotNull null
                if (it["hd"]?.jsonPrimitive?.booleanOrNull == true) return@mapNotNull null      // Minecraft refuses HD skins
                if ((filter == SkinFilter.CAPES) != (type == "cape")) return@mapNotNull null
                SkinLibraryItem(id, it["name"]?.jsonPrimitive?.contentOrNull?.trim()?.ifBlank { null } ?: "#$id", type,
                    it["likes"]?.jsonPrimitive?.intOrNull ?: 0,
                    it["nickname"]?.jsonPrimitive?.contentOrNull?.takeIf { n -> n.isNotBlank() })
            }
            val page = o["current_page"]?.jsonPrimitive?.intOrNull ?: 1
            val next = o["next_page_url"]?.jsonPrimitive?.contentOrNull
            return SkinLibraryPage(items, page, !next.isNullOrBlank())
        }
    }
}

/**
 * Changes the skin of a Microsoft (Java Edition) account through the official Minecraft services API. Capes cannot be
 * uploaded there (only capes the player owns can be equipped), so this handles skins only.
 */
class MinecraftSkinUploader(private val http: HttpTransport, private val endpoint: String = "https://api.minecraftservices.com/minecraft/profile/skins") {
    /** Uploads the skin and returns the URL of the now active skin (from the profile in the answer), if given. */
    fun upload(accessToken: String, png: ByteArray, slim: Boolean): String? {
        SkinImages.skinProblem(png)?.let { throw SkinLibraryException(it) }
        val boundary = "----CSLauncher" + UUID.randomUUID().toString().replace("-", "")
        val body = ByteArrayOutputStream().apply {
            fun line(s: String) = write((s + "\r\n").toByteArray(Charsets.UTF_8))
            line("--$boundary"); line("Content-Disposition: form-data; name=\"variant\""); line(""); line(if (slim) "slim" else "classic")
            line("--$boundary"); line("Content-Disposition: form-data; name=\"file\"; filename=\"skin.png\""); line("Content-Type: image/png"); line("")
            write(png); line(""); line("--$boundary--")
        }.toByteArray()
        http.open(endpoint, mapOf("Authorization" to "Bearer $accessToken", "Content-Type" to "multipart/form-data; boundary=$boundary"), "POST", body).use { r ->
            when (r.code) {
                in 200..299 -> return runCatching {
                    CsJson.parseToJsonElement(r.body.readBytes().decodeToString()).jsonObject["skins"]?.jsonArray
                        ?.map { it.jsonObject }?.firstOrNull { it["state"]?.jsonPrimitive?.contentOrNull == "ACTIVE" }
                        ?.get("url")?.jsonPrimitive?.contentOrNull
                }.getOrNull()
                401 -> throw SkinLibraryException("The Microsoft session expired. Open Accounts and sign in again.")
                else -> throw SkinLibraryException("Minecraft services refused the skin (HTTP ${r.code}): " + r.body.readBytes().decodeToString().take(200))
            }
        }
    }
}
