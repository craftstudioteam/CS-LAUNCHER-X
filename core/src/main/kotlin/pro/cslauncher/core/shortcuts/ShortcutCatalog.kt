package pro.cslauncher.core.shortcuts

import kotlinx.serialization.Serializable

/**
 * Every action the launcher can expose outside its own UI: long-press app shortcuts, pinned home-screen shortcuts,
 * Quick Settings tiles, home-screen widgets, notification buttons, deep links, the Tasker/MacroDroid broadcast API
 * and keyboard chords.
 *
 * One id, one implementation. The entry points only differ in how they get here, which is what keeps a button in
 * the launcher, a tile on the shade and a Tasker action from drifting apart: an action switched off in Settings is
 * off everywhere, and the reason text a tile shows is the same text the settings page shows.
 */
@Serializable
enum class ShortcutId(
    /** Stable wire name: in URIs, in the broadcast API, in config files and in tile/widget metadata. */
    val api: String,
    /** What the user reads on a shortcut, tile or button. Short, because tiles clip. */
    val title: String,
    /** Second line: what a tap does, including when it does nothing. */
    val hint: String,
    /** Key into the launcher's icon set (the app maps it to a drawable; kept abstract so `core` stays Android-free). */
    val icon: String,
    val group: ShortcutGroup,
    /** Only useful while the game is up. */
    val needsGame: Boolean = false,
    /** Reads as a switch (On/Off) rather than a one-shot action. */
    val toggle: Boolean = false,
    /** Off until the player turns it on: anything that launches the game or reaches outside the launcher. */
    val defaultOn: Boolean = true,
) {
    // --- play / stop
    QUICK_PLAY("quick_play", "Quick Play", "Launch the last used instance", "play", ShortcutGroup.PLAY, defaultOn = false),
    PLAY_PROFILE("play_profile", "Play instance", "Launch one chosen instance", "play", ShortcutGroup.PLAY, defaultOn = false),
    FIX_AND_LAUNCH("fix_and_launch", "Fix & Launch", "Repair what is broken, then play", "fix", ShortcutGroup.PLAY, defaultOn = false),
    STOP_GAME("stop_game", "Stop Game", "Save and quit the running game", "stop", ShortcutGroup.GAME, needsGame = true, defaultOn = false),
    CLOSE_MENU("game_menu", "Game Menu", "Open the launcher menu over the game", "list", ShortcutGroup.GAME, needsGame = true),

    // --- recorder
    TOGGLE_RECORD("toggle_record", "Record", "Start or stop the game recording", "record", ShortcutGroup.RECORD, needsGame = true, toggle = true),
    SAVE_REPLAY("save_replay", "Save Clip", "Stop the recording and open the folder", "replay", ShortcutGroup.RECORD, needsGame = true),
    RECORD_ARM("record_next", "Record From Start", "Arm the recorder for the next launch", "record", ShortcutGroup.RECORD, toggle = true, defaultOn = true),
    SPEEDRUN_START("speedrun_start", "Speedrun Start", "Launch now and record from the first frame", "timer", ShortcutGroup.RECORD, defaultOn = false),

    // --- toggles that reach the game or the launcher
    TOGGLE_MOUSE("toggle_mouse", "Virtual Mouse", "Pointer in menus, direct touch in game", "mouse", ShortcutGroup.TOGGLE, toggle = true),
    TOGGLE_CURSOR_HUD("toggle_fps", "FPS Overlay", "Frame rate and memory in the corner", "chart", ShortcutGroup.TOGGLE, toggle = true),
    TOGGLE_BOOST("toggle_boost", "FPS Boost", "Performance preset for the next launch", "boost", ShortcutGroup.TOGGLE, toggle = true),
    TOGGLE_VOICE("toggle_voice", "Voice Guide", "Spoken page explanations", "voice", ShortcutGroup.TOGGLE, toggle = true),

    // --- open a screen of the launcher
    OPEN_WORLDS("open_worlds", "Open Worlds", "Worlds, datapacks and backups", "world", ShortcutGroup.OPEN),
    OPEN_MOD_BROWSER("open_mods", "Mod Browser", "Search and install mods and packs", "search", ShortcutGroup.OPEN),
    OPEN_MODS_INSTALLED("open_mods_installed", "Mod Manager", "Mods installed in the instance", "puzzle", ShortcutGroup.OPEN),
    OPEN_SETTINGS("open_settings", "Settings", "Launcher settings", "settings", ShortcutGroup.OPEN),
    OPEN_SHORTCUTS("open_shortcuts", "Shortcuts", "This page: what is where and what is on", "bolt", ShortcutGroup.OPEN),
    OPEN_SKINS("open_skins", "Skins", "Skin and cape page", "skin", ShortcutGroup.OPEN),
    OPEN_SCREENSHOTS("open_screenshots", "Screenshots", "Recordings and pictures", "image", ShortcutGroup.OPEN),
    OPEN_DOWNLOADS("open_downloads", "Downloads", "Live download list", "download", ShortcutGroup.OPEN),
    OPEN_LOGS("open_logs", "Launch Log", "Log, diagnostics and repair", "log", ShortcutGroup.OPEN),
    OPEN_ACCOUNTS("switch_account", "Switch Account", "Accounts and sign-in", "user", ShortcutGroup.OPEN),
    OPEN_CONTROLS("open_controls", "Control Layouts", "Touch controls: edit, import, set the default", "mouse", ShortcutGroup.OPEN),
    OPEN_GALLERY("open_gallery", "Recordings", "Clips and pictures of this instance", "image", ShortcutGroup.OPEN),
    OPEN_ABOUT("open_about", "About", "The app, this phone, credits and licences", "info", ShortcutGroup.OPEN),
    OPEN_FRIENDS("friends_online", "Friends", "Friends, invites and shared worlds", "group", ShortcutGroup.SOCIAL),
    /** Only meaningful over the game: it opens the launcher menu on its performance page. */
    OPEN_PERF_DASHBOARD("perf_dashboard", "Performance", "Open the game menu on frame rate and memory", "chart", ShortcutGroup.GAME, needsGame = true),
    NEW_PROFILE("new_profile", "New Instance", "Create a Minecraft instance", "add", ShortcutGroup.OPEN),

    // --- things that reach the network or write files
    LAN_SHARE("lan_share", "LAN Share", "Share the open world through e4mc", "link", ShortcutGroup.SOCIAL, needsGame = true, toggle = true, defaultOn = false),
    JOIN_WORLD("join", "Join Shared World", "Connect to a friend's world", "link", ShortcutGroup.SOCIAL, defaultOn = false),
    INSTALL_MODPACK("install_modpack", "Install Modpack", "Open a Modrinth or CurseForge pack", "package", ShortcutGroup.INSTALL, defaultOn = false),
    INSTALL_MOD("install_mod", "Install Mod", "Open a mod page to install", "puzzle", ShortcutGroup.INSTALL, defaultOn = false),
    IMPORT_WORLD("import_world", "Import World", "Add a world from a file", "world", ShortcutGroup.INSTALL, defaultOn = false),

    // --- entry points that only carry meaning with a link or a gesture
    ASSIST_QUICKPLAY("assist_play", "Assist Plays", "The Assist gesture launches the last instance", "assist", ShortcutGroup.PERFORMANCE, toggle = true, defaultOn = false),
    ;

    companion object {
        val ALL: List<ShortcutId> = entries.toList()
        fun fromApi(api: String?): ShortcutId? = if (api == null) null else entries.firstOrNull { it.api == api }

        /** Catalog order for the settings page: grouped, and within a group in declaration order. */
        fun byGroup(): Map<ShortcutGroup, List<ShortcutId>> = ALL.groupBy { it.group }
    }
}

