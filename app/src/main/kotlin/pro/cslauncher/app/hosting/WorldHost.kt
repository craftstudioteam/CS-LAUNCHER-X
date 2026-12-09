package pro.cslauncher.app.hosting

import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import androidx.annotation.WorkerThread
import com.craftstudio.cslauncher.e4mc.CsRelayNative
import com.craftstudio.cslauncher.e4mc.E4mcNative
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import pro.cslauncher.app.Services
import pro.cslauncher.app.friends.FriendsClient
import pro.cslauncher.core.friends.CsRelayAddress
import pro.cslauncher.core.friends.HostLog
import pro.cslauncher.core.friends.HostSettings
import pro.cslauncher.core.friends.ManualHosting
import pro.cslauncher.core.friends.RelaySubdomain
import pro.cslauncher.core.util.CsLog
import java.util.concurrent.atomic.AtomicLong

/**
 * Java "play with friends" in the game process, like CS Launcher Plus: watches the game log for
 * the Open-to-LAN line, tunnels that port through a relay and publishes the public address to CS
 * friends ("hosting"). Two relays: **CS Relay** (`relay.cscloud.cyou:19100` via `libcsrelay.so`)
 * is the default primary — the door is enforced there (player limit, allowed / blocked names, Kick,
 * custom MOTD), and **e4mc** is the fallback when CS Relay is unreachable. Stops when the world
 * closes, is unpublished (26.x, via the CS host agent) or the game exits.
 */
object WorldHost {
    enum class Phase { IDLE, STARTING, PUBLISHED, FAILED }

    /** The tunnel carrying the world: CS Relay or e4mc. */
    const val TUNNEL_CS_RELAY = "cs_relay"
    const val TUNNEL_E4MC = "e4mc"

    data class State(
        val phase: Phase = Phase.IDLE,
        val address: String? = null,
        val problem: String? = null,
        val port: Int = 0,
        val world: String? = null,
        val guests: List<String> = emptyList(),
        val guestCount: Int = 0,
        /** Tunnel carrying the world right now: [TUNNEL_CS_RELAY] or [TUNNEL_E4MC]. */
        val activeTunnel: String = TUNNEL_E4MC,
        /** Relay the tunnel runs through: "CS Relay", "e4mc" or "e4mc (CS Relay fallback)". */
        val relayName: String? = null,
        /** One-line note why e4mc took over (CS Relay down, its problem text); null otherwise. */
        val fallbackNote: String? = null,
        /** Last refusals at the relay, "name — reason", newest first (max 5). */
        val refusals: List<String> = emptyList(),
        /** A user explicitly requested the subdomain chooser; LAN discovery never starts a tunnel. */
        val chooseSubdomain: Boolean = false,
        val invited: Set<String> = emptySet(),
        val blocked: Set<String> = emptySet(),
    ) {
        val published: Boolean get() = phase == Phase.PUBLISHED && address != null
    }

    sealed class Event {
        data class GuestJoined(val name: String) : Event()
        data class GuestLeft(val name: String) : Event()
        data class Refused(val name: String, val reason: String) : Event()
    }

    /** All relay JNI calls, polls and guest-file writes run on one private thread, never on the game's UI thread. */
    private val workerThread by lazy { HandlerThread("cs-worldhost").apply { start() } }
    private val worker by lazy { Handler(workerThread.looper) }
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()
    private val _events = MutableSharedFlow<Event>(extraBufferCapacity = 16)
    val events: SharedFlow<Event> = _events.asSharedFlow()

    @Volatile private var handle = 0L           // e4mc tunnel
    @Volatile private var secureBridge: CsRelaySecure.Bridge? = null
    @Volatile private var relayHandle = 0L     // CS Relay tunnel
    @Volatile private var fallbackUsed = false
    private val generation = AtomicLong()
    @Volatile private var requestedSubdomain: String? = null
    @Volatile var hostedVersion: String? = null
    private val poll = Runnable { poll() }
    private val relayPoll = Runnable { pollCsRelay() }

    /** e4mc is arm64-v8a only; the CS Relay tunnel (libcsrelay.so) is built for every ABI it ships in. */
    val supported: Boolean get() = Build.SUPPORTED_ABIS.firstOrNull() == "arm64-v8a" || CsRelayNative.load()

