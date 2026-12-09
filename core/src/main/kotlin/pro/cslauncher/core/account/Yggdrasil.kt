package pro.cslauncher.core.account

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import pro.cslauncher.core.net.HttpTransport
import pro.cslauncher.core.util.*
import java.net.URL
import java.nio.file.Files
import java.nio.file.Path
import java.util.Base64
import java.util.Locale
import java.util.UUID

/**
 * An authentication server speaking the Yggdrasil protocol used by authlib-injector
 * (https://github.com/yushijinhun/authlib-injector/wiki): Ely.by, LittleSkin, Blessing Skin, self-hosted servers…
 *
 * [apiRoot] always ends with "/". [metadataJson] is the server's metadata document; it is handed to authlib-injector at
 * launch (`-Dauthlibinjector.yggdrasil.prefetched`) so the game does not need to fetch it again while starting.
 */
@Serializable data class AuthServer(
    val apiRoot: String,
    val name: String,
    val homepage: String? = null,
    val register: String? = null,
    val metadataJson: String? = null,
    val addedAtMs: Long = System.currentTimeMillis(),
) {
    /** "littleskin.cn" style label shown under the name. */
    val host: String get() = runCatching { URL(apiRoot).host }.getOrDefault(apiRoot)
}

/** The server answered with its own `error` / `errorMessage` (wrong password, no profile, …). */
class YggdrasilServerException(val httpCode: Int, val error: String, message: String) : AuthException(message)

class YggdrasilClient(private val http: HttpTransport) {
    data class Session(val accessToken: String, val clientToken: String, val profileId: String, val profileName: String, val profileCount: Int)
    data class Textures(val skinUrl: String?, val slim: Boolean, val capeUrl: String?)

    companion object {
        const val ALI_HEADER = "X-Authlib-Injector-API-Location"
        private const val MAX_BODY = 2 * 1024 * 1024

        /** Normalises what people type ("littleskin.cn", "authlib-injector:https://…", a full URL) into a URL ending in "/". */
        fun normalize(typed: String): String {
            var url = typed.trim()
            if (url.startsWith("authlib-injector:", ignoreCase = true)) url = url.substring("authlib-injector:".length)
            require(url.isNotBlank()) { "Enter the server address" }
            if (!url.contains("://")) url = "https://$url"
            require(url.startsWith("https://", ignoreCase = true)) { "Only HTTPS servers are supported: your password must never travel unencrypted" }
            if (!url.endsWith("/")) url += "/"
            URL(url)   // validates
            return url
        }

        /** Hyphenated lower-case UUID from either form; anything else is returned unchanged. */
        fun hyphenate(uuid: String): String {
            val u = uuid.replace("-", "").lowercase(Locale.ROOT)
            if (u.length != 32 || !u.all { it in '0'..'9' || it in 'a'..'f' }) return uuid
            return "${u.substring(0, 8)}-${u.substring(8, 12)}-${u.substring(12, 16)}-${u.substring(16, 20)}-${u.substring(20)}"
        }

        /** authlib-injector arguments for a server account. */
        fun agentArgs(agentJar: Path, server: AuthServer): List<String> = buildList {
            add("-javaagent:${agentJar.toAbsolutePath()}=${server.apiRoot}")
            server.metadataJson?.takeIf { it.isNotBlank() }?.let {
                add("-Dauthlibinjector.yggdrasil.prefetched=" + Base64.getEncoder().encodeToString(it.toByteArray(Charsets.UTF_8)))
            }
        }
    }

    private fun readBody(r: pro.cslauncher.core.net.HttpResponse): String {
        val out = java.io.ByteArrayOutputStream(); val buf = ByteArray(8192)
        while (true) { val n = r.body.read(buf); if (n < 0) break; out.write(buf, 0, n); if (out.size() > MAX_BODY) throw AuthException("The server's answer is too large") }
        return out.toByteArray().decodeToString()
    }

    /**
     * Finds the API root the way authlib-injector does: follows the `X-Authlib-Injector-API-Location` header (at most
     * three hops) and requires a JSON metadata document at the final address.
     */
    fun resolve(typed: String): AuthServer {
        var root = normalize(typed)
        repeat(4) {
            val (code, ali, body) = http.open(root, mapOf("Accept" to "application/json")).use { r -> Triple(r.code, r.header(ALI_HEADER), readBody(r)) }
            if (!ali.isNullOrBlank()) {
                var next = URL(URL(root), ali).toString()
                if (!next.endsWith("/")) next += "/"
                if (next != root) { root = normalize(next); return@repeat }
            }
            if (code !in 200..299) throw AuthException("$root answered HTTP $code. Check the address (it is usually shown on the server's website as the authlib-injector / Yggdrasil API address).")
            val meta = runCatching { CsJson.parseToJsonElement(body) as? JsonObject }.getOrNull()
                ?: throw AuthException("$root is not a Yggdrasil authentication server (no metadata).")
            if (meta["meta"] == null && meta["skinDomains"] == null && meta["signaturePublickey"] == null)
                throw AuthException("$root is not a Yggdrasil authentication server.")
            val m = meta.obj("meta")
            val links = m?.obj("links")
            return AuthServer(root, m?.str("serverName")?.takeIf { it.isNotBlank() } ?: URL(root).host,
                links?.str("homepage")?.takeIf { it.isNotBlank() }, links?.str("register")?.takeIf { it.isNotBlank() }, body)
        }
        throw AuthException("Too many redirects while looking up $typed")
    }

