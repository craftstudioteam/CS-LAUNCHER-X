package pro.cslauncher.app.friends

import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import pro.cslauncher.app.Services
import pro.cslauncher.core.friends.*
import pro.cslauncher.core.util.CsLog

/**
 * CS Friends for one process (launcher or `:game`): polls `cs_sync` while something needs it (a page is open, the
 * process keeps a slow background poll for notifications, or a world is being hosted), keeps the chat history and
 * the bell inbox, and runs the account / friend / invite / chat calls. Same intervals and inbox rules as
 * CS Launcher Plus: 3 s with a chat open, 8 s with a page open, 20 s in the background or after an error.
 *
 * Both processes publish the same presence: the game process writes what it hosts to a shared file with a heartbeat,
 * and the launcher process sends that instead of a plain "online" while it is fresh, so a launcher poll never clears
 * the address friends are joining.
 */
object FriendsClient {
    const val POLL_FAST = 3_000L
    const val POLL_NORMAL = 8_000L
    const val POLL_SLOW = 20_000L
    private const val TAG = "Friends"

    data class State(
        val signedIn: Boolean = false,
        val profile: CsProfile = CsProfile(),
        val snapshot: FriendsSnapshot = FriendsSnapshot(),
        val inbox: InboxState = InboxState(),
        /** Last sync error (shown as "offline — last known state"), null when the last sync worked. */
        val error: String? = null,
        /** At least one sync finished since the account was loaded. */
        val loaded: Boolean = false,
        val declinedInvites: Set<String> = emptySet(),
        val pinned: Set<String> = emptySet(),
        val hosting: Boolean = false,
    ) {
        val openInvites: List<WorldInvite> get() = snapshot.invites.filter { it.id !in declinedInvites }
        fun conversation(friendId: String) = FriendsInbox.conversation(snapshot.messages, friendId)
    }

    private val store get() = Services.friendsStore
    private val api get() = Services.friendsApi
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()
    private val _notes = MutableSharedFlow<FriendNote>(extraBufferCapacity = 16)
    /** New inbox notes as they arrive (banners, notifications). */
    val notes: SharedFlow<FriendNote> = _notes.asSharedFlow()

    private val wake = Channel<Unit>(Channel.CONFLATED)
    private var loop: Job? = null
    @Volatile private var watchers = 0
    @Volatile private var background = false
    /** Friend whose chat is open (fast poll; their messages do not ring). */
    @Volatile var openChat: String? = null; private set
    private var since = 0L
    private var history: List<ChatMessage> = emptyList()
    private var lastSnapshot = FriendsSnapshot()
    private val lock = Any()

    // presence of this process (the game process sets it while hosting)
    @Volatile private var hostAddress: String? = null
    @Volatile private var hostWorld: String? = null
    @Volatile private var hostEngine: String? = null
    @Volatile private var hostVersion: String? = null

    @Volatile private var loadedOnce = false
    private fun load() {
        if (loadedOnce) return
        loadedOnce = true
        _state.update { it.copy(signedIn = store.signedIn, profile = store.profile(), inbox = store.inbox(), pinned = store.pinned()) }
    }

    // ---------------------------------------------------------------- watchers

    /** A page / panel became visible: poll at the normal rate. Pair with [detach]. */
    fun attach() { load(); synchronized(lock) { watchers++ }; ensureRunning(); refreshNow() }
    fun detach() { synchronized(lock) { watchers = (watchers - 1).coerceAtLeast(0) } }

    /** Keeps a slow poll alive while nothing is open so invites / pinned friends' messages become notifications. */
    fun setBackground(on: Boolean) { load(); background = on; if (on) ensureRunning() }

    fun setChatOpen(friendId: String?) {
        openChat = friendId
        if (friendId != null) { markConversationRead(friendId); refreshNow() }
    }

    fun refreshNow() { wake.trySend(Unit) }

    private fun wanted() = store.signedIn && (watchers > 0 || background || hostAddress != null)

    private fun ensureRunning() {
        synchronized(lock) {
            if (loop?.isActive == true || !store.signedIn) return
            loop = scope.launch {
                while (isActive && wanted()) {
                    val ok = tick()
                    val delayMs = if (!ok) POLL_SLOW else if (openChat != null) POLL_FAST else if (watchers > 0) POLL_NORMAL else POLL_SLOW
                    withTimeoutOrNull(delayMs) { wake.receive() }
                }
            }
        }
    }