    /** New session: publishing is always explicit, regardless of older saved sharing settings. */
    @Synchronized
    fun prepare(version: String?) {
        if (handle != 0L || relayHandle != 0L || _state.value.phase == Phase.STARTING) stop()
        generation.incrementAndGet()
        hostedVersion = version
        requestedSubdomain = null
        _state.value = State()
    }

    /** Called for every game log line (any thread). Discover LAN, never auto-start hosting. */
    @Synchronized
    fun onLogLine(line: String) {
        when (val e = HostLog.parse(line)) {
            is HostLog.Event.World -> _state.update { it.copy(world = e.name) }
            is HostLog.Event.Published -> {
                val previous = _state.value
                if (e.port == previous.port) return // log and chat can repeat the same announcement
                if (previous.phase == Phase.STARTING || previous.published) stop()
                _state.update { it.copy(port = e.port, chooseSubdomain = false) }
            }
            HostLog.Event.Stopped -> {
                generation.incrementAndGet()
                _state.update { it.copy(port = 0, chooseSubdomain = false) }
                stop()
            }
            null -> {}
        }
    }

    /** Open a chooser only after an actual LAN port has been observed. */
    @Synchronized
    fun requestHostChoice(): Boolean {
        val s = _state.value
        if (s.port <= 0 || s.phase == Phase.STARTING || s.published) return false
        _state.update { it.copy(chooseSubdomain = true) }
        return true
    }
    @Synchronized
    fun dismissHostChoice() { _state.update { it.copy(chooseSubdomain = false) } }
    fun usernameSubdomain(): String = RelaySubdomain.fromUsername(currentPlayerName())

    /** A confirmed user action is required on every start, including retries. */
    @Synchronized
    fun startChosen(label: String): Boolean {
        val s = _state.value
        if (!ManualHosting.canConfirm(s.port, s.chooseSubdomain, label) || s.phase == Phase.STARTING || s.published) return false
        val token = generation.incrementAndGet()
        requestedSubdomain = label
        _state.update { it.copy(phase = Phase.STARTING, problem = null, chooseSubdomain = false) }
        worker.post {
            if (generation.get() != token || _state.value.port != s.port) return@post
            startInternal(s.port, token)
        }
        return true
    }

    @WorkerThread
    private fun startInternal(port: Int, token: Long) {
        stopInternal()
        // Serialize the final consent/lifecycle check with stop and LAN-close events.
        synchronized(this) {
            if (generation.get() != token || _state.value.port != port) return
            fallbackUsed = false
            when (Services.friendsStore.hostSettings().relayPriority) {
                HostSettings.PRIORITY_CS_RELAY -> startCsRelay(port)
                else -> startE4mc(port, null)
            }
        }
    }

    /**
     * Tunnels [port] through e4mc: the public relay, or the broker's least-loaded one when the
     * settings are empty. [fallbackNote] is set when e4mc carries the world because the CS Relay
     * was down. Main thread.
     */
    @WorkerThread
    private fun startE4mc(port: Int, fallbackNote: String?) {
        if (!E4mcNative.load()) {
            _state.update { it.copy(phase = Phase.FAILED, problem = "The e4mc library could not be loaded: ${E4mcNative.loadError()}") }
            return
        }
        val h = try { E4mcNative.nativeStart(port, Services.friendsStore.hostSettings().relayOrNull) } catch (t: Throwable) { 0L }
        if (h == 0L) {
            val err = runCatching { E4mcNative.nativeError() }.getOrNull() ?: "e4mc did not start"
            CsLog.w("WorldHost", "e4mc start failed: $err")
            _state.update { it.copy(phase = Phase.FAILED, problem = err) }
            return
        }
        handle = h
        _state.update { it.copy(phase = Phase.STARTING, activeTunnel = TUNNEL_E4MC, relayName = if (fallbackUsed) "e4mc (CS Relay fallback)" else "e4mc", fallbackNote = fallbackNote) }
        applyPolicy()
        worker.removeCallbacks(poll); worker.postDelayed(poll, 400)
    }