@Serializable
enum class ShortcutGroup(val label: String, val blurb: String) {
    PLAY("Play", "Launch without opening the launcher first."),
    GAME("While playing", "Reach the running game: menu, stop, save."),
    RECORD("Recording", "Capture the game from anywhere, including before it is open."),
    TOGGLE("Switches", "Flip a launcher setting from a tile or a keyboard key."),
    OPEN("Open a screen", "Jump straight to the part of the launcher you use."),
    SOCIAL("Friends", "Everything that touches other people."),
    INSTALL("Install", "Bring a file or a link into the launcher."),
    PERFORMANCE("System", "Gestures and launcher-wide behaviour."),
}

/**
 * One entry of the catalog as a host should draw it. Used by the settings page, the widgets and the tile long-press
 * menu, so all three describe the same state with the same words.
 */
data class ShortcutSpec(
    val id: ShortcutId,
    /** The player switched it on, so the row belongs on a tile, a widget or the icon list at all. */
    val enabled: Boolean,
    /** True only when a tap right now would really do something. */
    val available: Boolean,
    /** Why not, when it is not available - shown as the row's subtitle instead of a silent, dead tap. */
    val unavailableReason: String? = null,
    /** For toggles: whether it is on now (a tile's checked state). */
    val stateLabel: String? = null,
    val selected: Boolean = false,
) {
    val api get() = id.api
    val title get() = id.title
    val hint get() = id.hint
    val canTap get() = enabled && available
}

