package pro.cslauncher.core.content

import kotlinx.serialization.json.*
import pro.cslauncher.core.download.DownloadManager
import pro.cslauncher.core.download.DownloadTask
import pro.cslauncher.core.download.TaskState
import pro.cslauncher.core.net.HttpTransport
import pro.cslauncher.core.util.*
import java.io.BufferedInputStream
import java.io.IOException
import java.net.URLEncoder
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/** Where an installed file comes from: its Modrinth or CurseForge project and the exact version of that file. */
data class RemoteFile(
    val source: String, val projectId: String, val versionId: String, val versionName: String,
    /** ISO-8601 publish date of this file (comparable as text). */
    val published: String?,
    /** Required dependencies of this version (project ids on the same site). */
    val requiredDependencies: List<String> = emptyList(),
)

/** A newer file for an installed mod. */
data class ModUpdate(val file: Path, val name: String, val currentVersion: String, val remote: RemoteFile, val latest: CatalogFile, val latestPublished: String?)

data class UpdateCheckResult(
    val updates: List<ModUpdate>,
    /** Files that were checked and are the newest compatible version. */
    val upToDate: Int,
    /** Files neither Modrinth nor CurseForge knows (added by hand, or from elsewhere). */
    val unknown: List<Path>,
)

/**
 * CurseForge's file fingerprint: 32-bit MurmurHash2 (seed 1) of the file with the bytes 9, 10, 13 and 32 left out.
 * Streams the file twice (length, then hash), so large jars are never held in memory.
 */
object CurseFingerprint {
    private fun ws(b: Int) = b == 9 || b == 10 || b == 13 || b == 32

    fun of(path: Path): Long {
        var len = 0L
        BufferedInputStream(Files.newInputStream(path), 1 shl 16).use { ins -> while (true) { val b = ins.read(); if (b < 0) break; if (!ws(b)) len++ } }
        val m = 0x5bd1e995; val r = 24
        var h = 1 xor len.toInt()
        var k = 0; var shift = 0
        BufferedInputStream(Files.newInputStream(path), 1 shl 16).use { ins ->
            while (true) {
                val b = ins.read(); if (b < 0) break
                if (ws(b)) continue
                k = k or (b shl shift); shift += 8
                if (shift == 32) {
                    k *= m; k = k xor (k ushr r); k *= m
                    h *= m; h = h xor k
                    k = 0; shift = 0
                }
            }
        }
        if (shift > 0) { h = h xor k; h *= m }
        h = h xor (h ushr 13); h *= m; h = h xor (h ushr 15)
        return h.toLong() and 0xffffffffL
    }

    fun of(bytes: ByteArray): Long {
        val tmp = Files.createTempFile("cs-fp", ".bin")
        try { Files.write(tmp, bytes); return of(tmp) } finally { Files.deleteIfExists(tmp) }
    }
}

/**
 * Looks installed mods up on Modrinth (by SHA-1, one request for all files) and CurseForge (by fingerprint) and finds
 * their newest file for a Minecraft version + loader. Modrinth lists versions newest first; on CurseForge the newest
 * file date wins. Release files are preferred over beta/alpha when one exists.
 */
class ModSources(private val http: HttpTransport, private val curseForgeKey: String?) {
    private val mr = "https://api.modrinth.com/v2"
    private val cf = "https://api.curseforge.com/v1"
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
    private fun cfHeaders() = mapOf("x-api-key" to curseForgeKey!!, "Accept" to "application/json")
    private val cfLoaderIds = mapOf("forge" to 1, "fabric" to 4, "quilt" to 5, "neoforge" to 6)

    /** Loader ids a profile accepts on the sites: Quilt runs Fabric mods, NeoForge 1.20.1 runs Forge mods. */
    fun loaderIds(loader: LoaderTypeId, mcVersion: String): List<String> = when (loader) {
        LoaderTypeId.FABRIC -> listOf("fabric")
        LoaderTypeId.QUILT -> listOf("quilt", "fabric")
        LoaderTypeId.FORGE -> listOf("forge")
        LoaderTypeId.NEOFORGE -> if (mcVersion == "1.20.1") listOf("neoforge", "forge") else listOf("neoforge")
    }

