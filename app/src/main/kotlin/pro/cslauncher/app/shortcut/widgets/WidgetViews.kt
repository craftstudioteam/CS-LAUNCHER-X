package pro.cslauncher.app.shortcut.widgets

import android.app.PendingIntent
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews
import pro.cslauncher.app.R
import pro.cslauncher.app.Services
import pro.cslauncher.app.shortcut.ShortcutHost
import pro.cslauncher.app.shortcut.ShortcutIntents
import pro.cslauncher.core.content.ServerEntry
import pro.cslauncher.core.content.ServerListStore
import pro.cslauncher.core.profile.Profile
import pro.cslauncher.core.account.OfflineSkinStore
import pro.cslauncher.core.shortcuts.ShortcutId
import pro.cslauncher.core.shortcuts.ShortcutRequest
import pro.cslauncher.core.util.CsLog
import java.time.Duration

/**
 * The home-screen widgets, all painted by one builder.
 *
 * Two rules make this safe: nothing slow happens on the paint path (a ping or a decode that is not already cached
 * is shown as "…" and refreshed when it arrives, never waited for), and every button carries a real
 * [ShortcutRequest] through the same trampoline the tiles use - so a widget button cannot behave differently from
 * the matching in-app action, and a widget for an action the player switched off shows why it is off.
 */
object WidgetViews {
    /** Stable ids used in [pro.cslauncher.core.shortcuts.ShortcutConfig.widgets] and by the provider classes. */
    enum class Kind(val title: String, val description: String, val wide: Boolean) {
        QUICK("Quick Play", "Play the last instance, plus the switches you use most", false),
        PROFILE("Instance", "One instance: play it, see its state, jump to its files", false),
        GRID("Instances", "Your instances, tap one to play it", false),
        SERVER("Server", "Saved servers and whether they answer right now", false),
        DOWNLOAD("Downloads", "Live progress of what the launcher is fetching", false),
        PERFORMANCE("Performance", "Last session's frame rate and the FPS Boost switch", true),
        ACTIONS("Actions", "Record, mouse, overlay and friends as four big buttons", false),
        PLAYTIME("Playtime", "How much you played today and this week", false),
        SKIN("Skin", "Your skin's face and a shortcut to the skin page", false),
    }

    private const val TAG = "Widget"
    private val pingCache = mutableMapOf<String, Pair<Long, Pair<Boolean, Int>?>>()
    private val HEAD_PX = 96

    fun build(ctx: Context, kind: Kind, pinnedProfileId: String?, widgetId: Int): RemoteViews {
        val v = RemoteViews(ctx.packageName, R.layout.widget_cs)
        val cfg = ShortcutHost.config()
        val store = runCatching { Services.profiles.load() }.getOrNull()
        val list = store?.profiles.orEmpty()
        val profiles = list
        val selected = list.firstOrNull { it.id == pinnedProfileId }
            ?: list.firstOrNull { it.id == store?.selectedId } ?: list.firstOrNull()
        val live = ShortcutHost.liveGame(ctx)

        when (kind) {
            Kind.QUICK -> quick(ctx, v, cfg, selected, live)
            Kind.PROFILE -> profile(ctx, v, cfg, selected, live, widgetId)
            Kind.GRID -> grid(ctx, v, list, live)
            Kind.SERVER -> servers(ctx, v, cfg)
            Kind.DOWNLOAD -> downloads(ctx, v, cfg)
            Kind.PERFORMANCE -> performance(ctx, v, cfg, live)
            Kind.ACTIONS -> actions(ctx, v, cfg, live)
            Kind.PLAYTIME -> playtime(ctx, v, cfg)
            Kind.SKIN -> skin(ctx, v, cfg)
        }
        // Tapping the empty part of any widget opens the launcher where you left it.
        v.setOnClickPendingIntent(R.id.widget_root, open(ctx, ShortcutRequest(ShortcutId.OPEN_SHORTCUTS, source = "widget"), 900 + widgetId))
        return v
    }

