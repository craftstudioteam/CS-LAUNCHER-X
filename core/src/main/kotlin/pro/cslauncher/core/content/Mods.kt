package pro.cslauncher.core.content

import kotlinx.serialization.json.*
import pro.cslauncher.core.profile.LoaderType
import pro.cslauncher.core.util.*
import java.math.BigInteger
import java.nio.file.*
import java.util.zip.ZipFile

data class ModDependency(val modId: String, val versionRange: String, val required: Boolean)

data class ModInfo(
    val file: Path, val enabled: Boolean, val loaders: Set<LoaderType>, val modId: String?, val name: String, val version: String?,
    val description: String?, val minecraftRange: String?, val javaRange: String?, val dependencies: List<ModDependency>,
    val breaks: List<String>, val hasNativeCode: Boolean, val sizeBytes: Long, val metadataError: String? = null,
    /** Path of the mod's icon inside its archive (fabric "icon", quilt "metadata.icon", mods.toml "logoFile"). */
    val iconPath: String? = null,
    /** Mod ids this file also supplies, with their version when known: "provides" plus mods nested inside it (jar-in-jar). */
    val provides: Map<String, String?> = emptyMap(),
    /** Declared incompatibilities ("breaks" / NeoForge type="incompatible"): mod id -> version range of that mod. */
    val breakRanges: Map<String, String> = emptyMap(),
)

/** Resolved view of enabled mods in an instance, shared by [ModManager.checkCompatibility] and [ModDoctor.check]. */
data class InstalledModSet(
    /** Primary mod id -> newest copy (the copy kept if duplicates exist). */
    val byId: Map<String, ModInfo>,
    /** Every installed or bundled/provided mod id -> its own version when explicitly known, else null (unversioned alias). */
    val provided: Map<String, String?>,
    val hasConnector: Boolean,
)

enum class Certainty { CERTAIN, LIKELY, UNKNOWN }
data class CompatFinding(val file: Path, val severity: String, val message: String, val certainty: Certainty)

/** Reads mod metadata (Fabric, Quilt, Forge/NeoForge mods.toml, legacy mcmod.info) without loading any code. */
object ModInspector {
    /** Ids supplied by the game, Java runtime or mod loader itself (never missing or conflicting as user mods). */
    val BUILTIN = setOf(
        "minecraft", "java", "fabricloader", "fabric-loader", "quilt_loader", "quilt_base",
        "forge", "neoforge", "fml", "javafml", "lowcodefml", "mixinextras", "mixin",
    )

    private data class Cached(val size: Long, val modified: Long, val info: ModInfo)
    private val cache = java.util.concurrent.ConcurrentHashMap<String, Cached>()

    /** [inspect] with a cache keyed by path, size and modification time: re-opening the mod list doesn't re-read every jar. */
    fun inspectCached(file: Path): ModInfo {
        val key = file.toAbsolutePath().toString()
        val size = runCatching { Files.size(file) }.getOrDefault(-1L)
        val modified = runCatching { Files.getLastModifiedTime(file).toMillis() }.getOrDefault(-1L)
        cache[key]?.let { if (it.size == size && it.modified == modified) return it.info }
        val info = inspect(file)
        if (cache.size > 2000) cache.clear()
        cache[key] = Cached(size, modified, info)
        return info
    }

    fun inspect(file: Path): ModInfo {
        val enabled = !file.fileName.toString().endsWith(".disabled")
        val size = runCatching { Files.size(file) }.getOrDefault(0)
        val base = ModInfo(file, enabled, emptySet(), null, file.fileName.toString().removeSuffix(".disabled").removeSuffix(".jar"), null, null, null, null, emptyList(), emptyList(), false, size)
        return try {
            ZipFile(file.toFile()).use { z ->
                val natives = z.entries().asSequence().any { val n = it.name.lowercase(); n.endsWith(".so") || n.endsWith(".dll") || n.endsWith(".dylib") }
                fun text(name: String) = z.getEntry(name)?.let { e -> z.getInputStream(e).use { it.readBytes().decodeToString() } }
                fun withNested(m: ModInfo): ModInfo {
                    val nested = runCatching { nestedProvides(z) }.getOrDefault(emptyMap())
                    if (nested.isEmpty()) return m
                    val merged = LinkedHashMap<String, String?>(nested)
                    m.provides.forEach { (id, v) -> mergeProvidedVersion(merged, id, v) }
                    return m.copy(provides = merged)
                }
                text("fabric.mod.json")?.let { return withNested(fabric(base, it, natives)) }
                text("quilt.mod.json")?.let { return withNested(quilt(base, it, natives)) }
                (text("META-INF/neoforge.mods.toml")?.let { it to LoaderType.NEOFORGE } ?: text("META-INF/mods.toml")?.let { it to LoaderType.FORGE })
                    ?.let { (t, l) -> return withNested(toml(base, t, l, natives)) }
                text("mcmod.info")?.let { return mcmod(base, it, natives) }
                base.copy(hasNativeCode = natives, metadataError = "No recognised mod metadata")
            }
        } catch (e: Exception) { base.copy(metadataError = "Unreadable archive: ${e.message}") }
    }