    // ---------------------------------------------------------------- sync

    private fun presenceArgs(token: String): kotlinx.serialization.json.JsonObject {
        val now = System.currentTimeMillis()
        val own = hostAddress
        val shared = if (own == null) store.presence(now) else null
        val status: String; val address: String?; val world: String?; val engine: String?; val version: String?
        if (own != null) { status = "hosting"; address = own; world = hostWorld; engine = hostEngine; version = hostVersion }
        else if (shared?.address != null) { status = shared.status; address = shared.address; world = shared.world; engine = shared.engine; version = shared.version }
        else { status = "online"; address = null; world = null; engine = null; version = null }
        return rpcArgs("p_token" to token, "p_status" to status, "p_address" to address, "p_world" to world,
            "p_engine" to (engine ?: "launcher"), "p_since" to since, "p_version" to version)
    }

    /** One cs_sync; true when it worked. */
    private fun tick(): Boolean {
        val token = store.token() ?: return false
        hostAddress?.let { store.writePresence(FriendsStore.Presence("hosting", it, hostWorld, hostEngine, hostVersion, System.currentTimeMillis())) }
        val snap = try {
            FriendsParser.sync(api.call("cs_sync", presenceArgs(token)))
        } catch (e: Exception) {
            val msg = e.message ?: "Offline"
            if (e is FriendsApi.ApiException && (e.code == 401 || msg.contains("token", ignoreCase = true) && msg.contains("invalid", ignoreCase = true))) {
                CsLog.w(TAG, "session rejected by the server: $msg")
            }
            _state.update { it.copy(error = msg) }
            return false
        }
        apply(snap)
        return true
    }

    private fun apply(s: FriendsSnapshot) {
        s.me?.let { store.updateMe(it) }
        val profile = store.profile()
        val merged: FriendsSnapshot
        val added: List<FriendNote>
        synchronized(lock) {
            val (h, hi) = FriendsInbox.mergeHistory(history, s.messages, since)
            history = h; since = hi
            merged = s.copy(messages = h)
            // Fresh from the file: the other process may have seen (and notified) some of these already.
            val r = FriendsInbox.apply(store.inbox(), lastSnapshot, merged, profile.id, store.knownHosts())
            var inbox = r.state
            openChat?.let { inbox = FriendsInbox.markConversationRead(inbox, it) }
            if (r.changed || inbox != r.state) store.saveInbox(inbox)
            added = r.added
            lastSnapshot = merged
            _state.update { it.copy(signedIn = true, profile = profile, snapshot = merged, inbox = inbox, error = null, loaded = true, pinned = store.pinned(), hosting = hostAddress != null) }
        }
        FriendHeads.invalidateMissing()
        for (n in added) {
            _notes.tryEmit(n)
            FriendsNotifier.onNote(n)
        }
    }

    // ---------------------------------------------------------------- presence (game process)

    /** A world is live at [address] (e4mc): friends see "hosting" and can join. */
    fun setHosting(address: String, world: String?, engine: String, version: String?) {
        hostAddress = address; hostWorld = world; hostEngine = engine; hostVersion = version
        store.writePresence(FriendsStore.Presence("hosting", address, world, engine, version, System.currentTimeMillis()))
        _state.update { it.copy(hosting = true) }
        ensureRunning(); refreshNow()
    }

    fun clearHosting() {
        val was = hostAddress != null
        hostAddress = null; hostWorld = null; hostEngine = null; hostVersion = null
        store.clearPresence()
        _state.update { it.copy(hosting = false) }
        if (was) { ensureRunning(); refreshNow() }
    }

    /** Process exit: one synchronous sync that clears the address (at most ~3 s). */
    fun clearHostingBlocking() {
        if (hostAddress == null) return
        hostAddress = null; hostWorld = null; hostEngine = null; hostVersion = null
        store.clearPresence()
        val token = store.token() ?: return
        val t = Thread({ runCatching { api.call("cs_sync", presenceArgs(token)) } }, "cs-friends-exit")
        t.start(); runCatching { t.join(3_000) }
    }

    // ---------------------------------------------------------------- calls (suspend; null = OK, else the message)

