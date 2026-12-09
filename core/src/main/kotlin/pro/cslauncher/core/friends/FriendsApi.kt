package pro.cslauncher.core.friends

import kotlinx.serialization.json.*
import pro.cslauncher.core.net.HttpTransport
import java.io.IOException

/**
 * Client for the CS Friends backend that CS Launcher Plus (CSL2) uses, so players of both launchers are friends of
 * each other: same Supabase project, same `rpc/cs_*` functions, same arguments. The session token travels in the
 * request body (`p_token`); this source distribution deliberately does not contain a client key. Requests stay disabled without configuration.
 */
class FriendsApi(private val http: HttpTransport, private val clientKey: String = ANON_KEY) {
    companion object {
        const val BASE = "https://ygteavpkursyeyfthlxm.supabase.co"
        const val ANON_KEY = ""
        /** Host of the public skin URLs (authlib-injector only loads textures from whitelisted domains). */
        const val TEXTURE_DOMAIN = "ygteavpkursyeyfthlxm.supabase.co"
        fun textureUrl(hash: String) = "$BASE/functions/v1/cs-skin/$hash.png"
        const val CHAT_UPLOAD = "$BASE/storage/v1/object/cs-chat/"
        const val CHAT_PUBLIC = "$BASE/storage/v1/object/public/cs-chat/"
        val headers = mapOf("apikey" to ANON_KEY, "Authorization" to "Bearer $ANON_KEY", "Accept" to "application/json")

        /** Username rule shared with the backend. */
        fun validUsername(u: String) = Regex("^[A-Za-z0-9_]{3,16}$").matches(u)
        fun validPassword(p: String) = p.length in 6..72

        /** Wraps the RPC reply: objects as they are; arrays/strings/numbers under "value" (as CSL2 does). */
        fun wrap(raw: String): JsonObject {
            val t = raw.trim()
            if (t.isEmpty() || t == "null") return JsonObject(emptyMap())
            val e = try { Json.parseToJsonElement(t) } catch (_: Exception) { throw IOException("Bad reply from the friends service") }
            return e as? JsonObject ?: JsonObject(mapOf("value" to e))
        }

        /** The readable refusal in a PostgREST error body ({"message": "..."}), else a generic one. */
        fun errorMessage(code: Int, body: String): String {
            val o = runCatching { Json.parseToJsonElement(body).jsonObject }.getOrNull()
            val msg = (o?.get("message") as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: (o?.get("hint") as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
            return msg ?: "Friends service error ($code)"
        }
    }

    /** A refusal from the backend in plain English (wrong password, unknown code, bad token…). */
    class ApiException(message: String, val code: Int) : IOException(message)

    /** Calls `rpc/<fn>` with [args]; returns the reply as an object (see [wrap]). */
    fun call(fn: String, args: JsonObject): JsonObject {
        if (clientKey.isBlank()) throw ApiException("CS Friends is not configured in this build", 503)
        val requestHeaders = mapOf("apikey" to clientKey, "Authorization" to "Bearer $clientKey", "Accept" to "application/json")
        val (code, text) = http.postText("$BASE/rest/v1/rpc/$fn", args.toString(), "application/json", requestHeaders)
        if (code >= 400) throw ApiException(errorMessage(code, text), code)
        return wrap(text)
    }
}

/** `p_*` argument builder: nulls become JSON null (the RPC signatures expect every argument). */
fun rpcArgs(vararg pairs: Pair<String, Any?>): JsonObject = buildJsonObject {
    for ((k, v) in pairs) when (v) {
        null -> put(k, JsonNull)
        is String -> put(k, v)
        is Number -> put(k, v)
        is Boolean -> put(k, v)
        is JsonElement -> put(k, v)
        is Collection<*> -> put(k, JsonArray(v.map { JsonPrimitive(it?.toString()) }))
        else -> put(k, v.toString())
    }
}