    private fun post(url: String, body: JsonObject): Pair<Int, JsonObject?> {
        val (code, text) = http.postText(url, body.toString(), "application/json; charset=utf-8", mapOf("Accept" to "application/json"))
        return code to runCatching { CsJson.parseToJsonElement(text) as? JsonObject }.getOrNull()
    }

    private fun requireOk(code: Int, json: JsonObject?, what: String): JsonObject {
        if (code in 200..299 && json != null) return json
        val error = json?.str("error") ?: "HTTP $code"
        val message = json?.str("errorMessage")?.takeIf { it.isNotBlank() } ?: when (code) {
            429 -> "Too many attempts. Wait a few minutes and try again."
            else -> "$what failed (HTTP $code)."
        }
        throw YggdrasilServerException(code, error, message)
    }

    private fun session(o: JsonObject, clientToken: String): Session {
        val token = o.str("accessToken")?.takeIf { it.isNotBlank() } ?: throw AuthException("The server sent no access token")
        val available = o.arr("availableProfiles")?.mapNotNull { it as? JsonObject }.orEmpty()
        val selected = o.obj("selectedProfile") ?: available.firstOrNull()
            ?: throw YggdrasilServerException(200, "NoProfile", "This account has no game character on the server yet. Create one on the server's website, then sign in again.")
        val id = selected.str("id") ?: throw AuthException("The server sent a profile without an id")
        val name = selected.str("name") ?: throw AuthException("The server sent a profile without a name")
        return Session(token, o.str("clientToken")?.takeIf { it.isNotBlank() } ?: clientToken, hyphenate(id), name, available.size)
    }

    /** The password is used for this single request and never stored. */
    fun authenticate(server: AuthServer, username: String, password: String, clientToken: String = UUID.randomUUID().toString().replace("-", "")): Session {
        require(username.isNotBlank() && password.isNotEmpty()) { "Enter your login and password" }
        val body = buildJsonObject {
            putJsonObject("agent") { put("name", "Minecraft"); put("version", 1) }
            put("username", username.trim()); put("password", password); put("clientToken", clientToken); put("requestUser", false)
        }
        val (code, json) = post(server.apiRoot + "authserver/authenticate", body)
        return session(requireOk(code, json, "Sign-in"), clientToken)
    }

    fun refresh(server: AuthServer, accessToken: String, clientToken: String): Session {
        val body = buildJsonObject { put("accessToken", accessToken); put("clientToken", clientToken); put("requestUser", false) }
        val (code, json) = post(server.apiRoot + "authserver/refresh", body)
        return session(requireOk(code, json, "Session refresh"), clientToken)
    }

    /** True when the token is still accepted (HTTP 204), so no refresh is needed. Network errors count as "unknown" → false. */
    fun validate(server: AuthServer, accessToken: String, clientToken: String): Boolean = runCatching {
        val body = buildJsonObject { put("accessToken", accessToken); put("clientToken", clientToken) }
        post(server.apiRoot + "authserver/validate", body).first in 200..299
    }.getOrDefault(false)

    /** Skin/cape of a profile from the server's session server; null when unknown. */
    fun textures(server: AuthServer, uuid: String): Textures? = runCatching {
        val o = CsJson.parseToJsonElement(http.getText(server.apiRoot + "sessionserver/session/minecraft/profile/" + uuid.replace("-", "") + "?unsigned=true")) as JsonObject
        val value = o.arr("properties")?.mapNotNull { it as? JsonObject }?.firstOrNull { it.str("name") == "textures" }?.str("value") ?: return null
        val t = (CsJson.parseToJsonElement(String(Base64.getDecoder().decode(value), Charsets.UTF_8)) as JsonObject).obj("textures") ?: return null
        val skin = t.obj("SKIN")
        Textures(skin?.str("url"), skin?.obj("metadata")?.str("model") == "slim", t.obj("CAPE")?.str("url"))
    }.getOrNull()
}

/** The servers added on the "Custom server" page, kept in `auth_servers.json` (no secrets in it). */
class AuthServerStore(private val file: Path) {
    @Serializable private data class FileModel(val schemaVersion: Int = 1, val servers: List<AuthServer> = emptyList())

    @Synchronized fun list(): List<AuthServer> = if (!Files.isRegularFile(file)) emptyList() else
        runCatching { CsJson.decodeFromString(FileModel.serializer(), FsUtil.readText(file)).servers }.getOrDefault(emptyList())

    /** Adds the server, or updates the stored entry with the same API root. */
    @Synchronized fun add(server: AuthServer): AuthServer {
        val all = list()
        val existing = all.firstOrNull { it.apiRoot.equals(server.apiRoot, true) }
        val stored = if (existing != null) server.copy(addedAtMs = existing.addedAtMs) else server
        save(if (existing != null) all.map { if (it === existing) stored else it } else all + stored)
        return stored
    }

    @Synchronized fun remove(apiRoot: String) = save(list().filterNot { it.apiRoot.equals(apiRoot, true) })
    fun find(apiRoot: String?): AuthServer? = apiRoot?.let { r -> list().firstOrNull { it.apiRoot.equals(r, true) } }

    private fun save(all: List<AuthServer>) = FsUtil.writeAtomic(file, CsJson.encodeToString(FileModel.serializer(), FileModel(servers = all)))
}