    private fun open(ctx: Context, req: ShortcutRequest, code: Int): PendingIntent =
        ShortcutIntents.pendingFor(ctx, req, code)

    private fun header(v: RemoteViews, kind: Kind, status: String? = null, icon: Int = R.drawable.ic_stat_game) {
        v.setTextViewText(R.id.widget_title, kind.title)
        v.setImageViewResource(R.id.widget_icon, icon)
        v.setViewVisibility(R.id.widget_status, if (status == null) View.GONE else View.VISIBLE)
        if (status != null) v.setTextViewText(R.id.widget_status, status)
    }

    private fun primary(ctx: Context, v: RemoteViews, label: String, icon: Int, req: ShortcutRequest?, code: Int) {
        v.setViewVisibility(R.id.widget_primary, if (req == null) View.GONE else View.VISIBLE)
        if (req == null) return
        v.setTextViewText(R.id.widget_primary_label, label)
        v.setImageViewResource(R.id.widget_primary_icon, icon)
        v.setOnClickPendingIntent(R.id.widget_primary, open(ctx, req, code))
    }

    private fun buttons(v: RemoteViews, ctx: Context, items: List<Triple<Int, ShortcutRequest, String>>, codeBase: Int) {
        for (i in 1..4) {
            val ids = intArrayOf(R.id.widget_b1, R.id.widget_b2, R.id.widget_b3, R.id.widget_b4)
            val icons = intArrayOf(R.id.widget_b1_icon, R.id.widget_b2_icon, R.id.widget_b3_icon, R.id.widget_b4_icon)
            val labels = intArrayOf(R.id.widget_b1_label, R.id.widget_b2_label, R.id.widget_b3_label, R.id.widget_b4_label)
            val it = items.getOrNull(i - 1)
            v.setViewVisibility(ids[i - 1], if (it == null) View.GONE else View.VISIBLE)
            if (it == null) continue
            v.setImageViewResource(icons[i - 1], it.first)
            v.setTextViewText(labels[i - 1], it.third)
            v.setOnClickPendingIntent(ids[i - 1], open(ctx, it.second, codeBase + i))
        }
    }

    private data class Row(val icon: Int, val title: String, val note: String?, val req: ShortcutRequest)

    private fun rows(v: RemoteViews, ctx: Context, items: List<Row>, codeBase: Int, onEmpty: String? = null) {
        val roots = intArrayOf(R.id.widget_r1, R.id.widget_r2, R.id.widget_r3, R.id.widget_r4)
        val icons = intArrayOf(R.id.widget_r1_icon, R.id.widget_r2_icon, R.id.widget_r3_icon, R.id.widget_r4_icon)
        val titles = intArrayOf(R.id.widget_r1_title, R.id.widget_r2_title, R.id.widget_r3_title, R.id.widget_r4_title)
        val notes = intArrayOf(R.id.widget_r1_note, R.id.widget_r2_note, R.id.widget_r3_note, R.id.widget_r4_note)
        v.setViewVisibility(R.id.widget_rows, if (items.isEmpty() && onEmpty == null) View.GONE else View.VISIBLE)
        for (i in 0 until 4) {
            val r = items.getOrNull(i)
            v.setViewVisibility(roots[i], if (r == null) View.GONE else View.VISIBLE)
            if (r == null) continue
            v.setImageViewResource(icons[i], r.icon)
            v.setTextViewText(titles[i], r.title)
            v.setViewVisibility(notes[i], if (r.note == null) View.GONE else View.VISIBLE)
            if (r.note != null) v.setTextViewText(notes[i], r.note)
            v.setOnClickPendingIntent(roots[i], open(ctx, r.req, codeBase + i))
        }
    }

    // ---- kinds -----------------------------------------------------------------------------------------------

