package pro.cslauncher.core

import pro.cslauncher.core.content.OptionsFile
import pro.cslauncher.core.diagnostics.CrashAnalyzer
import pro.cslauncher.core.diagnostics.FailureKind
import pro.cslauncher.core.platform.PlatformInfo
import pro.cslauncher.core.renderer.*
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.*

class LtwRendererTest {
    private val android = PlatformInfo.android("arm64-v8a", "14")
    private fun libs(vararg names: String): Map<String, Path> { val d = tempDir("libs"); return names.associateWith { n -> d.resolve(n).also { Files.write(it, ByteArray(4)) } } }
    private fun env(libs: Map<String, Path>, gl32: Boolean = true, gles: Int = 32, version: String = "1.21.1") =
        RendererEnvironment(android, 34, gles, "1.1.128", libs, version, true, gl32, false)

    @Test fun coreProfileHintHandlesMultiDigitPatchAndSnapshots() {
        assertEquals(true, gameNeedsCoreProfileHint("1.21.11"))
        assertEquals(true, gameNeedsCoreProfileHint("1.17"))
        assertEquals(false, gameNeedsCoreProfileHint("1.16.5"))
        assertEquals(false, gameNeedsCoreProfileHint("21w09a"))
        assertEquals(true, gameNeedsCoreProfileHint("21w10a"))
        assertNull(gameNeedsCoreProfileHint("custom-fabric-profile"))
    }

    @Test fun ltwIsRegisteredAndNeedsItsComponent() {
        val b = RendererRegistry().byId("ltw")
        assertNotNull(b)
        assertEquals("LTW", b.displayName)
        assertEquals(listOf("libltw.so"), b.requiredLibraries)
        assertEquals(RendererState.MISSING_COMPONENT, b.status(env(emptyMap())).state)
        assertTrue(b.status(env(libs("libltw.so"))).usable)
    }

    @Test fun ltwRealStatusChecks() {
        val b = LtwBackend()
        val l = libs("libltw.so")
        assertEquals(RendererState.DEVICE_UNSUPPORTED, b.status(env(l, gles = 20)).state, "LTW needs OpenGL ES 3")
        assertEquals(RendererState.GAME_UNSUPPORTED, b.status(env(l, gl32 = false, version = "1.16.5")).state, "core profile only")
        assertEquals(RendererState.NOT_APPLICABLE, b.status(env(l).copy(platform = PlatformInfo("linux", PlatformInfo.Arch.X86_64, "6.1", false))).state)
        assertTrue(b.status(env(l, gles = 30)).reason.contains("3.0"))
    }

    @Test fun ltwConfiguresAGles3ContextWithLtwAsGlAndEglFrontEnd() {
        val e = env(libs("libltw.so"))
        val cfg = LtwBackend().configure(e, mapOf("LTW_HIDE_BUFFER_STORAGE" to "1", "LTW_ENABLE_TIMER_QUERY" to "0", "bogus" to "1"))
        val lib = e.libraries.getValue("libltw.so")
        assertEquals(ContextKind.EGL_GLES3, cfg.contextKind)
        assertEquals(lib, cfg.glLibrary)
        assertEquals(lib, cfg.eglLibrary)
        assertEquals(lib.toString(), cfg.jvmProps["org.lwjgl.opengl.libname"])
        assertNull(cfg.jvmProps["org.lwjgl.egl.libname"], "libltw.so is not a full EGL library")
        assertEquals("1", cfg.env["LTW_HIDE_BUFFER_STORAGE"])
        assertFalse("LTW_ENABLE_TIMER_QUERY" in cfg.env, "options that are off are not exported")
        assertFalse("bogus" in cfg.env)
        assertEquals("1", cfg.env["LIBGL_NOERROR"])
    }

    @Test fun autoOrderPutsLtwAfterCsgeAndBeforeZink() {
        val reg = RendererRegistry()
        val all = env(libs("libmobileglues.so", "libcsge.so", "libltw.so", "libOSMesa.so", "libgl4es.so"))
        val failed = setOf(reg.fingerprint(all, "mobileglues"), reg.fingerprint(all, "csge"))
        assertEquals("ltw", reg.decide(all, "auto", emptyMap(), null, failed).backend?.id)
        assertEquals("zink", reg.decide(all, "auto", emptyMap(), null, failed + reg.fingerprint(all, "ltw")).backend?.id)
        // Old (compatibility profile) versions never get LTW automatically.
        val old = env(libs("libltw.so", "libgl4es.so"), gl32 = false, version = "1.16.5")
        assertEquals("gl4es", reg.decide(old, "auto", emptyMap(), null, emptySet()).backend?.id)
    }

