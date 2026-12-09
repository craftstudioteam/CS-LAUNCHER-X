package pro.cslauncher.core

import kotlinx.coroutines.runBlocking
import pro.cslauncher.core.content.*
import pro.cslauncher.core.download.DownloadManager
import pro.cslauncher.core.install.*
import pro.cslauncher.core.account.LaunchSession
import pro.cslauncher.core.launch.*
import pro.cslauncher.core.net.UrlConnectionTransport
import pro.cslauncher.core.platform.PlatformInfo
import pro.cslauncher.core.profile.*
import pro.cslauncher.core.renderer.*
import pro.cslauncher.core.runtime.*
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.*

class LoaderTest {
    private fun fixture(name: String) = LoaderTest::class.java.getResource("/fixtures/$name")!!.readText()
    private val http = UrlConnectionTransport()

    @Test fun forgeVersionsComeFromTheMavenMetadataNewestFirst() {
        val meta = LoaderInstaller.parseForgeMetadata(fixture("forge-maven-metadata.json"))
        assertFalse("1.12.2" in meta, "pre-1.13 Forge (LWJGL 2) is not offered")
        assertEquals(listOf("1.13.2", "1.20.1", "1.21.1", "26.3"), meta.keys.toList())
        val v = LoaderInstaller.forgeVersionsFor(meta, "1.20.1", "47.4.27")
        assertEquals("1.20.1-47.4.28", v.first().version)
        assertEquals("47.4.28", v.first().display("1.20.1"))
        assertEquals(listOf("1.20.1-47.4.27"), v.filter { it.recommended }.map { it.version })
        assertEquals("https://maven.minecraftforge.net/net/minecraftforge/forge/1.20.1-47.4.28/forge-1.20.1-47.4.28-installer.jar",
            LoaderInstaller.installerUrl(LoaderType.FORGE, "1.20.1", "1.20.1-47.4.28"))
        assertEquals("1.20.1-47.4.28", LoaderInstaller.normalizeVersion(LoaderType.FORGE, "1.20.1", "47.4.28"))
        assertEquals("1.20.1-47.4.28", LoaderInstaller.normalizeVersion(LoaderType.FORGE, "1.20.1", "1.20.1-47.4.28"))
    }

    @Test fun neoForgeVersionNumbersMapToMinecraftVersions() {
        assertEquals("1.20.2", LoaderInstaller.neoForgeMinecraft("20.2.93"))
        assertEquals("1.21", LoaderInstaller.neoForgeMinecraft("21.0.167"))
        assertEquals("1.21.1", LoaderInstaller.neoForgeMinecraft("21.1.228"))
        assertEquals("26.1", LoaderInstaller.neoForgeMinecraft("26.1.0.19-beta"))
        assertEquals("26.1.1", LoaderInstaller.neoForgeMinecraft("26.1.1.15-beta"))
        assertNull(LoaderInstaller.neoForgeMinecraft("0.25w14craftmine.5-beta"))
        val m = LoaderInstaller.parseNeoForgeVersions(fixture("neoforge-versions.json"))
        assertEquals(listOf("26.3", "26.1.1", "26.1", "1.21.1", "1.21", "1.20.4", "1.20.2"), m.keys.toList())
        assertEquals("26.3.0.101", m.getValue("26.3").first().version)
        assertTrue(m.getValue("26.3").first().stable); assertFalse(m.getValue("26.1").first().stable)
        assertEquals("https://maven.neoforged.net/releases/net/neoforged/neoforge/21.1.228/neoforge-21.1.228-installer.jar",
            LoaderInstaller.installerUrl(LoaderType.NEOFORGE, "1.21.1", "21.1.228"))
        assertEquals("https://maven.neoforged.net/releases/net/neoforged/forge/1.20.1-47.1.106/forge-1.20.1-47.1.106-installer.jar",
            LoaderInstaller.installerUrl(LoaderType.NEOFORGE, "1.20.1", "1.20.1-47.1.106"))
    }

    @Test fun versionComparison() {
        assertTrue(LoaderInstaller.atLeast("1.13", "1.13")); assertTrue(LoaderInstaller.atLeast("1.20.1", "1.13")); assertTrue(LoaderInstaller.atLeast("26.1", "1.13"))
        assertFalse(LoaderInstaller.atLeast("1.12.2", "1.13")); assertFalse(LoaderInstaller.atLeast("1.7.10_pre4", "1.13"))
    }