    private fun quick(ctx: Context, v: RemoteViews, cfg: pro.cslauncher.core.shortcuts.ShortcutConfig, p: Profile?, live: pro.cslauncher.core.shortcuts.GameBeacon?) {
        header(v, Kind.QUICK, live?.let { "playing" } ?: p?.let { "idle" } ?: "no instance", R.drawable.ic_tile_play)
        val label = if (live != null) "Stop ${live.profileName}" else if (p != null) "Play ${p.name}" else "Create an instance"
        primary(ctx, v, label, if (live != null) R.drawable.ic_tile_stop else R.drawable.ic_tile_play,
            ShortcutRequest(if (live != null) ShortcutId.STOP_GAME else ShortcutId.QUICK_PLAY, p?.id, source = "widget"), 910)
        buttons(v, ctx, listOf(
            Triple(R.drawable.ic_tile_record, ShortcutRequest(ShortcutId.TOGGLE_RECORD, source = "widget"), "Record"),
            Triple(R.drawable.ic_shortcut_world, ShortcutRequest(ShortcutId.OPEN_WORLDS, source = "widget"), "Worlds"),
            Triple(R.drawable.ic_shortcut_mods, ShortcutRequest(ShortcutId.OPEN_MOD_BROWSER, source = "widget"), "Mods"),
            Triple(R.drawable.ic_tile_friends, ShortcutRequest(ShortcutId.OPEN_FRIENDS, source = "widget"), "Friends"),
        ), 920)
    }

    private fun profile(ctx: Context, v: RemoteViews, cfg: pro.cslauncher.core.shortcuts.ShortcutConfig, p: Profile?, live: pro.cslauncher.core.shortcuts.GameBeacon?, widgetId: Int) {
        header(v, Kind.PROFILE, p?.effectiveVersionId, R.drawable.ic_stat_game)
        if (p == null) { primary(ctx, v, "No instance yet", R.drawable.ic_tile_play, ShortcutRequest(ShortcutId.NEW_PROFILE, source = "widget"), 930); return }
        val running = live?.profileId == p.id
        val locked = cfg.isLocked(p.id)
        primary(ctx, v, if (running) "Stop the game" else "Play ${p.name}", if (running) R.drawable.ic_tile_stop else R.drawable.ic_tile_play,
            ShortcutRequest(if (running) ShortcutId.STOP_GAME else ShortcutId.PLAY_PROFILE, p.id, source = "widget"), 930 + widgetId)
        buttons(v, ctx, listOf(
            Triple(R.drawable.ic_shortcut_world, ShortcutRequest(ShortcutId.OPEN_WORLDS, p.id, source = "widget"), "Worlds"),
            Triple(R.drawable.ic_shortcut_mods, ShortcutRequest(ShortcutId.OPEN_MODS_INSTALLED, p.id, source = "widget"), "Mods"),
            Triple(R.drawable.ic_tile_boost, ShortcutRequest(ShortcutId.TOGGLE_BOOST, p.id, source = "widget"), "Boost"),
            Triple(R.drawable.ic_shortcut_settings, ShortcutRequest(ShortcutId.OPEN_SETTINGS, p.id, source = "widget"), "Tune"),
        ), 940)
        val last = p.lastRun
        rows(v, ctx, listOf(Row(R.drawable.ic_shortcut_graph, "Last run: ${runOutcome(last?.outcome)}", last?.stage?.take(18).orEmpty() + if (locked) " · locked" else "", ShortcutRequest(ShortcutId.OPEN_LOGS, p.id, source = "widget"))), 950)
    }

    private fun grid(ctx: Context, v: RemoteViews, list: List<Profile>, live: pro.cslauncher.core.shortcuts.GameBeacon?) {
        header(v, Kind.GRID, "${list.size} instance${if (list.size == 1) "" else "s"}", R.drawable.ic_stat_game)
        primary(ctx, v, "New instance", R.drawable.ic_tile_play, ShortcutRequest(ShortcutId.NEW_PROFILE, source = "widget"), 960)
        rows(v, ctx, list.take(4).map { p ->
            val running = live?.profileId == p.id
            Row(R.drawable.ic_stat_game, p.name, if (running) "playing" else p.effectiveVersionId,
                ShortcutRequest(if (running) ShortcutId.STOP_GAME else ShortcutId.PLAY_PROFILE, p.id, source = "widget"))
        }, 970)
    }

