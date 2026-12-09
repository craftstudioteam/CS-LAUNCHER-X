package pro.cslauncher.core.friends

import kotlinx.serialization.Serializable

/** One line of the bell inbox (persisted, newest first). */
@Serializable
data class FriendNote(
    val kind: Kind, val key: String, val title: String, val body: String,
    val fromId: String? = null, val address: String? = null, val engine: String? = null, val world: String? = null, val version: String? = null,
    val at: Long = 0, val read: Boolean = false,
) {
    enum class Kind { INVITE, REQUEST, MESSAGE, INFO, /** A friend whose world the player joined before is hosting again. */ HOSTING }
    val joinable: Boolean get() = (kind == Kind.INVITE || kind == Kind.HOSTING) && !address.isNullOrEmpty()
}

@Serializable
data class InboxState(val seen: List<String> = emptyList(), val notes: List<FriendNote> = emptyList()) {
    val unread: Int get() = notes.count { !it.read }
    fun unreadFrom(friendId: String) = notes.count { it.kind == FriendNote.Kind.MESSAGE && !it.read && it.fromId == friendId }
}

/**
 * Turns successive `cs_sync` snapshots into inbox notes exactly like CS Launcher Plus: a note per new invite, incoming
 * request and message from a friend, plus "hosting again" for hosts whose world the player joined before (joinable
 * without a new invite). Invites/requests/hosting notes leave the inbox when they are no longer live on the server.
 */
object FriendsInbox {
    const val MAX_NOTES = 80
    const val MAX_SEEN = 400

    data class Result(val state: InboxState, val added: List<FriendNote>, val changed: Boolean)

    fun apply(state: InboxState, before: FriendsSnapshot, now: FriendsSnapshot, myId: String, knownHosts: Set<String>, clock: Long = System.currentTimeMillis()): Result {
        val seen = LinkedHashSet(state.seen)
        val added = ArrayList<FriendNote>()
        for (f in now.friends) {
            if (!f.hosting || f.id !in knownHosts) continue
            val was = before.friend(f.id)
            if (was != null && was.address == f.address) continue
            val key = "host:${f.id}:${f.address}"
            if (seen.add(key)) added += FriendNote(FriendNote.Kind.HOSTING, key, f.name,
                if (f.world.isNullOrEmpty()) "is hosting a world you played in before — you can join without an invite"
                else "is hosting \"${f.world}\" again — you can join without an invite",
                f.id, f.address, f.engine, f.world, f.version, clock)
        }
        for (v in now.invites) {
            val key = "inv:${v.id}"
            if (seen.add(key)) added += FriendNote(FriendNote.Kind.INVITE, key, v.from,
                if (v.world.isNullOrEmpty()) "invited you to play" else "invited you to \"${v.world}\"", v.fromId, v.address, v.engine, v.world, v.version, v.at)
        }
        for (q in now.requests) {
            if (!q.incoming) continue
            val key = "req:${q.id}"
            if (seen.add(key)) added += FriendNote(FriendNote.Kind.REQUEST, key, q.name, "sent you a friend request", q.id, at = q.at)
        }
        for (m in now.messages) {
            if (m.mine(myId) || m.isInvite) continue
            val key = "msg:${m.id}"
            if (seen.add(key)) added += FriendNote(FriendNote.Kind.MESSAGE, key, now.friend(m.from)?.name ?: "Friend",
                if (m.hasText) m.body else if (m.image != null) "sent a photo" else "", m.from, at = m.at)
        }
        val live = HashSet<String>()
        now.invites.forEach { live += "inv:${it.id}" }
        now.requests.filter { it.incoming }.forEach { live += "req:${it.id}" }
        now.friends.filter { it.hosting }.forEach { live += "host:${it.id}:${it.address}" }
        val transient = setOf(FriendNote.Kind.INVITE, FriendNote.Kind.REQUEST, FriendNote.Kind.HOSTING)
        val kept = state.notes.filterNot { it.kind in transient && it.key !in live }
        val notes = (added.reversed() + kept).take(MAX_NOTES)
        val changed = added.isNotEmpty() || kept.size != state.notes.size
        return Result(InboxState(seen.toList().takeLast(MAX_SEEN), notes), added, changed)
    }

    fun markAllRead(s: InboxState) = s.copy(notes = s.notes.map { it.copy(read = true) })
    fun markRead(s: InboxState, key: String) = s.copy(notes = s.notes.map { if (it.key == key) it.copy(read = true) else it })
    fun markConversationRead(s: InboxState, friendId: String) =
        s.copy(notes = s.notes.map { if (it.kind == FriendNote.Kind.MESSAGE && it.fromId == friendId) it.copy(read = true) else it })
    fun dismiss(s: InboxState, key: String) = s.copy(notes = s.notes.filterNot { it.key == key })

    /** Message history: merges new messages (by id), keeps the newest [max]; returns history + the highest numeric id. */
    fun mergeHistory(history: List<ChatMessage>, incoming: List<ChatMessage>, since: Long, max: Int = 600): Pair<List<ChatMessage>, Long> {
        val ids = history.mapTo(HashSet()) { it.id }
        val out = ArrayList(history)
        var hi = since
        for (m in incoming) {
            if (ids.add(m.id)) out += m
            m.id.toLongOrNull()?.let { if (it > hi) hi = it }
        }
        return out.takeLast(max) to hi
    }

    fun conversation(history: List<ChatMessage>, friendId: String) = history.filter { it.from == friendId || it.to == friendId }.sortedBy { it.at }
}
