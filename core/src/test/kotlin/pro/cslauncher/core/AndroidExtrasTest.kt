package pro.cslauncher.core

import pro.cslauncher.core.account.LaunchSession
import pro.cslauncher.core.component.*
import pro.cslauncher.core.download.DownloadManager
import pro.cslauncher.core.install.*
import pro.cslauncher.core.launch.*
import pro.cslauncher.core.meta.VersionMetadata
import pro.cslauncher.core.net.UrlConnectionTransport
import pro.cslauncher.core.platform.PlatformInfo
import pro.cslauncher.core.profile.*
import pro.cslauncher.core.renderer.*
import pro.cslauncher.core.runtime.*
import java.nio.file.Files
import java.nio.file.Path
import javax.tools.ToolProvider
import kotlin.test.*

class AndroidExtrasTest {
    private val android = PlatformInfo.android("arm64-v8a", "14")
    private val http = UrlConnectionTransport()
    private val meta = VersionMetadata.parse(MetadataTest().modern)
    private val offline = LaunchSession("Steve", "0123456789abcdef0123456789abcdef", "0", "legacy", "0", "0", true)

    /** A jar with com/sun/jna/Version.class compiled by javac, as in real JNA releases (an interface with constants). */
    private fun jnaJar(version: String, native: String): Path {
        val src = tempDir().resolve("com/sun/jna").also { Files.createDirectories(it) }.resolve("Version.java")
        Files.writeString(src, "package com.sun.jna;\ninterface Version {\n  String VERSION = \"$version\";\n  long BUILD = 42L;\n  double D = 1.5;\n  String VERSION_NATIVE = \"$native\";\n}\n")
        val out = tempDir()
        val javac = ToolProvider.getSystemJavaCompiler() ?: error("tests need a JDK")
        assertEquals(0, javac.run(null, null, null, "-d", out.toString(), src.toString()))
        val jar = tempDir().resolve("jna-$version.jar")
        Files.write(jar, zipBytes(mapOf("com/sun/jna/Version.class" to Files.readAllBytes(out.resolve("com/sun/jna/Version.class")))))
        return jar
    }

    private fun extras(jna: List<String>, vma: List<String>): InstalledComponent {
        val dir = tempDir()
        jna.forEach { Files.createDirectories(dir.resolve("lib/jna/$it")); Files.write(dir.resolve("lib/jna/$it/libjnidispatch.so"), ByteArray(4)) }
        vma.forEach { Files.createDirectories(dir.resolve("lib/vma/$it")); Files.write(dir.resolve("lib/vma/$it/liblwjgl_vma.so"), ByteArray(4)) }
        Files.createDirectories(dir.resolve("lib/vma/9.9.9"))   // empty directory: not offered
        return InstalledComponent(ComponentManifest(1, AndroidExtras.COMPONENT_ID, "Extras", "1.0-r1", "extras", "arm64-v8a", "x", "test", emptyList(), emptyList(), "lib", emptyList()), dir)
    }

    private fun modJar(dir: Path, name: String, entries: List<String>): Path {
        Files.createDirectories(dir); val p = dir.resolve(name)
        Files.write(p, zipBytes((entries + "fabric.mod.json").associateWith { ByteArray(1) })); return p
    }

    @Test fun readsJnaNativeVersionFromVersionClass() {
        assertEquals("7.0.4", JnaNatives.expectedNativeVersion(jnaJar("5.18.1", "7.0.4")))
        assertEquals("5.2.2", JnaNatives.expectedNativeVersion(jnaJar("4.5.2", "5.2.2")))
        val notJna = tempDir().resolve("x.jar").also { Files.write(it, zipBytes(mapOf("a.txt" to ByteArray(1)))) }
        assertNull(JnaNatives.expectedNativeVersion(notJna))
    }

