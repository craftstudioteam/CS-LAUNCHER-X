package pro.cslauncher.core.shortcuts

import java.net.URLDecoder
import java.net.URLEncoder

/**
 * One request as it arrives from the outside world: a long-press shortcut, a tile, a widget button, a notification
 * button, a broadcast from Tasker or a link tapped in Discord or WhatsApp. [parse] is the only place that reads an
 * untrusted string, so everything that reaches the launcher has passed the same checks.
 */
data class ShortcutRequest(
    val id: ShortcutId,
    /** Instance id, when the action is about one instance. */
    val profileId: String? = null,
    /** Download address (modpack file) or a skin/cape URL. */
    val url: String? = null,
    /** Modrinth project slug. */
    val slug: String? = null,
    /** File to import, as a `file://` or `content://` grant the sender may hand over. */
    val file: String? = null,
    /** CS Friends join code / address. */
    val code: String? = null,
    /** For a toggle: run it only if it would change something (a script's "set off" must not turn it on). */
    val on: Boolean? = null,
    /** Where the request came from, for the log line and for the "external" rules. */
    val source: String = "app",
) {
    fun describe(): String = buildString {
        append(id.api)
        profileId?.let { append(" profile=").append(it) }
        url?.let { append(" url=").append(it) }
        slug?.let { append(" slug=").append(it) }
        code?.let { append(" code=").append(it) }
        on?.let { append(if (it) " on" else " off") }
    }
}

/**
 * `cslauncher://<action>[/<argument>][?key=value…]` and the matching `https://cslauncher.pro/<action>…` app links.
 *
 * Shapes accepted on purpose (all of them appear in real apps that link out):
 *   cslauncher://quick_play                       cslauncher://play/<profileId>
 *   cslauncher://fix_and_launch                   cslauncher://stop_game
 *   cslauncher://install/mrpack?url=https://…     cslauncher://install/mod?slug=fabric-api
 *   cslauncher://import/world?file=content://…     cslauncher://join?code=AB12CD
 *   cslauncher://speedrun/start?profile=<id>       cslauncher://open/worlds
 * Anything else is refused, so a stray link can never be read as a launch request.
 */
object ShortcutLinks {
    const val SCHEME = "cslauncher"
    const val HOST = "cslauncher.pro"

    private val SAFE_ARG = Regex("[A-Za-z0-9._-]{1,80}")
    private val SAFE_HTTPS = Regex("https://[^\\s\"'<>\\[\\]\\\\^`{|}]{1,600}")
    private val SAFE_SLUG = Regex("[A-Za-z0-9_-]{1,64}")
    private val SAFE_CODE = Regex("[A-Za-z0-9:._/-]{1,120}")

    /** An id-safe piece of text (instance ids are UUIDs; anything odd is dropped rather than sanitised). */
    fun safeToken(s: String?): String? = s?.trim()?.takeIf { SAFE_ARG.matches(it) }
    fun safeUrl(s: String?): String? = s?.trim()?.takeIf { SAFE_HTTPS.matches(it) }
    fun safeSlug(s: String?): String? = s?.trim()?.takeIf { SAFE_SLUG.matches(it) }
    fun safeCode(s: String?): String? = s?.trim()?.takeIf { SAFE_CODE.matches(it) }
    fun safeImport(s: String?): String? = s?.trim()?.takeIf {
        (it.startsWith("content://") || it.startsWith("file://")) && it.length <= 800 && !it.contains("..")
    }

    /** The canonical link for an action, used for QR codes and for "copy link". */
    fun uri(req: ShortcutRequest): String {
        val sb = StringBuilder("$SCHEME://${req.id.api}")
        req.profileId?.let { sb.append('/').append(enc(it)) }
        val q = ArrayList<String>()
        req.url?.let { q += "url=" + enc(it) }
        req.slug?.let { q += "slug=" + enc(it) }
        req.file?.let { q += "file=" + enc(it) }
        req.code?.let { q += "code=" + enc(it) }
        req.on?.let { q += "on=" + if (it) "1" else "0" }
        if (q.isNotEmpty()) sb.append('?').append(q.joinToString("&"))
        return sb.toString()
    }

    /** The https form of the same link (works in a browser; needs the app-link association to open the app). */
    fun webUri(req: ShortcutRequest): String = uri(req).removePrefix("$SCHEME://").let { "https://$HOST/$it" }