enum class Availability {
    OK,
    /** Switched off by the player in Settings → Advanced shortcuts. */
    OFF,
    /** Minecraft is not running, and this action needs it. */
    NO_GAME,
    /** There is no instance to act on yet. */
    NO_PROFILE,
    /** Needs a newer Android than this device runs. */
    NEEDS_ANDROID,
    /** The whole automation API is off, so no external caller may run this. */
    AUTOMATION_OFF,
    /** Only reachable with a link that is missing or was refused (bad signature, unknown host). */
    BAD_REQUEST,
    /** Nothing the launcher can do: e.g. no network for a share, or a recording is not running. */
    NOTHING_TO_DO,
    ;

    val isRefusal get() = this != OK
}

data class Verdict(val availability: Availability, val reason: String? = null) {
    val ok get() = availability == Availability.OK
}

/**
 * The single decision function. Entry points call this instead of judging for themselves, so "why is this greyed
 * out" always has one answer. Pure, and unit-tested on its own.
 */
object ShortcutPolicy {
    fun verdict(
        id: ShortcutId,
        cfg: ShortcutConfig,
        gameRunning: Boolean = false,
        hasProfile: Boolean = true,
        androidApi: Int = 34,
        fromAutomation: Boolean = false,
        hasRequest: Boolean = true,
    ): Verdict {
        if (!cfg.enabledFor(id)) return Verdict(Availability.OFF, "${id.title} is off - switch it on in Settings → Advanced shortcuts")
        if (fromAutomation && !cfg.automation) return Verdict(Availability.AUTOMATION_OFF, "Automation is not allowed for this launcher")
        if (minApi(id) > androidApi) return Verdict(Availability.NEEDS_ANDROID, "${id.title} needs Android ${minApi(id)} or newer")
        if (!hasRequest && id == ShortcutId.PLAY_PROFILE) return Verdict(Availability.BAD_REQUEST, "Which instance? Use ${ShortcutLinks.SCHEME}://play/<instance>")
        if (!hasRequest && id == ShortcutId.JOIN_WORLD) return Verdict(Availability.BAD_REQUEST, "No address in the link")
        if (id.needsGame && !gameRunning) return Verdict(Availability.NO_GAME, needsGameText(id))
        if (id.group == ShortcutGroup.PLAY && !hasProfile) return Verdict(Availability.NO_PROFILE, "Create an instance first")
        if (id == ShortcutId.TOGGLE_RECORD && gameRunning) return Verdict(Availability.OK)
        return Verdict(Availability.OK)
    }

    /** Android version a shortcut needs: tiles 7.0, dynamic shortcuts 7.1, deep-link verification 6.0. */
    fun minApi(id: ShortcutId): Int = when (id) {
        ShortcutId.ASSIST_QUICKPLAY -> 26
        else -> 24
    }

    fun needsGameText(id: ShortcutId): String = when (id) {
        ShortcutId.STOP_GAME -> "Minecraft is not running"
        ShortcutId.LAN_SHARE -> "Open your world first - sharing needs a running game"
        ShortcutId.CLOSE_MENU -> "Open Minecraft first - the menu is drawn over the game"
        else -> "Open Minecraft first - ${id.title} works while the game runs"
    }

    /** Tile labels and switch states: the same words everywhere, so a player learns them once. */
    fun stateText(id: ShortcutId, on: Boolean): String? = when {
        !id.toggle -> null
        id == ShortcutId.TOGGLE_BOOST -> if (on) "Fast preset" else "Balanced"
        id == ShortcutId.TOGGLE_MOUSE -> if (on) "Pointer on" else "Touch only"
        else -> if (on) "On" else "Off"
    }

    /** What the settings page puts under a switch that is on but currently does nothing. */
    fun noteFor(id: ShortcutId, cfg: ShortcutConfig, gameRunning: Boolean): String? = when {
        id == ShortcutId.RECORD_ARM && cfg.armRecord -> "Armed for the next launch"
        id == ShortcutId.RECORD_ARM -> "Not armed"
        id == ShortcutId.QUICK_PLAY && !gameRunning && cfg.enabledFor(id) -> "Works from the lock screen too"
        id == ShortcutId.JOIN_WORLD -> "Needs a link from a friend"
        id.needsGame && !gameRunning -> needsGameText(id)
        else -> null
    }

    /** One row, drawn the same way by the settings page, a widget and a tile long-press. */
    fun spec(id: ShortcutId, cfg: ShortcutConfig, gameRunning: Boolean = false, hasProfile: Boolean = true, androidApi: Int = 34, on: Boolean? = null): ShortcutSpec {
        val v = verdict(id, cfg, gameRunning, hasProfile, androidApi)
        return ShortcutSpec(
            id = id,
            enabled = cfg.enabledFor(id),
            available = v.ok,
            unavailableReason = v.reason,
            stateLabel = if (on != null) stateText(id, on) else null,
        )
    }
}

/**
 * The player's switches for this whole system. Stored next to the launcher settings (see [ShortcutStore]) so the
 * game process, a tile and a widget read the same answers without any IPC.
 */
