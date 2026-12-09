package pro.cslauncher.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import pro.cslauncher.app.platform.VulkanProbe
import pro.cslauncher.app.ui.theme.*
import pro.cslauncher.core.profile.Profile
import pro.cslauncher.core.renderer.*

/** Measured driver state shown in the profile editor and Settings. */
data class VulkanUiState(val system: VulkanReport? = null, val turnip: VulkanReport? = null, val turnipApplicable: Boolean = false, val testing: Boolean = false)

/** Loads the vendor driver report (probing once, off the UI thread) and any known Turnip result. */
@Composable
fun rememberVulkanState(): MutableState<VulkanUiState> {
    val st = remember { mutableStateOf(VulkanUiState()) }
    LaunchedEffect(Unit) {
        st.value = withContext(Dispatchers.IO) {
            runCatching { VulkanUiState(VulkanProbe.system(), VulkanProbe.turnipKnown(), VulkanProbe.turnipApplicable()) }.getOrElse { VulkanUiState(VulkanReport(error = it.message)) }
        }
    }
    return st
}

/** One line per driver: what it is and whether it can run [use] (null = only show the driver). */
@Composable
fun VulkanDriverLines(st: VulkanUiState, use: VulkanUse?, mcVersion: String) {
    val p = LocalPalette.current
    @Composable fun line(label: String, r: VulkanReport?, empty: String) {
        val miss = if (r == null || use == null) null else VulkanRequirements.missing(use, r, mcVersion)
        val (tag, color) = when {
            r == null -> "—" to p.textMuted
            !r.ok -> "UNAVAILABLE" to p.danger
            miss == null -> "VULKAN ${r.apiVersion}" to p.accent
            miss.isEmpty() -> "READY" to p.success
            else -> "MISSING" to p.warning
        }
        Column(Modifier.fillMaxWidth().padding(top = 6.dp)) {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text(label, color = p.text, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Text(tag, color = color, fontSize = 10.sp, fontWeight = FontWeight.Bold)
            }
            Text(when {
                r == null -> empty
                !r.ok -> r.error ?: "unavailable"
                miss.isNullOrEmpty() -> r.summary()
                else -> "${r.summary()} — lacks ${miss.take(5).joinToString()}${if (miss.size > 5) " +${miss.size - 5}" else ""}"
            }, color = p.textMuted, fontSize = 10.sp, lineHeight = 13.sp)
        }
    }
    line("System driver", st.system, "Measuring…")
    if (st.turnipApplicable || st.turnip != null) line("Mesa Turnip (bundled)", st.turnip, "Not tested yet. Tap Test Turnip (takes a second).")
}