    private fun cleanVersion(v: String?): String? = v?.trim()?.takeIf { it.isNotEmpty() && !it.contains("\${") }

    /** Keeps the newer concrete version when two sources supply the same mod id; leaves unversioned aliases at null unless a version exists. */
    internal fun mergeProvidedVersion(map: MutableMap<String, String?>, id: String, candidate: String?) {
        val v = cleanVersion(candidate)
        if (!map.containsKey(id)) { map[id] = v; return }
        val cur = map[id]
        if (v == null) return
        if (cur == null) { map[id] = v; return }
        val cmp = compareVersions(v, cur)
        if (cmp != null && cmp > 0) map[id] = v
    }

    private fun isNestedJar(name: String) = name.endsWith(".jar") && (name.startsWith("META-INF/jars/") || name.startsWith("META-INF/jarjar/"))

    /** Ids (and versions) of mods packed inside this jar (Fabric/Quilt META-INF/jars, Forge/NeoForge META-INF/jarjar), two levels deep. */
    private fun nestedProvides(z: ZipFile): Map<String, String?> {
        val out = LinkedHashMap<String, String?>()
        z.entries().asSequence().filter { !it.isDirectory && isNestedJar(it.name) && it.size < (64L shl 20) }.forEach { e ->
            runCatching { z.getInputStream(e).use { readNested(it, out, 0) } }
        }
        return out
    }

    private fun readNested(ins: java.io.InputStream, out: MutableMap<String, String?>, depth: Int) {
        val zin = java.util.zip.ZipInputStream(ins)
        while (true) {
            val e = zin.nextEntry ?: break
            if (e.isDirectory) continue
            val name = e.name
            when {
                name == "fabric.mod.json" || name == "quilt.mod.json" -> runCatching {
                    val o = CsJson.parseToJsonElement(zin.readBytes().decodeToString().replace("\n", " ")).jsonObject
                    val q = o.obj("quilt_loader")
                    val id = (q ?: o).str("id")
                    val ver = cleanVersion((q ?: o).str("version"))
                    if (id != null) mergeProvidedVersion(out, id, ver)
                    // Plain string "provides" (e.g. "indium" inside Sodium) has no version of its own: keep pv (null unless explicit).
                    ((q ?: o).arr("provides"))?.forEach { pe -> provideOf(pe)?.let { (pid, pv) -> mergeProvidedVersion(out, pid, pv) } }
                }
                name == "META-INF/mods.toml" || name == "META-INF/neoforge.mods.toml" -> runCatching {
                    Regex("""modId\s*=\s*["']([^"']+)["']""").findAll(zin.readBytes().decodeToString())
                        .forEach { mergeProvidedVersion(out, it.groupValues[1], null) }
                }
                depth < 1 && isNestedJar(name) -> runCatching { readNested(NonClosing(zin), out, depth + 1) }
            }
        }
    }

    private class NonClosing(inner: java.io.InputStream) : java.io.FilterInputStream(inner) { override fun close() {} }

    /** A "provides" element: "id" (unversioned alias) or {"id": .., "version": ..}. */
    private fun provideOf(el: JsonElement): Pair<String, String?>? = when (el) {
        is JsonPrimitive -> el.contentOrNull?.let { it to null }
        is JsonObject -> el.str("id")?.let { it to cleanVersion(el.str("version")) }
        else -> null
    }

    private fun versionSpec(el: JsonElement?): String = when (el) {
        is JsonPrimitive -> el.content
        is JsonArray -> el.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.joinToString(" || ").ifEmpty { "*" }
        else -> "*"
    }

