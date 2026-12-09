package pro.cslauncher.core.content

import kotlinx.serialization.json.*
import pro.cslauncher.core.net.HttpTransport
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.zip.ZipFile

/** One OptiFine release as listed by optifine.net (or its mirror). */
data class OptiFineBuild(
    val minecraftVersion: String,
    /** e.g. "HD_U_J9" or "HD_U_K2_pre5". */
    val edition: String,
    val fileName: String,
    val preview: Boolean,
    val forge: String? = null,
    val date: String? = null,
) {
    /** "HD U J9" / "HD U K2 pre5". */
    val title get() = edition.replace('_', ' ')
    /** BMCLAPI path parts: everything but the last token is the "type", the last token the "patch". */
    val mirrorType get() = edition.substringBeforeLast('_')
    val mirrorPatch get() = edition.substringAfterLast('_')

    companion object {
        private val FILE = Regex("^(preview_)?OptiFine_([0-9][0-9A-Za-z.\\-]*)_(HD_[A-Za-z0-9_]+)\\.jar$")
        fun fromFileName(file: String, forge: String? = null, date: String? = null): OptiFineBuild? {
            val m = FILE.matchEntire(file) ?: return null
            return OptiFineBuild(m.groupValues[2], m.groupValues[3], file, m.groupValues[1].isNotEmpty(), forge, date)
        }
    }
}

/**
 * Lists and downloads OptiFine inside the launcher, without a browser.
 *
 * Official route (preferred): the version list comes from `optifine.net/downloads`; for a file, the mirror page
 * `optifine.net/adloadx?f=<file>` contains the one-time `downloadx?f=<file>&x=<key>` link, which serves the jar.
 * Fallback: the BMCLAPI mirror (`bmclapi2.bangbang93.com/optifine/...`) used by many launchers, when optifine.net is
 * unreachable or changes its page. Every download is checked to be a real OptiFine installer before it is used.
 * OptiFine itself is never redistributed by us; it is fetched from these sources on the user's request.
 */
class OptiFineDownloads(private val http: HttpTransport) {
    enum class Source { OPTIFINE_NET, BMCLAPI }
    data class Downloaded(val file: Path, val source: Source)

    /** Official list first, mirror list second. */
    fun listBuilds(): List<OptiFineBuild> {
        val official = runCatching { parseDownloadsPage(http.getText(DOWNLOADS, BROWSER)) }.getOrNull()
        if (!official.isNullOrEmpty()) return official
        val mirror = runCatching { parseMirrorList(http.getText("$BMCL/optifine/versionList")) }
        return mirror.getOrElse { throw IOException("Cannot load the OptiFine version list (optifine.net and the mirror are unreachable)", it) }
    }

    /** The one-time download link from the official mirror page, or null if the page has none. */
    fun resolveOfficialLink(fileName: String): String? {
        val page = http.getText("$OPTIFINE/adloadx?f=$fileName", BROWSER)
        return parseAdloadPage(page, fileName)
    }

