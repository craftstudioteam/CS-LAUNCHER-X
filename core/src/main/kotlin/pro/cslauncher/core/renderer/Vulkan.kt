package pro.cslauncher.core.renderer

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipFile

/**
 * What a Vulkan driver really offers, as measured on the device by libcsvkdriver.so (vkCreateInstance +
 * vkGetPhysicalDeviceProperties/Features2 + extension enumeration). Nothing here comes from feature flags or
 * per-device tables: PackageManager's FEATURE_VULKAN_HARDWARE_VERSION often lags behind updated vendor drivers.
 */
@Serializable
data class VulkanReport(
    val driver: String = SYSTEM,                 // SYSTEM or TURNIP
    val error: String? = null,
    val instanceVersion: String? = null,
    val apiVersion: String? = null,
    val apiVersionRaw: Long = 0,
    val driverVersionRaw: Long = 0,
    val vendorId: Long = 0,
    val deviceId: Long = 0,
    val deviceName: String? = null,
    val extensions: List<String> = emptyList(),
    val features: Map<String, Boolean> = emptyMap(),
    val driverId: Int? = null,
    val driverName: String? = null,
    val driverInfo: String? = null,
    val graphicsQueue: Boolean = false,
) {
    val ok: Boolean get() = error == null && apiVersion != null
    val isAdreno: Boolean get() = vendorId == QUALCOMM_VENDOR_ID || deviceName?.contains("Adreno", ignoreCase = true) == true
    fun apiAtLeast(major: Int, minor: Int): Boolean {
        if (!ok) return false
        val v = apiVersionRaw
        val maj = ((v shr 22) and 0x7f).toInt(); val min = ((v shr 12) and 0x3ff).toInt()
        return maj > major || (maj == major && min >= minor)
    }
    /** Qualcomm and Mesa encode their driver version like an API version (e.g. 512.762.43). */
    val driverVersion: String get() = "${driverVersionRaw shr 22}.${(driverVersionRaw shr 12) and 0x3ff}.${driverVersionRaw and 0xfff}"
    fun has(ext: String) = ext in extensions
    fun summary(): String = if (!ok) "unavailable (${error ?: "unknown error"})"
        else "${deviceName ?: "GPU"} · Vulkan $apiVersion · driver ${driverName?.takeIf { it.isNotBlank() } ?: driverLabel(driver)} $driverVersion"

    companion object {
        const val SYSTEM = "system"
        const val TURNIP = "turnip"
        const val QUALCOMM_VENDOR_ID = 0x5143L
        private val json = Json { ignoreUnknownKeys = true; isLenient = true }
        fun parse(text: String): VulkanReport = runCatching { json.decodeFromString(serializer(), text) }
            .getOrElse { VulkanReport(error = "unreadable probe result: ${it.message?.take(120)}") }
        fun driverLabel(id: String) = if (id == TURNIP) "Mesa Turnip" else "System"
    }
}

/** What renders with Vulkan in a profile. */
enum class VulkanUse { MINECRAFT, VULKANMOD }

/**
 * Requirements, taken from the code that enforces them:
 *  * Minecraft 26.2+ (com.mojang.renderpearl.backend.vulkan.VulkanFeatureSets, "Minecraft base required"): a device
 *    with Vulkan 1.2, the extensions [MINECRAFT_EXTENSIONS] and the features [MINECRAFT_FEATURES].
 *  * VulkanMod (net.vulkanmod.vulkan.device.DeviceManager): a Vulkan 1.2 device (it chains VkPhysicalDeviceVulkan12Features
 *    and creates the device as 1.2) with VK_KHR_swapchain; releases for Minecraft 1.21.11 and newer also require
 *    VK_KHR_dynamic_rendering.
 */
object VulkanRequirements {
    val MINECRAFT_EXTENSIONS = listOf("VK_KHR_dynamic_rendering", "VK_KHR_push_descriptor", "VK_KHR_synchronization2", "VK_EXT_vertex_attribute_divisor", "VK_KHR_swapchain")
    val MINECRAFT_FEATURES = listOf("multiDrawIndirect", "drawIndirectFirstInstance", "samplerAnisotropy", "shaderDrawParameters", "timelineSemaphore",
        "hostQueryReset", "synchronization2", "dynamicRendering", "vertexAttributeInstanceRateDivisor")