    /** Tunnels [port] through the Craft Studio relay (`relay.cscloud.cyou:19100`) via `libcsrelay.so`. Main thread. */
    @WorkerThread
    private fun startCsRelay(port: Int) {
        if (!CsRelayNative.load()) {
            csRelayStartFailed(port, "This build has no CS relay library (libcsrelay.so)")
            return
        }
        val label = requestedSubdomain ?: return csRelayStartFailed(port, "Choose a subdomain")
        val token = Services.friendsStore.token()
        val bridge = if (token != null) try { CsRelaySecure.Bridge(token, label) } catch (t: Throwable) {
            _state.update { it.copy(phase = Phase.FAILED, problem = "Could not start secure relay bridge. Restart the launcher and try again.", activeTunnel = TUNNEL_CS_RELAY) }
            return
        } else null
        secureBridge = bridge
        val h = try {
            CsRelayNative.nativeStart(if (bridge != null) "127.0.0.1" else CsRelayNative.DEFAULT_HOST,
                bridge?.port ?: CsRelayNative.DEFAULT_PORT, port, bridge?.nativeName ?: label)
        } catch (t: Throwable) { 0L }
        if (h == 0L) {
            secureBridge?.close(); secureBridge = null
            csRelayStartFailed(port, "CS relay could not start")
            return
        }
        relayHandle = h
        _state.update { it.copy(phase = Phase.STARTING, activeTunnel = TUNNEL_CS_RELAY, relayName = "CS Relay") }
        applyPolicy()
        worker.removeCallbacks(relayPoll); worker.postDelayed(relayPoll, 300)
    }

    @WorkerThread
    private fun csRelayStartFailed(port: Int, problem: String) {
        if (Services.friendsStore.hostSettings().fallback && !fallbackUsed) {
            fallbackUsed = true
            startE4mc(port, "CS Relay: $problem")
        } else {
            _state.update { it.copy(phase = Phase.FAILED, problem = problem, activeTunnel = TUNNEL_CS_RELAY) }
        }
    }

    /** The name of the signed-in account: the CS Relay derives the host's subdomain from it. */
    private fun currentPlayerName(): String? = runCatching {
        val f = Services.accounts.load()
        f.accounts.firstOrNull { it.id == f.activeId }?.username
    }.getOrNull()

    @Synchronized
    private fun poll() {
        val h = handle
        if (h == 0L) return
        val s = _state.value
        val domain = runCatching { E4mcNative.nativeDomain(h) }.getOrNull()
        val problem = runCatching { E4mcNative.nativeProblem(h) }.getOrNull()
        val count = runCatching { E4mcNative.nativeGuests(h) }.getOrDefault(0)
        var next = s
        if (domain != null && domain != s.address) {
            next = next.copy(address = domain, phase = Phase.PUBLISHED, relayName = if (fallbackUsed) "e4mc (CS Relay fallback)" else "e4mc")
            CsLog.i("WorldHost", "published $domain -> 127.0.0.1:${s.port}")
            FriendsClient.setHosting(domain, s.world, "java", hostedVersion)
        }
        if (problem != null && problem != s.problem) next = next.copy(problem = problem, phase = if (next.address == null) Phase.FAILED else next.phase)
        next = next.copy(guestCount = count)
        // Who is in: drives the hosting card, the "joined before" memory and the join / leave notes
        val names = try { E4mcNative.nativeGuestNames(h) } catch (t: UnsatisfiedLinkError) { null }
            ?.split('\n')?.filter { it.isNotEmpty() }?.distinct().orEmpty()
        next = next.copy(guests = syncGuestNames(names, s.guests))
        runCatching { E4mcNative.nativePoll(h) }.getOrNull()?.let { noteRelayRefusals(it) }
        _state.value = next
        worker.postDelayed(poll, if (next.address == null) 500 else 2000)
    }

