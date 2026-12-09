package pro.cslauncher.core.friends

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.builtins.nullable
import pro.cslauncher.core.account.SecretStore
import pro.cslauncher.core.util.CsJson
import pro.cslauncher.core.util.FsUtil
import java.nio.file.Files
import java.nio.file.Path

/**
 * Everything CS Friends keeps on the device, as small JSON files in `<config>/friends/` so the launcher process and
 * the `:game` process see the same state (each read goes to the file). Only the session token is secret — it lives in
 * the [SecretStore]; the password is never stored.
 */
class FriendsStore(val dir: Path, private val secrets: SecretStore) {
    companion object {
        const val TOKEN_KEY = "csfriends.token"
        const val PENDING_JOIN_TTL_MS = 3 * 60_000L
        /** Presence written by the game process; older than this = the game is gone (crash without cleanup). */
        const val PRESENCE_STALE_MS = 45_000L
    }

    private fun f(name: String) = dir.resolve(name)
    private fun <T> read(name: String, ser: KSerializer<T>, def: T): T = try {
        val p = f(name); if (Files.isRegularFile(p)) CsJson.decodeFromString(ser, FsUtil.readText(p)) else def
    } catch (_: Exception) { def }
    private fun <T> write(name: String, ser: KSerializer<T>, v: T) {
        Files.createDirectories(dir); FsUtil.writeAtomic(f(name), CsJson.encodeToString(ser, v))
    }
    private fun delete(name: String) { runCatching { Files.deleteIfExists(f(name)) } }

    // ---- account ----
    fun token(): String? = secrets.get(TOKEN_KEY)?.takeIf { it.length >= 16 }
    val signedIn: Boolean get() = token() != null
    fun profile(): CsProfile = read("account.json", CsProfile.serializer(), CsProfile())
    fun storeSession(token: String, p: CsProfile) { secrets.put(TOKEN_KEY, token); write("account.json", CsProfile.serializer(), p) }
    /** `me` from cs_sync: refreshes name / code / id, keeping what the server left out. */
    fun updateMe(me: CsProfile) {
        val cur = profile()
        val next = cur.copy(id = me.id.ifEmpty { cur.id }, name = me.name.ifEmpty { cur.name }, code = me.code.ifEmpty { cur.code },
            username = me.username.ifEmpty { cur.username })
        if (next != cur) write("account.json", CsProfile.serializer(), next)
    }
    fun signOut() { secrets.remove(TOKEN_KEY); delete("account.json"); delete("inbox.json") }

    // ---- inbox ----
    fun inbox(): InboxState = read("inbox.json", InboxState.serializer(), InboxState())
    fun saveInbox(s: InboxState) = write("inbox.json", InboxState.serializer(), s)

    // ---- pinned friends (their messages ring) / known hosts (joinable again without an invite) ----
    private val strings = ListSerializer(String.serializer())
    fun pinned(): Set<String> = read("pinned.json", strings, emptyList()).toSet()
    fun setPinned(id: String, on: Boolean) { val s = pinned().toMutableSet(); if (if (on) s.add(id) else s.remove(id)) write("pinned.json", strings, s.toList()) }
    fun knownHosts(): Set<String> = read("known_hosts.json", strings, emptyList()).toSet()
    fun rememberHost(id: String?) { if (id.isNullOrEmpty()) return; val s = knownHosts().toMutableSet(); if (s.add(id)) write("known_hosts.json", strings, s.toList()) }
    fun forgetHost(id: String) { val s = knownHosts().toMutableSet(); if (s.remove(id)) write("known_hosts.json", strings, s.toList()) }

    // ---- pending join (Join World → the next launch) ----
    @Serializable data class PendingJoin(val address: String, val at: Long, val version: String? = null, val hostId: String? = null)
    fun setPendingJoin(j: PendingJoin) = write("join.json", PendingJoin.serializer(), j)
    /** The pending join while it is fresh (not consumed). */
    fun pendingJoin(now: Long = System.currentTimeMillis()): PendingJoin? =
        read("join.json", PendingJoin.serializer().nullable, null)?.takeIf { now - it.at in 0..PENDING_JOIN_TTL_MS && it.address.isNotBlank() }
    /** Takes the pending join for the launch happening now (always clears the file). */
    fun consumePendingJoin(now: Long = System.currentTimeMillis()): PendingJoin? { val j = pendingJoin(now); delete("join.json"); return j }

    // ---- presence shared between processes ----
    /** What the game process is publishing (hosting address…); the launcher process sends the same while it is fresh. */
    @Serializable data class Presence(val status: String = "online", val address: String? = null, val world: String? = null,
                                       val engine: String? = null, val version: String? = null, val heartbeat: Long = 0)
    fun writePresence(p: Presence) = write("presence.json", Presence.serializer(), p)
    fun clearPresence() = delete("presence.json")
    fun presence(now: Long = System.currentTimeMillis()): Presence? =
        read("presence.json", Presence.serializer().nullable, null)?.takeIf { now - it.heartbeat in 0..PRESENCE_STALE_MS }

    // ---- world hosting settings ----
    fun hostSettings(): HostSettings = read("hosting.json", HostSettings.serializer(), HostSettings()).sanitized()
    fun saveHostSettings(h: HostSettings) = write("hosting.json", HostSettings.serializer(), h.sanitized())
    fun updateHostSettings(block: (HostSettings) -> HostSettings): HostSettings = block(hostSettings()).sanitized().also { saveHostSettings(it) }
}