    @Test fun picksACompatibleJnaDispatchLibrary() {
        // JNA rule: same major, native minor >= expected minor, patch ignored
        assertTrue(JnaNatives.compatible("7.0.4", "7.0.4")); assertTrue(JnaNatives.compatible("7.0.0", "7.0.4"))
        assertTrue(JnaNatives.compatible("6.1.2", "6.1.6")); assertTrue(JnaNatives.compatible("6.1.6", "6.1.0"))
        assertFalse(JnaNatives.compatible("6.1.6", "7.0.4")); assertFalse(JnaNatives.compatible("6.2.0", "6.1.6"))
        val x = extras(listOf("5.2.2", "6.1.6", "7.0.4"), emptyList())
        assertEquals(x.libDir.resolve("jna/5.2.2"), JnaNatives.select(x, "5.1.0"))   // JNA 4.4.0 (Minecraft 1.12–1.18)
        assertEquals(x.libDir.resolve("jna/6.1.6"), JnaNatives.select(x, "6.1.2"))   // JNA 5.10
        assertEquals(x.libDir.resolve("jna/7.0.4"), JnaNatives.select(x, "7.0.2"))   // JNA 5.15
        assertNull(JnaNatives.select(x, "8.0.0")); assertNull(JnaNatives.select(null, "7.0.4"))
    }

    @Test fun findsLwjglVulkanModulesNestedInEnabledMods() {
        val mods = tempDir().resolve("mods")
        modJar(mods, "VulkanMod_1.21.11-0.6.8.jar", listOf("META-INF/jars/lwjgl-vma-3.3.3.jar", "META-INF/jars/lwjgl-vma-3.3.3-natives-linux.jar",
            "META-INF/jars/lwjgl-vulkan-3.3.3.jar", "META-INF/jars/lwjgl-shaderc-3.3.3.jar", "META-INF/jars/fabric-api-base-1.0.jar"))
        modJar(mods, "sodium.jar", listOf("META-INF/jars/other.jar"))
        modJar(mods, "OldVulkan.jar.disabled", listOf("META-INF/jars/lwjgl-vma-3.3.2.jar"))
        Files.writeString(mods.resolve("broken.jar"), "not a zip")
        val s = VulkanMods.scan(mods)
        assertEquals(listOf("VulkanMod_1.21.11-0.6.8.jar"), s.mods)
        assertEquals(mapOf("lwjgl-vma" to "3.3.3", "lwjgl-vulkan" to "3.3.3", "lwjgl-shaderc" to "3.3.3"), s.modules)
        assertTrue(s.usesVulkan)
        assertFalse(VulkanMods.scan(tempDir()).usesVulkan)
        assertEquals("lwjgl-vulkan", VulkanMods.moduleOf("lwjgl-vulkan-3.4.3.jar")); assertEquals("lwjgl", VulkanMods.moduleOf("lwjgl-3.4.3.jar"))
        assertEquals("lwjgl-vma", VulkanMods.moduleOf("lwjgl-vma-3.4.1-natives-linux.jar")); assertNull(VulkanMods.moduleOf("jna-5.17.0.jar"))
    }

    private fun lwjgl34(): InstalledComponent {
        val compDir = tempDir(); Files.createDirectories(compDir.resolve("lib")); Files.createDirectories(compDir.resolve("jars"))
        val jars = listOf("lwjgl-3.4.3.jar", "lwjgl-glfw-3.4.3.jar", "lwjgl-vulkan-3.4.3.jar", "lwjgl-vma-3.4.3.jar", "lwjgl-shaderc-3.4.3.jar", "lwjgl-spvc-3.4.3.jar")
        jars.forEach { Files.write(compDir.resolve("jars/$it"), zipBytes(mapOf("test-marker.txt" to it.toByteArray()))) }
        Files.write(compDir.resolve("lib/libshaderc.so"), ByteArray(1))
        return InstalledComponent(ComponentManifest(1, "lwjgl34-android", "LWJGL", "3.4.3-r1", "lwjgl", "arm64-v8a", "BSD-3-Clause", "test",
            listOf("lwjgl:3.4.3"), jars.map { "jars/$it" }, "lib", emptyList()), compDir)
    }

