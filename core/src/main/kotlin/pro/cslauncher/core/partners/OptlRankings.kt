package pro.cslauncher.core.partners

import kotlinx.serialization.json.*

/** Public partner data only; points/tier are supplied by OPTL, not recalculated by the launcher. */
data class OptlPlayer(val key: String, val name: String, val region: String, val points: Int,
    val tier: String, val ranks: Map<String, String>, val position: Int = 0)

object OptlRankings {
    const val ENDPOINT = "https://officialpojavtierlist.freesrv.com/api/rankings"
    const val MAX_BYTES = 2 * 1024 * 1024
    const val MAX_PLAYERS = 20000
    private val json = Json { ignoreUnknownKeys = true }
    fun parse(text: String): List<OptlPlayer> {
        require(text.toByteArray(Charsets.UTF_8).size <= MAX_BYTES) { "Rankings response is too large" }
        val entries = json.parseToJsonElement(text) as? JsonArray ?: error("Unsupported rankings format")
        require(entries.size <= MAX_PLAYERS) { "Too many rankings entries" }
        val players = entries.mapIndexedNotNull { index, element ->
            val o = element as? JsonObject ?: return@mapIndexedNotNull null
            fun string(key: String) = (o[key] as? JsonPrimitive)?.contentOrNull.orEmpty()
            val name = string("minecraftUsername").trim().take(64)
            val points = (o["overallPoints"] as? JsonPrimitive)?.intOrNull
            if (name.isBlank() || points == null || points < 0) return@mapIndexedNotNull null
            val ranks = (o["ranks"] as? JsonObject)?.entries?.take(64)?.mapNotNull { (k, v) ->
                (v as? JsonPrimitive)?.contentOrNull?.let { k.take(48) to it.take(32) }
            }?.toMap().orEmpty()
            OptlPlayer("${string("discordId").take(32)}:$index", name, string("region").take(32).ifBlank { "Unknown" }, points,
                string("overallTier").take(80).ifBlank { "Not supplied" }, ranks)
        }
        require(entries.isEmpty() || players.isNotEmpty()) { "No valid ranking records" }
        // Same overall ordering as the partner site: descending points; ties retain API order.
        // Do not deduplicate: separate partner records can share the same Minecraft username.
        return players.sortedByDescending { it.points }.mapIndexed { i, p -> p.copy(position = i + 1) }
    }
    fun search(players: List<OptlPlayer>, query: String, region: String? = null, mode: String? = null): List<OptlPlayer> {
        val q = query.trim().take(64)
        return players.filter { (q.isEmpty() || it.name.contains(q, ignoreCase = true)) &&
            (region == null || it.region.equals(region, ignoreCase = true)) && (mode == null || it.ranks.containsKey(mode)) }
    }
    fun validMinecraftName(name: String) = Regex("^[A-Za-z0-9_]{1,16}$").matches(name)
}
