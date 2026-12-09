package pro.cslauncher.core

import pro.cslauncher.core.profile.Profile
import pro.cslauncher.core.profile.ProfileValidator
import pro.cslauncher.core.renderer.*
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.*

class VulkanTest {
    private fun ver(maj: Int, min: Int, patch: Int) = (maj.toLong() shl 22) or (min.toLong() shl 12) or patch.toLong()

    /** JSON exactly as libcsvkdriver.so writes it, for the Adreno 619 driver 512.530 (Vulkan 1.1.128) on many SD695 phones. */
    private val adreno619Old = """{"driver":"system","instanceVersion":"1.1.128","apiVersion":"1.1.128","apiVersionRaw":${ver(1, 1, 128)},
        "driverVersionRaw":${ver(512, 530, 0)},"vendorId":20803,"deviceId":100794624,"deviceName":"Adreno (TM) 619",
        "extensions":["VK_KHR_swapchain","VK_KHR_push_descriptor","VK_EXT_vertex_attribute_divisor","VK_KHR_maintenance1"],
        "features":{"multiDrawIndirect":true,"drawIndirectFirstInstance":true,"samplerAnisotropy":true,"shaderDrawParameters":false,"vertexAttributeInstanceRateDivisor":true},
        "graphicsQueue":true,"futureKey":1}"""

    private val turnip619 = VulkanReport(VulkanReport.TURNIP, null, "1.3.0", "1.3.335", ver(1, 3, 335), ver(26, 2, 6), 0x5143, 0x6010901, "Turnip Adreno (TM) 619",
        VulkanRequirements.MINECRAFT_EXTENSIONS + "VK_KHR_maintenance4", VulkanRequirements.MINECRAFT_FEATURES.associateWith { true }, 18, "turnip Mesa driver", "Mesa 26.2.6", true)

    @Test fun parsesProbeJsonAndDecodesQualcommVersions() {
        val r = VulkanReport.parse(adreno619Old)
        assertTrue(r.ok); assertTrue(r.isAdreno); assertEquals("512.530.0", r.driverVersion)
        assertTrue(r.apiAtLeast(1, 1)); assertFalse(r.apiAtLeast(1, 2))
        assertTrue("Adreno (TM) 619" in r.summary() && "1.1.128" in r.summary())
        val bad = VulkanReport.parse("""{"driver":"turnip","error":"adrenotools: hook libraries missing"}""")
        assertFalse(bad.ok); assertEquals("turnip", bad.driver); assertTrue("hook libraries" in bad.summary())
        assertFalse(VulkanReport.parse("not json").ok)
    }

    @Test fun minecraftRequirementsComeFromTheRealDriverReport() {
        val old = VulkanReport.parse(adreno619Old)
        val miss = VulkanRequirements.missing(VulkanUse.MINECRAFT, old, "26.3")
        assertTrue(miss.first().startsWith("Vulkan 1.2"), miss.toString())
        assertTrue("VK_KHR_dynamic_rendering" in miss && "VK_KHR_synchronization2" in miss, miss.toString())
        assertFalse("VK_KHR_push_descriptor" in miss)
        assertTrue(miss.none { it.startsWith("feature") }, "features are not judged below 1.2: $miss")
        assertEquals(emptyList(), VulkanRequirements.missing(VulkanUse.MINECRAFT, turnip619, "26.3"))
        val noTimeline = turnip619.copy(features = turnip619.features - "timelineSemaphore")
        assertEquals(listOf("feature timelineSemaphore"), VulkanRequirements.missing(VulkanUse.MINECRAFT, noTimeline, "26.3"))
    }

    @Test fun vulkanModNeedsDynamicRenderingFrom1_21_11() {
        assertFalse(VulkanRequirements.vulkanModNeedsDynamicRendering("1.21.1"))
        assertFalse(VulkanRequirements.vulkanModNeedsDynamicRendering("1.20.1"))
        assertTrue(VulkanRequirements.vulkanModNeedsDynamicRendering("1.21.11"))
        assertTrue(VulkanRequirements.vulkanModNeedsDynamicRendering("26.1.2"))
        assertTrue(VulkanRequirements.vulkanModNeedsDynamicRendering("26.2-snapshot-3"))
        val v12NoDr = turnip619.copy(extensions = listOf("VK_KHR_swapchain"))
        assertEquals(emptyList(), VulkanRequirements.missing(VulkanUse.VULKANMOD, v12NoDr, "1.21.1"))
        assertEquals(listOf("VK_KHR_dynamic_rendering"), VulkanRequirements.missing(VulkanUse.VULKANMOD, v12NoDr, "1.21.11"))
        assertTrue(VulkanRequirements.missing(VulkanUse.VULKANMOD, VulkanReport.parse(adreno619Old), "1.20.1").single().startsWith("Vulkan 1.2"))
    }

