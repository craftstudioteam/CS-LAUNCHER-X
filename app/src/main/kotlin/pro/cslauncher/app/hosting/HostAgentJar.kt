package pro.cslauncher.app.hosting

import android.content.Context
import pro.cslauncher.app.Services
import pro.cslauncher.core.util.FsUtil
import java.io.File

/**
 * The CS host agent (`:hostagent`, packed into the APK as an asset): a Java agent that lets a world opened to LAN take
 * the player limit chosen in the hosting settings, and on 26.x prints the publish/stop lines the host log reader
 * watches. Copied to the cache when the APK's copy differs.
 */
object HostAgentJar {
    const val ASSET = "hostagent/cs-host-agent.jar"

    /** The jar on disk, refreshed from the APK when needed. Throws when the asset is missing. */
    @Synchronized fun ensure(ctx: Context): File {
        val bytes = ctx.assets.open(ASSET).use { it.readBytes() }
        val out = Services.dirs.cache.resolve("hostagent").resolve("cs-host-agent.jar").toFile()
        if (!(out.isFile && out.length() == bytes.size.toLong() && out.readBytes().contentEquals(bytes))) {
            out.parentFile?.mkdirs()
            FsUtil.writeAtomic(out.toPath(), bytes)
        }
        return out
    }
}
