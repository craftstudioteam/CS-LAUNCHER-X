package pro.cslauncher.app.engine

import android.content.Context
import android.content.Intent
import pro.cslauncher.core.account.Account
import pro.cslauncher.core.account.AccountType
import pro.cslauncher.core.account.LaunchSession
import pro.cslauncher.core.account.OfflineSkinStore
import pro.cslauncher.core.engine.CsEngineAccount
import pro.cslauncher.core.engine.CsEngineLaunchRequest
import pro.cslauncher.core.engine.CsEngineSpec
import pro.cslauncher.core.profile.Profile
import java.io.File
import java.io.IOException
import java.security.SecureRandom

/**
 * Builds the intent that starts a CS Engine profile: the `cs_launch` request (engine home, the profile's own game
 * folder, shared resources, renderer, resolution scale, skin, a pending friends Join World) plus the account.
 *
 * Microsoft accounts go in a random-named session file (mode 0600, removed after two minutes) that only the engine
 * reads; the token never appears in the intent or logs. Every other account plays with its name (`offline_name`).
 */
object CsEngineLaunch {
    const val EXTRA_LAUNCH = "cs_launch"
    const val EXTRA_PROFILE = "cs_profile"
    const val EXTRA_ACCOUNT_NAME = "cs_account_name"
    const val EXTRA_ACCOUNT_ID = "cs_account_id"
    const val EXTRA_ACCOUNT_MICROSOFT = "cs_account_microsoft"
    const val EXTRA_CONTROLS = "cs_controls"
    const val EXTRA_PLAYER_SKIN = "cs_player_skin"

    /** The profile's game folder with every folder the engine uses; stray `.hmod` files in `mods/` are moved over. */
    fun prepareGameHome(dir: File) {
        CsEngineSpec.GAME_HOME_DIRS.forEach { File(dir, it).mkdirs() }
        File(dir, "mods").listFiles()?.forEach { f ->
            if (f.isFile && (f.name.endsWith(".hmod") || f.name.endsWith(".hmod.disabled"))) {
                val target = File(dir, "horizon-mods/${f.name}")
                if (!target.exists()) f.renameTo(target)
            }
        }
    }

    /** A Microsoft account with a real Minecraft profile (otherwise the engine would reject the session). */
    fun hasMinecraftProfile(account: Account, session: LaunchSession?): Boolean =
        account.type == AccountType.MICROSOFT && session != null && session.accessToken.length > 20 && session.accessToken != "0" &&
            !account.uuid.startsWith("00000000-0000-0000-0000")

    @Throws(IOException::class)
    fun intent(ctx: Context, profile: Profile, gameDir: File, account: Account, session: LaunchSession?, accountSkins: OfflineSkinStore?,
               server: String?, controlsLayoutId: String): Intent {
        prepareGameHome(gameDir)
        runCatching { pro.cslauncher.app.friends.FriendsLaunch.writeServerIcon(ctx, gameDir, null, "cs-server-icon.png") }
        val engineData = CsEngine.stageEngineData(ctx)
        val microsoft = hasMinecraftProfile(account, session)
        val sessionFile = if (microsoft) writeSessionFile(ctx, CsEngineAccount.Microsoft(account.username, account.uuid, session!!.accessToken,
            account.xuid?.takeIf { it != "0" })) else null
        val skin = CsEngineSkins(gameDir, account.id, accountSkins).resolve()
        val req = CsEngineLaunchRequest(
            home = CsEngine.home(ctx).absolutePath, cache = CsEngine.cacheDir(ctx).apply { mkdirs() }.absolutePath,
            gameHome = gameDir.absolutePath, resources = CsEngine.resourcesDir(ctx).absolutePath, engineData = engineData.absolutePath,
            sessionFile = sessionFile?.absolutePath, offlineName = if (microsoft) null else account.username,
            server = server, renderer = profile.engineRenderer, renderScale = profile.engineRenderScale,
            skin = skin.skinPath, skinModel = skin.model, cape = skin.capePath)
        return Intent(ctx, CsEngineGameActivity::class.java)
            .putExtra(EXTRA_LAUNCH, req.toJson())
            .putExtra(EXTRA_PROFILE, profile.id)
            .putExtra(EXTRA_ACCOUNT_NAME, account.username)
            .putExtra(EXTRA_ACCOUNT_ID, account.id)
            .putExtra(EXTRA_ACCOUNT_MICROSOFT, microsoft)
            .putExtra(EXTRA_CONTROLS, controlsLayoutId)
            .putExtra(EXTRA_PLAYER_SKIN, skin.skin?.absolutePath)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
    }

    private fun writeSessionFile(ctx: Context, a: CsEngineAccount.Microsoft): File {
        val dir = CsEngine.sessionsDir(ctx)
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Cannot create $dir")
        val now = System.currentTimeMillis()
        dir.listFiles()?.forEach { if (now - it.lastModified() > 120_000L) it.delete() }
        val rnd = ByteArray(12).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        val file = File(dir, "session-$rnd.json")
        file.writeText(CsEngineLaunchRequest.sessionJson(a))
        file.setReadable(false, false); file.setWritable(false, false)
        file.setReadable(true, true); file.setWritable(true, true)
        return file
    }
}
