package pro.cslauncher.core

import pro.cslauncher.core.platform.PlatformInfo
import pro.cslauncher.core.renderer.*
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.*

class KryptonRendererTest {
    private val android = PlatformInfo.android("arm64-v8a", "14")
    private fun libs(vararg names: String): Map<String, Path> { val d = tempDir("libs"); return names.associateWith { n -> d.resolve(n).also { Files.write(it, ByteArray(4)) } } }
    private fun env(libs: Map<String, Path>, gl32: Boolean = true, gles: Int = 32, version: String = "1.21.1", sdl: Boolean = false) =
        RendererEnvironment(android, 34, gles, "1.1.128", libs, version, true, gl32, sdl)

    @Test fun registeredAndNeedsItsComponent() {
        val b = RendererRegistry().byId("krypton")
        assertNotNull(b)
        assertEquals("Krypton Wrapper", b.displayName)
        assertEquals(listOf("libng_gl4es.so"), b.requiredLibraries)
        assertTrue("MIT" in b.license)
        assertEquals(RendererState.MISSING_COMPONENT, b.status(env(emptyMap())).state)
    }

    @Test fun coversOldAndNewVersionsUpTo26_2() {
        val b = KryptonBackend(); val l = libs("libng_gl4es.so")
        assertTrue(b.status(env(l, gl32 = false, version = "1.16.5")).usable, "compatibility-profile versions")
        assertTrue(b.status(env(l, version = "1.21.1")).usable, "1.17+ core-profile versions")
        assertEquals(RendererState.GAME_UNSUPPORTED, b.status(env(l, version = "26.3", sdl = true)).state, "upstream supports up to 26.2")
        assertEquals(RendererState.DEVICE_UNSUPPORTED, b.status(env(l, gles = 20)).state)
        assertEquals(RendererState.GAME_UNSUPPORTED, b.status(env(l).copy(gameUsesLwjgl3 = false)).state)
        assertEquals(RendererState.NOT_APPLICABLE, b.status(env(l).copy(platform = PlatformInfo("linux", PlatformInfo.Arch.X86_64, "6.1", false))).state)
    }

    @Test fun configuresGles3OnSystemEglWithUpstreamEnvironment() {
        val e = env(libs("libng_gl4es.so"))
        val cfg = KryptonBackend().configure(e, mapOf("LIBGL_NOERROR" to "0", "bogus" to "1"))
        val lib = e.libraries.getValue("libng_gl4es.so")
        assertEquals(ContextKind.EGL_GLES3, cfg.contextKind)
        assertEquals(lib, cfg.glLibrary)
        assertNull(cfg.eglLibrary, "uses the system libEGL")
        assertEquals(lib.toString(), cfg.jvmProps["org.lwjgl.opengl.libname"])
        assertEquals("31", cfg.env["LIBGL_GL"]); assertEquals("3", cfg.env["LIBGL_ES"])
        assertEquals("1", cfg.env["LIBGL_USE_MC_COLOR"]); assertEquals("1", cfg.env["LIBGL_NORMALIZE"])
        assertEquals("0", cfg.env["LIBGL_NOERROR"])
        assertNull(cfg.env["bogus"])
    }

    @Test fun autoModeUsesKryptonWhenThePreferredRenderersAreMissing() {
        val reg = RendererRegistry()
        val old = reg.decide(env(libs("libng_gl4es.so"), gl32 = false, version = "1.16.5"), "auto", emptyMap(), null, emptySet())
        assertEquals("krypton", old.backend?.id)
        val withGl4es = reg.decide(env(libs("libng_gl4es.so", "libgl4es.so"), gl32 = false, version = "1.16.5"), "auto", emptyMap(), null, emptySet())
        assertEquals("gl4es", withGl4es.backend?.id, "GL4ES stays first for old versions")
        val modern = reg.decide(env(libs("libng_gl4es.so", "libOSMesa.so")), "auto", emptyMap(), null, emptySet())
        assertEquals("krypton", modern.backend?.id, "before Zink for 1.17+")
    }
}