    private fun servers(ctx: Context, v: RemoteViews, cfg: pro.cslauncher.core.shortcuts.ShortcutConfig) {
        val list = savedServers()
        header(v, Kind.SERVER, if (list.isEmpty()) "none saved" else "${list.size} saved", R.drawable.ic_tile_friends)
        primary(ctx, v, "Play and open Multiplayer", R.drawable.ic_tile_play,
            ShortcutRequest(ShortcutId.QUICK_PLAY, source = "widget"), 980)
        rows(v, ctx, list.take(4).map { e ->
            val r = cachedPing(e)
            Row(R.drawable.ic_stat_game, e.name, if (r == null) "checking…" else if (r.first) "${r.second} ms" else "offline",
                ShortcutRequest(ShortcutId.QUICK_PLAY, source = "widget"))
        }, 990, if (list.isEmpty()) "No saved servers - add one in the game's Multiplayer list" else null)
    }

    private fun downloads(ctx: Context, v: RemoteViews, cfg: pro.cslauncher.core.shortcuts.ShortcutConfig) {
        val active = Services.downloads.activeBatches.value.values.maxByOrNull { it.downloadedBytes }
        header(v, Kind.DOWNLOAD, if (active == null) "idle" else "${active.finishedFiles}/${active.totalFiles}", R.drawable.ic_shortcut_downloads)
        val busy = active != null
        if (active == null) {
            primary(ctx, v, "Nothing to download", R.drawable.ic_shortcut_downloads, ShortcutRequest(ShortcutId.OPEN_DOWNLOADS, source = "widget"), 1000)
            rows(v, ctx, Services.downloads.history.value.take(3).map { e ->
                Row(R.drawable.ic_shortcut_downloads, e.batchName, "${e.files} files" + if (e.failed > 0) " · ${e.failed} failed" else "", ShortcutRequest(ShortcutId.OPEN_LOGS, source = "widget"))
            }, 1010)
            return
        }
        val mb = active.downloadedBytes / (1024 * 1024)
        val total = if (active.totalBytes > 0) " / ${active.totalBytes / (1024 * 1024)} MB" else ""
        primary(ctx, v, "$mb$total MB · ${active.finishedFiles}/${active.totalFiles}", R.drawable.ic_shortcut_downloads, ShortcutRequest(ShortcutId.OPEN_DOWNLOADS, source = "widget"), 1000)
        val name = active.currentFile?.takeLast(28) ?: "working"
        rows(v, ctx, listOf(Row(R.drawable.ic_stat_game, name, if (active.etaSeconds != null) "${active.etaSeconds}s left" else "…", ShortcutRequest(ShortcutId.OPEN_LOGS, source = "widget"))), 1020)
    }

    private fun performance(ctx: Context, v: RemoteViews, cfg: pro.cslauncher.core.shortcuts.ShortcutConfig, live: pro.cslauncher.core.shortcuts.GameBeacon?) {
        val boost = ShortcutHost.stateOf(ctx, ShortcutId.TOGGLE_BOOST)
        header(v, Kind.PERFORMANCE, if (boost) "boost on" else "balanced", R.drawable.ic_tile_boost)
        primary(ctx, v, if (boost) "FPS Boost: on" else "FPS Boost: off", R.drawable.ic_tile_boost, ShortcutRequest(ShortcutId.TOGGLE_BOOST, source = "widget"), 1030)
        val lastFps = live?.fps ?: -1
        rows(v, ctx, buildList {
            if (live != null) {
                add(Row(R.drawable.ic_shortcut_graph, if (lastFps > 0) "$lastFps fps now" else "measuring…", "heap ${if (live.heapMb > 0) "${live.heapMb} MB" else "-"}", ShortcutRequest(ShortcutId.OPEN_PERF_DASHBOARD, source = "widget")))
                add(Row(R.drawable.ic_tile_record, "scale ${live.renderScalePercent}%", live.rendererId ?: "renderer -", ShortcutRequest(ShortcutId.OPEN_PERF_DASHBOARD, source = "widget")))
            } else {
                val last = runCatching { Services.profiles.load() }.getOrNull()?.profiles?.firstOrNull()?.lastRun
                add(Row(R.drawable.ic_shortcut_graph, if (last != null) "last run ${runOutcome(last.outcome)}" else "not running", "open the log for frame stats", ShortcutRequest(ShortcutId.OPEN_LOGS, source = "widget")))
                add(Row(R.drawable.ic_tile_boost, if (boost) "fast preset for the next launch" else "balanced preset", "tap the bar to switch", ShortcutRequest(ShortcutId.TOGGLE_BOOST, source = "widget")))
            }
        }, 1040)
    }