    /** Reads the declared icon (PNG/JPEG) from a mod archive; null when absent, oversized or unsafe. */
    fun readIcon(file: Path, iconPath: String?, maxBytes: Int = 1 shl 20): ByteArray? {
        val p = iconPath?.trim()?.removePrefix("/")?.takeIf { it.isNotEmpty() && !it.contains("..") } ?: return null
        return runCatching {
            ZipFile(file.toFile()).use { z ->
                val e = z.getEntry(p) ?: return null
                if (e.size > maxBytes) return null
                z.getInputStream(e).use { ins ->
                    val b = ins.readNBytesCompat(maxBytes + 1)
                    if (b.size > maxBytes) null else b
                }
            }
        }.getOrNull()
    }

    private fun java.io.InputStream.readNBytesCompat(limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream(); val buf = ByteArray(8192); var total = 0
        while (total < limit) { val n = read(buf, 0, minOf(buf.size, limit - total)); if (n < 0) break; out.write(buf, 0, n); total += n }
        return out.toByteArray()
    }

    /** Fabric/Quilt "icon" is either a path or a {"size": path} map; prefer the size closest to 128px. */
    private fun iconOf(el: JsonElement?): String? = when (el) {
        is JsonPrimitive -> el.contentOrNull
        is JsonObject -> el.entries.mapNotNull { (k, v) -> k.toIntOrNull()?.let { it to (v as? JsonPrimitive)?.contentOrNull } }
            .filter { it.second != null }.minByOrNull { kotlin.math.abs(it.first - 128) }?.second
        else -> null
    }

    private fun depMap(o: JsonObject?, required: Boolean) = o?.map { (k, v) ->
        ModDependency(k, versionSpec(v), required)
    } ?: emptyList()

    private fun fabric(b: ModInfo, t: String, natives: Boolean): ModInfo {
        val o = CsJson.parseToJsonElement(t.replace("\n", " ")).jsonObject
        val deps = depMap(o.obj("depends"), true) + depMap(o.obj("recommends"), false)
        val breakRanges = o.obj("breaks")?.mapValues { (_, v) -> versionSpec(v) } ?: emptyMap()
        // Plain string "provides" (e.g. Sodium "provides": ["indium"], Fabric API "provides": ["fabric"]) records the alias
        // with null version so versioned constraints meant for the standalone mod (e.g. indium < 1.0.35) never compare
        // against Sodium's 0.8.x version, while explicit {"id","version"} objects keep their declared version.
        val prov = o.arr("provides")?.mapNotNull { provideOf(it) }?.toMap() ?: emptyMap()
        return b.copy(
            loaders = setOf(LoaderType.FABRIC, LoaderType.QUILT),
            modId = o.str("id"),
            name = o.str("name") ?: b.name,
            version = cleanVersion(o.str("version")),
            description = o.str("description"),
            minecraftRange = deps.firstOrNull { it.modId == "minecraft" }?.versionRange,
            javaRange = deps.firstOrNull { it.modId == "java" }?.versionRange,
            dependencies = deps.filter { it.modId !in setOf("minecraft", "java") },
            breaks = breakRanges.keys.toList(),
            hasNativeCode = natives,
            iconPath = iconOf(o["icon"]),
            provides = prov,
            breakRanges = breakRanges,
        )
    }

    private fun quilt(b: ModInfo, t: String, natives: Boolean): ModInfo {
        val ql = CsJson.parseToJsonElement(t.replace("\n", " ")).jsonObject.obj("quilt_loader")
            ?: return b.copy(metadataError = "quilt.mod.json without quilt_loader")
        val deps = ql.arr("depends")?.mapNotNull { el ->
            when (el) {
                is JsonPrimitive -> ModDependency(el.content, "*", true)
                is JsonObject -> {
                    if (el.containsKey("unless")) return@mapNotNull null
                    ModDependency(el.str("id") ?: return@mapNotNull null, versionSpec(el["versions"]), el.bool("optional") != true)
                }
                else -> null
            }
        } ?: emptyList()
        val breakRanges = LinkedHashMap<String, String>()
        ql.arr("breaks")?.forEach { el ->
            when (el) {
                is JsonPrimitive -> el.contentOrNull?.let { breakRanges[it] = "*" }
                is JsonObject -> {
                    if (el.containsKey("unless")) return@forEach
                    val id = el.str("id") ?: return@forEach
                    breakRanges[id] = versionSpec(el["versions"])
                }
                else -> {}
            }
        }
        val meta = ql.obj("metadata")
        val prov = ql.arr("provides")?.mapNotNull { provideOf(it) }?.toMap() ?: emptyMap()
        return b.copy(
            loaders = setOf(LoaderType.QUILT),
            modId = ql.str("id"),
            name = meta?.str("name") ?: b.name,
            version = cleanVersion(ql.str("version")),
            description = meta?.str("description"),
            minecraftRange = deps.firstOrNull { it.modId == "minecraft" }?.versionRange,
            javaRange = deps.firstOrNull { it.modId == "java" }?.versionRange,
            dependencies = deps.filter { it.modId != "minecraft" && it.modId != "java" },
            breaks = breakRanges.keys.toList(),
            hasNativeCode = natives,
            iconPath = iconOf(meta?.get("icon")),
            provides = prov,
            breakRanges = breakRanges,
        )
    }

