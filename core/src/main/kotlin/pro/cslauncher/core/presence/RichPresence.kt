package pro.cslauncher.core.presence

import kotlinx.serialization.Serializable
import pro.cslauncher.core.profile.LoaderType
import pro.cslauncher.core.profile.Profile

/**
 * Discord Rich Presence content, independent of how it is published.
 *
 * The launcher process shows [Scene.HOME] and [Scene.LAUNCHING]; the game process takes over with [Scene.LOADING] and
 * follows the game log with [GameLogTracker]. [PresenceComposer] turns the current state into the exact
 * [PresenceSpec] sent to Discord.
 */
@Serializable
data class PresenceInfo(
    val profileName: String,
    val minecraftVersion: String,
    /** "", "fabric", "quilt", "forge", "neoforge", "optifine" or "csengine" (a CS Engine profile). */
    val loader: String = "",
    /** Public https picture of the instance (a modpack's Modrinth icon). */
    val iconUrl: String? = null,
    /** Raw icon choice of the profile and its own picture file, for rendering the icon exactly as the launcher does. */
    val iconKey: String = "grass",
    val iconImage: String? = null,
    val profileId: String = "",
    /** In-game name of the account that plays (empty when unknown or hidden). */
    val playerName: String = "",
    /** Where the player's skin comes from: an https URL or an absolute file path (offline skins). */
    val playerSkin: String? = null,
) {
    val loaderLabel: String get() = loaderLabel(loader)

    companion object {
        fun of(p: Profile): PresenceInfo {
            val name0 = p.name.trim().ifEmpty { "Minecraft" }
            if (p.isCsEngine) return PresenceInfo(name0, pro.cslauncher.core.engine.CsEngineSpec.MINECRAFT_VERSION, pro.cslauncher.core.engine.CsEngineSpec.ICON_KEY,
                p.iconUrl?.takeIf { it.startsWith("https://") }, p.iconKey, p.iconImage, p.id)
            val optiFine = p.launchVersionId?.contains("-OptiFine_") == true
            val loader = when {
                optiFine -> "optifine"
                p.loader == null || p.loader.type == LoaderType.VANILLA -> ""
                else -> p.loader.type.name.lowercase()
            }
            val name = p.name.trim().ifEmpty { "Minecraft" }
            return PresenceInfo(name, p.versionId, loader, p.iconUrl?.takeIf { it.startsWith("https://") }, p.iconKey, p.iconImage, p.id)
        }

        fun loaderLabel(key: String): String = when (key) {
            "" -> ""
            "neoforge" -> "NeoForge"
            "optifine" -> "OptiFine"
            "csengine" -> "CS Engine"
            else -> key.replaceFirstChar(Char::uppercase)
        }
    }
}

enum class Scene { HOME, LAUNCHING, LOADING, MENU, SINGLEPLAYER, LAN_HOST, MULTIPLAYER }

/** Where the player is inside the game. [host]/[port] are set for [Scene.MULTIPLAYER]; [world] for singleplayer/LAN. */
data class Place(val scene: Scene, val world: String = "", val host: String = "", val port: Int = 0) {
    companion object { val LOADING = Place(Scene.LOADING) }
}

/**
 * Follows Minecraft's client log (any version since 1.13, any loader) to know whether the player is loading, in the
 * menus, in a singleplayer world, hosting a LAN world or on a server.
 *
 * "Stopping worker threads" is printed when the chunk renderer is torn down. That happens on leaving a world, but also
 * while joining a server, on server resource-pack reloads and on graphics changes. It only counts as "left the world"
 * when the last world switch was more than [WORKERS_GRACE_MS] ago; otherwise multiplayer presence would vanish right
 * after joining.
 */
class GameLogTracker(private val clock: () -> Long = System::currentTimeMillis) {
    @Volatile var place: Place = Place.LOADING; private set
    private var lastSwitchAt = 0L

    /** Feeds one log line (several lines separated by newlines are fine); returns the new place when it changed. */
    @Synchronized
    fun onLine(text: String): Place? {
        var changed: Place? = null
        for (raw in text.split('\n')) {
            val line = raw.trimEnd('\r').take(600)
            if (line.isNotEmpty()) handle(line)?.let { changed = it }
        }
        return changed
    }