    private fun actions(ctx: Context, v: RemoteViews, cfg: pro.cslauncher.core.shortcuts.ShortcutConfig, live: pro.cslauncher.core.shortcuts.GameBeacon?) {
        header(v, Kind.ACTIONS, if (live == null) "game closed" else "game open", R.drawable.ic_tile_record)
        primary(ctx, v, if (live?.recording == true) "Stop recording" else "Start recording", R.drawable.ic_tile_record, ShortcutRequest(ShortcutId.TOGGLE_RECORD, source = "widget"), 1050)
        buttons(v, ctx, listOf(
            Triple(R.drawable.ic_tile_boost, ShortcutRequest(ShortcutId.TOGGLE_MOUSE, source = "widget"), "Mouse"),
            Triple(R.drawable.ic_shortcut_graph, ShortcutRequest(ShortcutId.TOGGLE_CURSOR_HUD, source = "widget"), "FPS"),
            Triple(R.drawable.ic_tile_friends, ShortcutRequest(ShortcutId.OPEN_FRIENDS, source = "widget"), "Friends"),
            Triple(R.drawable.ic_tile_stop, ShortcutRequest(ShortcutId.STOP_GAME, source = "widget"), "Stop"),
        ), 1060)
    }

    private fun playtime(ctx: Context, v: RemoteViews, cfg: pro.cslauncher.core.shortcuts.ShortcutConfig) {
        val s = runCatching { Services.playtime.summarize(System.currentTimeMillis()) }.getOrNull()
        header(v, Kind.PLAYTIME, if (s?.openSinceMs != null) "playing now" else null, R.drawable.ic_shortcut_graph)
        primary(ctx, v, "${fmt(s?.todayMs ?: 0)} today", R.drawable.ic_shortcut_graph, ShortcutRequest(ShortcutId.OPEN_LOGS, source = "widget"), 1070)
        rows(v, ctx, listOf(
            Row(R.drawable.ic_shortcut_graph, "${fmt(s?.weekMs ?: 0)} this week", "${s?.sessionsWeek ?: 0} sessions", ShortcutRequest(ShortcutId.OPEN_LOGS, source = "widget")),
            Row(R.drawable.ic_stat_game, if ((s?.streakDays ?: 0) > 0) "${s?.streakDays}-day streak" else "no streak yet", "play today to keep it", ShortcutRequest(ShortcutId.QUICK_PLAY, source = "widget")),
        ), 1080)
    }

    private fun skin(ctx: Context, v: RemoteViews, cfg: pro.cslauncher.core.shortcuts.ShortcutConfig) {
        val af = runCatching { Services.accounts.load() }.getOrNull()
        val acc = af?.accounts?.firstOrNull { it.id == af.activeId } ?: af?.accounts?.firstOrNull()
        header(v, Kind.SKIN, acc?.username, R.drawable.ic_shortcut_skin)
        primary(ctx, v, "Change skin", R.drawable.ic_shortcut_skin, ShortcutRequest(ShortcutId.OPEN_SKINS, source = "widget"), 1090)
        val head = acc?.let { face(it.id) }
        if (head != null) v.setImageViewBitmap(R.id.widget_icon, head)
        rows(v, ctx, listOf(Row(R.drawable.ic_shortcut_skin, acc?.username ?: "no account", if (head != null) "own skin" else "no skin file", ShortcutRequest(ShortcutId.OPEN_ACCOUNTS, source = "widget"))), 1100)
    }