    @Test fun plannerPicksAWorkingDriverOrExplains() {
        val old = VulkanReport.parse(adreno619Old)
        val ctx = VulkanContext(old, turnip619, Files.createTempDirectory("turnip"))
        // Vanilla 26.3, Vulkan requested, automatic driver: the vendor driver is too old, Turnip has everything.
        GraphicsPlanner.decide(true, emptyList(), "26.3", GraphicsApi.VULKAN, VulkanDriverChoice.AUTO, ctx).let {
            assertTrue(it.vulkan); assertEquals(VulkanReport.TURNIP, it.driver); assertNull(it.blocking); assertNull(it.warning)
        }
        // Automatic graphics API stays on OpenGL (Minecraft's default) for vanilla.
        GraphicsPlanner.decide(true, emptyList(), "26.3", GraphicsApi.AUTO, VulkanDriverChoice.AUTO, ctx).let { assertFalse(it.vulkan); assertEquals(VulkanUse.MINECRAFT, it.use) }
        // System driver forced on a 1.1 driver: Vulkan is not possible -> OpenGL with a warning, never a blocked launch.
        GraphicsPlanner.decide(true, emptyList(), "26.3", GraphicsApi.VULKAN, VulkanDriverChoice.SYSTEM, ctx).let {
            assertFalse(it.vulkan); assertNotNull(it.warning); assertNull(it.blocking); assertTrue("1.2" in it.warning!!, it.warning)
        }
        // Older versions have no Vulkan renderer.
        GraphicsPlanner.decide(false, emptyList(), "1.21.1", GraphicsApi.VULKAN, VulkanDriverChoice.AUTO, ctx).let { assertNull(it.use); assertFalse(it.vulkan) }
    }

    @Test fun vulkanModIsBlockedWithReasonsEvenIfDriverWasForced() {
        val old = VulkanReport.parse(adreno619Old)
        val mods = listOf("VulkanMod_1.21.11-0.6.8.jar")
        GraphicsPlanner.decide(false, mods, "1.21.11", GraphicsApi.AUTO, VulkanDriverChoice.AUTO, VulkanContext(old, turnip619, Files.createTempDirectory("t"))).let {
            assertTrue(it.vulkan); assertEquals(VulkanReport.TURNIP, it.driver)
        }
        GraphicsPlanner.decide(false, mods, "1.21.11", GraphicsApi.AUTO, VulkanDriverChoice.AUTO, VulkanContext(old, null, null)).let {
            assertFalse(it.vulkan); val b = assertNotNull(it.blocking)
            assertTrue("VulkanMod_1.21.11-0.6.8.jar" in b && "Vulkan 1.2" in b && "Turnip" in b, b)
        }
        GraphicsPlanner.decide(false, mods, "1.21.11", GraphicsApi.AUTO, VulkanDriverChoice.SYSTEM, VulkanContext(old, null, null)).let {
            assertFalse(it.vulkan); assertNotNull(it.blocking); assertTrue("Disable" in it.blocking!!)
        }
        GraphicsPlanner.decide(false, mods, "1.21.11", GraphicsApi.OPENGL, VulkanDriverChoice.AUTO, VulkanContext(old, turnip619, null)).let { assertNotNull(it.blocking) }
        // Turnip measured fine but its component is gone: not offered.
        GraphicsPlanner.decide(false, mods, "1.21.11", GraphicsApi.AUTO, VulkanDriverChoice.AUTO, VulkanContext(old, turnip619, null)).let { assertNotNull(it.blocking) }
    }

    @Test fun detectsMinecraftsGraphicsBackendArgumentInTheClientJar() {
        fun jar(withArg: Boolean) = Files.createTempFile("client", ".jar").also { p ->
            ZipOutputStream(Files.newOutputStream(p)).use { z ->
                z.putNextEntry(ZipEntry("net/minecraft/client/main/Main.class"))
                z.write(("\u00ca\u00fe\u00ba\u00be...width...height..." + if (withArg) "graphicsBackend" else "fullscreen").toByteArray()); z.closeEntry()
            }
        }
        assertTrue(ClientJarFeatures.hasGraphicsBackend(jar(true)))
        assertFalse(ClientJarFeatures.hasGraphicsBackend(jar(false)))
        assertFalse(ClientJarFeatures.hasGraphicsBackend(Files.createTempDirectory("x").resolve("missing.jar")))
    }

    @Test fun profileValidatesGraphicsChoices() {
        assertTrue(ProfileValidator.validate(Profile(name = "A", versionId = "26.3", graphicsApi = "vulkan", vulkanDriver = "turnip")).none { it.field in setOf("graphicsApi", "vulkanDriver") })
        assertTrue(ProfileValidator.validate(Profile(name = "A", versionId = "26.3", graphicsApi = "metal")).any { it.field == "graphicsApi" })
        assertTrue(ProfileValidator.validate(Profile(name = "A", versionId = "26.3", vulkanDriver = "x")).any { it.field == "vulkanDriver" })
    }
}