    /** Empty when the driver can run [use]; otherwise human-readable missing items. */
    fun missing(use: VulkanUse, r: VulkanReport, minecraftVersion: String): List<String> {
        if (!r.ok) return listOf(r.error ?: "Vulkan is unavailable")
        val out = mutableListOf<String>()
        if (!r.apiAtLeast(1, 2)) out += "Vulkan 1.2 (the driver reports ${r.apiVersion})"
        if (!r.graphicsQueue) out += "a graphics queue"
        when (use) {
            VulkanUse.MINECRAFT -> {
                MINECRAFT_EXTENSIONS.filterNot(r::has).forEach { out += it }
                // Features are only queried when the device is 1.2+; below that the version is already the blocker.
                if (r.apiAtLeast(1, 2)) MINECRAFT_FEATURES.filter { r.features[it] != true }.forEach { out += "feature $it" }
            }
            VulkanUse.VULKANMOD -> {
                if (!r.has("VK_KHR_swapchain")) out += "VK_KHR_swapchain"
                if (vulkanModNeedsDynamicRendering(minecraftVersion) && !r.has("VK_KHR_dynamic_rendering")) out += "VK_KHR_dynamic_rendering"
            }
        }
        return out
    }

    /** VulkanMod builds for Minecraft 1.21.11 and newer (and every 26.x / snapshot after it) use dynamic rendering. */
    fun vulkanModNeedsDynamicRendering(mc: String): Boolean {
        val parts = mc.substringBefore('-').split('.').map { it.toIntOrNull() }
        if (parts.isEmpty() || parts.any { it == null }) return true            // snapshots (25w45a…) postdate 1.21.11
        val p = parts.map { it!! }
        if (p[0] >= 2) return true                                              // 26.x and later
        val minor = p.getOrElse(1) { 0 }; val patch = p.getOrElse(2) { 0 }
        return minor > 21 || (minor == 21 && patch >= 11)
    }
}

/** Requested graphics API of a profile ([pro.cslauncher.core.profile.Profile.graphicsApi]). */
object GraphicsApi {
    const val AUTO = "auto"; const val OPENGL = "opengl"; const val VULKAN = "vulkan"
    val ALL = listOf(AUTO, OPENGL, VULKAN)
}

/** Requested Vulkan driver of a profile ([pro.cslauncher.core.profile.Profile.vulkanDriver]). */
object VulkanDriverChoice {
    const val AUTO = "auto"; const val SYSTEM = VulkanReport.SYSTEM; const val TURNIP = VulkanReport.TURNIP
    val ALL = listOf(AUTO, SYSTEM, TURNIP)
}

/** Probe results available at launch. [turnip] is null when Turnip is not bundled for this ABI or not applicable. */
data class VulkanContext(val system: VulkanReport?, val turnip: VulkanReport?, val turnipDir: Path?)

data class GraphicsDecision(
    val use: VulkanUse?,                 // null: the game renders with OpenGL only
    val vulkan: Boolean,
    val driver: String? = null,          // SYSTEM or TURNIP when [vulkan]
    val reason: String,
    val warning: String? = null,         // shown before launching, does not block
    val blocking: String? = null,        // launch must not continue
)

