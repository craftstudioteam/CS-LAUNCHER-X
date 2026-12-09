package pro.cslauncher.app.shortcut

import pro.cslauncher.app.R

/**
 * The launcher's icon set for shortcuts, tiles, widgets and notification buttons.
 *
 * [pro.cslauncher.core.shortcuts.ShortcutId.icon] is a plain key ("play", "world", "bolt") so `core` stays free of
 * Android resources; this is the one mapping between that key and a drawable. Every glyph is a 24dp monochrome
 * vector: the system tints them for Quick Settings, and the launcher tints them with its accent everywhere else.
 */
object ShortcutIcons {
    fun drawableFor(key: String?): Int = when (key) {
        "play", "add", "fix" -> R.drawable.ic_tile_play
        "stop", "list", "close" -> R.drawable.ic_tile_stop
        "record", "replay", "timer", "arm" -> R.drawable.ic_tile_record
        "boost", "mouse", "cursor" -> R.drawable.ic_tile_boost
        "world", "image", "package", "folder", "import" -> R.drawable.ic_shortcut_world
        "search", "puzzle", "mod" -> R.drawable.ic_shortcut_mods
        "skin", "user", "account" -> R.drawable.ic_shortcut_skin
        "download" -> R.drawable.ic_shortcut_downloads
        "chart", "graph" -> R.drawable.ic_shortcut_graph
        "link", "lan", "share" -> R.drawable.ic_shortcut_share
        "server", "group", "friends", "voice" -> R.drawable.ic_tile_friends
        else -> R.drawable.ic_shortcut_settings      // settings, bolt, log, assist
    }

    fun drawableFor(id: pro.cslauncher.core.shortcuts.ShortcutId): Int = drawableFor(id.icon)
}
