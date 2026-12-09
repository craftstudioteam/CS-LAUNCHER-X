package pro.cslauncher.app.friends

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import pro.cslauncher.app.R
import pro.cslauncher.app.Services
import pro.cslauncher.app.ui.MainActivity
import pro.cslauncher.core.friends.FriendNote

/**
 * CS Friends → Android notifications, with CS Launcher Plus's rules: every world invite, friend request and
 * "hosting again" note rings; chat messages only ring for pinned friends, and never for the chat open on screen.
 * Invites and hosting notes carry a Join action that starts the game straight into the world.
 */
object FriendsNotifier {
    const val CHANNEL_ID = "cs_friends"
    const val ACTION_JOIN = "cs.friends.JOIN"
    const val EXTRA_CHAT = "cs.friends.chat"
    const val EXTRA_JOIN_ADDRESS = "cs.friends.join.address"
    const val EXTRA_JOIN_ENGINE = "cs.friends.join.engine"
    const val EXTRA_JOIN_VERSION = "cs.friends.join.version"
    const val EXTRA_JOIN_HOST = "cs.friends.join.host"
    const val EXTRA_JOIN_WORLD = "cs.friends.join.world"

    @Volatile private var installed = false

    /** Once per process: keeps the slow background poll alive while signed in. */
    fun install() {
        if (installed) return
        installed = true
        ensureChannel()
        FriendsClient.setBackground(Services.friendsStore.signedIn)
    }

    fun onAccountChanged() { if (installed) FriendsClient.setBackground(Services.friendsStore.signedIn) }

    fun ensureChannel() {
        val nm = Services.app.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(NotificationChannel(CHANNEL_ID, "CS Friends", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Messages from pinned friends, world invites and friend requests"
        })
    }

    fun onNote(n: FriendNote) {
        val ring = when (n.kind) {
            FriendNote.Kind.INVITE, FriendNote.Kind.REQUEST, FriendNote.Kind.HOSTING -> true
            FriendNote.Kind.MESSAGE -> n.fromId != null && n.fromId in Services.friendsStore.pinned() && FriendsClient.openChat != n.fromId
            FriendNote.Kind.INFO -> false
        }
        if (ring) show(Services.app, n)
    }

    private fun show(ctx: Context, n: FriendNote) {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        ensureChannel()
        val id = (n.fromId ?: n.key).hashCode()
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val open = Intent(ctx, MainActivity::class.java).apply {
            action = Intent.ACTION_MAIN
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            n.fromId?.let { putExtra(EXTRA_CHAT, it) }
        }
        val b = NotificationCompat.Builder(ctx, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_friends)
            .setContentTitle(n.title.ifEmpty { "CS Friends" })
            .setContentText(n.body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(n.body))
            .setCategory(if (n.kind == FriendNote.Kind.MESSAGE) NotificationCompat.CATEGORY_MESSAGE else NotificationCompat.CATEGORY_SOCIAL)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setDefaults(Notification.DEFAULT_ALL)
            .setAutoCancel(true)
            .setContentIntent(PendingIntent.getActivity(ctx, id, open, flags))
            .setWhen(if (n.at > 0) n.at else System.currentTimeMillis())
            .setShowWhen(true)
        if (n.joinable) {
            val join = joinIntent(ctx, n.address!!, n.engine, n.version, n.fromId, n.world)
            b.addAction(R.drawable.ic_stat_friends, "Join World", PendingIntent.getActivity(ctx, id + 1, join, flags))
        }
        try { nm.notify(id, b.build()) } catch (_: SecurityException) { /* notifications turned off for the app */ }
    }

    fun joinIntent(ctx: Context, address: String, engine: String?, version: String?, hostId: String?, world: String?) =
        Intent(ctx, MainActivity::class.java).apply {
            action = ACTION_JOIN
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(EXTRA_JOIN_ADDRESS, address); putExtra(EXTRA_JOIN_ENGINE, engine); putExtra(EXTRA_JOIN_VERSION, version)
            putExtra(EXTRA_JOIN_HOST, hostId); putExtra(EXTRA_JOIN_WORLD, world)
        }
}