    private fun handle(line: String): Place? {
        val cur = place
        val next: Place = CONNECTING.find(line)?.let { m ->
            Place(Scene.MULTIPLAYER, host = m.groupValues[1], port = m.groupValues[2].toIntOrNull() ?: 25565)
        } ?: PREPARING_LEVEL.find(line)?.let { m ->
            Place(Scene.SINGLEPLAYER, world = m.groupValues[1])
        } ?: when {
            LAN.containsMatchIn(line) -> if (cur.scene == Scene.LAN_HOST) return null else Place(Scene.LAN_HOST, world = cur.world)
            INTEGRATED.containsMatchIn(line) -> if (cur.scene == Scene.SINGLEPLAYER || cur.scene == Scene.LAN_HOST) return null else Place(Scene.SINGLEPLAYER)
            LEAVE_WORLD.containsMatchIn(line) -> if (cur.scene == Scene.LOADING || cur.scene == Scene.MENU) return null else Place(Scene.MENU)
            WORKERS_STOPPED.containsMatchIn(line) -> {
                if (cur.scene != Scene.MULTIPLAYER && cur.scene != Scene.SINGLEPLAYER && cur.scene != Scene.LAN_HOST) return null
                if (clock() - lastSwitchAt < WORKERS_GRACE_MS) return null
                Place(Scene.MENU)
            }
            MENU_READY.containsMatchIn(line) -> if (cur.scene != Scene.LOADING) return null else Place(Scene.MENU)
            else -> return null
        }
        if (next.scene != Scene.MENU) lastSwitchAt = clock()
        if (next == cur) return null
        place = next
        return next
    }

    companion object {
        const val WORKERS_GRACE_MS = 90_000L
        private val CONNECTING = Regex("""Connecting to ([^,\s]+), (\d{1,5})""")
        private val PREPARING_LEVEL = Regex("""Preparing level "(.+?)"""")
        private val LAN = Regex("""(?:Started serving on|Local game hosted on port|Published LAN server on port)\s+\d{2,5}""")
        private val MENU_READY = Regex("""Sound engine started|OpenAL initialized|Created: \d+x\d+(?:x\d+)? [a-z_:/]*atlas""")
        private val LEAVE_WORLD = Regex("""Stopping singleplayer server|Stopping server$|Disconnected from server|Lost connection|Connection reset|Internal Exception|Timed out|Server closed|Disconnected:""")
        private val WORKERS_STOPPED = Regex("""Stopping worker threads""")
        private val INTEGRATED = Regex("""Starting integrated minecraft server version""")
    }
}

data class PresenceButton(val label: String, val url: String)

/** Exactly what is sent to Discord. Images are public https URLs. */
data class PresenceSpec(
    val name: String,
    val details: String,
    val state: String,
    val largeImage: String,
    val largeText: String,
    val smallImage: String?,
    val smallText: String?,
    val startEpochSec: Long,
    /** What friends see after "Playing": [PresenceComposer.DISPLAY_NAME] or [PresenceComposer.DISPLAY_DETAILS]. */
    val statusDisplayType: Int,
    val largeUrl: String?,
    val buttons: List<PresenceButton>,
    /** Discord party: shows "(current of max)" after the state. Null id = no party. */
    val partyId: String? = null,
    val partySize: Int = 0,
    val partyMax: Int = 0,
    /** Discord_ActivityTypes: 0 = Playing, 2 = Listening. */
    val activityType: Int = PresenceComposer.ACTIVITY_PLAYING,
    val endEpochSec: Long = 0,
)

/** Everything the composer needs; all of it is cheap to gather. */
data class PresenceInput(
    val scene: Scene,
    val info: PresenceInfo?,
    val mods: Int = 0,
    val place: Place = Place(scene),
    /** Name the player gave the server in the multiplayer list (servers.dat), if saved. */
    val serverName: String? = null,
    /** Published https URL of the saved server's icon, once uploaded. */
    val serverIconUrl: String? = null,
    /** Published https URL of the profile icon as the launcher draws it, once uploaded. */
    val profileIconUrl: String? = null,
    val startEpochSec: Long = 0,
    /** Live status of the server from a Server List Ping (player count, MOTD, version). */
    val server: ServerPing.Status? = null,
    /** Published https URL of the player's head, once rendered and uploaded. */
    val playerHeadUrl: String? = null,
    /** The game is open but in the background (the player switched apps). */
    val away: Boolean = false,
    /** Settings → Discord → show the server address of public servers. */
    val showServerAddress: Boolean = true,
)

object PresenceComposer {
    const val APP_NAME = "CS Launcher X"
    const val ASSETS_BASE_URL = "https://raw.githubusercontent.com/JoooaoooDVD/cslauncher-assets/main/"
    const val LOGO_URL = ASSETS_BASE_URL + "cs_launcher_logo.png"
    const val DISCORD_INVITE_URL = "https://discord.gg/GRR4BUx5kw"
    const val YOUTUBE_URL = "https://youtube.com/@craft-studio-official?si=oQ1Yr8QIreeiQ4IU"
    val BUTTONS = listOf(PresenceButton("Join our Discord", DISCORD_INVITE_URL), PresenceButton("YouTube channel", YOUTUBE_URL))

