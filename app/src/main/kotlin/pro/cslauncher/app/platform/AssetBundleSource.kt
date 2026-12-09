package pro.cslauncher.app.platform

import android.content.res.AssetManager
import pro.cslauncher.core.runtime.AutoProvisioner
import pro.cslauncher.core.runtime.BundleIndex
import pro.cslauncher.core.runtime.BundleSource
import pro.cslauncher.core.util.CsLog
import java.io.FileNotFoundException
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipFile

/**
 * Reads the runtimes/components the build packed into assets/bundled/<abi>/.
 *
 * The Java runtimes are large uncompressed (stored) assets. Some phones' AssetManager refuses to open those
 * ("FileNotFoundException: bundled/arm64-v8a/runtimes/jre21.tar.xz" although the file is in the APK), so when
 * AssetManager fails the entry is read straight from the installed APK file ([apkPath]) with java.util.zip.
 */
class AssetBundleSource(private val assets: AssetManager, private val apkPath: String? = null) : BundleSource {
    private val cache = HashMap<String, BundleIndex?>()

    @Synchronized override fun index(abi: String): BundleIndex? = cache.getOrPut(abi) {
        val text = runCatching { assets.open("bundled/$abi/index.json").bufferedReader().use { it.readText() } }.getOrNull()
            ?: runCatching { openFromApk("bundled/$abi/index.json")?.bufferedReader()?.use { it.readText() } }.getOrNull()
        text?.let(AutoProvisioner::parseIndex)
    }

    override fun open(abi: String, file: String): InputStream {
        require(!file.contains("..") && !file.startsWith("/")) { "Bad bundled path $file" }
        val path = "bundled/$abi/$file"
        val first = try { return assets.open(path, AssetManager.ACCESS_STREAMING) } catch (e: IOException) { e }
        CsLog.w("Provision", "AssetManager could not open $path (${first.message}); reading it from the APK file")
        return try { openFromApk(path) } catch (e: IOException) { first.addSuppressed(e); null }
            ?: throw FileNotFoundException("$path is not readable from the APK: ${first.message}")
    }

    /** The entry `assets/<path>` of the installed APK, or null when it is not there. Closing the stream closes the zip. */
    private fun openFromApk(path: String): InputStream? {
        val apk = apkPath ?: return null
        val zip = ZipFile(apk)
        val entry = zip.getEntry("assets/$path") ?: run { zip.close(); return null }
        val raw = zip.getInputStream(entry)
        return object : FilterInputStream(raw) {
            override fun close() { try { super.close() } finally { zip.close() } }
        }
    }
}
