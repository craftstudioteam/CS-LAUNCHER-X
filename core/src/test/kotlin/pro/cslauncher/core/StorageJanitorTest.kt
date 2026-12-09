package pro.cslauncher.core

import pro.cslauncher.core.component.ComponentManager
import pro.cslauncher.core.install.LauncherDirs
import pro.cslauncher.core.platform.PlatformInfo
import pro.cslauncher.core.renderer.*
import pro.cslauncher.core.runtime.AutoProvisioner
import pro.cslauncher.core.runtime.RuntimeManager
import pro.cslauncher.core.storage.RuntimePruner
import pro.cslauncher.core.storage.StorageJanitor
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import kotlin.test.*

class StorageJanitorTest {
    private val hourAgo = System.currentTimeMillis() - 3_600_000L
    private fun old(p: Path): Path { Files.walk(p).use { s -> s.forEach { Files.setLastModifiedTime(it, FileTime.fromMillis(hourAgo)) } }; return p }
    private fun file(p: Path, bytes: Int = 100): Path { Files.createDirectories(p.parent); Files.write(p, ByteArray(bytes)); return p }

    @Test fun keepsNewestSessionsAndClearsTheirTempFilesOnly() {
        val dirs = LauncherDirs(tempDir()); dirs.createBase()
        val sessions = (1..14).map { i -> dirs.sessions.resolve("20261025-1200%02d-abcdef12".format(i)).also {
            file(it.resolve("game.log")); file(it.resolve("tmp/jna-123/libjnidispatch.so"), 4096); old(it)
        } }
        // A world and a mod must never be touched.
        val world = file(dirs.root.resolve("instances/p1/saves/World/level.dat")); val mod = file(dirs.root.resolve("instances/p1/mods/sodium.jar"))
        val r = StorageJanitor(dirs, keepSessions = 10).run()
        assertEquals(4, r.sessionsRemoved)
        val left = Files.list(dirs.sessions).use { it.map { p -> p.fileName.toString() }.sorted().toList() }
        assertEquals(sessions.takeLast(10).map { it.fileName.toString() }, left)
        // newest session keeps its temp files (the game may still be running); older kept ones are emptied
        assertTrue(Files.exists(sessions.last().resolve("tmp/jna-123/libjnidispatch.so")))
        assertFalse(Files.exists(sessions[5].resolve("tmp/jna-123")))
        assertTrue(Files.exists(sessions[5].resolve("game.log")), "launch logs stay")
        assertEquals(9, r.tempDirsCleared)
        assertTrue(Files.exists(world) && Files.exists(mod))
        assertTrue(r.bytesFreed >= 4 * 4196L + 9 * 4096L)
    }

    @Test fun recentFilesAreLeftAlone() {
        val dirs = LauncherDirs(tempDir()); dirs.createBase()
        val a = dirs.sessions.resolve("20261025-120001-a").also { file(it.resolve("tmp/x"), 10) }   // not old: may be in use
        dirs.sessions.resolve("20261025-120002-b").also { file(it.resolve("tmp/x"), 10) }
        val incoming = file(dirs.runtimeRoot.resolve(".incoming/jre17.tar.xz"))                     // install in progress
        val r = StorageJanitor(dirs).run()
        assertEquals(0, r.tempDirsCleared); assertEquals(0, r.stagingRemoved)
        assertTrue(Files.exists(a.resolve("tmp/x"))); assertTrue(Files.exists(incoming))
    }

    @Test fun removesInterruptedInstallsAndUnusedRuntimeFiles() {
        val dirs = LauncherDirs(tempDir()); dirs.createBase()
        old(file(dirs.runtimeRoot.resolve(".incoming/jre17.tar.xz")).parent)
        old(file(dirs.runtimeRoot.resolve(".staging-jre8/x/release")).parent.parent)
        old(file(dirs.componentRoot.resolve(".incoming/csge.zip")).parent)
        val jre = dirs.runtimeRoot.resolve("jre25")
        file(jre.resolve("release")); file(jre.resolve("lib/modules"), 1000); file(jre.resolve("lib/server/libjvm.so"), 1000)
        file(jre.resolve("lib/ct.sym"), 5000); file(jre.resolve("man/man1/java.1")); file(jre.resolve("legal/java.base/LICENSE"))
        val r = StorageJanitor(dirs).run()
        assertEquals(3, r.stagingRemoved)
        assertEquals(2, r.runtimeFilesRemoved)
        assertFalse(Files.exists(jre.resolve("lib/ct.sym"))); assertFalse(Files.exists(jre.resolve("man")))
        for (keep in listOf("release", "lib/modules", "lib/server/libjvm.so", "legal/java.base/LICENSE")) assertTrue(Files.exists(jre.resolve(keep)), keep)
        assertEquals(0, StorageJanitor(dirs).run().runtimeFilesRemoved, "idempotent")
    }