    /** Discord_ActivityTypes: 0 = Playing, 2 = Listening. */
    const val ACTIVITY_PLAYING = 0
    const val ACTIVITY_LISTENING = 2

    /** Discord_StatusDisplayTypes: 0 = application name, 1 = state, 2 = details. */
    const val DISPLAY_NAME = 0
    const val DISPLAY_DETAILS = 2

    fun loaderIconUrl(loader: String): String = ASSETS_BASE_URL + (if (loader.isEmpty() || loader == "csengine") "grass_block" else loader) + ".png"

    /** Cuts a line so it fits the Discord mobile card without wrapping. */
    fun fit(text: String, max: Int = 32): String {
        val t = text.trim()
        return if (t.length <= max) t else t.take(max - 1).trim() + "…"
    }

    /** Discord accepts at most 128 characters per field. */
    private fun clamp(text: String): String = if (text.length <= 120) text else text.take(119) + "…"

    private fun plural(n: Int, one: String, many: String) = "$n " + if (n == 1) one else many

    /**
     * Addresses that must not be shown to others: localhost, LAN names (`.local`, `.lan`, `.home`, `.internal`, names
     * without a dot) and bare IP addresses (typically a friend's home server; showing it would publish their IP).
     */
    fun isPrivateAddress(host: String): Boolean {
        val h = host.trim().lowercase().removePrefix("[").removeSuffix("]").trimEnd('.')
        if (h.isEmpty() || h == "localhost" || h.startsWith("127.") || h == "0.0.0.0") return true
        if (h.endsWith(".local") || h.endsWith(".lan") || h.endsWith(".home") || h.endsWith(".internal")) return true
        if (!h.contains('.') && !h.contains(':')) return true
        if (Regex("""\d{1,3}(\.\d{1,3}){3}""").matches(h)) return true
        return h.contains(':')
    }

