package pro.cslauncher.core

import org.junit.Assume.assumeTrue
import pro.cslauncher.core.content.*
import pro.cslauncher.core.install.LauncherDirs
import pro.cslauncher.core.net.UrlConnectionTransport
import pro.cslauncher.core.profile.LoaderType
import java.io.File
import java.nio.file.Files
import java.nio.file.Paths
import kotlin.test.*

/**
 * Runs the real Forge installer end to end (network, ~1 min) through [LoaderInstaller] with a desktop-process runner.
 * Opt-in: CS_LIVE_LOADERS=1 (CI and normal runs skip it).
 */
class LoaderLiveTest {
    private val processRunner = JavaTaskRunner { task, onLine ->
        val java = Paths.get(System.getProperty("java.home"), "bin", "java").toString()
        val p = ProcessBuilder(listOf(java, "-Xmx${task.heapMb}m", "-Djava.awt.headless=true", "-cp", task.classpath.joinToString(File.pathSeparator), task.mainClass) + task.args)
            .directory(File(task.workDir)).redirectErrorStream(true).start()
        File(task.logFile).bufferedWriter().use { log -> p.inputStream.bufferedReader().forEachLine { log.appendLine(it); onLine(it) } }
        p.waitFor()
    }

    @Test fun realForgeInstallerProducesALaunchableProfile() {
        assumeTrue(System.getenv("CS_LIVE_LOADERS") == "1")
        val dirs = LauncherDirs(tempDir("live")); dirs.createBase()
        val li = LoaderInstaller(UrlConnectionTransport(), dirs, processRunner)
        val versions = li.versions(LoaderType.FORGE, "1.20.1")
        val pick = versions.first { it.recommended }
        val steps = mutableListOf<String>()
        val id = li.install(LoaderType.FORGE, "1.20.1", pick.version) { steps += it }
        println("installed $id; steps: ${steps.distinct().take(12)}")
        assertTrue(id.startsWith("1.20.1-forge-"))
        assertTrue(Files.isRegularFile(dirs.versionJson(id)))
        assertTrue(Files.size(dirs.versionJar(id)) > 1_000_000, "named client jar copied")
        assertTrue(steps.any { it.startsWith("Patching") }, "processor progress reported")
        assertTrue(Files.isDirectory(dirs.libraries.resolve("net/minecraftforge/forge")))
    }
}