    @Test fun prunerIgnoresDirectoriesThatAreNotJavaHomes() {
        val d = tempDir(); file(d.resolve("lib/ct.sym")); file(d.resolve("include/x.h"))
        assertEquals(0 to 0L, RuntimePruner.prune(d))
        assertTrue(Files.exists(d.resolve("lib/ct.sym")))
    }
}

class NewRenderersTest {
    private val android = PlatformInfo.android("arm64-v8a", "14")
    private fun libs(vararg names: String): Map<String, Path> { val d = tempDir("libs"); return names.associateWith { n -> d.resolve(n).also { Files.write(it, ByteArray(4)) } } }
    private fun env(libs: Map<String, Path>, gl32: Boolean = true, sdl: Boolean = false, vk: String? = "1.1.128") =
        RendererEnvironment(android, 34, 32, vk, libs, if (sdl) "26.3" else "1.21.1", true, gl32, sdl)

    @Test fun csgeIsAFullRendererWithItsOwnConfig() {
        val reg = RendererRegistry()
        val b = reg.byId("csge")!!
        assertEquals(RendererState.MISSING_COMPONENT, b.status(env(emptyMap())).state)
        val e = env(libs("libcsge.so"), sdl = true)
        assertTrue(b.status(e).usable)
        val cfg = b.configure(e, mapOf("errorFilter" to "auto"))
        assertEquals(ContextKind.EGL_DESKTOP, cfg.contextKind)
        assertEquals(cfg.glLibrary, cfg.eglLibrary)
        assertTrue(cfg.env.getValue(MobileGluesConfig.ENV).contains("\"enableNoError\": 2"), "26.3+ needs the shader error filter")
        assertEquals(e.libraries.getValue("libcsge.so").toString(), cfg.jvmProps["org.lwjgl.opengl.libname"])
    }

    @Test fun autoModeFallsBackFromMobileGluesToCsge() {
        val reg = RendererRegistry()
        val both = env(libs("libmobileglues.so", "libcsge.so", "libOSMesa.so", "libgl4es.so"))
        assertEquals("mobileglues", reg.decide(both, "auto", emptyMap(), null, emptySet()).backend?.id)
        val failedMg = setOf(reg.fingerprint(both, "mobileglues"))
        assertEquals("csge", reg.decide(both, "auto", emptyMap(), null, failedMg).backend?.id)
        assertEquals("zink", reg.decide(both, "auto", emptyMap(), null, failedMg + reg.fingerprint(both, "csge")).backend?.id)
    }

    @Test fun zinkAndAngleBecomeAvailableWithTheirPacks() {
        val reg = RendererRegistry()
        val e = env(libs("libOSMesa.so"))
        assertTrue(reg.byId("zink")!!.status(e).usable)
        assertEquals(ContextKind.OSMESA, reg.byId("zink")!!.configure(e, emptyMap()).contextKind)
        val legacy = env(libs("libgl4es.so", "libEGL_angle.so", "libGLESv2_angle.so"), gl32 = false)
        val angle = reg.byId("gl4es-angle")!!
        assertTrue(angle.status(legacy).usable)
        val cfg = angle.configure(legacy, emptyMap())
        assertEquals(legacy.libraries.getValue("libEGL_angle.so"), cfg.eglLibrary)
        assertEquals(legacy.libraries.getValue("libGLESv2_angle.so").toString(), cfg.env["LIBGL_GLES"])
        assertEquals(RendererState.DEVICE_UNSUPPORTED, angle.status(env(legacy.libraries, gl32 = false, vk = null)).state)
    }

    @Test fun javaRuntimesNotInTheApkHavePinnedDownloads() {
        val dirs = LauncherDirs(tempDir()); dirs.createBase()
        val pv = AutoProvisioner(dirs, android, RuntimeManager(dirs, android), ComponentManager(dirs), null, null, null)
        for (m in listOf(8, 17, 21, 25)) {
            val (url, sha) = pv.pinnedDownload(m)!!
            assertTrue(url.startsWith("https://github.com/AngelAuraMC/angelauramc-openjdk-build/releases/download/download_jre$m/jre$m-android-arm64.tar.xz"))
            assertTrue(Regex("[0-9a-f]{64}").matches(sha))
        }
        assertNull(pv.pinnedDownload(11))
        val x86 = PlatformInfo.android("x86_64", "14")
        assertNull(AutoProvisioner(dirs, x86, RuntimeManager(dirs, x86), ComponentManager(dirs), null, null, null).pinnedDownload(17))
    }
}
