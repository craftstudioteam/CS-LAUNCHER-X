package pro.cslauncher.core.friends

import kotlinx.serialization.Serializable
import java.util.Locale

/** Valid DNS labels supported by the CS Relay; names are not authenticated or reserved. */
object RelaySubdomain {
    private val LABEL = Regex("[a-z0-9](?:[a-z0-9-]{0,22}[a-z0-9])?")
    private val RESERVED = setOf("relay", "www", "api", "panel", "admin")
    fun valid(label: String): Boolean = label.length <= 24 && LABEL.matches(label) && "--" !in label && label !in RESERVED
    fun fromUsername(username: String?): String {
        val normalized = username.orEmpty().lowercase(Locale.ROOT)
            .replace(Regex("[^a-z0-9]+"), "-").trim('-').take(24).trimEnd('-')
        return normalized.takeIf(::valid) ?: "player"
    }
}

/** LAN discovery is not consent; a live port and an open user-initiated chooser are required. */
object ManualHosting {
    fun canConfirm(lanPort: Int, chooserOpen: Boolean, label: String): Boolean =
        lanPort in 1..65535 && chooserOpen && RelaySubdomain.valid(label)
}

/** Avoid waiting on negatively cached SRV records when a relay uses a non-default port. */
object CsRelayAddress {
    fun withPort(address: String, port: Int): String =
        if (address.contains(':') || port == 25565) address else "$address:$port"
}

/**
 * World hosting settings for Java worlds shared through e4mc — same choices and limits as CS Launcher Plus:
 * who may join (decided at the relay from the guest's login name, before a byte reaches the game), the player
 * limit (the CS host agent lifts the game's own LAN limit of 8 at game start), the server icon and the relay.
 */
@Serializable
data class HostSettings(
    val access: Int = ACCESS_ANYONE,
    /** Players the world takes, host included: 2..512, or [NO_LIMIT]. */
    val maxPlayers: Int = JAVA_DEFAULT_MAX,
    val icon: Int = ICON_CS,
    /** `host:port` of a chosen relay; empty = the broker's least loaded one. */
    val relay: String = "",
    /** Names that completed a login to one of this player's worlds ("invited only" lets them back in). */
    val knownPlayers: List<String> = emptyList(),
    /** Sharing LAN worlds through e4mc at all (the in-game switch). */
    val sharing: Boolean = true,
    /** Which relay the world tunnels through: [PRIORITY_CS_RELAY] (default) or [PRIORITY_E4MC] as the fallback. */
    val relayPriority: Int = PRIORITY_CS_RELAY,
    /** One click: the CS Relay is tried first; e4mc carries the world when it is unreachable. */
    val fallback: Boolean = true,
    /** Custom MOTD: what friends' server lists show as the world's description ("" = the game's own line). */
    val motd: String = "",
) {
    companion object {
        /** Longest custom MOTD text (status pings carry a bounded JSON line). */
        const val MOTD_MAX = 120
        const val ACCESS_ANYONE = 0; const val ACCESS_FRIENDS = 1; const val ACCESS_INVITED = 2
        const val JAVA_DEFAULT_MAX = 8
        const val JAVA_MAX_PLAYERS = 512
        /** CS Launcher X world-host ceiling, including the host. Stored legacy values are preserved. */
        const val X_MAX_PLAYERS = 12
        val X_STEPS = intArrayOf(2, 3, 4, 5, 6, 8, 10, 12)
        const val NO_LIMIT = 0
        const val JAVA_PROPERTY = "cs.host.maxPlayers"
        const val ICON_CS = 0; const val ICON_PROFILE = 1; const val ICON_CUSTOM = 2
        const val CUSTOM_ICON = "cs-server-icon-custom.png"
        /** CS Relay — the Craft Studio relay network; a primary relay that also serves as the fallback. */
        const val PRIORITY_CS_RELAY = 0
        /** e4mc — the standard fallback relay (the broker's own or a self-entered one). */
        const val PRIORITY_E4MC = 1
        /** The Craft Studio relay, `host:port`, where hosts publish their world for guests. */
        const val CS_RELAY_ADDR = "relay.cscloud.cyou:19100"
        val STEPS = intArrayOf(2, 3, 4, 5, 6, 8, 10, 12, 16, 20, 24, 32, 40, 48, 64, 80, 100, 128, 160, 192, 200, NO_LIMIT)
        const val REFUSE_FRIENDS = "This world is open to the host's CS friends only."
        const val REFUSE_INVITED = "This world is open to invited players only."

        fun accessLabel(a: Int) = when (a) { ACCESS_FRIENDS -> "CS friends only"; ACCESS_INVITED -> "Invited players only"; else -> "Anyone with the address" }
        fun iconLabel(i: Int) = when (i) { ICON_PROFILE -> "Profile icon"; ICON_CUSTOM -> "Custom ($CUSTOM_ICON)"; else -> "CS Launcher X" }
        fun relayPriorityLabel(p: Int) = if (p == PRIORITY_E4MC) "e4mc" else "CS Relay"

        /** Null when the text is empty or not `host:port` (port 1..65535); else the value for the native side. */
        fun relayOrNull(raw: String): String? {
            val r = raw.trim(); val i = r.lastIndexOf(':')
            if (i <= 0 || i == r.length - 1) return null
            val port = r.substring(i + 1).toIntOrNull() ?: return null
            return if (port in 1..65535) r else null
        }
    }

    fun sanitized() = copy(
        access = if (access in 0..2) access else ACCESS_ANYONE,
        maxPlayers = if (maxPlayers == NO_LIMIT) NO_LIMIT else maxPlayers.coerceIn(2, JAVA_MAX_PLAYERS),
        icon = if (icon in 0..2) icon else ICON_CS,
        relay = relay.trim(),
        relayPriority = if (relayPriority in 0..1) relayPriority else PRIORITY_CS_RELAY,
        knownPlayers = knownPlayers.map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
        motd = motd.trim().replace('\n', ' ').take(MOTD_MAX),
    )

    /** What the game is told at start: the limit, or the ceiling for "no limit". */
    val javaMaxPlayers: Int get() = if (maxPlayers == NO_LIMIT) JAVA_MAX_PLAYERS else maxPlayers
    val xMaxPlayers: Int get() = if (maxPlayers == NO_LIMIT) X_MAX_PLAYERS else maxPlayers.coerceIn(2, X_MAX_PLAYERS)
    val xGuestLimit: Int get() = xMaxPlayers - 1
    fun xStepMaxPlayers(direction: Int): Int {
        val current = xMaxPlayers
        val index = X_STEPS.indexOfFirst { it >= current }.let { if (it < 0) X_STEPS.lastIndex else it }
        return X_STEPS[(index + direction.coerceIn(-1, 1)).coerceIn(0, X_STEPS.lastIndex)]
    }
    val maxPlayersLabel: String get() = if (maxPlayers == NO_LIMIT) "No limit" else maxPlayers.toString()
    val relayOrNull: String? get() = relayOrNull(relay)

    /**
     * The relay string handed to the tunnel: CS Relay when it is the primary (the default), else the configured
     * e4mc relay — or null for e4mc's automatic broker.
     */
    fun effectiveRelay(): String? = when (relayPriority) { PRIORITY_E4MC -> relayOrNull; else -> CS_RELAY_ADDR }

    /** The next stop up (+1) or down (-1) from the current limit. */
    fun stepMaxPlayers(direction: Int): Int {
        var i = STEPS.size - 1
        if (maxPlayers != NO_LIMIT) {
            i = STEPS.size - 2
            for (k in 0 until STEPS.size - 1) if (STEPS[k] >= maxPlayers) { i = k; break }
        }
        return STEPS[(i + direction).coerceIn(0, STEPS.size - 1)]
    }

    fun noteJoined(name: String) = if (name.isBlank() || name.trim() in knownPlayers) this else copy(knownPlayers = knownPlayers + name.trim())
    fun forget(name: String) = copy(knownPlayers = knownPlayers - name)

    /** The names the relay admits; null = anyone. */
    fun allowedNames(friendNames: Collection<String>, invited: Collection<String>): List<String>? = when (access) {
        ACCESS_FRIENDS -> friendNames.filter { it.isNotEmpty() }
        ACCESS_INVITED -> (invited + knownPlayers).distinct()
        else -> null
    }
    fun refusal(): String = when (access) { ACCESS_FRIENDS -> REFUSE_FRIENDS; ACCESS_INVITED -> REFUSE_INVITED; else -> "" }
    /** Guests the relay takes: the limit minus the host; 0 = no limit. */
    val guestLimit: Int get() = if (maxPlayers == NO_LIMIT) 0 else (maxPlayers - 1).coerceAtLeast(1)
}

