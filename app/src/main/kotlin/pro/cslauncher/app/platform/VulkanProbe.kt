package pro.cslauncher.app.platform

import android.os.Build
import pro.cslauncher.app.BuildConfig
import pro.cslauncher.app.Services
import pro.cslauncher.core.renderer.VulkanContext
import pro.cslauncher.core.renderer.VulkanReport
import pro.cslauncher.core.util.CsLog
import java.io.File
import java.nio.file.Files
import java.nio.file.Path

/**
 * Measures what the Vulkan drivers of this device really offer (libcsvkdriver.so creates a Vulkan instance and reads
 * the device's properties, extensions and features). Two drivers are probed:
 *  * system: the vendor driver behind the platform loader,
 *  * turnip: the bundled Mesa Turnip driver (Adreno GPUs, arm64), opened through libadrenotools.
 *
 * Results are cached per launcher build and Android build fingerprint (a system update can bring a new GPU driver).
 * Loading a GPU driver into the launcher process is not free of risk, so the Turnip probe writes a marker first: if
 * the process dies during the probe, the next start reports that instead of trying again.
 */
object VulkanProbe {
    const val TURNIP_COMPONENT = "turnip"
    private const val TURNIP_SO = "libvulkan_freedreno.so"

    private val native: Boolean by lazy { runCatching { System.loadLibrary("csvkdriver"); true }.getOrElse { CsLog.w("Vulkan", "libcsvkdriver: ${it.message}"); false } }
    @JvmStatic private external fun nativeProbe(driver: Int, hookDir: String?, turnipDir: String?): String

    private val lock = Any()
    @Volatile private var systemReport: VulkanReport? = null
    @Volatile private var turnipReport: VulkanReport? = null
    @Volatile private var turnipProbed = false

    private val dir: File get() = File(Services.app.filesDir, "vulkan").apply { mkdirs() }
    private val stamp: String get() = "${BuildConfig.VERSION_NAME}|${Build.FINGERPRINT}"

    /** Library directory of the installed Turnip component, or null (not bundled for this ABI / not installed yet). */
    fun turnipDir(): Path? = runCatching {
        Services.components.list().firstOrNull { it.manifest.id == TURNIP_COMPONENT && it.manifest.abi == Services.abi }
            ?.libDir?.takeIf { Files.isRegularFile(it.resolve(TURNIP_SO)) }
    }.getOrNull()

    /** The vendor driver. Never null; [VulkanReport.error] explains a failure. Blocking (tens of ms); call off the UI thread. */
    fun system(): VulkanReport = systemReport ?: synchronized(lock) {
        systemReport ?: cached("system")?.also { systemReport = it } ?: run(0, null).also { systemReport = it; store("system", it) }
    }

    /**
     * The bundled Turnip driver, or null when it does not apply: no component for this ABI, or the GPU is not an Adreno
     * (Turnip drives Adreno 6xx/7xx only). Blocking; call off the UI thread.
     */
    fun turnip(): VulkanReport? {
        if (turnipProbed) return turnipReport
        synchronized(lock) {
            if (turnipProbed) return turnipReport
            val sys = system()
            val tdir = turnipDir()
            val r: VulkanReport? = when {
                tdir == null -> null
                !sys.isAdreno && sys.ok -> null
                else -> cached("turnip") ?: guardedTurnip(tdir)
            }
            turnipReport = r; turnipProbed = true
            return r
        }
    }

    /** Turnip result without probing: this process' result, the cached one, or a previous crash. Null if never tested. */
    fun turnipKnown(): VulkanReport? {
        if (turnipProbed) return turnipReport
        val marker = File(dir, "turnip.pending")
        if (marker.exists() && runCatching { marker.readText().trim() }.getOrNull() == stamp)
            return VulkanReport(driver = VulkanReport.TURNIP, error = "the Turnip test stopped the launcher last time")
        return cached("turnip")
    }

    /** True when Turnip can be offered at all: the component is installed and the GPU is (or may be) an Adreno. */
    fun turnipApplicable(): Boolean = turnipDir() != null && (system().let { it.isAdreno || !it.ok })

    fun context(): VulkanContext = VulkanContext(system(), turnip(), turnipDir())

    /** Forgets cached results (Settings > Renderer > test again). The crash marker is kept unless [clearCrash]. */
    fun reset(clearCrash: Boolean = false) = synchronized(lock) {
        systemReport = null; turnipReport = null; turnipProbed = false
        File(dir, "system.json").delete(); File(dir, "turnip.json").delete()
        if (clearCrash) File(dir, "turnip.pending").delete()
    }

    private fun guardedTurnip(tdir: Path): VulkanReport {
        val marker = File(dir, "turnip.pending")
        if (marker.exists() && marker.readText().trim() == stamp)
            return VulkanReport(driver = VulkanReport.TURNIP, error = "the Turnip test stopped the launcher last time, so Turnip is turned off on this device (Renderer settings can test it again)")
        marker.writeText(stamp)
        val r = run(1, tdir.toAbsolutePath().toString())
        marker.delete()
        store("turnip", r)
        return r
    }

    private fun run(driver: Int, turnipDir: String?): VulkanReport {
        if (!native) return VulkanReport(driver = if (driver == 1) VulkanReport.TURNIP else VulkanReport.SYSTEM, error = "the Vulkan probe library is missing from this build")
        val t0 = System.nanoTime()
        val json = runCatching { nativeProbe(driver, Services.app.applicationInfo.nativeLibraryDir, turnipDir) }.getOrElse { "{\"error\":\"${it.javaClass.simpleName}\"}" }
        val r = VulkanReport.parse(json).let { if (driver == 1) it.copy(driver = VulkanReport.TURNIP) else it }
        CsLog.i("Vulkan", "probe ${r.driver} in ${(System.nanoTime() - t0) / 1_000_000} ms: ${r.summary()}")
        return r
    }

    private fun cached(name: String): VulkanReport? = runCatching {
        val f = File(dir, "$name.json"); if (!f.exists()) return null
        val lines = f.readText().split('\n', limit = 2)
        if (lines.size < 2 || lines[0] != stamp) null else VulkanReport.parse(lines[1])
    }.getOrNull()

    private fun store(name: String, r: VulkanReport) {
        runCatching {
            val json = pro.cslauncher.core.util.CsJson.encodeToString(VulkanReport.serializer(), r)
            File(dir, "$name.json").writeText(stamp + "\n" + json)
        }
    }
}
