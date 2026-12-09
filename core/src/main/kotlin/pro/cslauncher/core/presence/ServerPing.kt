package pro.cslauncher.core.presence

import kotlinx.serialization.json.*
import pro.cslauncher.core.net.HttpTransport
import pro.cslauncher.core.util.*
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URLEncoder
import java.util.Base64

/**
 * Minecraft "Server List Ping" (the status request the multiplayer screen sends), used by Discord presence to show a
 * server's live player count, its version/MOTD and its icon even when the server is not saved in the list.
 *
 * Protocol (https://minecraft.wiki/w/Java_Edition_protocol/Server_List_Ping): handshake (next state 1) + status request,
 * answered by one JSON document. Only the status is read; the launcher never logs in or sends anything else.
 */
object ServerPing {
    data class Status(
        val online: Int?, val max: Int?, val versionName: String?, val protocol: Int?,
        /** MOTD as plain text (formatting codes removed, lines joined with " · "). */
        val motd: String?,
        /** The 64×64 PNG favicon, when the server sends one. */
        val favicon: ByteArray?,
    ) {
        override fun equals(other: Any?) = other is Status && online == other.online && max == other.max && versionName == other.versionName &&
            protocol == other.protocol && motd == other.motd && (favicon?.contentEquals(other.favicon ?: ByteArray(0)) ?: (other.favicon == null))
        override fun hashCode() = listOf(online, max, versionName, protocol, motd).hashCode()
    }

    data class Target(val host: String, val port: Int)

    private const val MAX_PACKET = 512 * 1024
    private const val MAX_FAVICON = 128 * 1024

    // ------------------------------------------------------------------ VarInt / packets
    fun writeVarInt(out: OutputStream, value: Int) {
        var v = value
        while (true) {
            if (v and 0x7F.inv() == 0) { out.write(v); return }
            out.write((v and 0x7F) or 0x80)
            v = v ushr 7
        }
    }

    fun readVarInt(input: InputStream): Int {
        var result = 0
        for (i in 0 until 5) {
            val b = input.read()
            if (b < 0) throw EOFException("Server closed the connection")
            result = result or ((b and 0x7F) shl (7 * i))
            if (b and 0x80 == 0) return result
        }
        throw IOException("VarInt too long")
    }

    private fun mcString(out: OutputStream, s: String) { val b = s.toByteArray(Charsets.UTF_8); writeVarInt(out, b.size); out.write(b) }

    private fun packet(id: Int, body: (OutputStream) -> Unit): ByteArray {
        val payload = ByteArrayOutputStream().also { writeVarInt(it, id); body(it) }.toByteArray()
        return ByteArrayOutputStream().also { writeVarInt(it, payload.size); it.write(payload) }.toByteArray()
    }

    /** Handshake (protocol -1 = "just asking") followed by the status request, as one write. */
    fun requestBytes(host: String, port: Int): ByteArray =
        packet(0x00) { o -> writeVarInt(o, -1); mcString(o, host); o.write((port shr 8) and 0xFF); o.write(port and 0xFF); writeVarInt(o, 1) } +
            packet(0x00) { }

    /** Reads the status response packet and returns its JSON text. */
    fun readResponse(input: InputStream): String {
        val length = readVarInt(input)
        if (length <= 0 || length > MAX_PACKET) throw IOException("Unexpected status packet size $length")
        val data = ByteArray(length); DataInputStream(input).readFully(data)
        val body = data.inputStream()
        val id = readVarInt(body)
        if (id != 0x00) throw IOException("Unexpected packet $id")
        val textLength = readVarInt(body)
        if (textLength < 0 || textLength > body.available()) throw IOException("Bad status string")
        return String(body.readNBytesCompat(textLength), Charsets.UTF_8)
    }

    private fun InputStream.readNBytesCompat(n: Int): ByteArray { val b = ByteArray(n); var off = 0; while (off < n) { val r = read(b, off, n - off); if (r < 0) break; off += r }; return b }