    fun parse(raw: String?): ShortcutRequest? {
        val s = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val rest = when {
            s.startsWith("$SCHEME://") -> s.removePrefix("$SCHEME://")
            s.startsWith("http://$HOST/") || s.startsWith("https://$HOST/") -> s.substringAfter("$HOST/").trimStart('/')
            else -> return null
        }
        val head = rest.substringBefore('#').substringBefore('?')
        val query = parseQuery(rest.substringAfter('?', "").substringBefore('#'))
        val parts = head.trimEnd('/').split('/').map { it.lowercase() }.filter { it.isNotEmpty() }
        val first = parts.firstOrNull() ?: return null
        val direct = ShortcutId.fromApi(first)
        val api = when {
            direct != null -> first                       // cslauncher://<action> and cslauncher://<action>/<instance>
            parts.size == 1 -> alias(first)
            parts.size >= 2 && parts[0] == "install" && parts[1] == "mrpack" -> ShortcutId.INSTALL_MODPACK.api
            parts.size >= 2 && parts[0] == "install" && parts[1] == "mod" -> ShortcutId.INSTALL_MOD.api
            parts.size >= 2 && parts[0] == "import" -> ShortcutId.IMPORT_WORLD.api
            parts.size >= 2 && parts[0] == "speedrun" -> ShortcutId.SPEEDRUN_START.api
            parts.size >= 2 && parts[0] == "play" -> ShortcutId.PLAY_PROFILE.api
            parts.size >= 2 && parts[0] == "open" -> OPEN_ALIAS[parts[1]]
            else -> null
        } ?: return null
        val id = ShortcutId.fromApi(api) ?: return null
        // `cslauncher://play/<id>` and `cslauncher://play_profile/<id>` both name the instance in the path; anything
        // else takes it from ?profile= - the canonical form uri() writes for every other action.
        val pathArg = if (parts.size >= 2 && (direct != null || parts[0] == "play")) parts[1] else null
        return ShortcutRequest(
            id = id,
            profileId = safeToken(query["profile"]) ?: safeToken(query["instance"]) ?: safeToken(pathArg),
            url = safeUrl(query["url"]),
            slug = safeSlug(query["slug"]) ?: safeSlug(query["project"]),
            file = safeImport(query["file"]),
            code = safeCode(query["code"]) ?: safeCode(query["address"]),
            // ?on=1 / ?on=0 is the only way a link can say "set this", instead of "flip it".
            on = query["on"]?.lowercase()?.let { if (it in setOf("1", "true", "on", "yes")) true else if (it in setOf("0", "false", "off", "no")) false else null },
        )
    }

    /** The friendly page names accepted as `cslauncher://open/<page>` - a link a person can remember and type. */
    private val OPEN_ALIAS = mapOf(
        "worlds" to ShortcutId.OPEN_WORLDS.api, "mods" to ShortcutId.OPEN_MOD_BROWSER.api,
        "mod-browser" to ShortcutId.OPEN_MOD_BROWSER.api, "modbrowser" to ShortcutId.OPEN_MOD_BROWSER.api,
        "installed" to ShortcutId.OPEN_MODS_INSTALLED.api, "settings" to ShortcutId.OPEN_SETTINGS.api,
        "shortcuts" to ShortcutId.OPEN_SHORTCUTS.api, "skins" to ShortcutId.OPEN_SKINS.api,
        "screenshots" to ShortcutId.OPEN_SCREENSHOTS.api, "gallery" to ShortcutId.OPEN_GALLERY.api,
        "clips" to ShortcutId.OPEN_GALLERY.api, "downloads" to ShortcutId.OPEN_DOWNLOADS.api,
        "logs" to ShortcutId.OPEN_LOGS.api, "log" to ShortcutId.OPEN_LOGS.api,
        "accounts" to ShortcutId.OPEN_ACCOUNTS.api, "account" to ShortcutId.OPEN_ACCOUNTS.api,
        "friends" to ShortcutId.OPEN_FRIENDS.api, "controls" to ShortcutId.OPEN_CONTROLS.api,
        "about" to ShortcutId.OPEN_ABOUT.api, "menu" to ShortcutId.CLOSE_MENU.api,
        "fps" to ShortcutId.TOGGLE_CURSOR_HUD.api, "perf" to ShortcutId.OPEN_PERF_DASHBOARD.api,
        "performance" to ShortcutId.OPEN_PERF_DASHBOARD.api, "instances" to ShortcutId.NEW_PROFILE.api,
    )

    /** Old and handier spellings people will type or paste. */
    private fun alias(part: String): String = when (part) {
        "play" -> ShortcutId.QUICK_PLAY.api
        "worlds" -> ShortcutId.OPEN_WORLDS.api
        "mods" -> ShortcutId.OPEN_MOD_BROWSER.api
        "settings" -> ShortcutId.OPEN_SETTINGS.api
        "skins" -> ShortcutId.OPEN_SKINS.api
        "friends" -> ShortcutId.OPEN_FRIENDS.api
        "join" -> ShortcutId.JOIN_WORLD.api
        "record" -> ShortcutId.TOGGLE_RECORD.api
        "boost" -> ShortcutId.TOGGLE_BOOST.api
        "mouse" -> ShortcutId.TOGGLE_MOUSE.api
        "new" -> ShortcutId.NEW_PROFILE.api
        "fix" -> ShortcutId.FIX_AND_LAUNCH.api
        else -> part
    }

    private fun parseQuery(q: String): Map<String, String> =
        if (q.isBlank()) emptyMap() else q.split('&').mapNotNull { p ->
            val k = p.substringBefore('=', ""); val v = p.substringAfter('=', "")
            if (k.isEmpty()) null else dec(k) to dec(v)
        }.toMap()

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")
    private fun dec(s: String): String = runCatching { URLDecoder.decode(s, "UTF-8") }.getOrDefault(s)
}
