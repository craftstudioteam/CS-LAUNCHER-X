package pro.cslauncher.app.shortcut

import android.content.Context
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.os.Build
import androidx.annotation.RequiresApi
import pro.cslauncher.app.Services
import pro.cslauncher.core.shortcuts.ShortcutId
import pro.cslauncher.core.shortcuts.ShortcutLinks
import pro.cslauncher.core.shortcuts.ShortcutPolicy
import pro.cslauncher.core.shortcuts.ShortcutRequest
import pro.cslauncher.core.util.CsLog

/**
 * The long-press (and pinned) app shortcuts, published from the catalog instead of only from XML.
 *
 * Why dynamic at all: the static list in `res/xml/shortcuts.xml` is fixed at build time, while what is worth a
 * shortcut here is what this phone actually has - the instances the player made. So the first slots come from the
 * player's own order in Settings, and the remaining ones are one per instance ("Play 1.20.1 SMP"), which is also
 * what makes "Add to Home screen" on an instance useful.
 *
 * An action the player switched off, or that is unavailable right now, is not silently hidden from the picker in the
 * launcher's own settings page - it is listed there with the reason - but it never becomes a launcher shortcut that
 * would do nothing.
 */
object DynamicShortcuts {
    const val TAG = "Shortcut"
    private const val MAX = 5
    const val EXTRA_PIN = "cs.shortcut.pin"

    fun publish(ctx: Context) {
        if (Build.VERSION.SDK_INT < 25) return
        runCatching {
            val cfg = ShortcutHost.config()
            val live = ShortcutHost.liveGame(ctx) != null
            val profiles = runCatching { Services.profiles.load().profiles }.getOrDefault(emptyList())
            val wanted = cfg.dynamicIds(MAX)
            val acts = wanted.filter { ShortcutPolicy.verdict(it, cfg, gameRunning = live, hasProfile = profiles.isNotEmpty()).ok || it in ALWAYS }.take(4)
            val slots: List<ShortcutInfo> = acts.mapNotNull { info(ctx, ShortcutRequest(it, source = "shortcut")) }
            val perProfile: List<ShortcutInfo> = profiles.take(MAX - slots.size).mapNotNull { p ->
                info(ctx, ShortcutRequest(ShortcutId.PLAY_PROFILE, p.id, source = "shortcut"),
                    id = "profile:${p.id}", title = "Play ${p.name}", short = p.name.take(10),
                    desc = "Minecraft ${p.effectiveVersionId}")
            }
            val all: List<ShortcutInfo> = (slots + perProfile).take(MAX)
            val mgr: ShortcutManager = ctx.getSystemService(ShortcutManager::class.java) ?: return
            val current: List<ShortcutInfo> = mgr.dynamicShortcuts
            if (current.size == all.size && current.map { it.id } == all.map { it.id }) return
            mgr.dynamicShortcuts = all
            CsLog.i("Shortcut", "published ${all.size} app shortcuts")
        }.onFailure { CsLog.d("Shortcut", "publish: ${it.message}") }
    }

    private val ALWAYS = setOf(ShortcutId.QUICK_PLAY, ShortcutId.OPEN_WORLDS, ShortcutId.OPEN_SHORTCUTS)

    private fun info(ctx: Context, req: ShortcutRequest, id: String = "act:${req.id.api}", title: String = req.id.title,
                     short: String = req.id.title.take(10), desc: String? = req.id.hint): ShortcutInfo? {
        if (Build.VERSION.SDK_INT < 25) return null
        return build(ctx, id, title, short, desc, req)
    }

    @RequiresApi(25)
    private fun build(ctx: Context, id: String, title: String, short: String, desc: String?, req: ShortcutRequest): ShortcutInfo =
        ShortcutInfo.Builder(ctx, id)
            .setShortLabel(title)
            .setLongLabel(if (desc != null && desc.length < 40) "$title - $desc" else title)
            .setIcon(Icon.createWithResource(ctx, ShortcutIcons.drawableFor(req.id)))
            .setIntent(android.content.Intent(ctx, ShortcutActivity::class.java)
                .setAction(ShortcutIntents.ACTION_RUN)
                .putExtra(ShortcutIntents.EXTRA_REQUEST, ShortcutLinks.uri(req))
                .putExtra(ShortcutIntents.EXTRA_SOURCE, "shortcut"))
            .build()

    /**
     * "Add to Home screen" for one instance: the system asks the player to confirm, then drops the icon on the
     * desktop. Returns false (and the caller says so) on a launcher or ROM that will not do it.
     */
    @RequiresApi(26)
    fun requestPin(ctx: Context, profileId: String, name: String): Boolean = runCatching {
        val mgr: ShortcutManager = ctx.getSystemService(ShortcutManager::class.java) ?: return false
        val req = ShortcutRequest(if (profileId.isEmpty()) ShortcutId.QUICK_PLAY else ShortcutId.PLAY_PROFILE, profileId.takeIf { it.isNotEmpty() }, source = "pin")
        val si = ShortcutInfo.Builder(ctx, if (profileId.isEmpty()) "pin:quick_play" else "pin:profile:$profileId")
            .setShortLabel(if (profileId.isEmpty()) name else "Play $name")
            .setIcon(Icon.createWithResource(ctx, ShortcutIcons.drawableFor(req.id)))
            .setIntent(android.content.Intent(ctx, ShortcutActivity::class.java).setAction(ShortcutIntents.ACTION_RUN)
                .putExtra(ShortcutIntents.EXTRA_REQUEST, ShortcutLinks.uri(req)))
            .build()
        mgr.requestPinShortcut(si, null)
    }.getOrDefault(false)

    fun clear() {
        if (Build.VERSION.SDK_INT < 25) return
        runCatching { Services.app.getSystemService(ShortcutManager::class.java)?.removeAllDynamicShortcuts() }
    }
}

/** Short alias used by the UI, so a settings switch and a profile save both say `Shortcuts.publish()`. */
object Shortcuts {
    fun publish() = DynamicShortcuts.publish(pro.cslauncher.app.Services.app)
    fun clearAll() = DynamicShortcuts.clear()
}