object GraphicsPlanner {
    /**
     * @param gameHasVulkanBackend the client jar has Minecraft's own Vulkan backend (26.2+)
     * @param vulkanMods Vulkan renderer mods found in the profile (VulkanMod and forks)
     */
    fun decide(gameHasVulkanBackend: Boolean, vulkanMods: List<String>, minecraftVersion: String, requestedApi: String,
               requestedDriver: String, ctx: VulkanContext?): GraphicsDecision {
        val use = when { vulkanMods.isNotEmpty() -> VulkanUse.VULKANMOD; gameHasVulkanBackend -> VulkanUse.MINECRAFT; else -> null }
        if (use == null) return GraphicsDecision(null, false, reason = "Minecraft $minecraftVersion renders with OpenGL only (Vulkan arrived in 26.2)")
        val mods = vulkanMods.joinToString()
        if (use == VulkanUse.VULKANMOD && requestedApi == GraphicsApi.OPENGL)
            return GraphicsDecision(use, false, reason = "OpenGL requested", blocking = "$mods renders with Vulkan only. Disable it in Mods to play with OpenGL, or set Graphics API to Auto or Vulkan.")
        if (use == VulkanUse.MINECRAFT && requestedApi != GraphicsApi.VULKAN)
            return GraphicsDecision(use, false, reason = if (requestedApi == GraphicsApi.OPENGL) "OpenGL selected" else "Auto: OpenGL (Minecraft's default; choose Vulkan in the profile to use it)")

        val candidates = when (requestedDriver) {
            VulkanDriverChoice.SYSTEM -> listOf(VulkanReport.SYSTEM)
            VulkanDriverChoice.TURNIP -> listOf(VulkanReport.TURNIP)
            else -> listOf(VulkanReport.SYSTEM, VulkanReport.TURNIP)
        }
        val what = if (use == VulkanUse.VULKANMOD) mods else "Minecraft's Vulkan renderer"
        val notes = mutableListOf<String>()
        for (d in candidates) {
            val r = if (d == VulkanReport.TURNIP) ctx?.turnip else ctx?.system
            if (r == null) { notes += "${VulkanReport.driverLabel(d)} driver: ${if (d == VulkanReport.TURNIP) "not available on this device" else "not probed"}"; continue }
            if (d == VulkanReport.TURNIP && ctx?.turnipDir == null) { notes += "Mesa Turnip driver: component not installed"; continue }
            val miss = VulkanRequirements.missing(use, r, minecraftVersion)
            if (miss.isEmpty()) return GraphicsDecision(use, true, d, reason = "$what on the ${VulkanReport.driverLabel(d)} driver (${r.summary()})")
            notes += "${VulkanReport.driverLabel(d)} driver (${r.deviceName ?: "GPU"}, Vulkan ${r.apiVersion ?: "-"}) lacks ${miss.take(4).joinToString()}${if (miss.size > 4) " and ${miss.size - 4} more" else ""}"
        }
        val detail = notes.joinToString("; ")
        return when (use) {
            VulkanUse.MINECRAFT -> GraphicsDecision(use, false, reason = "Vulkan requirements not met",
                warning = "Vulkan cannot run here, so Minecraft uses OpenGL. $detail")
            VulkanUse.VULKANMOD -> GraphicsDecision(use, false, reason = "Vulkan requirements not met",
                blocking = "$mods cannot run on this device: $detail. Disable the Vulkan-only mod to play with OpenGL, or choose a compatible Vulkan driver.")
        }
    }
}

/** Features of a Minecraft client jar that change how it must be launched. Cached by path, size and mtime. */
object ClientJarFeatures {
    private val cache = ConcurrentHashMap<String, Boolean>()
    /** 26.2+ accept `--graphicsBackend default|opengl|vulkan` and contain Mojang's Vulkan backend. */
    fun hasGraphicsBackend(jar: Path): Boolean {
        if (!Files.isRegularFile(jar)) return false
        val key = "$jar|${Files.size(jar)}|${Files.getLastModifiedTime(jar).toMillis()}"
        return cache.getOrPut(key) {
            runCatching {
                ZipFile(jar.toFile()).use { z ->
                    val e = z.getEntry("net/minecraft/client/main/Main.class") ?: return@use false
                    val bytes = z.getInputStream(e).use { it.readBytes() }
                    indexOf(bytes, "graphicsBackend".toByteArray()) >= 0
                }
            }.getOrDefault(false)
        }
    }
    private fun indexOf(h: ByteArray, n: ByteArray): Int {
        outer@ for (i in 0..h.size - n.size) { for (j in n.indices) if (h[i + j] != n[j]) continue@outer; return i }
        return -1
    }
}