/** Reads the game log for "world opened to LAN" / "stopped" (vanilla lines + the CS host agent's own on 26.x). */
object HostLog {
    private val PORT = Regex("(?:Local game hosted on port|Started serving on|Published LAN server on port|open to LAN\\. The port number is|\\[cs-host\\] published=true port=)\\s*(\\d{2,5})")
    private val LEVEL = Regex("Preparing level \"(.+?)\"")

    sealed class Event {
        data class Published(val port: Int) : Event()
        data class World(val name: String) : Event()
        object Stopped : Event()
    }

    fun parse(line: String): Event? {
        PORT.find(line)?.let { m -> m.groupValues[1].toIntOrNull()?.takeIf { it in 1..65535 }?.let { return Event.Published(it) } }
        LEVEL.find(line)?.let { return Event.World(it.groupValues[1]) }
        if (line.contains("Stopping server") || line.contains("Stopping singleplayer server") || line.contains("[cs-host] Stopping server publish")) return Event.Stopped
        return null
    }
}

/** The client arguments for "Join World": Quick Play (1.20+ / 23w14a+) or the older --server/--port pair. */
object JoinArgs {
    fun gameArgs(address: String, versionId: String?): List<String> {
        val a = address.trim()
        if (supportsQuickPlay(versionId)) return listOf("--quickPlayMultiplayer", a)
        var host = a; var port = 25565
        val c = a.lastIndexOf(':')
        if (c > 0 && a.indexOf(':') == c) a.substring(c + 1).toIntOrNull()?.let { port = it; host = a.substring(0, c) }
        return listOf("--server", host, "--port", port.toString())
    }

    fun supportsQuickPlay(versionId: String?): Boolean {
        val v = versionId?.trim() ?: return true
        Regex("^1\\.(\\d+)").find(v)?.let { return it.groupValues[1].toInt() >= 20 }
        Regex("^(\\d\\d)w(\\d\\d)").find(v)?.let { val y = it.groupValues[1].toInt(); val w = it.groupValues[2].toInt(); return y > 23 || (y == 23 && w >= 14) }
        Regex("1\\.(\\d+)").find(v)?.let { return it.groupValues[1].toInt() >= 20 }
        return true
    }
}