    /** Small TOML subset reader sufficient for mods.toml and neoforge.mods.toml ([[mods]] and [[dependencies.x]] tables). */
    private fun toml(b: ModInfo, t: String, loader: LoaderType, natives: Boolean): ModInfo {
        var section = ""
        val mods = mutableListOf<MutableMap<String, String>>()
        val deps = mutableListOf<MutableMap<String, String>>()
        var cur: MutableMap<String, String>? = null
        var topLogo: String? = null
        var multilineQuote: String? = null
        for (raw in t.lines()) {
            val trimmed = raw.trim()
            if (multilineQuote != null) {
                if (trimmed.contains(multilineQuote)) multilineQuote = null
                continue
            }
            val line = raw.substringBefore(" #").trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            if (line.startsWith("[[")) {
                section = line.trim('[', ']').trim()
                cur = mutableMapOf()
                if (section == "mods") mods += cur
                else if (section.startsWith("dependencies")) deps += cur.also { it["__owner"] = section.substringAfter('.') }
                continue
            }
            if (line.startsWith("[")) { section = line.trim('[', ']').trim(); cur = null; continue }
            val i = line.indexOf('=')
            if (i < 0) continue
            val key = line.substring(0, i).trim()
            val rhs = line.substring(i + 1).trim()
            val triple = when { rhs.startsWith("\"\"\"") -> "\"\"\""; rhs.startsWith("'''") -> "'''"; else -> null }
            if (triple != null) {
                val after = rhs.substring(3)
                val end = after.indexOf(triple)
                val value = if (end >= 0) after.substring(0, end) else { multilineQuote = triple; after }
                cur?.put(key, value)
                continue
            }
            val value = rhs.trim('"', '\'')
            if (section.isEmpty() && key == "logoFile") topLogo = value
            cur?.put(key, value)
        }
        val m = mods.firstOrNull() ?: return b.copy(loaders = setOf(loader), metadataError = "mods.toml has no [[mods]] entry")
        val breakRanges = LinkedHashMap<String, String>()
        val parsedDeps = mutableListOf<ModDependency>()
        for (dep in deps) {
            val id = dep["modId"]?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            val side = dep["side"]?.uppercase()
            if (side == "SERVER") continue   // server-only dependency: never needed on the client
            val range = dep["versionRange"]?.trim()?.ifEmpty { "*" } ?: "*"
            val type = dep["type"]?.lowercase()
            if (type == "incompatible") {
                breakRanges[id] = range
                continue
            }
            val required = when {
                dep["mandatory"] != null -> dep["mandatory"].equals("true", ignoreCase = true)
                type != null -> type == "required"
                else -> true
            }
            parsedDeps += ModDependency(id, range, required)
        }
        val javaRange = parsedDeps.firstOrNull { it.modId == "java" }?.versionRange
        return b.copy(
            loaders = setOf(loader),
            modId = m["modId"],
            name = m["displayName"] ?: b.name,
            version = cleanVersion(m["version"]),
            description = m["description"],
            minecraftRange = parsedDeps.firstOrNull { it.modId == "minecraft" }?.versionRange,
            javaRange = javaRange,
            dependencies = parsedDeps.filter { it.modId !in setOf("minecraft", "forge", "neoforge", "java") },
            breaks = breakRanges.keys.toList(),
            hasNativeCode = natives,
            iconPath = m["logoFile"] ?: topLogo,
            breakRanges = breakRanges,
        )
    }

