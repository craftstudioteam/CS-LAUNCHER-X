package pro.cslauncher.core.friends

import kotlinx.serialization.json.*
import pro.cslauncher.core.net.HttpTransport
import pro.cslauncher.core.util.FsUtil
import java.net.URLEncoder
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/**
 * Cross-version "Join World" for Java profiles, with the same rules as CS Launcher Plus. An invite carries the host's
 * game version; when the joining profile runs another version, the protocol translator for that direction goes into
 * the profile's mods folder before the game starts:
 *  - Fabric / Quilt joining an **older** host → ViaFabricPlus (it bundles ViaVersion + ViaBackwards);
 *  - Fabric / Quilt joining a **newer** host → ViaFabric + ViaBackwards;
 *  - Forge / NeoForge joining an **older** host → ViaForge;
 *  - anything else → the join still happens, with a message saying why the server may refuse it.
 * Jars come from Modrinth for the profile's exact game version + loader (SHA-1 checked). The set not needed for the
 * current direction is parked in `mods/.cs-via-off/` (ViaFabricPlus and ViaFabric exclude each other). Nothing is
 * touched when the versions match, except pointing a leftover translator back at the native version.
 */
class CrossVersion(private val http: HttpTransport) {
    data class Outcome(val changed: Boolean, val message: String?)

    internal class Via(val slug: String, val label: String, vararg val prefixes: String)

