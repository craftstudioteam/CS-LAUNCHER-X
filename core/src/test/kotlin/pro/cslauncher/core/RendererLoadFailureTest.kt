package pro.cslauncher.core

import pro.cslauncher.core.diagnostics.CrashAnalyzer
import pro.cslauncher.core.diagnostics.FailureKind
import pro.cslauncher.core.diagnostics.RepairAction
import pro.cslauncher.core.launch.Milestone
import pro.cslauncher.core.launch.StartupMonitor
import pro.cslauncher.core.renderer.RendererFailure
import pro.cslauncher.core.renderer.RendererFailureLog
import java.nio.file.Files
import kotlin.test.*

class RendererLoadFailureTest {
    // Reported log: Minecraft 26.1 Fabric with CSGE on a Mali-G72 phone (Android 9). The game exits with code 0.
    private val log = """
        [11:11:46] [Render thread/INFO]: Setting user: Player
        [11:11:47] [Render thread/INFO]: Backend library: LWJGL version 3.4.3-snapshot
        [CSLauncher] OpenGL backend failed: No suitable EGL config (EGL 1.4, last EGL error 0x3004)
        [11:11:48] [Render thread/ERROR]: Failed to create backend OpenGL
        com.mojang.blaze3d.systems.BackendCreationException: Driver does not support OpenGL
        	at knot//com.mojang.blaze3d.opengl.GlBackend.handleWindowCreationErrors(GlBackend.java:35)
        	at knot//com.mojang.blaze3d.platform.Window.createGlfwWindow(Window.java:140)

        Minecraft

        No supported graphics backend was found.

        - Tried OpenGL:
          Driver does not support OpenGL

        [11:11:48] [Render thread/WARN]: Failed to create window: 
        com.mojang.blaze3d.platform.Window${'$'}WindowInitFailed: No supported graphics backend was found.
    """.trimIndent()

    @Test fun noGraphicsBackendIsAGraphicsFailureWithTheNativeReason() {
        val top = CrashAnalyzer.analyze(log, 0).first()
        assertEquals(FailureKind.GRAPHICS_INIT, top.kind)
        assertTrue(top.kind.rendererRelated)
        assertTrue("No suitable EGL config" in top.explanation, top.explanation)
        assertTrue(top.repairs.any { it is RepairAction.SuggestRenderer })
        assertTrue(top.evidence.any { "OpenGL backend failed" in it })
    }

    @Test fun reasonIsOptional() {
        val top = CrashAnalyzer.analyze(log.lines().filterNot { "[CSLauncher]" in it }.joinToString("\n"), 0).first()
        assertEquals(FailureKind.GRAPHICS_INIT, top.kind)
        assertTrue(top.explanation.startsWith("The selected renderer could not start on this device."), top.explanation)
    }

    @Test fun backendLineAloneIsNotAFailure() {
        // Vulkan games (26.2+) start fine without the OpenGL backend; the native line is only evidence.
        val healthy = "[CSLauncher] OpenGL backend failed: EGL library could not be loaded (not found)\n[Render thread/INFO]: Sound engine started"
        assertNull(CrashAnalyzer.rendererLoadFailure(healthy.lines()))
    }

    @Test fun exitCodeZeroWithoutABackendIsACrash() {
        val m = StartupMonitor()
        log.lines().forEach { m.onLine(it) }
        assertTrue(Milestone.CRASH_DETECTED in m.milestones)
        assertFalse(Milestone.READY in m.milestones)
    }

    @Test fun failureLogRecordsPerProfileAndClears() {
        val dir = Files.createTempDirectory("rf")
        val log = RendererFailureLog(dir.resolve("config/renderer-startup-failures.json"))
        assertNull(log.find("p1", "csge"))
        log.record(RendererFailure("p1", "csge", "first", 1))
        log.record(RendererFailure("p1", "csge", "second", 2))
        log.record(RendererFailure("p2", "gl4es", "other", 3))
        assertEquals("second", log.find("p1", "csge")?.reason)
        assertEquals(2, log.all().size)
        assertNull(log.find("p1", "gl4es"))
        log.clear("p1", "csge")
        assertNull(log.find("p1", "csge"))
        assertNotNull(log.find("p2", "gl4es"))
        log.clear("p2")
        assertTrue(log.all().isEmpty())
    }
}