    private fun mcmod(b: ModInfo, t: String, natives: Boolean): ModInfo {
        val el = runCatching { CsJson.parseToJsonElement(t) }.getOrNull() ?: return b.copy(loaders = setOf(LoaderType.FORGE), metadataError = "Invalid mcmod.info")
        val o = when (el) { is JsonArray -> el.firstOrNull()?.jsonObject; is JsonObject -> el.arr("modList")?.firstOrNull()?.jsonObject; else -> null } ?: return b.copy(loaders = setOf(LoaderType.FORGE))
        return b.copy(loaders = setOf(LoaderType.FORGE), modId = o.str("modid"), name = o.str("name") ?: b.name, version = cleanVersion(o.str("version")), description = o.str("description"), minecraftRange = o.str("mcversion"), hasNativeCode = natives, iconPath = o.str("logoFile"))
    }

    /** Picks the newest copy among duplicates; deterministic regardless of directory iteration order. */
    fun newest(copies: List<ModInfo>): ModInfo = copies.sortedWith { a, b ->
        val c = if (a.version != null && b.version != null) compareVersions(a.version, b.version) else null
        c ?: runCatching { Files.getLastModifiedTime(a.file).compareTo(Files.getLastModifiedTime(b.file)) }.getOrDefault(0)
    }.last()

    /** Resolves enabled mods into primary versions (newest copy wins) and bundled/provided ids (highest version wins). */
    fun resolveInstalled(enabled: List<ModInfo>): InstalledModSet {
        val byId = enabled.filter { it.modId != null }.groupBy { it.modId!! }.mapValues { newest(it.value) }
        val provided = HashMap<String, String?>()
        enabled.sortedBy { it.file.fileName.toString() }.forEach { m ->
            m.provides.forEach { (id, v) -> mergeProvidedVersion(provided, id, v) }
        }
        byId.forEach { (id, m) -> provided[id] = cleanVersion(m.version) }
        val hasConnector = byId.containsKey("connector") || provided.containsKey("connector")
        return InstalledModSet(byId, provided, hasConnector)
    }

    /** True when [range] means "every version" (`*`, `x`, `X`, or blank). */
    fun isUnboundedRange(range: String): Boolean {
        val p = range.trim()
        return p.isEmpty() || p == "*" || p == "x" || p == "X" || p == "[,)" || p == "(,)"
    }

    /**
     * Evaluates a declared incompatibility (`breaks` / NeoForge `type = "incompatible"`) against the installed set.
     *
     * A versioned constraint such as `"sodium-extra": "<0.8.0"` or `"sodium": "<0.5.8"` only triggers when that mod is
     * actually installed AND its version falls inside the broken range; uncertain or unversioned aliases only trigger
     * unconditional `*` breaks, so compatible mods are never falsely reported as incompatible.
     */
    fun breaksInstalled(ownerModId: String?, targetId: String, range: String, installed: InstalledModSet): Boolean {
        if (targetId in BUILTIN || targetId == ownerModId) return false
        if (!installed.provided.containsKey(targetId)) return false
        if (isUnboundedRange(range)) return true
        val have = installed.provided[targetId]?.takeIf { it.isNotEmpty() } ?: return false
        return matchesVersion(range, have) == true
    }

    // ------------------------------------------------------------------ SemVer / Fabric / Maven version predicates

    private data class SemVer(
        val core: List<BigInteger>,
        /** null = normal release; empty list = Fabric trailing '-' minimum pre-release; non-empty = dot-separated pre-release ids. */
        val pre: List<String>?,
    )

    private val CORE_RE = Regex("^\\d+(?:\\.\\d+)*$")
    private val DIGITS_RE = Regex("^\\d+$")
    private val OP_RE = Regex("^(>=|<=|!=|>|<|=|~|\\^)?(.+)$")
    private val WILDCARD_CORE_RE = Regex("^(\\d+(?:\\.\\d+)*)\\.[xX*](?:\\.[xX*])*$")

    private fun parseSemVer(raw: String): SemVer? {
        val noBuild = raw.trim().substringBefore('+')
        if (noBuild.isEmpty()) return null
        val dash = noBuild.indexOf('-')
        val corePart = if (dash >= 0) noBuild.substring(0, dash) else noBuild
        if (!CORE_RE.matches(corePart)) return null
        val core = corePart.split('.').map { it.toBigInteger() }
        val pre = when {
            dash < 0 -> null
            dash == noBuild.length - 1 -> emptyList()   // Fabric's "1.21.11-" minimum pre-release marker
            else -> noBuild.substring(dash + 1).split('.')
        }
        return SemVer(core, pre)
    }

