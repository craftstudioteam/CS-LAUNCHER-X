package pro.cslauncher.core.friends

import kotlinx.serialization.json.*
import pro.cslauncher.core.account.RemoteSkin
import pro.cslauncher.core.account.RemoteSkinSource
import pro.cslauncher.core.account.SkinImages
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

/**
 * Skins shared between CS launcher players through the friends backend (same calls as CS Launcher Plus):
 * `cs_set_skin3` publishes the local player's skin under their in-game name + UUID, `cs_skin_by_name` /
 * `cs_skin_by_uuid` resolve other players for the local session server, `cs_get_skins` gives friend-list heads.
 * Misses are remembered for ten minutes so a world full of players without CS skins costs nothing.
 */
class RemoteSkins(private val api: FriendsApi, private val clock: () -> Long = System::currentTimeMillis) : RemoteSkinSource {
    companion object { const val NEGATIVE_TTL_MS = 10 * 60_000L }

    private val byName = ConcurrentHashMap<String, RemoteSkin>()
    private val byUuid = ConcurrentHashMap<String, RemoteSkin>()
    private val missName = ConcurrentHashMap<String, Long>()
    private val missUuid = ConcurrentHashMap<String, Long>()

    override val textureDomain: String get() = FriendsApi.TEXTURE_DOMAIN
    override fun textureUrl(hash: String) = FriendsApi.textureUrl(hash)

    override fun byName(name: String): RemoteSkin? {
        val key = name.trim().lowercase()
        if (key.isEmpty()) return null
        byName[key]?.let { return it }
        missName[key]?.let { if (clock() - it < NEGATIVE_TTL_MS) return null }
        val s = runCatching { parse(api.call("cs_skin_by_name", rpcArgs("p_name" to name.trim()))) }.getOrNull()
        if (s != null) byName[key] = s else missName[key] = clock()
        return s
    }

    override fun byUuid(uuidNoHyphens: String): RemoteSkin? {
        val key = uuidNoHyphens.replace("-", "").lowercase()
        if (!Regex("[0-9a-f]{32}").matches(key)) return null
        byUuid[key]?.let { return it }
        missUuid[key]?.let { if (clock() - it < NEGATIVE_TTL_MS) return null }
        val s = runCatching { parse(api.call("cs_skin_by_uuid", rpcArgs("p_uuid" to key))) }.getOrNull()
        if (s != null) byUuid[key] = s else missUuid[key] = clock()
        return s
    }

    /** The published skins of [names] (friend heads): lowercase name → skin PNG. */
    fun skinsOf(names: Collection<String>): Map<String, ByteArray> {
        if (names.isEmpty()) return emptyMap()
        val r = api.call("cs_get_skins", rpcArgs("p_names" to JsonArray(names.map { JsonPrimitive(it) })))
        val rows = (r["value"] as? JsonArray) ?: return emptyMap()
        val out = HashMap<String, ByteArray>()
        for (row in rows) {
            val o = row as? JsonObject ?: continue
            val n = (o["name"] as? JsonPrimitive)?.contentOrNull ?: continue
            val png = decode((o["skin"] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.contentOrNull) ?: continue
            out[n.lowercase()] = png
        }
        return out
    }

    /**
     * Publishes the player's skin/cape with the CS account token (synchronous, before the game starts, so the
     * public hashes are known to the local session server). Returns the published (skinHash, capeHash).
     */
    fun publish(token: String, mcName: String, uuid: String?, skin: ByteArray?, slim: Boolean, cape: ByteArray?): Pair<String?, String?> {
        api.call("cs_set_skin3", rpcArgs(
            "p_token" to token,
            "p_skin" to skin?.let { Base64.getEncoder().encodeToString(it) },
            "p_model" to if (slim) "slim" else "classic",
            "p_cape" to cape?.let { Base64.getEncoder().encodeToString(it) },
            "p_mc_name" to mcName,
            "p_uuid" to uuid?.replace("-", "")?.lowercase(),
        ))
        return skin?.let(SkinImages::sha256Hex) to cape?.let(SkinImages::sha256Hex)
    }

    private fun decode(b64: String?): ByteArray? = if (b64.isNullOrEmpty()) null else runCatching { Base64.getMimeDecoder().decode(b64) }.getOrNull()

    internal fun parse(o: JsonObject): RemoteSkin? {
        fun s(k: String) = (o[k] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.contentOrNull
        val name = s("name") ?: return null
        val skin = decode(s("skin")); val cape = decode(s("cape"))
        if (skin == null && cape == null) return null
        return RemoteSkin(name, skin, s("model") == "slim", cape, s("skin_hash"), s("cape_hash"))
    }
}