/** Graphics API + Vulkan driver of a profile. */
@Composable
fun GraphicsApiSection(e: Profile, onChange: (Profile) -> Unit) {
    val p = LocalPalette.current
    val st = rememberVulkanState()
    val scope = rememberCoroutineScope()
    var picker by remember { mutableStateOf<String?>(null) }
    // Minecraft 26.2+ has its own Vulkan renderer; older versions only reach Vulkan through a Vulkan mod.
    val hasBackend = remember(e.versionId) { modernVersion(e.versionId) }
    val use = if (hasBackend) VulkanUse.MINECRAFT else VulkanUse.VULKANMOD
    PanelSection("Graphics API", "eye") {
        val apiLabel = mapOf(GraphicsApi.AUTO to "Automatic", GraphicsApi.OPENGL to "OpenGL", GraphicsApi.VULKAN to "Vulkan")
        PickerField("Graphics API", apiLabel[e.graphicsApi] ?: e.graphicsApi, icon = "eye",
            detail = when (e.graphicsApi) {
                GraphicsApi.VULKAN -> if (hasBackend) "Minecraft's own Vulkan renderer; falls back to OpenGL if the driver cannot run it" else "Minecraft ${e.versionId} has no Vulkan renderer; install VulkanMod for Vulkan"
                GraphicsApi.OPENGL -> "OpenGL through the selected renderer (MobileGlues, GL4ES…)"
                else -> "OpenGL, or Vulkan when a Vulkan mod (VulkanMod) is installed"
            }) { picker = "api" }
        if (picker == "api") PickerDialog("Graphics API", listOf(
            PickOption(GraphicsApi.AUTO, "Automatic", "OpenGL (Minecraft's default). Profiles with VulkanMod render with Vulkan.", icon = "bolt", recommended = true),
            PickOption(GraphicsApi.OPENGL, "OpenGL", "Always OpenGL through the renderer above.", icon = "eye"),
            PickOption(GraphicsApi.VULKAN, "Vulkan", if (hasBackend) "Minecraft 26.2+ draws with Vulkan directly — no OpenGL translation." else "Needs Minecraft 26.2 or newer (or VulkanMod).",
                badge = if (hasBackend) "26.2+" else "NOT ${e.versionId}".take(16), badgeColor = if (hasBackend) p.accent else p.warning, icon = "star"),
        ), e.graphicsApi, { onChange(e.copy(graphicsApi = it)) }, { picker = null }, icon = "eye")

        val drvLabel = mapOf(VulkanDriverChoice.AUTO to "Automatic", VulkanDriverChoice.SYSTEM to "System driver", VulkanDriverChoice.TURNIP to "Mesa Turnip")
        PickerField("Vulkan driver", drvLabel[e.vulkanDriver] ?: e.vulkanDriver, icon = "bolt",
            detail = when (e.vulkanDriver) {
                VulkanDriverChoice.SYSTEM -> "The phone's own GPU driver"
                VulkanDriverChoice.TURNIP -> "Open-source Mesa driver bundled with the launcher (Adreno 6xx/7xx)"
                else -> "System driver if it can run the game, otherwise Mesa Turnip on Adreno GPUs"
            }) { picker = "driver" }
        if (picker == "driver") PickerDialog("Vulkan driver", listOf(
            PickOption(VulkanDriverChoice.AUTO, "Automatic", "Uses the system driver when it has everything the game needs, otherwise Mesa Turnip.", icon = "bolt", recommended = true),
            PickOption(VulkanDriverChoice.SYSTEM, "System driver", st.value.system?.summary() ?: "The phone's own GPU driver", icon = "shield"),
            PickOption(VulkanDriverChoice.TURNIP, "Mesa Turnip 26.2", st.value.turnip?.summary() ?: "Open-source Vulkan 1.3 driver for Adreno 6xx/7xx, loaded with libadrenotools",
                enabled = st.value.turnipApplicable || e.vulkanDriver == VulkanDriverChoice.TURNIP, icon = "star",
                note = if (!st.value.turnipApplicable) "Only for Qualcomm Adreno GPUs (arm64)" else null),
        ), e.vulkanDriver, { onChange(e.copy(vulkanDriver = it)) }, { picker = null }, icon = "bolt",
            footer = "The driver is tested on this phone; nothing is assumed from the phone model.")

        VulkanDriverLines(st.value, use, e.versionId)
        if (st.value.turnipApplicable) Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            GlassButton(if (st.value.testing) "Testing…" else if (st.value.turnip == null) "Test Turnip" else "Test again", {
                st.value = st.value.copy(testing = true)
                scope.launch {
                    val r = withContext(Dispatchers.IO) { runCatching { VulkanProbe.reset(clearCrash = true); VulkanProbe.system() to VulkanProbe.turnip() }.getOrNull() }
                    st.value = st.value.copy(system = r?.first ?: st.value.system, turnip = r?.second, testing = false)
                }
            }, icon = "refresh", height = 34.dp, fontSize = 11.sp, enabled = !st.value.testing)
        }
        Text("Vulkan needs Vulkan 1.2 with dynamic rendering, synchronization2, push descriptors and more. Many Adreno 6xx phones ship an older 1.1 driver; Mesa Turnip gives them Vulkan 1.3.",
            color = p.textMuted, fontSize = 10.sp, lineHeight = 13.sp, modifier = Modifier.padding(top = 6.dp))
    }
}

/** Release ids 26.2+ (and their "26.x-snapshot-n" builds) carry Minecraft's Vulkan renderer; the launch re-checks the client jar. */
internal fun modernVersion(id: String): Boolean {
    val base = id.substringBefore('-').split('.').mapNotNull { it.toIntOrNull() }
    return base.size >= 2 && base[0] >= 26 && (base[0] > 26 || base[1] >= 2)
}