    private fun plan(dirs: LauncherDirs, profile: Profile, comp: InstalledComponent, extras: InstalledComponent?, shaderc: Path? = comp.libDir.resolve("libshaderc.so"),
                     graphics: GraphicsDecision? = null, turnipDir: Path? = null): LaunchPlan {
        val rv = Installer(dirs, http, DownloadManager(http), android).resolveLibraries(meta, listOf("1.20.1"), "1.20.1")
        val rtDir = tempDir(); Files.createDirectories(rtDir.resolve("lib/server")); Files.writeString(rtDir.resolve("release"), "JAVA_VERSION=\"21.0.1\"\nOS_ARCH=\"aarch64\"\n")
        Files.write(rtDir.resolve("lib/server/libjvm.so"), ByteArray(4))
        val rt = RuntimeProbe.probe(rtDir, RuntimeSource.IMPORTED, true)!!
        val mg = tempDir().resolve("libmobileglues.so").also { Files.write(it, ByteArray(1)) }
        val renv = RendererEnvironment(android, 34, 32, "1.1.0", mapOf("libmobileglues.so" to mg), "1.20.1", true, true)
        return LaunchPlanner(dirs, android).plan(LaunchInput(profile, rv, rt, offline, MobileGluesBackend().configure(renv, emptyMap()), 2048, 1920, 1080, tempDir(),
            comp, tempDir().resolve("libcsglfw.so"), extras = extras, shadercLibrary = shaderc, graphics = graphics, turnipDir = turnipDir))
    }

    @Test fun fabricVulkanModUsesMatchingLwjglModulesAndVmaBuild() {
        val dirs = LauncherDirs(tempDir()); val profile = Profile(name = "V", versionId = "26.1.2", loader = LoaderSpec(LoaderType.FABRIC, "0.20.1"), jvmArgs = "-Dfabric.addMods=/existing/example.jar")
        modJar(profile.gameDir(dirs).resolve("mods"), "VulkanMod_26.1.2-0.6.8.jar", listOf("META-INF/jars/lwjgl-vma-3.4.1.jar", "META-INF/jars/lwjgl-vulkan-3.4.1.jar", "META-INF/jars/lwjgl-shaderc-3.4.1.jar"))
        val comp = lwjgl34(); val x = extras(listOf("7.0.4"), listOf("3.3.3", "3.4.1", "3.4.3"))
        val p = plan(dirs, profile, comp, x)
        val cp = p.classpath.map { Path.of(it).fileName.toString() }
        assertTrue("lwjgl-3.4.3.jar" in cp && "lwjgl-spvc-3.4.3.jar" in cp, cp.toString())
        assertTrue(cp.none { it.startsWith("lwjgl-vulkan") || it.startsWith("lwjgl-vma") || it.startsWith("lwjgl-shaderc") }, "modules are provided to Fabric as 3.4.3 candidates: $cp")
        val vma = x.libDir.resolve("vma/3.4.3").toAbsolutePath().toString()
        val extras = p.jvmArgs.single { it.startsWith("-Dfabric.addMods=") }.removePrefix("-Dfabric.addMods=").split(java.io.File.pathSeparator)
        assertEquals("/existing/example.jar", extras.first())
        assertEquals(4, extras.size)
        extras.drop(1).forEach { jar ->
            java.util.zip.ZipFile(jar).use { z ->
                assertNotNull(z.getEntry("test-marker.txt"))
                val json = z.getInputStream(z.getEntry("fabric.mod.json")).bufferedReader().readText()
                assertTrue(json.contains("\"version\":\"3.4.3\""), json)
            }
        }
        assertEquals("-Dorg.lwjgl.librarypath=$vma:${comp.libDir.toAbsolutePath()}", p.jvmArgs.single { it.startsWith("-Dorg.lwjgl.librarypath=") })
        val vkLib = p.jvmArgs.filter { it.startsWith("-Dorg.lwjgl.vulkan.libname=") }
        assertEquals(1, vkLib.size, vkLib.toString()); assertTrue(vkLib[0].endsWith("/libcsvulkan.so"), vkLib[0])
        assertEquals(vma, p.nativeDirs.first()); assertEquals(listOf("VulkanMod_26.1.2-0.6.8.jar"), p.vulkanMods)
        assertTrue("-Doshi.os.linux.allowudev=false" in p.jvmArgs)
        // the runtime environment keeps the planner's choices
        val e = AndroidRuntimeEnv.build("/r/lib/server/libjvm.so", 21, p.nativeDirs, emptyMap(), "/t", "/g", "/r", "UTC", "14", p.jvmArgs)
        assertTrue(e.jvmOptions.none { it.startsWith("-Dorg.lwjgl.vulkan.libname=") || it.startsWith("-Djna.boot.library.path=") })
        assertTrue(vma in e.linkerPath.split(':'))
    }