    /** CS Relay poll: state, join address, guest names, door refusals; one automatic fallback when it fails. */
    @Synchronized
    private fun pollCsRelay() {
        val h = relayHandle
        if (h == 0L) return
        val s = _state.value
        val state = runCatching { CsRelayNative.nativeState(h) }.getOrDefault(CsRelayNative.STATE_STOPPED)
        var next = s
        when (state) {
            // Connecting can take longer than one poll (DNS and relay registration).
            CsRelayNative.STATE_CONNECTING -> Unit
            CsRelayNative.STATE_UP -> {
                val addr = runCatching { CsRelayNative.nativeJoinAddress(h) }.getOrNull()
                    ?.let { CsRelayAddress.withPort(it, CsRelayNative.DEFAULT_PORT) }
                if (addr != null && addr != s.address) {
                    next = next.copy(address = addr, phase = Phase.PUBLISHED)
                    CsLog.i("WorldHost", "CS relay published $addr -> 127.0.0.1:${s.port}")
                    FriendsClient.setHosting(addr, s.world, "java", hostedVersion)
                }
                val names = runCatching { CsRelayNative.nativeGuestNames(h) }.getOrNull()
                    ?.split('\n')?.filter { it.isNotEmpty() }?.distinct().orEmpty()
                val guests = syncGuestNames(names, s.guests)
                next = next.copy(guests = guests, guestCount = guests.size, fallbackNote = null)
                runCatching { CsRelayNative.nativePoll(h) }.getOrNull()?.let { noteRelayRefusals(it) }
                // Policy is applied when a setting / friend list changes (FriendsPanel), not on every tick:
                // hostSettings() is a disk read and must not happen in the polling loop.
            }
            else -> {
                val problem = runCatching { CsRelayNative.nativeProblem(h) }.getOrNull()
                relayHandle = 0L
                runCatching { CsRelayNative.nativeStop(h) }
                secureBridge?.close(); secureBridge = null
                next = next.copy(address = null, guests = emptyList(), guestCount = 0, problem = null)
                FriendsClient.clearHosting()
                val failing = state == CsRelayNative.STATE_FAILED
                val mustShowError = problem?.contains("already in use", ignoreCase = true) == true ||
                    problem?.contains("secure relay", ignoreCase = true) == true
                if (failing && !mustShowError && Services.friendsStore.hostSettings().fallback && !fallbackUsed && s.port > 0) {
                    fallbackUsed = true
                    CsLog.i("WorldHost", "CS Relay down (${problem ?: "disconnected"}) — falling back to e4mc")
                    startE4mc(s.port, "CS Relay: ${problem ?: "disconnected"}")
                    return
                }
                next = next.copy(phase = if (failing) Phase.FAILED else Phase.IDLE,
                    problem = if (failing) problem ?: "CS relay disconnected" else next.problem,
                    fallbackNote = if (failing && !Services.friendsStore.hostSettings().fallback) "CS Relay is down — switch to e4mc" else null)
            }
        }
        _state.value = next
        worker.postDelayed(relayPoll, if (next.address == null) 300 else 1000)
    }

    /** Replaces the guest list with [names] (the names the tunnel reports); fires GuestJoined/GuestLeft. */
    private fun syncGuestNames(names: List<String>, before: List<String>): List<String> {
        for (n in names) if (n !in before) {
            Services.friendsStore.updateHostSettings { it.noteJoined(n) }
            _events.tryEmit(Event.GuestJoined(n))
        }
        for (n in before) if (n !in names) _events.tryEmit(Event.GuestLeft(n))
        return names
    }

    /** Records "name<TAB>reason" lines from the tunnels as refusal events (newest first, max 5). */
    private fun noteRelayRefusals(news: String) {
        var refusals = _state.value.refusals
        for (line in news.split('\n')) {
            val tab = line.indexOf('\t'); if (tab <= 0) continue
            val name = line.substring(0, tab); val reason = line.substring(tab + 1)
            refusals = (listOf("$name — $reason") + refusals).take(5)
            _events.tryEmit(Event.Refused(name, reason))
        }
        _state.update { it.copy(refusals = refusals) }
    }

