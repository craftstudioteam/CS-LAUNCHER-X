package pro.cslauncher.app.friends

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import pro.cslauncher.app.R
import pro.cslauncher.app.Services
import pro.cslauncher.core.friends.FriendsStore
import pro.cslauncher.core.friends.HostSettings
import pro.cslauncher.core.friends.JoinArgs
import pro.cslauncher.core.util.CsLog
import java.io.File

/** The launch-time half of CS Friends: Join World arguments, the hosted world's server icon, the shared skin. */
object FriendsLaunch {
    private const val TAG = "FriendsLaunch"
    /** Marks a `server-icon.png` this launcher wrote (one the player put there themselves is never replaced). */
    private const val ICON_MARK = ".cs-server-icon"

    data class Join(val address: String, val gameArgs: List<String>, val message: String?)

    /**
     * Takes the pending Join World for this launch (always cleared), puts the right protocol translator in place for a
     * cross-version join, and returns the client arguments that connect straight to the world. Blocking (network).
     */
    fun takeJoin(gameDir: File, mcVersion: String, loader: String): Join? {
        val j = Services.friendsStore.consumePendingJoin() ?: return null
        val msg = j.version?.takeIf { it.isNotBlank() }?.let { hv ->
            Services.crossVersion.prepare(gameDir.toPath(), mcVersion, loader, hv.trim()).message
        }
        CsLog.i(TAG, "joining ${j.address} (host ${j.version ?: "?"}, this profile $mcVersion/$loader)")
        return Join(j.address, JoinArgs.gameArgs(j.address, mcVersion), msg)
    }

    /** Remembers a Join World for the next launch (3 minutes). */
    fun setPendingJoin(address: String, version: String?, hostId: String?) {
        Services.friendsStore.setPendingJoin(FriendsStore.PendingJoin(address.trim(), System.currentTimeMillis(), version?.trim()?.ifEmpty { null }, hostId))
        hostId?.let { Services.friendsStore.rememberHost(it) }
    }

    /**
     * Writes `server-icon.png` (64×64) into the game folder: the integrated server shows it in friends' server lists
     * when a world is opened to LAN. Source per the hosting settings: the CS logo, the profile icon, or
     * `cs-server-icon-custom.png` in the game folder.
     */
    fun writeServerIcon(ctx: Context, gameDir: File, profileIcon: String?, fileName: String = "server-icon.png") {
        try {
            val out = File(gameDir, fileName); val mark = File(gameDir, if (fileName == "server-icon.png") ICON_MARK else ".$fileName.cs")
            if (out.isFile && !mark.isFile) return   // the player's own icon
            // X uses the built-in icon. Existing player-owned server-icon files are never replaced.
            val mode = HostSettings.ICON_CS
            val src: Bitmap? = when (mode) {
                HostSettings.ICON_CUSTOM -> File(gameDir, HostSettings.CUSTOM_ICON).takeIf { it.isFile }?.let { BitmapFactory.decodeFile(it.absolutePath) }
                HostSettings.ICON_PROFILE -> profileIcon?.let { File(it) }?.takeIf { it.isFile }?.let { BitmapFactory.decodeFile(it.absolutePath) }
                else -> null
            } ?: BitmapFactory.decodeResource(ctx.resources, R.drawable.cs_logo)
            src ?: return
            val icon = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
            // Centre-crop to a square, then scale to 64×64
            val side = minOf(src.width, src.height)
            val from = Rect((src.width - side) / 2, (src.height - side) / 2, (src.width + side) / 2, (src.height + side) / 2)
            Canvas(icon).drawBitmap(src, from, Rect(0, 0, 64, 64), Paint(Paint.FILTER_BITMAP_FLAG))
            gameDir.mkdirs()
            val tmp = File(gameDir, "$fileName.part")
            tmp.outputStream().use { icon.compress(Bitmap.CompressFormat.PNG, 100, it) }
            if (!tmp.renameTo(out)) { out.delete(); tmp.renameTo(out) }
            mark.writeText("written by CS Launcher X (World hosting → Server icon)\n")
        } catch (e: Exception) { CsLog.w(TAG, "server icon: ${e.message}") }
    }

    /**
     * Publishes an offline account's skin/cape through the CS account (when signed in) so friends on either CS launcher
     * see it. Returns the published (skin, cape) hashes, or nulls when not signed in / it failed (the game then serves
     * the textures from the phone, which only this player sees).
     */
    fun publishSkin(mcName: String, uuid: String, skin: File?, slim: Boolean, cape: File?): Pair<String?, String?> {
        val token = Services.friendsStore.token() ?: return null to null
        val skinBytes = skin?.takeIf { it.isFile }?.readBytes()
        val capeBytes = cape?.takeIf { it.isFile }?.readBytes()
        if (skinBytes == null && capeBytes == null) return null to null
        return try { Services.remoteSkins.publish(token, mcName, uuid, skinBytes, slim, capeBytes) }
        catch (e: Exception) { CsLog.w(TAG, "skin publish: ${e.message}"); null to null }
    }
}