    /** Identifies files; files neither site knows are absent from the result. Network errors of one site don't stop the other. */
    fun identify(files: List<Path>): Map<Path, RemoteFile> {
        val out = LinkedHashMap<Path, RemoteFile>()
        val sha = files.associateWith { runCatching { Hashing.sha1(it).lowercase() }.getOrNull() }
        runCatching {
            val hashes = sha.values.filterNotNull().distinct()
            if (hashes.isNotEmpty()) {
                val body = buildJsonObject { putJsonArray("hashes") { hashes.forEach { add(it) } }; put("algorithm", "sha1") }.toString()
                val (code, text) = http.postText("$mr/version_files", body, "application/json")
                if (code == 200) {
                    val o = parseJsonObject(text, "Modrinth version files")
                    sha.forEach { (f, h) -> (o[h ?: return@forEach] as? JsonObject)?.let { v -> modrinthRemote(v)?.let { out[f] = it } } }
                }
            }
        }.onFailure { CsLog.w("ModSources", "Modrinth lookup failed: ${it.message}") }
        val rest = files.filter { it !in out }
        if (rest.isNotEmpty() && !curseForgeKey.isNullOrBlank()) runCatching {
            val fps = rest.associateWith { runCatching { CurseFingerprint.of(it) }.getOrNull() }
            val body = buildJsonObject { putJsonArray("fingerprints") { fps.values.filterNotNull().distinct().forEach { add(it) } } }.toString()
            val (code, text) = http.postText("$cf/fingerprints/432", body, "application/json", cfHeaders())
            if (code == 200) {
                val matches = parseJsonObject(text, "CurseForge fingerprints").obj("data")?.arr("exactMatches").orEmpty()
                for (mEl in matches) {
                    val mo = mEl as? JsonObject ?: continue
                    val file = mo.obj("file") ?: continue
                    val fp = file.long("fileFingerprint") ?: continue
                    val modId = mo.long("id") ?: file.long("modId") ?: continue
                    val local = fps.entries.firstOrNull { it.value == fp }?.key ?: continue
                    out[local] = RemoteFile("curseforge", modId.toString(), file.long("id").toString(), file.str("displayName") ?: "", file.str("fileDate"),
                        file.arr("dependencies")?.mapNotNull { d -> (d as? JsonObject)?.takeIf { it.int("relationType") == 3 }?.long("modId")?.toString() } ?: emptyList())
                }
            }
        }.onFailure { CsLog.w("ModSources", "CurseForge lookup failed: ${it.message}") }
        return out
    }

    private fun modrinthRemote(v: JsonObject): RemoteFile? {
        val pid = v.str("project_id") ?: return null
        return RemoteFile("modrinth", pid, v.str("id") ?: return null, v.str("version_number") ?: "", v.str("date_published"),
            v.arr("dependencies")?.mapNotNull { d -> (d as? JsonObject)?.takeIf { it.str("dependency_type") == "required" }?.str("project_id") } ?: emptyList())
    }

    private fun modrinthFile(v: JsonObject, projectId: String): Pair<CatalogFile, String?>? {
        val f = v.arr("files")?.map { it.jsonObject }?.let { fs -> fs.firstOrNull { it.bool("primary") == true } ?: fs.firstOrNull() } ?: return null
        val url = f.str("url")?.takeIf { it.startsWith("https://") } ?: return null
        return CatalogFile("modrinth", projectId, v.str("version_number") ?: "", f.str("filename") ?: "mod.jar", url, f.obj("hashes")?.str("sha1"), f.obj("hashes")?.str("sha512"), f.long("size"),
            v.arr("game_versions")?.map { it.jsonPrimitive.content } ?: emptyList(), v.arr("loaders")?.map { it.jsonPrimitive.content } ?: emptyList(),
            v.arr("dependencies")?.mapNotNull { d -> d.jsonObject.takeIf { it.str("dependency_type") == "required" }?.str("project_id") } ?: emptyList()) to v.str("date_published")
    }