    private fun compareSemVer(a: SemVer, b: SemVer): Int {
        for (i in 0 until maxOf(a.core.size, b.core.size)) {
            val c = a.core.getOrElse(i) { BigInteger.ZERO }.compareTo(b.core.getOrElse(i) { BigInteger.ZERO })
            if (c != 0) return c
        }
        val ap = a.pre; val bp = b.pre
        if (ap == null && bp == null) return 0
        if (ap == null) return 1    // release > pre-release (1.6.0 > 1.6.0-beta.2)
        if (bp == null) return -1
        if (ap.isEmpty() && bp.isEmpty()) return 0
        if (ap.isEmpty()) return -1 // Fabric's bare '-' < every named pre-release (1.21.11- < 1.21.11-rc1)
        if (bp.isEmpty()) return 1
        for (i in 0 until minOf(ap.size, bp.size)) {
            val x = ap[i]; val y = bp[i]
            if (x == y) continue
            val xn = DIGITS_RE.matches(x); val yn = DIGITS_RE.matches(y)
            val c = when {
                xn && yn -> x.toBigInteger().compareTo(y.toBigInteger())
                xn -> -1    // SemVer 2.0: numeric identifiers have lower precedence than alphanumeric
                yn -> 1
                else -> x.compareTo(y)
            }
            if (c != 0) return c
        }
        return ap.size.compareTo(bp.size)
    }

    /**
     * Evaluates Fabric/SemVer (`>=`, `<=`, `>`, `<`, `=`, `!=`, `~`, `^`, `.x`/`.*`, space AND, `||` OR, trailing `-`)
     * and Maven/Forge/NeoForge (`[1.20.1,1.21)`, `[1.20,1.20.2),[1.20.4,1.21)`) version predicates.
     * Returns null when the predicate or version cannot be ordered reliably (e.g. `23w31a` snapshots).
     */
    fun matchesVersion(predicate: String, version: String): Boolean? {
        val p = predicate.trim()
        if (p.isEmpty() || p == "*" || p == "x" || p == "X") return true
        if (p.contains("||")) {
            val r = p.split("||").map { matchesVersion(it, version) }
            return if (r.any { it == true }) true else if (r.all { it == false }) false else null
        }
        if (p.startsWith("[") || p.startsWith("(")) return mavenRangeSet(p, version)
        val parts = p.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (parts.size > 1) {
            val r = parts.map { matchesVersion(it, version) }
            return if (r.all { it == true }) true else if (r.any { it == false }) false else null
        }
        val m = OP_RE.find(p) ?: return null
        val o = m.groupValues[1]
        val v = m.groupValues[2].trim()
        if (v == "*" || v == "x" || v == "X") return o != "!="
        val wildBase = WILDCARD_CORE_RE.find(v.substringBefore('+').substringBefore('-'))?.groupValues?.get(1)
        if (wildBase != null) return matchWildcard(o, wildBase, version)
        val ver = parseSemVer(version) ?: return null
        val target = parseSemVer(v) ?: return null
        val c = compareSemVer(ver, target)
        return when (o) {
            ">=" -> c >= 0
            "<=" -> c <= 0
            ">" -> c > 0
            "<" -> c < 0
            "!=" -> c != 0
            "~" -> {
                // Fabric/SemVer tilde: >= target (allowing same-tuple pre-release if target has none? In Fabric: >=X.Y.Z- <X.(Y+1).0-).
                val minTarget = if (target.pre == null) target.copy(pre = emptyList()) else target
                if (compareSemVer(ver, minTarget) < 0) false
                else if (target.core.size == 1) ver.core[0] == target.core[0]
                else ver.core[0] == target.core[0] && ver.core.getOrElse(1) { BigInteger.ZERO } == target.core[1]
            }
            "^" -> {
                // Fabric caret: >=X.Y.Z- <(X+1).0.0-
                val minTarget = if (target.pre == null) target.copy(pre = emptyList()) else target
                compareSemVer(ver, minTarget) >= 0 && ver.core[0] == target.core[0]
            }
            else -> c == 0
        }
    }