    private fun installerJar(profile: String, main: String = "net.minecraftforge.installer.SimpleInstaller"): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { z ->
            z.putNextEntry(ZipEntry("META-INF/MANIFEST.MF")); z.write("Manifest-Version: 1.0\r\nMain-Class: $main\r\n".toByteArray()); z.closeEntry()
            z.putNextEntry(ZipEntry("install_profile.json")); z.write(profile.toByteArray()); z.closeEntry()
        }
        return bos.toByteArray()
    }
    private fun sha1(b: ByteArray) = MessageDigest.getInstance("SHA-1").digest(b).joinToString("") { "%02x".format(it) }

    @Test fun readsInstallerAndRejectsLegacyOnes() {
        val f = Files.createTempFile("inst", ".jar")
        Files.write(f, installerJar("""{"spec":1,"version":"1.20.1-forge-47.4.28","minecraft":"1.20.1"}"""))
        val info = LoaderInstaller.readInstaller(f)
        assertEquals("1.20.1-forge-47.4.28", info.versionId); assertEquals("1.20.1", info.minecraftVersion)
        assertEquals("net.minecraftforge.installer.SimpleInstaller", info.mainClass)
        Files.write(f, installerJar("""{"install":{"target":"1.7.10-Forge"},"versionInfo":{"id":"1.7.10-Forge"}}"""))
        assertFailsWith<LoaderInstallException> { LoaderInstaller.readInstaller(f) }
        assertEquals("Patching: binarypatcher", LoaderInstaller.installerStep("  MainClass: net.minecraftforge.binarypatcher.ConsoleTool"))
        assertEquals("Patching: download mojmaps", LoaderInstaller.installerStep("Task: DOWNLOAD_MOJMAPS"))
        assertEquals("Downloading asm-9.8.jar", LoaderInstaller.installerStep("Downloading library from https://maven.neoforged.net/releases/org/ow2/asm/asm/9.8/asm-9.8.jar"))
        assertEquals("Writing the profile", LoaderInstaller.installerStep("Injecting profile"))
        assertEquals("Downloading libraries", LoaderInstaller.installerStep("Downloading libraries"))
        assertNull(LoaderInstaller.installerStep("  Patching net/minecraft/Util\$3 1/1"))
    }

    @Test fun forgeIsInstalledByRunningTheOfficialInstallerHeadless() {
        LocalHttp().use { srv ->
            val jar = installerJar("""{"spec":1,"version":"1.20.1-forge-47.4.28","minecraft":"1.20.1"}""")
            srv.files["/forge.jar"] = jar; srv.files["/forge.jar.sha1"] = sha1(jar).toByteArray()
            val dirs = LauncherDirs(tempDir()); dirs.createBase()
            Files.createDirectories(dirs.versionDir("1.20.1")); Files.write(dirs.versionJar("1.20.1"), ByteArray(1234) { 7 })
            Files.writeString(dirs.versionJson("1.20.1"), MetadataTest().modern)
            var seen: JavaTask? = null
            val runner = JavaTaskRunner { task, onLine ->
                seen = task
                assertTrue(Files.isRegularFile(dirs.root.resolve("launcher_profiles.json")), "the installer needs launcher_profiles.json")
                onLine("  MainClass: net.minecraftforge.binarypatcher.ConsoleTool")
                Files.createDirectories(dirs.versionDir("1.20.1-forge-47.4.28"))
                Files.writeString(dirs.versionJson("1.20.1-forge-47.4.28"), fixture("forge-1.20.1-version.json"))
                0
            }
            val steps = mutableListOf<String>()
            val id = LoaderInstaller(http, dirs, runner) { _, _, _ -> "${srv.base}/forge.jar" }.install(LoaderType.FORGE, "1.20.1", "1.20.1-47.4.28") { steps += it }
            assertEquals("1.20.1-forge-47.4.28", id)
            val t = seen!!
            assertEquals(17, t.javaMajor, "the installer runs on Minecraft's own Java")
            assertEquals(listOf("--installClient", dirs.root.toAbsolutePath().toString()), t.args)
            assertEquals("net.minecraftforge.installer.SimpleInstaller", t.mainClass)
            assertTrue(t.classpath.single().endsWith("forge.jar"))
            assertTrue(steps.any { it.startsWith("Patching") }, steps.toString())
            assertEquals(1234L, Files.size(dirs.versionJar(id)), "client jar provided under the Forge version's name")

            // A failing installer is reported with its exit code; nothing is pretended.
            val failing = JavaTaskRunner { task, _ -> File(task.logFile).writeText("Exception in thread main\njava.io.IOException: boom\n"); 1 }
            val dirs2 = LauncherDirs(tempDir()); dirs2.createBase()
            val e = assertFailsWith<LoaderInstallException> { LoaderInstaller(http, dirs2, failing) { _, _, _ -> "${srv.base}/forge.jar" }.install(LoaderType.FORGE, "1.20.1", "1.20.1-47.4.28") }
            assertTrue(e.message!!.contains("exit 1") && e.message!!.contains("boom"), e.message)

            // A corrupted download is refused before anything runs.
            srv.files["/bad.jar"] = jar; srv.files["/bad.jar.sha1"] = "0".repeat(40).toByteArray()
            assertFailsWith<LoaderInstallException> { LoaderInstaller(http, LauncherDirs(tempDir()).also { it.createBase() }, runner) { _, _, _ -> "${srv.base}/bad.jar" }.install(LoaderType.FORGE, "1.20.1", "x") }
            // Without a runner (e.g. a platform that cannot run Java tasks) Forge is reported unsupported, not faked.
            assertFalse(LoaderInstaller(http, dirs).support(LoaderType.FORGE).supported)
        }
    }

    @Test fun forgeProfileLaunchesWithModulePathAndNamedClientJar() = runBlocking {
        val dirs = LauncherDirs(tempDir()); dirs.createBase()
        Files.createDirectories(dirs.versionDir("1.20.1")); Files.writeString(dirs.versionJson("1.20.1"), MetadataTest().modern)
        val id = "1.20.1-forge-47.4.28"
        Files.createDirectories(dirs.versionDir(id)); Files.writeString(dirs.versionJson(id), fixture("forge-1.20.1-version.json"))
        Files.write(dirs.versionJar("1.20.1"), ByteArray(3)); LoaderInstaller(http, dirs).provideNamedClientJar(id, "1.20.1")
        val linux = PlatformInfo("linux", PlatformInfo.Arch.X86_64, "6.1", false)
        val rv = Installer(dirs, http, DownloadManager(http), linux).resolve(id, null)
        val rtDir = tempDir(); Files.createDirectories(rtDir.resolve("lib/server")); Files.writeString(rtDir.resolve("release"), "JAVA_VERSION=\"17.0.1\"\nOS_ARCH=\"x86_64\"\n")
        Files.write(rtDir.resolve("lib/server/libjvm.so"), ByteArray(4))
        val rt = RuntimeProbe.probe(rtDir, RuntimeSource.IMPORTED, false)!!
        val session = LaunchSession("Steve", "0123456789abcdef0123456789abcdef", "0", "legacy", "0", "0", true)
        val plan = LaunchPlanner(dirs, linux).plan(LaunchInput(Profile(name = "F", versionId = "1.20.1", launchVersionId = id), rv, rt, session,
            SystemGlBackend().configure(LaunchTest.env(linux), emptyMap()), 2048, 0, 0, tempDir()))
        assertEquals("cpw.mods.bootstraplauncher.BootstrapLauncher", plan.mainClass)
        val p = plan.jvmArgs.indexOf("-p"); assertTrue(p >= 0, "module path passed")
        assertTrue(plan.jvmArgs[p + 1].startsWith(dirs.libraries.toAbsolutePath().toString()) && plan.jvmArgs[p + 1].contains("bootstraplauncher-1.1.2.jar"))
        assertTrue(plan.jvmArgs.none { it.contains("\${") }, "every placeholder substituted: ${plan.jvmArgs.filter { it.contains("\${") }}")
        assertTrue(plan.jvmArgs.any { it.startsWith("-DignoreList=") && it.endsWith(",$id.jar") })
        val cp = plan.jvmArgs[plan.jvmArgs.indexOf("-cp") + 1].split(File.pathSeparator)
        assertTrue(cp.last().endsWith("$id/$id.jar"), "client jar is named after the Forge version (in the ignore list): ${cp.last()}")
        assertTrue(plan.gameArgs.containsAll(listOf("--launchTarget", "forgeclient", "--fml.forgeVersion", "47.4.28")))
    }

    @Test fun earlyLoadingWindowIsSwitchedOffKeepingOtherSettings() {
        val g = tempDir()
        assertTrue(LoaderInstaller.disableEarlyWindow(g))
        assertTrue(Files.readString(g.resolve("config/fml.toml")).contains("earlyWindowControl = false"))
        assertFalse(LoaderInstaller.disableEarlyWindow(g), "already off: file left alone")
        Files.writeString(g.resolve("config/fml.toml"), "maxThreads = -1\nearlyWindowControl = true\nearlyWindowWidth = 854\n")
        assertTrue(LoaderInstaller.disableEarlyWindow(g))
        assertEquals("maxThreads = -1\nearlyWindowControl = false\nearlyWindowWidth = 854\n", Files.readString(g.resolve("config/fml.toml")))
    }
}
