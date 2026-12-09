package pro.cslauncher.app.engine

import kotlinx.serialization.Serializable
import pro.cslauncher.core.account.OfflineSkinStore
import pro.cslauncher.core.account.SkinImages
import pro.cslauncher.core.util.CsJson
import pro.cslauncher.core.util.FsUtil
import java.io.File

/**
 * Skin & cape of a CS Engine profile. A profile may pick its own skin/cape (kept in `<game folder>/cs-skin/`);
 * otherwise it uses the account's skin from the launcher (Accounts → skin). The engine gets the PNG paths in the launch
 * request and again on every change in game (`nativeHostSkin`). Microsoft accounts keep their official skin in the
 * engine (it only fills a missing cape), exactly as in CS Launcher Plus.
 */
class CsEngineSkins(private val gameDir: File, private val accountId: String?, private val accountSkins: OfflineSkinStore?) {
    @Serializable data class Meta(val slim: Boolean = false, val capeOff: Boolean = false)
    data class Selection(val skin: File?, val slim: Boolean, val cape: File?, val ownSkin: Boolean, val ownCape: Boolean, val capeOff: Boolean) {
        val skinPath: String get() = skin?.absolutePath.orEmpty()
        val model: String get() = if (slim) "slim" else "classic"
        val capePath: String get() = if (capeOff) "" else cape?.absolutePath.orEmpty()
    }

    private val dir = File(gameDir, "cs-skin")
    private val skinFile = File(dir, "skin.png")
    private val capeFile = File(dir, "cape.png")
    private val metaFile = File(dir, "skin.json")

    private fun meta(): Meta = runCatching { CsJson.decodeFromString(Meta.serializer(), metaFile.readText()) }.getOrDefault(Meta())
    private fun writeMeta(m: Meta) = FsUtil.writeAtomic(metaFile.toPath(), CsJson.encodeToString(Meta.serializer(), m))

    @Synchronized fun resolve(): Selection {
        val m = meta()
        val own = skinFile.isFile
        val accSkin = accountId?.let { (if (it.startsWith("offline-")) accountSkins?.effectiveSkinFile(it) else accountSkins?.skinFile(it))?.toFile() }
        val accSlim = accountId?.let { accountSkins?.effectiveSlim(it) } ?: false
        val ownCape = capeFile.isFile
        val accCape = accountId?.let { (if (it.startsWith("offline-")) accountSkins?.effectiveCapeFile(it) else accountSkins?.capeFile(it))?.toFile() }
        return Selection(if (own) skinFile else accSkin, if (own) m.slim else accSlim, if (ownCape) capeFile else accCape, own, ownCape, m.capeOff)
    }

    @Synchronized fun setSkin(png: ByteArray, slim: Boolean) {
        SkinImages.skinProblem(png)?.let { throw IllegalArgumentException(it) }
        dir.mkdirs(); FsUtil.writeAtomic(skinFile.toPath(), png); writeMeta(meta().copy(slim = slim))
    }
    @Synchronized fun setSlim(slim: Boolean) { if (skinFile.isFile) writeMeta(meta().copy(slim = slim)) }
    @Synchronized fun setCape(png: ByteArray) {
        SkinImages.capeProblem(png)?.let { throw IllegalArgumentException(it) }
        dir.mkdirs(); FsUtil.writeAtomic(capeFile.toPath(), png); writeMeta(meta().copy(capeOff = false))
    }
    /** Back to the account's skin. */
    @Synchronized fun clearSkin() { skinFile.delete(); writeMeta(meta().copy(slim = false)) }
    /** Hide every cape (own and the account's) or show them again. */
    @Synchronized fun setCapeOff(off: Boolean) { dir.mkdirs(); writeMeta(meta().copy(capeOff = off)) }
    @Synchronized fun clearCape() { capeFile.delete() }
}
