package pro.cslauncher.core.presence

import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.Base64
import java.util.zip.GZIPInputStream

/**
 * Reads Minecraft's saved multiplayer list (`<game dir>/servers.dat`, NBT, plain or gzip) so Rich Presence can show
 * the name the player gave a server and its icon.
 */
object ServerList {
    class Entry(val name: String, val ip: String, val icon: ByteArray?) {
        override fun toString() = "Entry($name, $ip, icon=${icon?.size ?: 0} bytes)"
    }

    private const val MAX_FILE = 8L * 1024 * 1024

    fun read(file: Path): List<Entry> {
        if (!Files.isRegularFile(file) || Files.size(file) > MAX_FILE) return emptyList()
        return runCatching { parse(Files.readAllBytes(file)) }.getOrDefault(emptyList())
    }

    /** The saved server matching an address from the log ("Connecting to host, port"), or null. */
    fun find(gameDir: Path?, host: String, port: Int): Entry? {
        if (gameDir == null || host.isBlank()) return null
        return find(read(gameDir.resolve("servers.dat")), host, port)
    }

    fun find(entries: List<Entry>, host: String, port: Int): Entry? {
        val h = normalizeHost(host)
        return entries.firstOrNull { e -> val (eh, ep) = splitAddress(e.ip); eh == h && ep == port }
    }

    /** "host", "host:port", "[v6]:port" → (lower-case host, port; 25565 when absent). */
    fun splitAddress(address: String): Pair<String, Int> {
        val a = address.trim()
        if (a.startsWith("[")) {
            val end = a.indexOf(']')
            if (end > 0) return normalizeHost(a.substring(1, end)) to (a.substring(end + 1).removePrefix(":").toIntOrNull() ?: 25565)
        }
        val colon = a.lastIndexOf(':')
        if (colon > 0 && a.indexOf(':') == colon) {
            val port = a.substring(colon + 1).toIntOrNull()
            if (port != null) return normalizeHost(a.substring(0, colon)) to port
        }
        return normalizeHost(a) to 25565
    }

    private fun normalizeHost(h: String) = h.trim().lowercase().trimEnd('.')

    fun parse(bytes: ByteArray): List<Entry> {
        val raw: InputStream = ByteArrayInputStream(bytes)
        val input = if (bytes.size >= 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()) GZIPInputStream(raw) else raw
        val root = DataInputStream(input).use { readRoot(it) } as? Map<*, *> ?: return emptyList()
        val servers = root["servers"] as? List<*> ?: return emptyList()
        return servers.mapNotNull { s ->
            val m = s as? Map<*, *> ?: return@mapNotNull null
            val ip = (m["ip"] as? String)?.trim().orEmpty()
            if (ip.isEmpty()) return@mapNotNull null
            val icon = (m["icon"] as? String)?.let { b64 ->
                runCatching { Base64.getMimeDecoder().decode(b64.substringAfter("base64,")) }.getOrNull()
                    ?.takeIf { it.size in 8..262_144 && isPng(it) }
            }
            Entry((m["name"] as? String).orEmpty().trim(), ip, icon)
        }
    }

    private fun isPng(b: ByteArray) = b[0] == 0x89.toByte() && b[1] == 'P'.code.toByte() && b[2] == 'N'.code.toByte() && b[3] == 'G'.code.toByte()

    // ------------------------------------------------------------------ minimal NBT reader
    private fun readRoot(d: DataInputStream): Any? {
        val type = d.readByte().toInt()
        if (type != 10) return null
        d.readUTF()   // root name
        return readPayload(d, type, 0)
    }

    private fun readPayload(d: DataInputStream, type: Int, depth: Int): Any? {
        if (depth > 64) throw IllegalStateException("NBT nested too deeply")
        return when (type) {
            1 -> d.readByte()
            2 -> d.readShort()
            3 -> d.readInt()
            4 -> d.readLong()
            5 -> d.readFloat()
            6 -> d.readDouble()
            7 -> ByteArray(length(d)).also { d.readFully(it) }
            8 -> d.readUTF()
            9 -> {
                val elem = d.readByte().toInt()
                val n = length(d)
                List(n) { readPayload(d, elem, depth + 1) }
            }
            10 -> {
                val map = LinkedHashMap<String, Any?>()
                while (true) {
                    val t = d.readByte().toInt()
                    if (t == 0) break
                    val key = d.readUTF()
                    map[key] = readPayload(d, t, depth + 1)
                }
                map
            }
            11 -> IntArray(length(d)) { d.readInt() }
            12 -> LongArray(length(d)) { d.readLong() }
            0 -> null
            else -> throw EOFException("Unknown NBT tag $type")
        }
    }

    private fun length(d: DataInputStream): Int {
        val n = d.readInt()
        if (n < 0 || n > 4_000_000) throw IllegalStateException("Bad NBT length $n")
        return n
    }
}