    fun compose(input: PresenceInput): PresenceSpec {
        val info = input.info
        val profile = info?.profileName?.trim()?.ifEmpty { null } ?: "Minecraft"
        val version = info?.minecraftVersion.orEmpty()
        val loader = info?.loader.orEmpty()
        val loaderLabel = PresenceInfo.loaderLabel(loader)
        val mods = if (loader.isEmpty() || loader == "optifine") 0 else input.mods
        val loaderIcon = loaderIconUrl(loader)
        val profileIcon = input.profileIconUrl ?: info?.iconUrl ?: loaderIcon

        val stack = buildList {
            if (version.isNotEmpty()) add("Minecraft $version")
            if (loaderLabel.isNotEmpty()) add(loaderLabel)
            if (mods > 0) add(plural(mods, "mod", "mods"))
        }.joinToString(" · ").ifEmpty { "Minecraft" }
        val shortStack = fit(buildList {
            if (version.isNotEmpty()) add(version)
            if (loaderLabel.isNotEmpty()) add(loaderLabel)
            if (mods > 0) add(plural(mods, "mod", "mods"))
        }.joinToString(" · ").ifEmpty { "Minecraft" })
        val loaderText = (loaderLabel.ifEmpty { "Minecraft" } + if (version.isEmpty()) "" else " $version")
        val full = "$profile · $stack"

        val p = input.place
        val details: String; var state: String; val largeImage: String; val largeText: String
        var smallImage: String? = LOGO_URL; var smallText: String? = APP_NAME
        var display = DISPLAY_DETAILS; var largeUrl: String? = null
        var partyId: String? = null; var partySize = 0; var partyMax = 0
        val player = info?.playerName?.trim().orEmpty()
        val head = input.playerHeadUrl?.takeIf { player.isNotEmpty() }
        // In the game the small picture is the player's own head (skin face) when it is known, otherwise the loader art.
        fun playerBadge(fallbackImage: String, fallbackText: String) {
            if (head != null) { smallImage = head; smallText = "Playing as $player · $loaderText" }
            else { smallImage = fallbackImage; smallText = if (player.isNotEmpty()) "Playing as $player · $fallbackText" else fallbackText }
        }
        when (input.scene) {
            Scene.HOME -> {
                details = "Home screen"
                state = if (info != null) "Profile: " + fit(profile, 26) else "Picking a profile"
                largeImage = LOGO_URL; largeText = "$APP_NAME · Minecraft Java on Android"
                smallImage = null; smallText = null
                display = DISPLAY_NAME; largeUrl = YOUTUBE_URL
            }
            Scene.LAUNCHING -> { details = fit("Launching $profile"); state = shortStack; largeImage = profileIcon; largeText = full }
            Scene.LOADING -> { details = fit(profile); state = "Loading…"; largeImage = profileIcon; largeText = full }
            Scene.MENU -> {
                details = fit(profile); state = "Main menu"; largeImage = profileIcon; largeText = full
                if (head != null) playerBadge(LOGO_URL, APP_NAME)
            }
            Scene.SINGLEPLAYER -> {
                details = fit(profile); state = if (p.world.isEmpty()) "Singleplayer world" else fit("World: ${p.world}")
                largeImage = profileIcon; largeText = full; playerBadge(loaderIcon, loaderText)
            }
            Scene.LAN_HOST -> {
                details = fit(profile); state = if (p.world.isEmpty()) "Hosting a LAN world" else fit("LAN world: ${p.world}")
                largeImage = profileIcon; largeText = full; playerBadge(loaderIcon, loaderText)
            }
            Scene.MULTIPLAYER -> {
                val private = isPrivateAddress(p.host)
                val shownHost = if (private || !input.showServerAddress) null else p.host
                val serverName = input.serverName?.trim()?.ifEmpty { null } ?: shownHost ?: if (private) "Private server" else "A server"
                val status = input.server
                details = fit(serverName); state = fit("Multiplayer · $profile")
                val online = status?.online; val max = status?.max
                if (online != null && max != null && max > 0 && online >= 0) {
                    // The party id is a hash, never the address; Discord shows "(online of max)" next to the state.
                    partyId = "srv-" + Integer.toHexString((p.host.lowercase() + ":" + p.port).hashCode()); partySize = online.coerceAtMost(max).coerceAtLeast(1); partyMax = max
                }
                val hover = buildList {
                    add(serverName); shownHost?.takeIf { it != serverName }?.let { add(it) }
                    if (online != null) add(if (max != null && max > 0) "$online/$max online" else "$online online")
                    status?.motd?.takeIf { !private }?.let { add(it) }
                }.joinToString(" · ")
                val icon = input.serverIconUrl
                if (icon != null) {
                    largeImage = icon; largeText = hover
                    if (head != null) playerBadge(profileIcon, full) else { smallImage = profileIcon; smallText = full }
                } else {
                    largeImage = profileIcon; largeText = if (online != null || status?.motd != null) hover else full
                    playerBadge(loaderIcon, loaderText)
                }
            }
        }
        if (input.away && input.scene in setOf(Scene.MENU, Scene.SINGLEPLAYER, Scene.LAN_HOST, Scene.MULTIPLAYER)) state = fit("Away · $state")
        return PresenceSpec(APP_NAME, clamp(details), clamp(state), largeImage, clamp(if (largeText.startsWith(APP_NAME)) largeText else "$APP_NAME · $largeText"), smallImage, smallText?.let(::clamp),
            input.startEpochSec, display, largeUrl, BUTTONS, partyId, partySize, partyMax)
    }
}