    /**
     * Hands the tunnel the current settings: the guest limit (host counted out), who may join,
     * and — for CS Relay — the custom MOTD. Cheap; safe to call whenever a setting or the friends
     * list changes.
     */
    fun applyPolicy() {
        val h = handle
        val rh = relayHandle
        if (h == 0L && rh == 0L) return
        val hs = Services.friendsStore.hostSettings()
        val friends = FriendsClient.state.value.snapshot.friends.map { it.name }
        val allowed = hs.allowedNames(friends, _state.value.invited)?.joinToString("\n")
        val max = hs.xGuestLimit
        if (rh != 0L) {
            runCatching { CsRelayNative.nativeSetPolicy(rh, max, allowed, hs.refusal()) }
                .onFailure { CsLog.w("WorldHost", "relay policy: $it") }
            runCatching {
                val blocked = _state.value.blocked
                CsRelayNative.nativeSetBlocked(rh, if (blocked.isEmpty()) null else blocked.joinToString("\n"))
            }.onFailure { CsLog.w("WorldHost", "relay blocked: $it") }
            // X uses the world's own MOTD; do not delete saved preferences.
            runCatching { CsRelayNative.nativeSetMotd(rh, null) }
                .onFailure { CsLog.w("WorldHost", "relay motd: $it") }
            return
        }
        if (h != 0L) runCatching { E4mcNative.nativeSetPolicy(h, max, allowed, hs.refusal()) }
            .onFailure { CsLog.w("WorldHost", "policy: $it") }
    }

    /** A friend was invited to the running world ("invited only" lets them in). */
    fun noteInvited(name: String?) {
        if (!name.isNullOrBlank()) _state.update { it.copy(invited = it.invited + name.trim()) }
        applyPolicy()
    }

    fun noteInvitedAll() {
        val names = FriendsClient.state.value.snapshot.friends.map { it.name.trim() }.filter { it.isNotEmpty() }
        _state.update { it.copy(invited = it.invited + names) }
        applyPolicy()
    }

    /** Removes a guest: their stream ends, they are forgotten and can't come back this session. */
    fun kick(name: String): Boolean {
        val n = name.trim()
        _state.update { it.copy(blocked = it.blocked + n, invited = it.invited - n) }
        Services.friendsStore.updateHostSettings { it.forget(n) }
        applyPolicy()
        val rh = relayHandle
        if (rh != 0L) return try { CsRelayNative.nativeKick(rh, n) > 0 } catch (t: Throwable) { false }
        val h = handle
        if (h == 0L) return false
        return try { E4mcNative.nativeKick(h, n) > 0 } catch (t: UnsatisfiedLinkError) { false }
    }

    fun unblock(name: String) { _state.update { it.copy(blocked = it.blocked - name.trim()) }; applyPolicy() }

    /** Ends the tunnel and clears the hosting presence (main-thread safe: JNI stop runs on the worker thread). */
    @Synchronized
    fun stop() {
        generation.incrementAndGet()
        _state.update { it.copy(phase = Phase.IDLE, address = null, guests = emptyList(), guestCount = 0,
            refusals = emptyList(), problem = null, fallbackNote = null, relayName = null, chooseSubdomain = false) }
        FriendsClient.clearHosting()
        worker.removeCallbacks(poll); worker.removeCallbacks(relayPoll)
        worker.post { stopInternal() }
    }

    @WorkerThread
    private fun stopInternal() {
        val rh = relayHandle
        secureBridge?.close(); secureBridge = null
        if (rh != 0L) {
            relayHandle = 0L
            runCatching { CsRelayNative.nativeStop(rh) }.onFailure { CsLog.w("WorldHost", "relay stop: $it") }
            FriendsClient.clearHosting()
        }
        val h = handle
        handle = 0L
        if (h != 0L) {
            runCatching { E4mcNative.nativeStop(h) }.onFailure { CsLog.w("WorldHost", "stop: $it") }
            FriendsClient.clearHosting()
        }
        fallbackUsed = false
    }

    /** The game process is going away: synchronous best-effort shutdown (any thread). */
    @Synchronized
    fun shutdownForProcessExit() {
        generation.incrementAndGet()
        _state.value = State()
        secureBridge?.close(); secureBridge = null
        val rh = relayHandle; relayHandle = 0L
        val h = handle; handle = 0L
        // csrelay_stop() joins its socket threads: never block the JVM-exit callback with it.
        if (rh != 0L || h != 0L) Thread {
            if (rh != 0L) runCatching { CsRelayNative.nativeStop(rh) }
            if (h != 0L) runCatching { E4mcNative.nativeStop(h) }
        }.apply { isDaemon = true; name = "cs-host-shutdown" }.start()
        FriendsClient.clearHostingBlocking()
    }
}
