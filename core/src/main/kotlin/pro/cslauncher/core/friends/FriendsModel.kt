package pro.cslauncher.core.friends

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/** A friend as `cs_sync` reports them. `engine` is "java" (Java world through e4mc), "horizon" (CS Engine) or "launcher". */
@Serializable
data class Friend(
    val id: String, val name: String, val code: String = "", val status: String = "offline",
    val address: String? = null, val world: String? = null, val engine: String? = null, val version: String? = null,
) {
    val online: Boolean get() = status.isNotEmpty() && status != "offline"
    val hosting: Boolean get() = !address.isNullOrEmpty()
    val inGame: Boolean get() = status == "ingame" || status == "playing"
    val isHorizon: Boolean get() = engine.equals("horizon", ignoreCase = true)
}

@Serializable
data class FriendRequest(val id: String, val name: String, val code: String = "", val incoming: Boolean, val at: Long = 0)

@Serializable
data class WorldInvite(
    val id: String, val from: String, val fromId: String, val address: String,
    val world: String? = null, val engine: String = "java", val version: String? = null, val at: Long = 0,
)

@Serializable
data class ChatMessage(
    val id: String, val from: String, val to: String, val body: String = "", val at: Long = 0,
    /** Photo URL (public cs-chat object) or null. */
    val image: String? = null,
    /** Quoted message id / sender / snippet when this is a reply. */
    val replyTo: String? = null, val replyFrom: String? = null, val replyBody: String? = null,
    /** "invite" for a world invite sent as a chat message. */
    val kind: String? = null,
    val inviteAddress: String? = null, val inviteWorld: String? = null, val inviteEngine: String? = null, val inviteVersion: String? = null,
) {
    fun mine(myId: String) = from == myId
    val hasText: Boolean get() = body.isNotEmpty()
    val isInvite: Boolean get() = kind == "invite" && !inviteAddress.isNullOrEmpty()
    /** Invites are good for ten minutes (the server's invite lifetime). */
    fun inviteLive(now: Long) = isInvite && now - at < 10 * 60_000L
}

/** What one `cs_sync` returned. */
data class FriendsSnapshot(
    val friends: List<Friend> = emptyList(),
    val requests: List<FriendRequest> = emptyList(),
    val invites: List<WorldInvite> = emptyList(),
    val messages: List<ChatMessage> = emptyList(),
    val now: Long = 0,
    /** The signed-in player's own row (name / code / id), when the server sent it. */
    val me: CsProfile? = null,
) {
    fun friend(id: String?) = friends.firstOrNull { it.id == id }
    val incomingRequests: Int get() = requests.count { it.incoming }
}

/** The CS account's public part (the token is kept separately, in the secret store). */
@Serializable
data class CsProfile(val id: String = "", val username: String = "", val name: String = "", val code: String = "") {
    val displayName: String get() = name.ifEmpty { username }
}

object FriendsParser {
    private fun JsonObject.s(k: String): String? = (this[k] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.contentOrNull
    private fun JsonObject.sOr(k: String, d: String) = s(k) ?: d
    private fun JsonObject.b(k: String) = (this[k] as? JsonPrimitive)?.booleanOrNull ?: false
    private fun JsonObject.list(k: String) = (this[k] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()

    /** Parses a `cs_sync` reply (fields exactly as CS Launcher Plus reads them). */
    fun sync(r: JsonObject): FriendsSnapshot {
        val me = (r["me"] as? JsonObject)?.let { CsProfile(it.sOr("id", ""), it.sOr("username", ""), it.sOr("name", ""), it.sOr("code", "")) }
        val friends = r.list("friends").map { o ->
            Friend(o.sOr("id", ""), o.sOr("name", ""), o.sOr("code", ""), o.sOr("status", "offline"),
                o.s("address")?.takeIf { it.isNotEmpty() }, o.s("world"), o.s("engine"), o.s("version"))
        }
        val requests = r.list("requests").map { o -> FriendRequest(o.sOr("id", ""), o.sOr("name", ""), o.sOr("code", ""), o.b("incoming"), time(o["at"])) }
        val invites = r.list("invites").map { o ->
            WorldInvite(o.sOr("id", ""), o.sOr("from", ""), o.sOr("from_id", ""), o.sOr("address", ""), o.s("world"), o.sOr("engine", "java"), o.s("version"), time(o["at"]))
        }
        val messages = r.list("messages").map { o ->
            val meta = o["meta"] as? JsonObject
            val reply = (o["reply_to"] as? JsonPrimitive)?.takeUnless { it is JsonNull }
            ChatMessage(
                o.sOr("id", ""), o.sOr("from", ""), o.sOr("to", ""), o.sOr("body", ""), time(o["at"]),
                image = o.s("image")?.takeIf { it.isNotEmpty() },
                replyTo = reply?.longOrNull?.toString() ?: reply?.contentOrNull, replyFrom = o.s("reply_from"), replyBody = o.s("reply_body"),
                kind = o.s("kind"),
                inviteAddress = meta?.s("address"), inviteWorld = meta?.s("world"), inviteEngine = meta?.s("engine"), inviteVersion = meta?.s("version"),
            )
        }
        return FriendsSnapshot(friends, requests, invites, messages, time(r["now"]), me)
    }

    /** Session returned by cs_account_login / cs_account_register: token + profile, or null when the reply has no token. */
    fun session(r: JsonObject): Pair<String, CsProfile>? {
        val token = r.s("token")?.takeIf { it.length >= 16 } ?: return null
        return token to CsProfile(r.sOr("id", ""), r.sOr("username", ""), r.sOr("name", ""), r.sOr("code", ""))
    }

    /** Milliseconds from a number, a numeric string or a Postgres ISO-8601 timestamp (UTC); 0 when unreadable. */
    fun time(v: JsonElement?): Long {
        val p = v as? JsonPrimitive ?: return 0
        if (p is JsonNull) return 0
        p.longOrNull?.let { return it }
        p.doubleOrNull?.let { return it.toLong() }
        val s = p.content
        return try {
            val f = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
            val base = f.parse(if (s.length >= 19) s.substring(0, 19) else s)?.time ?: return 0
            // Fraction (milliseconds) when present: "…:30.123456+00:00"
            val frac = Regex("^\\.(\\d{1,3})").find(s.drop(19))?.groupValues?.get(1)?.padEnd(3, '0')?.toLong() ?: 0
            base + frac
        } catch (_: Exception) { 0 }
    }
}