    private fun matchWildcard(op: String, prefixText: String, version: String): Boolean? {
        val ver = parseSemVer(version) ?: return null
        val prefix = prefixText.split('.').map { it.toBigInteger() }
        val lo = SemVer(prefix, emptyList())
        val hiCore = prefix.toMutableList().also { it[it.lastIndex] = it.last() + BigInteger.ONE }
        val hi = SemVer(hiCore, emptyList())
        return when (op) {
            "!=" -> compareSemVer(ver, lo) < 0 || compareSemVer(ver, hi) >= 0
            ">=" -> compareSemVer(ver, lo) >= 0
            ">" -> compareSemVer(ver, hi) >= 0
            "<" -> compareSemVer(ver, lo) < 0
            "<=" -> compareSemVer(ver, hi) < 0
            "^" -> compareSemVer(ver, lo) >= 0 && ver.core[0] == prefix[0]
            "~" -> if (prefix.size == 1) compareSemVer(ver, lo) >= 0 && ver.core[0] == prefix[0]
                   else compareSemVer(ver, lo) >= 0 && ver.core[0] == prefix[0] && ver.core.getOrElse(1) { BigInteger.ZERO } == prefix[1]
            else -> compareSemVer(ver, lo) >= 0 && compareSemVer(ver, hi) < 0   // "", "=": 0.8.x -> >=0.8.0- <0.9.0-
        }
    }

    /** Maven version range or comma-separated union of ranges (`[1.20,1.20.2),[1.20.4,1.21)`). */
    private fun mavenRangeSet(spec: String, version: String): Boolean? {
        val ranges = mutableListOf<String>()
        var i = 0
        while (i < spec.length) {
            while (i < spec.length && (spec[i] == ',' || spec[i].isWhitespace())) i++
            if (i >= spec.length) break
            val open = spec[i]
            if (open != '[' && open != '(') return null
            var j = i + 1
            while (j < spec.length && spec[j] != ']' && spec[j] != ')') j++
            if (j >= spec.length) return null
            ranges += spec.substring(i, j + 1)
            i = j + 1
        }
        if (ranges.isEmpty()) return null
        val results = ranges.map { mavenSingleRange(it, version) }
        return if (results.any { it == true }) true else if (results.all { it == false }) false else null
    }

    private fun mavenSingleRange(r: String, version: String): Boolean? {
        if (r.length < 2) return null
        val lo = r.first(); val hi = r.last()
        val inner = r.substring(1, r.length - 1).split(',').map { it.trim() }
        if (inner.size == 1) {
            if (inner[0].isEmpty()) return true
            return compareVersions(version, inner[0])?.let { it == 0 }
        }
        if (inner.size != 2) return null
        if (inner[0].isEmpty() && inner[1].isEmpty()) return true
        val a = inner[0].takeIf { it.isNotEmpty() }?.let { compareVersions(version, it) ?: return null }
        val b = inner[1].takeIf { it.isNotEmpty() }?.let { compareVersions(version, it) ?: return null }
        return (a == null || if (lo == '[') a >= 0 else a > 0) && (b == null || if (hi == ']') b <= 0 else b < 0)
    }

    /** SemVer 2.0 comparison (core numbers + pre-release identifiers; `+build` ignored); null for non-semver snapshots like `23w31a`. */
    fun compareVersions(a: String, b: String): Int? {
        val x = parseSemVer(a) ?: return null
        val y = parseSemVer(b) ?: return null
        return compareSemVer(x, y)
    }
}