    /**
     * Downloads [build] into [destDir] (official first, then the mirror) and verifies it with [verify]
     * (normally the OptiFine installer's inspector). Partial or invalid files are deleted.
     */
    fun download(build: OptiFineBuild, destDir: Path, onProgress: (Long, Long) -> Unit = { _, _ -> }, verify: (Path) -> Unit = ::checkOptiFineJar): Downloaded {
        Files.createDirectories(destDir)
        val target = destDir.resolve(build.fileName)
        val errors = ArrayList<String>()
        val attempts = listOf<Pair<Source, () -> String?>>(
            Source.OPTIFINE_NET to { resolveOfficialLink(build.fileName) },
            Source.BMCLAPI to { "$BMCL/optifine/${build.minecraftVersion}/${build.mirrorType}/${build.mirrorPatch}" },
        )
        for ((source, link) in attempts) {
            val tmp = destDir.resolve(build.fileName + ".part")
            try {
                val url = link() ?: throw IOException("no download link on the page")
                fetch(url, tmp, onProgress)
                verify(tmp)
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING)
                return Downloaded(target, source)
            } catch (e: Exception) {
                Files.deleteIfExists(tmp)
                errors += "${if (source == Source.OPTIFINE_NET) "optifine.net" else "mirror"}: ${e.message ?: e.javaClass.simpleName}"
            }
        }
        throw IOException("Could not download ${build.fileName} (${errors.joinToString("; ")})")
    }

    private fun fetch(url: String, dest: Path, onProgress: (Long, Long) -> Unit) {
        http.open(url, BROWSER).use { r ->
            if (r.code !in 200..299) throw IOException("HTTP ${r.code}")
            val type = r.header("Content-Type").orEmpty()
            if (type.contains("text/html")) throw IOException("got a web page instead of the jar")
            val total = r.contentLength
            if (total > MAX_BYTES) throw IOException("file too large")
            Files.newOutputStream(dest).use { out ->
                val buf = ByteArray(64 * 1024); var done = 0L; var lastReport = 0L
                while (true) {
                    val n = r.body.read(buf); if (n < 0) break
                    out.write(buf, 0, n); done += n
                    if (done > MAX_BYTES) throw IOException("file too large")
                    if (done - lastReport > 128 * 1024) { onProgress(done, total); lastReport = done }
                }
                onProgress(done, if (total > 0) total else done)
            }
        }
    }

    companion object {
        const val OPTIFINE = "https://optifine.net"
        const val DOWNLOADS = "$OPTIFINE/downloads"
        const val BMCL = "https://bmclapi2.bangbang93.com"
        private const val MAX_BYTES = 64L * 1024 * 1024
        /** optifine.net serves a simplified page to unknown clients; a browser-like agent gets the normal one. */
        private val BROWSER = mapOf("User-Agent" to "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Mobile Safari/537.36")

        private val SECTION = Regex("<h2>\\s*Minecraft\\s+([^<]+?)\\s*</h2>")
        private val ROW = Regex("<tr class=['\"]downloadLine[^'\"]*['\"]>(.*?)</tr>", RegexOption.DOT_MATCHES_ALL)
        private val MIRROR_FILE = Regex("adloadx\\?f=([A-Za-z0-9_.\\-]+\\.jar)")
        private val FORGE = Regex("colForge['\"]>([^<]*)<")
        private val DATE = Regex("colDate['\"]>([^<]*)<")
        private val DOWNLOADX = Regex("downloadx\\?f=([A-Za-z0-9_.\\-]+)&(?:amp;)?x=([0-9A-Za-z]+)")

        /** Parses optifine.net/downloads: newest Minecraft version first, newest build first within a version. */
        fun parseDownloadsPage(html: String): List<OptiFineBuild> {
            val heads = SECTION.findAll(html).toList()
            val out = ArrayList<OptiFineBuild>()
            heads.forEachIndexed { i, h ->
                val end = if (i + 1 < heads.size) heads[i + 1].range.first else html.length
                val section = html.substring(h.range.last + 1, end)
                for (row in ROW.findAll(section)) {
                    val body = row.groupValues[1]
                    val file = MIRROR_FILE.find(body)?.groupValues?.get(1) ?: continue
                    val forge = FORGE.find(body)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() && !it.endsWith("N/A") }
                    val date = DATE.find(body)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }
                    OptiFineBuild.fromFileName(file, forge, date)?.let { b -> if (out.none { it.fileName == b.fileName }) out += b }
                }
            }
            return out
        }

        fun parseAdloadPage(html: String, fileName: String): String? =
            DOWNLOADX.findAll(html).firstOrNull { it.groupValues[1] == fileName }?.let { "$OPTIFINE/downloadx?f=${it.groupValues[1]}&x=${it.groupValues[2]}" }

        /** BMCLAPI `versionList`: `[{"mcversion","type","patch","filename","forge"}]` (oldest first) → newest first. */
        fun parseMirrorList(json: String): List<OptiFineBuild> {
            val arr = Json.parseToJsonElement(json).jsonArray
            return arr.mapNotNull { e ->
                val o = e as? JsonObject ?: return@mapNotNull null
                val file = o["filename"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                val forge = o["forge"]?.jsonPrimitive?.contentOrNull?.takeIf { !it.endsWith("N/A") }
                OptiFineBuild.fromFileName(file, forge)
            }.reversed().distinctBy { it.fileName }
        }

        /** Light check used when no full inspector is supplied: a zip that contains OptiFine's Config class. */
        fun checkOptiFineJar(p: Path) {
            ZipFile(p.toFile()).use { z ->
                val ok = z.getEntry("net/optifine/Config.class") != null || z.getEntry("Config.class") != null || z.getEntry("notch/net/optifine/Config.class") != null ||
                    z.entries().asSequence().any { it.name.endsWith("optifine/Config.class") }
                if (!ok) throw IOException("downloaded file is not an OptiFine installer")
            }
        }
    }
}