@Serializable
data class ShortcutConfig(
    val schemaVersion: Int = SCHEMA,
    /** Explicit answers only; anything absent uses [ShortcutId.defaultOn] so a new action can appear later. */
    val enabled: Map<String, Boolean> = emptyMap(),
    /** What the long-press list shows, in order, plus per-instance entries. */
    val dynamic: List<String> = emptyList(),
    /** Widgets the player placed, with the instance each one is pinned to. */
    val widgets: Map<String, String?> = emptyMap(),
    /** Quick Settings tiles the player added, in the order they like them. */
    val tiles: List<String> = emptyList(),
    /** A small notice with Quick Play while the launcher has no game open. Off by default. */
    val persistentNotification: Boolean = false,
    /** Tasker / MacroDroid broadcasts and the read-only status. Off until the player allows it. */
    val automation: Boolean = false,
    /** Instances that need a fingerprint or the device PIN before an outside tap may launch them. */
    val lockedProfiles: List<String> = emptyList(),
    /** Ctrl+P, Ctrl+Shift+P, Ctrl+M, Ctrl+I, Ctrl+B, Ctrl+F, Ctrl+L, Ctrl+comma, Ctrl+K and F5 in the launcher window. */
    val keyboardShortcuts: Boolean = true,
    /** Widgets refresh when something changes (off = only on tap and on the system's own cadence). */
    val widgetLiveRefresh: Boolean = true,
    /** Assist (long-press home) = Quick Play while the launcher is in the background. */
    val assistQuickPlay: Boolean = false,
    /** Set by "Record From Start"; the launch itself consumes it, so nothing records unasked. */
    val armRecord: Boolean = false,
    /** Tapping the launcher icon opens the instance you played last instead of the Home screen. */
    val openOnHomeTap: Boolean = false,
) {
    fun enabledFor(id: ShortcutId): Boolean = enabled[id.api] ?: id.defaultOn
    fun withEnabled(id: ShortcutId, on: Boolean): ShortcutConfig =
        copy(enabled = if (on == id.defaultOn) enabled - id.api else enabled + (id.api to on))

    /** Ids the long-press list should hold, clamped to what the manager allows. */
    fun dynamicIds(max: Int = MAX_SHORTCUTS, onlyEnabled: Boolean = true): List<ShortcutId> {
        val picked = dynamic.mapNotNull { ShortcutId.fromApi(it) }
            .filter { it in ShortcutId.ALL && (!onlyEnabled || enabledFor(it)) }
        val filled = picked + ShortcutId.ALL.filter { it in DYNAMIC_CANDIDATES && it !in picked && enabledFor(it) }
        return filled.take(max)
    }

    fun tileState(id: ShortcutId): Boolean = tiles.contains(id.api)
    fun withTile(id: ShortcutId, added: Boolean): ShortcutConfig =
        copy(tiles = if (added) (tiles + id.api).distinct() else tiles - id.api)
    /** The instance a widget is pinned to (null = follow the selected instance). */
    fun widgetFor(widget: String): String? = widgets[widget]
    fun pinWidget(widget: String, profileId: String?): ShortcutConfig = copy(widgets = widgets + (widget to profileId))
    fun consumedArm(): ShortcutConfig = if (!armRecord) this else copy(armRecord = false)
    fun isLocked(profileId: String): Boolean = profileId in lockedProfiles
    fun withLock(profileId: String, locked: Boolean): ShortcutConfig =
        copy(lockedProfiles = if (locked) (lockedProfiles + profileId).distinct() else lockedProfiles - profileId)

    companion object {
        const val SCHEMA = 1
        const val MAX_SHORTCUTS = 5

        /** What is allowed onto the long-press list: launching, opening, recording - not the settings switches. */
        val DYNAMIC_CANDIDATES: List<ShortcutId> = listOf(
            ShortcutId.QUICK_PLAY, ShortcutId.OPEN_WORLDS, ShortcutId.OPEN_MOD_BROWSER, ShortcutId.OPEN_FRIENDS,
            ShortcutId.TOGGLE_RECORD, ShortcutId.SAVE_REPLAY, ShortcutId.OPEN_SKINS, ShortcutId.OPEN_DOWNLOADS,
            ShortcutId.OPEN_CONTROLS, ShortcutId.STOP_GAME, ShortcutId.NEW_PROFILE, ShortcutId.IMPORT_WORLD,
            ShortcutId.SPEEDRUN_START, ShortcutId.OPEN_LOGS, ShortcutId.OPEN_ACCOUNTS, ShortcutId.OPEN_GALLERY,
            ShortcutId.OPEN_SHORTCUTS, ShortcutId.OPEN_SETTINGS,
        )

    }
}