    // ---- helpers ---

    /** The servers the player saved in the instance they last played (the game's own servers.dat). */
    fun savedServers(): List<ServerEntry> = runCatching {
        val pf = Services.profiles.load()
        val p = pf.profiles.firstOrNull { it.id == pf.selectedId } ?: pf.profiles.firstOrNull() ?: return emptyList()
        ServerListStore(p.gameDir(Services.dirs)).load()
    }.getOrDefault(emptyList())

    /** Shared with the notification text so a widget and a notice never describe the same thing differently. */
    object Text { }

    fun runOutcome(o: pro.cslauncher.core.profile.RunOutcome?): String = when (o) {
        null -> "never"
        pro.cslauncher.core.profile.RunOutcome.SUCCESS -> "closed cleanly"
        pro.cslauncher.core.profile.RunOutcome.CRASHED -> "crashed"
        pro.cslauncher.core.profile.RunOutcome.FAILED_TO_START -> "did not start"
        pro.cslauncher.core.profile.RunOutcome.KILLED -> "stopped"
    }

    /** 64x64 skin PNG -> the 8x8 face, nearest-neighbour so it stays crisp and blocky. Cached per account. */
    private val headCache = mutableMapOf<String, Pair<Long, Bitmap?>>()

    private fun face(accountId: String): Bitmap? {
        val file = runCatching { pro.cslauncher.core.account.OfflineSkinStore(Services.dirs.config.resolve("offline-skins")).effectiveSkinFile(accountId) }.getOrNull()?.takeIf { java.nio.file.Files.isRegularFile(it) }
        val key = accountId
        val stamp = runCatching { java.nio.file.Files.getLastModifiedTime(file ?: return null).toMillis() }.getOrDefault(0L)
        headCache[key]?.let { if (it.first == stamp) return it.second }
        val bmp = runCatching {
            val src = BitmapFactory.decodeStream(java.nio.file.Files.newInputStream(file)) ?: return@runCatching null
            val face = Bitmap.createBitmap(src, 8, 8, 8, 8)
            val out = Bitmap.createBitmap(HEAD_PX, HEAD_PX, Bitmap.Config.ARGB_8888)
            val c = Canvas(out); val p = Paint().apply { isFilterBitmap = false }
            c.drawBitmap(face, android.graphics.Rect(0, 0, 8, 8), android.graphics.Rect(0, 0, HEAD_PX, HEAD_PX), p)
            out
        }.getOrElse { CsLog.d(TAG, "skin face: ${it.message}"); null }
        headCache[key] = stamp to bmp
        return bmp
    }

    /** Never blocks: the first paint shows "checking…" and a background ping asks for a repaint. */
    private fun cachedPing(s: ServerEntry): Pair<Boolean, Int>? {
        val now = SystemClock.elapsedRealtime()
        pingCache[s.address]?.let { (at, res) -> if (res != null && now - at < 60_000L) return res }
        pingCache[s.address] = now to null
        Thread {
            val r = runCatching {
                val st = pro.cslauncher.core.content.ServerPinger.ping(s.host, s.port, 1200)
                st.reachable to (st.latencyMs?.toInt() ?: 0)
            }.getOrNull()
            pingCache[s.address] = SystemClock.elapsedRealtime() to r
            WidgetScheduler.refreshNow()
        }.also { it.isDaemon = true }.start()
        return null
    }

    fun fmt(ms: Long): String {
        val d = Duration.ofMillis(ms.coerceAtLeast(0))
        val h = d.toHours(); val m = d.toMinutes() % 60
        return if (h > 0) "${h}h ${m}m" else if (m > 0) "${m}m" else "${d.seconds}s"
    }
}
