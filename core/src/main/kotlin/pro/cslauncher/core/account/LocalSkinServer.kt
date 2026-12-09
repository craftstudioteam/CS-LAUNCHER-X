package pro.cslauncher.core.account

import kotlinx.serialization.json.*
import java.io.BufferedInputStream
import java.io.Closeable
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.KeyPair
import java.security.Signature
import java.util.Base64
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * A tiny Yggdrasil-compatible server on 127.0.0.1 that gives an offline account its own skin and cape in game.
 *
 * The game is started with authlib-injector pointing at this server; authlib-injector then sends the game's
 * profile/texture requests here instead of to Mojang. Only what the game needs is implemented:
 *  - `GET /`                                                    API metadata + the public key that signs textures
 *  - `GET /sessionserver/session/minecraft/profile/<uuid>`      profile with a signed `textures` property
 *  - `GET /sessionserver/session/minecraft/hasJoined`           our profile for our name; for a guest joining a world
 *                                                               we host, their offline profile (with their CS skin when
 *                                                               they published one), so LAN/e4mc joins pass the check
 *  - `POST /sessionserver/session/minecraft/join`               204
 *  - `POST /api/profiles/minecraft`, `GET /api/users/profiles/minecraft/<name>` and the `/minecraftservices/minecraft/
 *    profile/lookup/...` equivalents                             name → id (offline ids for other valid names)
 *  - `GET /textures/<sha256>`                                   the PNGs
 *  - `/minecraftservices/...`                                   player attributes, empty block list, public keys
 * Everything else answers 404. Without a [remote] source the server never contacts the internet; with one it asks
 * the CS Friends backend for other players' published skins (by name for guests, by offline UUID for profiles).
 *
 * Texture properties are signed with the key every CS launcher shares ([CsSkinKey]), so a profile signed here
 * verifies in a friend's game (CS Launcher X or CS Launcher Plus). When the player's skin is published, its URL is
 * the public CS skin URL rather than 127.0.0.1, which would point at the friend's own phone.
 */