    @Test fun explicitLtwOnAnOldVersionSwitchesRendererLikeCsLauncherPlus() {
        val reg = RendererRegistry()
        val old = env(libs("libltw.so", "libgl4es.so"), gl32 = false, version = "1.16.5")
        val d = reg.decide(old, "ltw", emptyMap(), null, emptySet())
        assertEquals("gl4es", d.backend?.id)
        assertTrue(d.reason.contains("LTW needs Minecraft 1.17"), d.reason)
        // Device problems are still reported, not silently swapped.
        val noEs3 = env(libs("libltw.so", "libgl4es.so"), gles = 20)
        val d2 = reg.decide(noEs3, "ltw", emptyMap(), null, emptySet())
        assertNull(d2.backend)
        assertTrue(d2.reason.contains("OpenGL ES 3.0"), d2.reason)
    }

    @Test fun adrenoRenderDistanceFixOnlyBeforeMinecraft1215WithoutSodium() {
        val adreno = "Adreno (TM) 610"
        assertEquals("7", LtwSupport.fixes(mapOf("renderDistance" to "12"), "2024-06-13T08:24:03+00:00", adreno, false)["renderDistance"])
        assertEquals("7", LtwSupport.fixes(emptyMap(), "2024-06-13T08:24:03+00:00", adreno, false)["renderDistance"], "missing = Minecraft default 12")
        assertNull(LtwSupport.fixes(mapOf("renderDistance" to "6"), "2024-06-13T08:24:03+00:00", adreno, false)["renderDistance"])
        assertNull(LtwSupport.fixes(mapOf("renderDistance" to "12"), "2025-03-25T12:00:00+00:00", adreno, false)["renderDistance"], "1.21.5 fixed it")
        assertNull(LtwSupport.fixes(mapOf("renderDistance" to "12"), "2024-06-13T08:24:03+00:00", adreno, true)["renderDistance"], "Sodium avoids it")
        assertNull(LtwSupport.fixes(mapOf("renderDistance" to "12"), "2024-06-13T08:24:03+00:00", "Mali-G72", false)["renderDistance"], "Adreno only")
        assertNull(LtwSupport.fixes(mapOf("renderDistance" to "12"), "2024-06-13T08:24:03+00:00", null, false)["renderDistance"], "unknown GPU: no guess")
    }

    @Test fun maliCloudsFullscreenAndNarrator() {
        val f = LtwSupport.fixes(mapOf("cloudRange" to "128", "fullscreen" to "true", "narrator" to "2"), "2025-06-17T10:00:00+00:00", "Mali-G72", false)
        assertEquals("64", f["cloudRange"]); assertEquals("false", f["fullscreen"]); assertEquals("0", f["narrator"])
        assertNull(LtwSupport.fixes(mapOf("cloudRange" to "32"), null, "Mali-G72", false)["cloudRange"])
        assertNull(LtwSupport.fixes(mapOf("cloudRange" to "128"), null, "Adreno (TM) 740", false)["cloudRange"])
        assertTrue(LtwSupport.fixes(mapOf("fullscreen" to "false", "narrator" to "0"), null, null, false).isEmpty())
    }

    @Test fun applyOptionsWritesOptionsTxtAndReportsChanges() {
        val game = tempDir("ltwgame")
        Files.write(game.resolve("options.txt"), "version:3700\nrenderDistance:16\nlang:en_us\n".toByteArray())
        val ch = LtwSupport.applyOptions(game, "2024-06-13T08:24:03+00:00", "Adreno (TM) 650")
        assertEquals(1, ch.size); assertTrue(ch[0].contains("render distance 16 → 7"), ch[0])
        val o = OptionsFile(game.resolve("options.txt")).read()
        assertEquals("7", o["renderDistance"]); assertEquals("en_us", o["lang"]); assertEquals("3700", o["version"])
        assertTrue(LtwSupport.applyOptions(game, "2024-06-13T08:24:03+00:00", "Adreno (TM) 650").isEmpty(), "second launch: nothing left to change")
        // A Sodium jar in mods/ means no render distance change.
        val g2 = tempDir("ltwgame2"); Files.createDirectories(g2.resolve("mods"))
        Files.write(g2.resolve("mods/sodium-fabric-0.5.11+mc1.21.jar"), ByteArray(4))
        Files.write(g2.resolve("options.txt"), "renderDistance:16\n".toByteArray())
        assertTrue(LtwSupport.applyOptions(g2, "2024-06-13T08:24:03+00:00", "Adreno (TM) 650").isEmpty())
        assertFalse(LtwSupport.hasSodium(game.resolve("mods")))
    }

    @Test fun ltwAbortIsDiagnosedAsARendererStartFailure() {
        val log = "[22:01:03] [Render thread/INFO]: Backend library: LWJGL version 3.3.3\nLTWInit: Failed to load function \"glDrawElementsInstanced\"\n"
        val top = CrashAnalyzer.analyze(log, 0).first()
        assertEquals(FailureKind.GRAPHICS_INIT, top.kind)
        assertTrue(top.explanation.contains("LTW") && top.explanation.contains("glDrawElementsInstanced"), top.explanation)
        assertEquals(FailureKind.GRAPHICS_INIT, CrashAnalyzer.analyze("TinywrapperEGL: Failed to find context 0x7b00\n", 0).first().kind)
    }
}
