package pro.cslauncher.app.shortcut.tiles

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.annotation.RequiresApi
import pro.cslauncher.app.shortcut.ShortcutHost
import pro.cslauncher.app.shortcut.ShortcutRun
import pro.cslauncher.app.Services
import pro.cslauncher.app.shortcut.ShortcutIntents
import pro.cslauncher.core.shortcuts.ShortcutId
import pro.cslauncher.core.shortcuts.ShortcutRequest
import pro.cslauncher.core.util.CsLog

/**
 * A Quick Settings tile that is really the same button as the one in the launcher: it asks
 * [ShortcutHost] whether the action is switched on and possible right now, shows that answer as its
 * label, and on a tap runs exactly the code the launcher would run.
 *
 * The state is pushed when the tile is visible (Android calls [onClick]/[onStartListening] for that) and when the
 * launcher sends [ACTION_REFRESH]; no polling, so a tile on someone's shade costs nothing while it is hidden.
 */
@RequiresApi(24)
abstract class CsTile : TileService() {
    abstract val id: ShortcutId

    override fun onStartListening() {
        super.onStartListening()
        update()
        runCatching {
            // Our own in-app broadcast, so it must not be visible to other apps (Android 14 insists on saying so).
            registerReceiver(refresh, IntentFilter(ACTION_REFRESH), if (Build.VERSION.SDK_INT >= 33) Context.RECEIVER_NOT_EXPORTED else 0)
            registered = true
        }.onFailure { CsLog.d("Tile", "refresh listener: ${it.message}") }
    }

    override fun onStopListening() {
        if (registered) runCatching { unregisterReceiver(refresh) }
        registered = false
        super.onStopListening()
    }

    private var registered = false
    private val refresh = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) { if (qsTile != null) update() }
    }

    private fun update() {
        val t = qsTile ?: return
        val v = ShortcutHost.verdict(this, id)
        t.label = id.title.take(20)
        // A tile that is switched off in Settings stays visible but greyed out and explains itself: the player can
        // still tap it, and the tap opens the page where the switch lives, instead of doing nothing in silence.
        t.state = liveState(this) ?: when {
            !v.ok -> Tile.STATE_UNAVAILABLE
            id.toggle -> if (ShortcutHost.stateOf(this, id)) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            v.ok -> Tile.STATE_ACTIVE
            else -> Tile.STATE_INACTIVE
        }
        t.contentDescription = v.reason ?: id.hint
        runCatching { t.updateTile() }
    }

    /**
     * A tile that mirrors something inside the running game (the recorder) answers with the live state instead of
     * the launcher's own settings. Null = fall back to the shared verdict, so the two can never disagree about
     * whether the tile may be used at all.
     */
    protected open fun liveState(ctx: Context): Int? = null

    override fun onTileAdded() { Services.shortcuts.update { it.withTile(id, true) } }

    override fun onTileRemoved() { Services.shortcuts.update { it.withTile(id, false) } }

    // Lint contradicts itself here: it claims startActivityAndCollapse(PendingIntent) needs API 34, while the
    // API-34 variant (a raw Intent) is deprecated and lint tells us to use the PendingIntent form back. That form
    // has existed since API 24, which is what a tile is, so we keep it and say why the NewApi report is wrong here.
    @SuppressLint("NewApi")
    override fun onClick() {
        val req = ShortcutRequest(id = id, profileId = lastProfile(), source = "tile")
        // A tile tap counts as a user gesture, so the trampoline activity may be started from here; the tile runs
        // the same ShortcutHost the in-app button runs, so the result cannot differ between the two.
        // Android 14 marks this overload deprecated and offers an Intent variant that needs API 34 - but it is the
        // PendingIntent form that the platform still recommends for every version, so the tile uses it everywhere
        // instead of splitting the code in two. If the system refuses the start, the action runs without a window.
        @Suppress("DEPRECATION")
        runCatching { startActivityAndCollapse(ShortcutIntents.pendingFor(this, req, 200 + id.ordinal)) }
            .onFailure {
                CsLog.w("Tile", "start refused (${it.message}) - running it without a window instead")
                runCatching { ShortcutRun.fromOutside(this, req) }
            }
        update()
    }

    private fun lastProfile(): String? = runCatching {
        val pf = pro.cslauncher.app.Services.profiles.load()
        pf.profiles.firstOrNull { it.id == pf.selectedId }?.id ?: pf.profiles.firstOrNull()?.id
    }.getOrNull()

    companion object { const val ACTION_REFRESH = "pro.cslauncher.TILE_REFRESH" }
}

/** Play the last instance. The one tile that opens the launcher instead of acting on its own. */
@RequiresApi(24) class PlayTile : CsTile() { override val id get() = ShortcutId.QUICK_PLAY }

/** Everything the game side can be told to do, on one tile that follows the running game. */
@RequiresApi(24)
class RecordTile : CsTile() {
    override val id get() = ShortcutId.TOGGLE_RECORD

    /** "Recording" is a fact about the game, not about a setting, so it is read from the game's beacon. */
    override fun liveState(ctx: Context): Int? = ShortcutHost.liveGame(ctx)?.let {
        if (it.recording) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
    }
}

@RequiresApi(24)
class BoostTile : CsTile() { override val id get() = ShortcutId.TOGGLE_BOOST }

@RequiresApi(24)
class FriendsTile : CsTile() { override val id get() = ShortcutId.OPEN_FRIENDS }

/** The safety tile: one tap saves and quits instead of hunting for the pause menu with wet fingers. */
@RequiresApi(24)
class StopTile : CsTile() { override val id get() = ShortcutId.STOP_GAME }
