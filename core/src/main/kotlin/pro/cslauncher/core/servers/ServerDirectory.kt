package pro.cslauncher.core.servers

import kotlinx.serialization.json.*

/** Public directory data only; administrator capabilities never ship in the launcher. */
data class DirectoryServer(
    val id: String, val name: String, val address: String, val description: String = "", val tags: String = "",
    val bannerUrl: String = "", val iconUrl: String = "", val featured: Boolean = false,
    val comingSoon: Boolean = false, val sortOrder: Int = 100,
)

object ServerDirectory {
    private val addressPattern = Regex("^[A-Za-z0-9.-]+(?::[0-9]{1,5})?$")
    fun validAddress(address: String): Boolean {
        if (address.length !in 1..259 || !addressPattern.matches(address)) return false
        val port = address.substringAfter(':', "25565").toIntOrNull() ?: return false
        return port in 1..65535
    }
    private fun imageUrl(s: String): String = s.takeIf { it.length <= 2048 && it.startsWith("https://", ignoreCase = true) }.orEmpty()
    fun parse(raw: String): List<DirectoryServer> {
        require(raw.length <= 524288) { "Directory response too large" }
        val entries = Json.parseToJsonElement(raw) as? JsonArray ?: error("Invalid directory response")
        require(entries.size <= 200) { "Too many servers" }
        fun JsonObject.s(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty()
        fun JsonObject.b(key: String) = (this[key] as? JsonPrimitive)?.booleanOrNull ?: false
        return entries.mapNotNull { element ->
            val o = element as? JsonObject ?: return@mapNotNull null
            val id = o.s("id").take(64)
            val name = o.s("name").trim().take(80)
            val address = o.s("address").trim()
            val soon = o.b("coming_soon")
            if (id.isBlank() || name.isBlank() || (address.isNotEmpty() && !validAddress(address)) || (!soon && address.isEmpty())) return@mapNotNull null
            DirectoryServer(id, name, address, o.s("description").take(500), o.s("tags").take(160),
                imageUrl(o.s("banner_url")), imageUrl(o.s("icon_url")), o.b("featured"), soon,
                (o["sort_order"] as? JsonPrimitive)?.intOrNull?.coerceIn(0, 9999) ?: 100)
        }.sortedWith(compareByDescending<DirectoryServer> { it.featured }.thenBy { it.sortOrder }.thenBy { it.name.lowercase() })
    }
}