class LocalSkinServer(
    private val name: String,
    uuid: String,
    private val skin: ByteArray?,
    private val slim: Boolean,
    private val cape: ByteArray?,
    private val keys: KeyPair = CsSkinKey.keys,
    private val remote: RemoteSkinSource? = null,
    /** SHA-256 of the skin / cape as published through the CS account (public URLs when they match). */
    private val publishedSkinHash: String? = null,
    private val publishedCapeHash: String? = null,
) : Closeable {
    private val id = uuid.replace("-", "").lowercase()
    private val offlineId = OfflineIdentity.uuidFor(name).toString().replace("-", "")
    /** Other players' textures served from here when their public copy does not match (hash → PNG). */
    private val extraTextures = java.util.concurrent.ConcurrentHashMap<String, ByteArray>()
    private val nameRule = Regex("^[A-Za-z0-9_]{1,16}$")
    private val skinHash = skin?.let(SkinImages::sha256Hex)
    private val capeHash = cape?.let(SkinImages::sha256Hex)
    private var socket: ServerSocket? = null
    private val pool = Executors.newFixedThreadPool(4) { r -> Thread(r, "cs-skin-server").apply { isDaemon = true } }
    @Volatile var port: Int = -1; private set
    val address: String get() = "http://127.0.0.1:$port/"

    data class Response(val code: Int, val contentType: String = "application/json; charset=utf-8", val body: ByteArray = ByteArray(0))

    /** Binds an ephemeral port on the loopback interface and starts answering. Returns the port. */
    fun start(): Int {
        val s = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        socket = s; port = s.localPort
        Thread({
            while (!s.isClosed) {
                val c = try { s.accept() } catch (_: Exception) { break }
                try { pool.execute { serve(c) } } catch (_: Exception) { runCatching { c.close() } }
            }
        }, "cs-skin-accept").apply { isDaemon = true }.start()
        return port
    }

    override fun close() {
        runCatching { socket?.close() }
        pool.shutdownNow(); runCatching { pool.awaitTermination(1, TimeUnit.SECONDS) }
    }

    private fun serve(c: Socket) = c.use { sock ->
        sock.soTimeout = 10_000
        val input = BufferedInputStream(sock.getInputStream())
        val res = try {
            val requestLine = readLine(input) ?: return
            val parts = requestLine.split(' ')
            if (parts.size < 2) Response(400) else {
                val headers = HashMap<String, String>()
                while (true) { val l = readLine(input) ?: break; if (l.isEmpty()) break; val i = l.indexOf(':'); if (i > 0) headers[l.substring(0, i).trim().lowercase()] = l.substring(i + 1).trim() }
                val len = headers["content-length"]?.toIntOrNull() ?: 0
                if (len !in 0..65536) Response(413) else {
                    val body = ByteArray(len); var off = 0
                    while (off < len) { val n = input.read(body, off, len - off); if (n < 0) break; off += n }
                    handle(parts[0], parts[1], body)
                }
            }
        } catch (_: Exception) { Response(500) }
        val reason = when (res.code) { 200 -> "OK"; 204 -> "No Content"; 400 -> "Bad Request"; 404 -> "Not Found"; 405 -> "Method Not Allowed"; 413 -> "Payload Too Large"; else -> "Error" }
        val head = buildString {
            append("HTTP/1.1 ${res.code} $reason\r\n")
            if (res.code != 204) { append("Content-Type: ${res.contentType}\r\n"); append("Content-Length: ${res.body.size}\r\n") }
            append("Connection: close\r\n\r\n")
        }
        val out = sock.getOutputStream()
        out.write(head.toByteArray(Charsets.US_ASCII)); if (res.code != 204) out.write(res.body); out.flush()
    }

    private fun readLine(i: InputStream): String? {
        val sb = StringBuilder(); var c: Int
        while (true) {
            c = i.read()
            if (c < 0) return if (sb.isEmpty()) null else sb.toString()
            if (c == '\n'.code) return sb.toString().trimEnd('\r')
            if (sb.length > 8192) return null
            sb.append(c.toChar())
        }
    }

    /** Request routing; pure function of method/target/body (unit tested without sockets). */
    fun handle(method: String, target: String, body: ByteArray = ByteArray(0)): Response {
        val path = target.substringBefore('?').trimEnd('/').ifEmpty { "/" }
        val query = target.substringAfter('?', "").split('&').filter { it.isNotEmpty() }.associate {
            URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('=', ""), "UTF-8")
        }
        return when {
            path == "/" && method == "GET" -> json(metadata())
            path.startsWith("/sessionserver/session/minecraft/profile/") && method == "GET" -> {
                val who = path.substringAfterLast('/').replace("-", "").lowercase()
                // Our id, plus the offline UUID of our name and the nil UUID in case the game or a mod asks with those.
                // Always signed: newer authlib ignores unsigned textures.
                if (who == id || who == offlineId || who == "0".repeat(32)) json(profile(signed = true))
                else remote?.takeIf { Regex("[0-9a-f]{32}").matches(who) }?.byUuid(who)?.let { json(remoteProfile(who, it)) } ?: Response(204)
            }
            path == "/sessionserver/session/minecraft/hasJoined" && method == "GET" -> {
                val user = query["username"].orEmpty()
                when {
                    user == name -> json(profile(signed = true))
                    // A guest joining a world we host: LAN worlds verify players, and the guest's own launcher already
                    // accepted their join. Answer with their offline profile (+ CS skin) so the join goes through.
                    nameRule.matches(user) -> {
                        val gid = OfflineIdentity.uuidFor(user).toString().replace("-", "")
                        json(remote?.byName(user)?.let { remoteProfile(gid, it) } ?: texturedProfile(gid, user, null, false, null))
                    }
                    else -> Response(204)
                }
            }
            path == "/sessionserver/session/minecraft/join" && method == "POST" -> Response(204)
            // name → id (old and new authlib endpoints). Other names get the offline id their hasJoined answer uses,
            // so commands like /op or /whitelist on a hosted world resolve guests the same way the join did.
            (path == "/api/profiles/minecraft" || path == "/minecraftservices/minecraft/profile/lookup/bulk/byname") && method == "POST" -> {
                val names = runCatching { Json.parseToJsonElement(body.decodeToString()).jsonArray.mapNotNull { it.jsonPrimitive.contentOrNull } }.getOrDefault(emptyList())
                json(buildJsonArray { names.distinctBy { it.lowercase() }.take(100).forEach { n -> lookup(n)?.let { add(it) } } })
            }
            (path.startsWith("/api/users/profiles/minecraft/") || path.startsWith("/minecraftservices/minecraft/profile/lookup/name/")) && method == "GET" ->
                lookup(URLDecoder.decode(path.substringAfterLast('/'), "UTF-8"))?.let { json(it) } ?: Response(204)
            path.startsWith("/textures/") && method == "GET" -> {
                val h = path.substringAfterLast('/')
                when (h) { skinHash -> png(skin!!); capeHash -> png(cape!!); else -> extraTextures[h]?.let { png(it) } ?: Response(404) }
            }
            path == "/minecraftservices/player/attributes" -> json(buildJsonObject {
                putJsonObject("privileges") {
                    putJsonObject("onlineChat") { put("enabled", true) }; putJsonObject("multiplayerServer") { put("enabled", true) }
                    putJsonObject("multiplayerRealms") { put("enabled", false) }; putJsonObject("telemetry") { put("enabled", false) }
                }
                putJsonObject("profanityFilterPreferences") { put("profanityFilterOn", false) }
            })
            path == "/minecraftservices/privacy/blocklist" -> json(buildJsonObject { putJsonArray("blockedProfiles") {} })
            path == "/minecraftservices/publickeys" -> {
                val k = Base64.getEncoder().encodeToString(keys.public.encoded)
                json(buildJsonObject {
                    putJsonArray("profilePropertyKeys") { addJsonObject { put("publicKey", k) } }
                    putJsonArray("playerCertificateKeys") { addJsonObject { put("publicKey", k) } }
                })
            }
            else -> Response(404)
        }
    }

    private fun lookup(n: String): JsonObject? = when {
        n.equals(name, ignoreCase = true) -> buildJsonObject { put("id", id); put("name", name) }
        nameRule.matches(n) -> buildJsonObject { put("id", OfflineIdentity.uuidFor(n).toString().replace("-", "")); put("name", n) }
        else -> null
    }

    private fun metadata() = buildJsonObject {
        putJsonObject("meta") {
            put("serverName", "CS Launcher X offline skins")
            put("implementationName", "cs-launcher-local-skins"); put("implementationVersion", "1")
            put("feature.non_email_login", true)
        }
        putJsonArray("skinDomains") { add("127.0.0.1"); add("localhost"); remote?.let { add(it.textureDomain) } }
        put("signaturePublickey", SkinSigningKey.publicPem(keys))
    }

    /** Our texture URL: the public CS copy when that exact file is the published one, else this server. */
    private fun ownUrl(hash: String, published: String?) =
        if (remote != null && published != null && published.equals(hash, ignoreCase = true)) remote.textureUrl(hash) else "${address}textures/$hash"

    /** The base64 `textures` value the game decodes. */
    fun texturesValue(nowMs: Long = System.currentTimeMillis()): String =
        texturesValue(id, name, skinHash?.let { ownUrl(it, publishedSkinHash) }, slim, capeHash?.let { ownUrl(it, publishedCapeHash) }, nowMs)

    private fun texturesValue(pid: String, pname: String, skinUrl: String?, slimModel: Boolean, capeUrl: String?, nowMs: Long = System.currentTimeMillis()): String {
        val t = buildJsonObject {
            put("timestamp", nowMs); put("profileId", pid); put("profileName", pname)
            putJsonObject("textures") {
                skinUrl?.let { u -> putJsonObject("SKIN") { put("url", u); if (slimModel) putJsonObject("metadata") { put("model", "slim") } } }
                capeUrl?.let { u -> putJsonObject("CAPE") { put("url", u) } }
            }
        }
        return Base64.getEncoder().encodeToString(t.toString().toByteArray(Charsets.UTF_8))
    }

    /** Another CS player's profile: public texture URLs when the hash matches what they published, else a local copy. */
    private fun remoteProfile(pid: String, r: RemoteSkin): JsonObject {
        fun url(png: ByteArray?, published: String?): String? {
            png ?: return null
            val h = SkinImages.sha256Hex(png)
            if (published != null && published.equals(h, ignoreCase = true) && remote != null) return remote.textureUrl(h)
            if (extraTextures.size < 256) extraTextures[h] = png
            return "${address}textures/$h"
        }
        return texturedProfile(pid, r.name, url(r.skin, r.skinHash), r.slim, url(r.cape, r.capeHash))
    }

    private fun texturedProfile(pid: String, pname: String, skinUrl: String?, slimModel: Boolean, capeUrl: String?) = buildJsonObject {
        put("id", pid); put("name", pname)
        putJsonArray("properties") {
            val value = texturesValue(pid, pname, skinUrl, slimModel, capeUrl)
            addJsonObject { put("name", "textures"); put("value", value); put("signature", sign(value)) }
        }
    }

    private fun profile(signed: Boolean) = buildJsonObject {
        put("id", id); put("name", name)
        putJsonArray("properties") {
            val value = texturesValue()
            addJsonObject {
                put("name", "textures"); put("value", value)
                if (signed) put("signature", sign(value))
            }
            val uploadable = "skin,cape"
            addJsonObject { put("name", "uploadableTextures"); put("value", uploadable); if (signed) put("signature", sign(uploadable)) }
        }
    }

    fun sign(value: String): String = Signature.getInstance("SHA1withRSA").run {
        initSign(keys.private); update(value.toByteArray(Charsets.UTF_8)); Base64.getEncoder().encodeToString(sign())
    }

    private fun json(e: JsonElement) = Response(200, body = e.toString().toByteArray(Charsets.UTF_8))
    private fun png(b: ByteArray) = Response(200, "image/png", b)
}