    // ------------------------------------------------------------------ parsing
    /** Chat component (string, object with text/extra, or array) to plain text. */
    fun plainText(e: JsonElement?): String = when (e) {
        null, JsonNull -> ""
        is JsonPrimitive -> e.contentOrNull.orEmpty()
        is JsonArray -> e.joinToString("") { plainText(it) }
        is JsonObject -> (e["text"]?.let { plainText(it) } ?: e["translate"]?.let { plainText(it) } ?: "") + (e["extra"] as? JsonArray)?.joinToString("") { plainText(it) }.orEmpty()
    }

    fun cleanMotd(raw: String): String? = raw.replace(Regex("§."), "").lines().map { it.trim().replace(Regex("\\s+"), " ") }
        .filter { it.isNotEmpty() }.joinToString(" · ").takeIf { it.isNotBlank() }

    fun parse(json: String): Status {
        val o = CsJson.parseToJsonElement(json) as? JsonObject ?: throw IOException("Status is not a JSON object")
        val players = o.obj("players")
        val version = o.obj("version")
        val favicon = o.str("favicon")?.takeIf { it.startsWith("data:image/png;base64,") && it.length <= 22 + ((MAX_FAVICON + 2) / 3) * 4 }?.let {
            runCatching { Base64.getMimeDecoder().decode(it.substringAfter(",")) }.getOrNull()?.takeIf { b -> b.size in 8..MAX_FAVICON }
        }
        return Status(players?.int("online"), players?.int("max"), version?.str("name")?.let { cleanMotd(it) }, version?.int("protocol"),
            cleanMotd(plainText(o["description"])), favicon)
    }

    // ------------------------------------------------------------------ network
    /**
     * `_minecraft._tcp` SRV lookup over DNS-over-HTTPS (Android has no SRV resolver in the platform API). Only used when
     * the player typed no port, exactly like the game. Returns null when there is no record or the lookup fails.
     */
    fun resolveSrv(http: HttpTransport, host: String): Target? {
        if (host.isEmpty() || Regex("""\d{1,3}(\.\d{1,3}){3}""").matches(host) || host.contains(':')) return null
        val name = URLEncoder.encode("_minecraft._tcp.$host", "UTF-8")
        for (url in listOf("https://dns.google/resolve?name=$name&type=SRV", "https://cloudflare-dns.com/dns-query?name=$name&type=SRV")) {
            val text = runCatching { http.getText(url, mapOf("Accept" to "application/dns-json")) }.getOrNull() ?: continue
            return parseSrvAnswer(text)
        }
        return null
    }

    /** First SRV answer ("priority weight port target.") of a DNS JSON response. */
    fun parseSrvAnswer(json: String): Target? {
        val o = runCatching { CsJson.parseToJsonElement(json) as? JsonObject }.getOrNull() ?: return null
        val records = o.arr("Answer")?.mapNotNull { (it as? JsonObject)?.takeIf { a -> a.int("type") == 33 }?.str("data") }.orEmpty()
        val best = records.mapNotNull { d ->
            val parts = d.trim().split(Regex("\\s+"))
            if (parts.size < 4) null else Triple(parts[0].toIntOrNull() ?: 0, parts[2].toIntOrNull() ?: return@mapNotNull null, parts[3].trimEnd('.'))
        }.filter { it.third.isNotEmpty() && it.second in 1..65535 }.minByOrNull { it.first } ?: return null
        return Target(best.third, best.second)
    }

    /** One status request; [connectHost]/[connectPort] may differ from what is announced in the handshake (SRV). */
    fun ping(announcedHost: String, announcedPort: Int, connectHost: String = announcedHost, connectPort: Int = announcedPort, timeoutMs: Int = 4000): Status {
        Socket().use { s ->
            s.soTimeout = timeoutMs
            s.connect(InetSocketAddress(connectHost, connectPort), timeoutMs)
            val out = s.getOutputStream()
            out.write(requestBytes(announcedHost, announcedPort)); out.flush()
            return parse(readResponse(s.getInputStream().buffered()))
        }
    }

    /** Resolves SRV when the default port is used, then pings. */
    fun query(http: HttpTransport, host: String, port: Int, timeoutMs: Int = 4000): Status {
        val srv = if (port == 25565) resolveSrv(http, host) else null
        return if (srv != null) runCatching { ping(host, port, srv.host, srv.port, timeoutMs) }.getOrElse { ping(host, port, timeoutMs = timeoutMs) }
        else ping(host, port, timeoutMs = timeoutMs)
    }
}