    @Test fun lwjglOverrideOnlyAppliesToKnownFabricMismatch() {
        val comp = lwjgl34()
        val known = VulkanModScan(listOf("VulkanMod.jar"), mapOf("lwjgl-vulkan" to "3.4.1", "lwjgl-vma" to "3.4.1"))
        assertTrue(FabricLwjglOverrides.create(known, comp, false, tempDir()).isEmpty())
        assertTrue(FabricLwjglOverrides.create(VulkanModScan(listOf("old.jar"), mapOf("lwjgl-vulkan" to "3.3.3")), comp, true, tempDir()).isEmpty())
        assertFailsWith<LaunchPlanException> {
            FabricLwjglOverrides.create(VulkanModScan(listOf("mixed.jar"), mapOf("lwjgl-vulkan" to "3.4.1", "lwjgl-vma" to "3.4.2")), comp, true, tempDir())
        }
    }

    @Test fun vulkanModOnLwjgl33UsesTheBundledShaderc() {
        val dirs = LauncherDirs(tempDir()); val profile = Profile(name = "V", versionId = "1.21.11")
        modJar(profile.gameDir(dirs).resolve("mods"), "VulkanMod.jar", listOf("META-INF/jars/lwjgl-vma-3.3.3.jar", "META-INF/jars/lwjgl-vulkan-3.3.3.jar", "META-INF/jars/lwjgl-shaderc-3.3.3.jar"))
        val compDir = tempDir(); Files.createDirectories(compDir.resolve("lib"))
        val comp = InstalledComponent(ComponentManifest(1, "lwjgl3-android", "LWJGL", "3.3.3-r1", "lwjgl", "arm64-v8a", "BSD", "test", listOf("lwjgl:3.3.3"), emptyList(), "lib", emptyList()), compDir)
        val shaderc = tempDir().resolve("libshaderc.so").also { Files.write(it, ByteArray(1)) }
        val p = plan(dirs, profile, comp, extras(emptyList(), listOf("3.3.3")), shaderc)
        assertTrue("-Dorg.lwjgl.shaderc.libname=${shaderc.toAbsolutePath()}" in p.jvmArgs)
        assertTrue(p.jvmArgs.any { it.startsWith("-Dorg.lwjgl.vulkan.libname=") && it.endsWith("/libcsvulkan.so") })
        assertTrue(p.jvmArgs.none { it.startsWith("-Dorg.lwjgl.sdl.libname=") })
        assertFailsWith<LaunchPlanException> { plan(dirs, profile, comp, extras(emptyList(), listOf("3.3.3")), null) }.also { assertTrue("shaderc" in it.message!!) }
    }

    @Test fun unknownVmaVersionOrMissingExtrasIsExplained() {
        val dirs = LauncherDirs(tempDir()); val profile = Profile(name = "V", versionId = "1.20.1")
        modJar(profile.gameDir(dirs).resolve("mods"), "VulkanMod-0.3.9.jar", listOf("META-INF/jars/lwjgl-vma-3.3.1.jar", "META-INF/jars/lwjgl-vulkan-3.3.1.jar"))
        val e = assertFailsWith<LaunchPlanException> { plan(dirs, profile, lwjgl34(), extras(emptyList(), listOf("3.3.2", "3.3.3"))) }
        assertTrue("3.3.1" in e.message!! && "3.3.2, 3.3.3" in e.message!! && "VulkanMod-0.3.9.jar" in e.message!!, e.message)
        assertFailsWith<LaunchPlanException> { plan(dirs, profile, lwjgl34(), null) }.also { assertTrue("extras" in it.message!!) }
    }

    @Test fun withoutVulkanModsVanillaStaysOnOpenGl() {
        val dirs = LauncherDirs(tempDir()); val profile = Profile(name = "G", versionId = "26.3")
        val comp = lwjgl34(); val p = plan(dirs, profile, comp, null)
        assertTrue(p.vulkanMods.isEmpty())
        assertTrue(p.classpath.any { it.endsWith("lwjgl-vulkan-3.4.3.jar") })
        assertTrue(p.jvmArgs.single { it.startsWith("-Dorg.lwjgl.vulkan.libname=") }.endsWith("vulkan-not-available.so"))
        assertEquals("-Dorg.lwjgl.librarypath=${comp.libDir.toAbsolutePath()}", p.jvmArgs.single { it.startsWith("-Dorg.lwjgl.librarypath=") })
    }