    /** Newest file of a project for this Minecraft version and loaders, or null when it has none. */
    fun latest(source: String, projectId: String, mcVersion: String, loaders: List<String>): Pair<CatalogFile, String?>? = when (source) {
        "modrinth" -> {
            require(Regex("^[A-Za-z0-9_-]{1,64}$").matches(projectId)) { "Invalid project id" }
            val q = "loaders=${enc(JsonArray(loaders.map { JsonPrimitive(it) }).toString())}&game_versions=${enc("[\"$mcVersion\"]")}"
            val arr = CsJson.parseToJsonElement(http.getText("$mr/project/$projectId/version?$q")).jsonArray.mapNotNull { it as? JsonObject }
            val pick = arr.firstOrNull { it.str("version_type") == "release" } ?: arr.firstOrNull()
            pick?.let { modrinthFile(it, projectId) }
        }
        "curseforge" -> {
            require(projectId.all { it.isDigit() }) { "Invalid project id" }
            if (curseForgeKey.isNullOrBlank()) null else {
                val all = loaders.mapNotNull { cfLoaderIds[it] }.ifEmpty { listOf(null) }.flatMap { lid ->
                    val q = "gameVersion=${enc(mcVersion)}" + (lid?.let { "&modLoaderType=$it" } ?: "") + "&pageSize=50"
                    parseJsonObject(http.getText("$cf/mods/$projectId/files?$q", cfHeaders()), "CurseForge files").arr("data").orEmpty().mapNotNull { it as? JsonObject }
                }.filter { it.str("downloadUrl") != null && it.bool("isAvailable") != false }
                val pick = (all.filter { it.int("releaseType") == 1 }.ifEmpty { all }).maxByOrNull { it.str("fileDate") ?: "" }
                pick?.let { x ->
                    CatalogFile("curseforge", projectId, x.str("displayName") ?: "", x.str("fileName") ?: "mod.jar", x.str("downloadUrl")!!,
                        x.arr("hashes")?.firstOrNull { it.jsonObject.int("algo") == 1 }?.jsonObject?.str("value"), null, x.long("fileLength"),
                        x.arr("gameVersions")?.map { it.jsonPrimitive.content } ?: emptyList(), emptyList(),
                        x.arr("dependencies")?.mapNotNull { d -> d.jsonObject.takeIf { it.int("relationType") == 3 }?.long("modId")?.toString() } ?: emptyList()) to x.str("fileDate")
                }
            }
        }
        else -> null
    }

    /** A Modrinth project id for a mod id: Modrinth slugs usually equal the mod id (e.g. "fabric-api", "cloth-config"). */
    fun modrinthProjectForModId(modId: String): String? {
        if (!Regex("^[A-Za-z0-9_-]{1,64}$").matches(modId)) return null
        val candidates = listOf(modId, modId.replace('_', '-'))
        for (c in candidates.distinct()) {
            val id = runCatching { parseJsonObject(http.getText("$mr/project/${enc(c)}"), "Modrinth project") }.getOrNull()
                ?.takeIf { it.str("project_type") == "mod" }?.str("id")
            if (id != null) return id
        }
        return null
    }

    /**
     * Checks every mod file for a newer version for [mcVersion] + [loaders]. A file only counts as outdated when a
     * newer file (by publish date) exists, so a mod made for another version is not reported as an "update".
     */
    fun checkUpdates(mods: List<ModInfo>, mcVersion: String, loaders: List<String>): UpdateCheckResult {
        val known = identify(mods.map { it.file })
        val updates = mutableListOf<ModUpdate>(); var upToDate = 0
        // One request per project, at most 6 at a time (Modrinth allows 300/min): 100 mods take a few seconds, not a minute.
        val pool = java.util.concurrent.Executors.newFixedThreadPool(6)
        val latestOf = try {
            known.values.distinctBy { it.source + it.projectId }.map { r -> r to pool.submit<Pair<CatalogFile, String?>?> { runCatching { latest(r.source, r.projectId, mcVersion, loaders) }.getOrNull() } }
                .associate { (r, f) -> (r.source + r.projectId) to runCatching { f.get(60, java.util.concurrent.TimeUnit.SECONDS) }.getOrNull() }
        } finally { pool.shutdownNow() }
        for (m in mods) {
            val r = known[m.file] ?: continue
            val latest = latestOf[r.source + r.projectId]
            if (latest == null) { upToDate++; continue }
            val (file, published) = latest
            val sameFile = file.fileName.equals(m.file.fileName.toString().removeSuffix(".disabled"), ignoreCase = true) ||
                (file.sha1 != null && runCatching { Hashing.sha1(m.file).equals(file.sha1, true) }.getOrDefault(false))
            val newer = published != null && (r.published == null || published > r.published)
            if (!sameFile && newer) updates += ModUpdate(m.file, m.name, m.version ?: r.versionName, r, file, published) else upToDate++
        }
        return UpdateCheckResult(updates.sortedBy { it.name.lowercase() }, upToDate, mods.map { it.file }.filter { it !in known })
    }
}