    companion object {
        const val PARKED = ".cs-via-off"
        private const val MODRINTH = "https://api.modrinth.com/v2"
        private val VIAFABRICPLUS = Via("viafabricplus", "ViaFabricPlus", "viafabricplus")
        private val VIAFABRIC = Via("viafabric", "ViaFabric", "viafabric-")
        private val VIAVERSION = Via("viaversion", "ViaVersion", "viaversion-")
        private val VIABACKWARDS = Via("viabackwards", "ViaBackwards", "viabackwards-")
        private val VIAFORGE = Via("viaforge", "ViaForge", "viaforge")

        fun failed(host: String) = "Could not prepare the cross-version join ($host). Joining anyway."
        fun ready(what: String, host: String) = "$what installed — joining the $host world"
        fun forgeNewer(host: String) = "The host runs $host, newer than this profile. Forge can only join older versions — use a Fabric profile or match the version."
        fun vanilla(host: String) = "The host runs $host. Cross-version joining needs a Fabric or Forge profile; joining anyway."

        /** "1.21.4", "26.3", "1.20" compare numerically by component; anything else compares as text. */
        fun compare(a: String, b: String): Int {
            val x = parts(a); val y = parts(b)
            if (x == null || y == null) return if (a.trim().equals(b.trim(), true)) 0 else if (a < b) -1 else 1
            for (i in 0 until maxOf(x.size, y.size)) {
                val p = x.getOrElse(i) { 0 }; val q = y.getOrElse(i) { 0 }
                if (p != q) return if (p < q) -1 else 1
            }
            return 0
        }
        private fun parts(v: String): IntArray? {
            val s = v.trim(); if (!Regex("\\d+(\\.\\d+)*").matches(s)) return null
            return s.split('.').map { it.toIntOrNull() ?: return null }.toIntArray()
        }

        private val PROTOCOLS: Map<String, Int> = buildMap {
            listOf("1.8", "1.8.1", "1.8.2", "1.8.3", "1.8.4", "1.8.5", "1.8.6", "1.8.7", "1.8.8", "1.8.9").forEach { put(it, 47) }
            putAll(mapOf("1.9" to 107, "1.9.1" to 108, "1.9.2" to 109, "1.9.3" to 110, "1.9.4" to 110, "1.10" to 210, "1.10.1" to 210, "1.10.2" to 210,
                "1.11" to 315, "1.11.1" to 316, "1.11.2" to 316, "1.12" to 335, "1.12.1" to 338, "1.12.2" to 340,
                "1.13" to 393, "1.13.1" to 401, "1.13.2" to 404, "1.14" to 477, "1.14.1" to 480, "1.14.2" to 485, "1.14.3" to 490, "1.14.4" to 498,
                "1.15" to 573, "1.15.1" to 575, "1.15.2" to 578, "1.16" to 735, "1.16.1" to 736, "1.16.2" to 751, "1.16.3" to 753, "1.16.4" to 754, "1.16.5" to 754,
                "1.17" to 755, "1.17.1" to 756, "1.18" to 757, "1.18.1" to 757, "1.18.2" to 758,
                "1.19" to 759, "1.19.1" to 760, "1.19.2" to 760, "1.19.3" to 761, "1.19.4" to 762,
                "1.20" to 763, "1.20.1" to 763, "1.20.2" to 764, "1.20.3" to 765, "1.20.4" to 765, "1.20.5" to 766, "1.20.6" to 766,
                "1.21" to 767, "1.21.1" to 767, "1.21.2" to 768, "1.21.3" to 768, "1.21.4" to 769, "1.21.5" to 770,
                "1.21.6" to 771, "1.21.7" to 772, "1.21.8" to 772, "1.21.9" to 773, "1.21.10" to 773, "1.21.11" to 774))
        }
        /** Network protocol number of a release, or 0 when unknown. */
        fun protocolNumber(v: String) = PROTOCOLS[v.trim()] ?: 0

        private fun matches(name: String, via: Via): Boolean {
            val n = name.lowercase(); return n.endsWith(".jar") && via.prefixes.any { n.startsWith(it) }
        }
        private fun present(mods: Path, via: Via) = list(mods).any { Files.isRegularFile(it) && matches(it.fileName.toString(), via) }
        private fun list(d: Path): List<Path> = if (!Files.isDirectory(d)) emptyList() else Files.list(d).use { s -> s.iterator().asSequence().toList() }

        /** Moves the given translators to `mods/.cs-via-off/` (they conflict with the ones being installed). */
        internal fun park(mods: Path, vararg vias: Via) {
            val parked = mods.resolve(PARKED)
            for (f in list(mods)) {
                if (!Files.isRegularFile(f) || vias.none { matches(f.fileName.toString(), it) }) continue
                Files.createDirectories(parked)
                Files.move(f, parked.resolve(f.fileName.toString()), StandardCopyOption.REPLACE_EXISTING)
            }
        }

        /** Points installed translators at [target] (ViaFabricPlus settings.json / ViaForge viaforge.yml); target == mine resets. */
        fun aimTranslators(gameDir: Path, mods: Path, mine: String, target: String) {
            val same = compare(mine, target) == 0
            if (present(mods, VIAFABRICPLUS)) runCatching {
                val f = gameDir.resolve("config/viafabricplus/settings.json")
                val root = runCatching { Json.parseToJsonElement(FsUtil.readText(f)).jsonObject }.getOrNull() ?: JsonObject(emptyMap())
                val next = JsonObject(root + ("selected-protocol-version" to JsonPrimitive(if (same) mine else target)))
                Files.createDirectories(f.parent); FsUtil.writeAtomic(f, next.toString())
            }
            if (present(mods, VIAFORGE)) {
                val protocol = if (same) -1 else protocolNumber(target)
                if (protocol == 0) return
                runCatching {
                    val f = gameDir.resolve("ViaForge/viaforge.yml")
                    val lines = (if (Files.isRegularFile(f)) FsUtil.readText(f) else "").split("\n").toMutableList()
                    var done = false
                    for (i in lines.indices) if (lines[i].trim().startsWith("client-side-version:")) { lines[i] = "client-side-version: $protocol"; done = true }
                    if (!done) lines += "client-side-version: $protocol"
                    Files.createDirectories(f.parent); FsUtil.writeAtomic(f, lines.joinToString("\n").trimEnd('\n') + "\n")
                }
            }
        }
    }