    private suspend fun rpc(fn: String, vararg args: Pair<String, Any?>): String? = withContext(Dispatchers.IO) {
        val token = store.token() ?: return@withContext "Sign in to your CS account first"
        try { api.call(fn, rpcArgs("p_token" to token, *args)); refreshNow(); null }
        catch (e: Exception) { e.message ?: "Network error" }
    }

    suspend fun addFriend(code: String) = rpc("cs_add_friend", "p_code" to code.trim().uppercase())
    suspend fun respond(otherId: String, accept: Boolean) = rpc("cs_respond", "p_other" to otherId, "p_accept" to accept)
    suspend fun removeFriend(otherId: String) = rpc("cs_remove_friend", "p_other" to otherId)
    /** Invites one friend, or everyone when [toId] is null (offline friends get it when they open their launcher). */
    suspend fun invite(toId: String?, address: String, world: String?, engine: String, version: String? = hostVersion) =
        rpc("cs_invite", "p_to" to toId, "p_address" to address, "p_world" to world, "p_engine" to engine, "p_version" to version)
    suspend fun send(toId: String, text: String, replyToId: String? = null, imageUrl: String? = null) =
        rpc("cs_send", "p_to" to toId, "p_text" to text, "p_reply_to" to replyToId?.toLongOrNull(), "p_image" to imageUrl)

    /** Declines an invite on this device: it leaves the list and the inbox; the sender is not told (same as CSL2). */
    fun declineInvite(id: String) {
        dismiss("inv:$id")
        _state.update { it.copy(declinedInvites = it.declinedInvites + id) }
    }

    /** Sign in (or register when [register]); null on success. */
    suspend fun account(register: Boolean, username: String, password: String, display: String?): String? = withContext(Dispatchers.IO) {
        try {
            val u = username.trim()
            val r = if (register) api.call("cs_account_register", rpcArgs("p_username" to u, "p_password" to password, "p_display" to (display?.trim()?.ifEmpty { null } ?: u)))
                    else api.call("cs_account_login", rpcArgs("p_username" to u, "p_password" to password))
            val (token, profile) = FriendsParser.session(r) ?: return@withContext "Unexpected reply from the account service"
            store.storeSession(token, profile)
            onAccountChanged()
            null
        } catch (e: Exception) { e.message ?: "Network error" }
    }

    suspend fun changePassword(old: String, new: String): String? = withContext(Dispatchers.IO) {
        val token = store.token() ?: return@withContext "Not signed in"
        try { api.call("cs_account_password", rpcArgs("p_token" to token, "p_old" to old, "p_new" to new)); null } catch (e: Exception) { e.message ?: "Network error" }
    }

    fun signOut() {
        val token = store.token()
        if (token != null) scope.launch {
            // Best effort: tell friends we're offline before the token is dropped
            runCatching { api.call("cs_sync", rpcArgs("p_token" to token, "p_status" to "offline", "p_address" to null, "p_world" to null, "p_engine" to "launcher", "p_since" to 0)) }
        }
        store.signOut()
        onAccountChanged()
    }

    private fun onAccountChanged() {
        synchronized(lock) {
            since = 0; history = emptyList(); lastSnapshot = FriendsSnapshot()
            loop?.cancel(); loop = null
        }
        _state.value = State(signedIn = store.signedIn, profile = store.profile(), inbox = store.inbox(), pinned = store.pinned())
        FriendsNotifier.onAccountChanged()
        if (store.signedIn) { ensureRunning(); refreshNow() }
    }

    // ---------------------------------------------------------------- inbox

    private fun editInbox(f: (InboxState) -> InboxState) {
        synchronized(lock) { val next = f(store.inbox()); store.saveInbox(next); _state.update { it.copy(inbox = next) } }
    }
    fun markAllRead() = editInbox(FriendsInbox::markAllRead)
    fun markRead(key: String) = editInbox { FriendsInbox.markRead(it, key) }
    fun markConversationRead(friendId: String) = editInbox { FriendsInbox.markConversationRead(it, friendId) }
    fun dismiss(key: String) = editInbox { FriendsInbox.dismiss(it, key) }
    fun clearInbox() = editInbox { it.copy(notes = emptyList()) }

    fun setPinned(friendId: String, on: Boolean) {
        store.setPinned(friendId, on)
        _state.update { it.copy(pinned = store.pinned()) }
        if (on) FriendsNotifier.ensureChannel()
    }
}