/** Loaders that can run mods (vanilla has no mods). */
enum class LoaderTypeId { FABRIC, QUILT, FORGE, NEOFORGE;
    companion object {
        fun of(t: pro.cslauncher.core.profile.LoaderType?): LoaderTypeId? = when (t) {
            pro.cslauncher.core.profile.LoaderType.FABRIC -> FABRIC; pro.cslauncher.core.profile.LoaderType.QUILT -> QUILT
            pro.cslauncher.core.profile.LoaderType.FORGE -> FORGE; pro.cslauncher.core.profile.LoaderType.NEOFORGE -> NEOFORGE
            else -> null
        }
    }
}

/**
 * Swaps a mod file for another version: download (checksum verified) next to it, then the old file goes to the
 * launcher trash (restorable), never deleted. A turned-off mod stays turned off.
 */
class ModReplacer(private val downloads: DownloadManager, private val trash: Path) {
    suspend fun replace(gameDir: Path, oldPath: Path?, file: CatalogFile, title: String): Path {
        val dir = gameDir.resolve("mods")
        // The mod may have been turned on/off since it was looked up (name gained/lost ".disabled").
        val old = oldPath?.let { o -> if (Files.exists(o)) o else o.fileName.toString().let { n ->
            o.resolveSibling(if (n.endsWith(".disabled")) n.removeSuffix(".disabled") else "$n.disabled") }.takeIf { Files.exists(it) } ?: o }
        Files.createDirectories(dir)
        val disabled = old?.fileName?.toString()?.endsWith(".disabled") == true
        val name = FsUtil.safeFileName(file.fileName).let { if (it.endsWith(".jar")) it else "$it.jar" }
        val target = dir.resolve(if (disabled) "$name.disabled" else name)
        val tmp = dir.resolve(".$name.cs-part")
        Files.deleteIfExists(tmp)
        val r = downloads.downloadOne(DownloadTask(file.url, tmp, Integrity(sha1 = file.sha1, sha512 = file.sha512, size = file.size), label = name))
        if (r.state != TaskState.DONE && r.state != TaskState.SKIPPED) { Files.deleteIfExists(tmp); throw IOException(r.error ?: "Download of $name failed") }
        Files.createDirectories(trash)
        if (old != null && Files.exists(old)) Files.move(old, trash.resolve("${System.currentTimeMillis()}-${old.fileName}"))
        if (Files.exists(target)) Files.move(target, trash.resolve("${System.currentTimeMillis()}-r-${target.fileName}"))
        Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE)
        runCatching { ContentIndex(gameDir).record(listOf(IndexedContent(file.source, file.projectId, title, name, ProjectKind.MOD.name, file.versionName))) }
        return target
    }
}