    /**
     * Blocking (network). Prepares [gameDir] (profile running [mine] on [loader]: "fabric", "quilt", "forge",
     * "neoforge" or "vanilla") to join a host on [hostVersion]. Never throws.
     */
    fun prepare(gameDir: Path, mine: String?, loader: String, hostVersion: String): Outcome = try {
        if (mine.isNullOrBlank()) Outcome(false, null) else {
            val cmp = compare(mine, hostVersion)
            val mods = gameDir.resolve("mods")
            if (cmp == 0) { aimTranslators(gameDir, mods, mine, mine); Outcome(false, null) }
            else {
                val fabric = loader == "fabric" || loader == "quilt"
                val forge = loader == "forge" || loader == "neoforge"
                Files.createDirectories(mods)
                when {
                    fabric && cmp > 0 -> {
                        park(mods, VIAFABRIC, VIAVERSION, VIABACKWARDS)
                        val ok = ensure(mods, mine, loader, VIAFABRICPLUS)
                        if (ok) aimTranslators(gameDir, mods, mine, hostVersion)
                        done(ok, hostVersion, VIAFABRICPLUS.label)
                    }
                    fabric -> {
                        park(mods, VIAFABRICPLUS, VIAVERSION)
                        val ok = ensure(mods, mine, loader, VIAFABRIC) and ensure(mods, mine, loader, VIABACKWARDS)
                        done(ok, hostVersion, "${VIAFABRIC.label} + ViaBackwards")
                    }
                    forge && cmp > 0 -> {
                        val ok = ensure(mods, mine, loader, VIAFORGE)
                        if (ok) aimTranslators(gameDir, mods, mine, hostVersion)
                        done(ok, hostVersion, VIAFORGE.label)
                    }
                    forge -> Outcome(false, forgeNewer(hostVersion))
                    else -> Outcome(false, vanilla(hostVersion))
                }
            }
        }
    } catch (e: Exception) { Outcome(false, failed(hostVersion)) }

    private fun done(ok: Boolean, host: String, what: String) = if (ok) Outcome(true, ready(what, host)) else Outcome(false, failed(host))

    /** Restores a parked jar if there is one, else downloads the newest compatible file. */
    private fun ensure(mods: Path, mc: String, loader: String, via: Via): Boolean {
        if (present(mods, via)) return true
        list(mods.resolve(PARKED)).firstOrNull { matches(it.fileName.toString(), via) }?.let { f ->
            if (runCatching { Files.move(f, mods.resolve(f.fileName.toString()), StandardCopyOption.REPLACE_EXISTING) }.isSuccess) return true
        }
        val file = pick(via.slug, mc, loader)
            ?: (if (loader == "quilt") pick(via.slug, mc, "fabric") else null)
            ?: (if (loader == "neoforge") pick(via.slug, mc, "forge") else null)
            ?: return false
        var name = (file["filename"] as? JsonPrimitive)?.contentOrNull?.replace(Regex("[^A-Za-z0-9._+\\-]"), "_") ?: return false
        if (!name.lowercase().endsWith(".jar")) name += ".jar"
        val url = (file["url"] as? JsonPrimitive)?.contentOrNull ?: return false
        val sha1 = ((file["hashes"] as? JsonObject)?.get("sha1") as? JsonPrimitive)?.contentOrNull
        val tmp = mods.resolve("$name.part")
        try {
            http.open(url).use { r ->
                if (r.code !in 200..299) return false
                Files.newOutputStream(tmp).use { out -> r.body.copyTo(out) }
            }
            if (sha1 != null && !sha1.equals(sha1Of(tmp), true)) { Files.deleteIfExists(tmp); return false }
            Files.move(tmp, mods.resolve(name), StandardCopyOption.REPLACE_EXISTING)
            return true
        } catch (e: Exception) { runCatching { Files.deleteIfExists(tmp) }; return false }
    }

    /** The primary file of the newest Modrinth version for game version + loader (releases first). */
    private fun pick(slug: String, mc: String, loader: String): JsonObject? {
        val url = "$MODRINTH/project/$slug/version?loaders=" + URLEncoder.encode("[\"$loader\"]", "UTF-8") +
            "&game_versions=" + URLEncoder.encode("[\"$mc\"]", "UTF-8")
        val arr = runCatching { Json.parseToJsonElement(http.getText(url)) as? JsonArray }.getOrNull() ?: return null
        val versions = arr.mapNotNull { it as? JsonObject }
        val best = versions.firstOrNull { (it["version_type"] as? JsonPrimitive)?.contentOrNull == "release" } ?: versions.firstOrNull() ?: return null
        val files = (best["files"] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: return null
        return files.firstOrNull { (it["primary"] as? JsonPrimitive)?.booleanOrNull == true } ?: files.firstOrNull()
    }

    private fun sha1Of(p: Path): String {
        val md = MessageDigest.getInstance("SHA-1")
        Files.newInputStream(p).use { i -> val b = ByteArray(16384); while (true) { val n = i.read(b); if (n <= 0) break; md.update(b, 0, n) } }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