    private fun vanillaVulkan(driver: String) = GraphicsDecision(VulkanUse.MINECRAFT, true, driver, "test")

    @Test fun minecraftsOwnVulkanRendererUsesCsVulkanAndTheComponentsVma() {
        val dirs = LauncherDirs(tempDir()); val profile = Profile(name = "V", versionId = "26.3", graphicsApi = "vulkan")
        val comp = lwjgl34(); val x = extras(listOf("7.0.4"), listOf("3.4.1", "3.4.3"))
        val p = plan(dirs, profile, comp, x, graphics = vanillaVulkan(VulkanReport.SYSTEM))
        assertTrue(p.vulkan); assertEquals(VulkanReport.SYSTEM, p.vulkanDriver); assertTrue(p.vulkanMods.isEmpty())
        assertTrue(p.jvmArgs.single { it.startsWith("-Dorg.lwjgl.vulkan.libname=") }.endsWith("/libcsvulkan.so"))
        val vma = x.libDir.resolve("vma/3.4.3").toAbsolutePath().toString()
        assertEquals("-Dorg.lwjgl.librarypath=$vma:${comp.libDir.toAbsolutePath()}", p.jvmArgs.single { it.startsWith("-Dorg.lwjgl.librarypath=") })
        val i = p.gameArgs.indexOf("--graphicsBackend"); assertTrue(i >= 0, p.gameArgs.toString()); assertEquals("vulkan", p.gameArgs[i + 1])
        assertTrue(p.classpath.any { it.endsWith("lwjgl-vulkan-3.4.3.jar") } && p.classpath.any { it.endsWith("lwjgl-vma-3.4.3.jar") })
        assertNull(p.env["CS_VK_DRIVER"])
    }

    @Test fun turnipDriverIsPassedToTheGameProcess() {
        val dirs = LauncherDirs(tempDir()); val profile = Profile(name = "V", versionId = "26.3", graphicsApi = "vulkan", vulkanDriver = "turnip")
        val tdir = tempDir()
        val p = plan(dirs, profile, lwjgl34(), extras(emptyList(), listOf("3.4.3")), graphics = vanillaVulkan(VulkanReport.TURNIP), turnipDir = tdir)
        assertEquals("turnip", p.env["CS_VK_DRIVER"]); assertEquals(tdir.toAbsolutePath().toString(), p.env["CS_TURNIP_DIR"]); assertEquals(VulkanReport.TURNIP, p.vulkanDriver)
        assertFailsWith<LaunchPlanException> { plan(dirs, profile, lwjgl34(), extras(emptyList(), listOf("3.4.3")), graphics = vanillaVulkan(VulkanReport.TURNIP), turnipDir = null) }
            .also { assertTrue("Turnip" in it.message!!) }
    }

    @Test fun openGlChoiceIsForcedWithTheLaunchArgumentAndVulkanStaysDisabled() {
        val dirs = LauncherDirs(tempDir()); val profile = Profile(name = "G", versionId = "26.3")
        val p = plan(dirs, profile, lwjgl34(), null, graphics = GraphicsDecision(VulkanUse.MINECRAFT, false, reason = "auto"))
        assertFalse(p.vulkan); assertNull(p.vulkanDriver)
        val i = p.gameArgs.indexOf("--graphicsBackend"); assertEquals("opengl", p.gameArgs[i + 1])
        assertTrue(p.jvmArgs.single { it.startsWith("-Dorg.lwjgl.vulkan.libname=") }.endsWith("vulkan-not-available.so"))
        // versions without Minecraft's Vulkan renderer never get the argument (their parser would reject it)
        val old = plan(dirs, profile.copy(versionId = "1.21.1"), lwjgl34(), null, graphics = GraphicsDecision(null, false, reason = "old"))
        assertTrue("--graphicsBackend" !in old.gameArgs)
    }

    @Test fun vanillaVulkanExplainsAMissingVmaBuild() {
        val dirs = LauncherDirs(tempDir()); val profile = Profile(name = "V", versionId = "26.3", graphicsApi = "vulkan")
        val e = assertFailsWith<LaunchPlanException> { plan(dirs, profile, lwjgl34(), extras(emptyList(), listOf("3.4.1")), graphics = vanillaVulkan(VulkanReport.SYSTEM)) }
        assertTrue("3.4.3" in e.message!! && "OpenGL" in e.message!!, e.message)
    }
}