/** Manages <gameDir>/mods. Enabling/disabling uses the ".disabled" suffix convention that all loaders ignore. */
class ModManager(private val gameDir: Path) {
    val dir: Path get() = gameDir.resolve("mods")
    fun list(): List<ModInfo> {
        if (!Files.isDirectory(dir)) return emptyList()
        return Files.list(dir).use { s -> s.filter { val n = it.fileName.toString(); Files.isRegularFile(it) && (n.endsWith(".jar") || n.endsWith(".jar.disabled")) }.collect(java.util.stream.Collectors.toList()) }
            .map { ModInspector.inspectCached(it) }.sortedBy { it.name.lowercase() }
    }
    fun import(source: Path, overwrite: Boolean = false): ModInfo {
        val info = ModInspector.inspect(source)
        require(info.metadataError == null || !info.metadataError.startsWith("Unreadable")) { "Not a valid mod archive: ${info.metadataError}" }
        Files.createDirectories(dir)
        val target = dir.resolve(FsUtil.safeFileName(source.fileName.toString()).let { if (it.endsWith(".jar")) it else "$it.jar" })
        require(overwrite || (!Files.exists(target) && !Files.exists(target.resolveSibling(target.fileName.toString() + ".disabled")))) { "${target.fileName} already exists (possibly disabled)" }
        Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING)
        return ModInspector.inspect(target)
    }
    fun setEnabled(mod: ModInfo, enabled: Boolean): Path {
        require(FsUtil.isInside(dir, mod.file))
        val name = mod.file.fileName.toString()
        val target = if (enabled) mod.file.resolveSibling(name.removeSuffix(".disabled")) else mod.file.resolveSibling("$name.disabled".replace(".disabled.disabled", ".disabled"))
        return if (target == mod.file) target else Files.move(mod.file, target)
    }
    /** Removal moves the file into a launcher trash folder so it can be restored. */
    fun remove(mod: ModInfo, trash: Path): Path {
        require(FsUtil.isInside(dir, mod.file)); Files.createDirectories(trash)
        return Files.move(mod.file, trash.resolve("${System.currentTimeMillis()}-${mod.file.fileName}"))
    }

    fun checkCompatibility(mcVersion: String, loader: LoaderType?, javaMajor: Int): List<CompatFinding> {
        val mods = list().filter { it.enabled }
        val installed = ModInspector.resolveInstalled(mods)
        val loaderId = LoaderTypeId.of(loader)
        val out = mutableListOf<CompatFinding>()
        for (m in mods) {
            m.metadataError?.let { out += CompatFinding(m.file, "warning", it, Certainty.UNKNOWN) }
            if (loader == null || loader == LoaderType.VANILLA) {
                out += CompatFinding(m.file, "error", "Mods are ignored without a mod loader", Certainty.CERTAIN)
            } else if (loaderId != null && m.loaders.isNotEmpty() && !ModDoctor.runsOn(m.loaders, loaderId, mcVersion, installed.hasConnector)) {
                out += CompatFinding(m.file, "error", "${m.name} is a ${m.loaders.joinToString("/")} mod but the profile uses $loader", Certainty.CERTAIN)
            }
            m.minecraftRange?.let { r ->
                when (ModInspector.matchesVersion(r, mcVersion)) {
                    false -> out += CompatFinding(m.file, "error", "${m.name} requires Minecraft $r", Certainty.LIKELY)
                    null -> out += CompatFinding(m.file, "info", "${m.name} declares Minecraft '$r' which could not be evaluated", Certainty.UNKNOWN)
                    true -> {}
                }
            }
            m.javaRange?.let { r ->
                if (ModInspector.matchesVersion(r, javaMajor.toString()) == false)
                    out += CompatFinding(m.file, "error", "${m.name} requires Java $r", Certainty.LIKELY)
            }
            for (d in m.dependencies) {
                if (!d.required || d.modId in ModInspector.BUILTIN) continue
                if (!installed.provided.containsKey(d.modId)) {
                    out += CompatFinding(m.file, "error", "${m.name} needs missing dependency '${d.modId}' (${d.versionRange})", Certainty.LIKELY)
                } else {
                    val have = installed.provided[d.modId]
                    if (!have.isNullOrEmpty() && ModInspector.matchesVersion(d.versionRange, have) == false) {
                        out += CompatFinding(m.file, "error", "${m.name} needs '${d.modId}' ${d.versionRange} (installed: $have)", Certainty.LIKELY)
                    }
                }
            }
            val declaredBreaks = if (m.breakRanges.isNotEmpty()) m.breakRanges else m.breaks.associateWith { "*" }
            for ((id, range) in declaredBreaks) {
                if (!ModInspector.breaksInstalled(m.modId, id, range, installed)) continue
                val have = installed.provided[id]?.takeIf { it.isNotEmpty() }
                val suffix = when {
                    ModInspector.isUnboundedRange(range) -> ""
                    have != null -> " ($range; installed: $have)"
                    else -> " ($range)"
                }
                out += CompatFinding(m.file, "error", "${m.name} is incompatible with installed mod '$id'$suffix", Certainty.CERTAIN)
            }
            if (m.hasNativeCode) out += CompatFinding(m.file, "warning", "${m.name} contains desktop native code that may not load on Android", Certainty.LIKELY)
        }
        mods.groupBy { it.modId }.filter { it.key != null && it.value.size > 1 }.forEach { (id, l) ->
            out += CompatFinding(l.first().file, "error", "Duplicate mod '$id' (${l.size} files)", Certainty.CERTAIN)
        }
        return out
    }
}
