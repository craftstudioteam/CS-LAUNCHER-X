package pro.cslauncher.app.game

import org.junit.Assert.*
import org.junit.Test
import pro.cslauncher.core.launch.LaunchPlan
import pro.cslauncher.core.launch.LaunchState
import pro.cslauncher.core.launch.SessionTracker
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread

class GameSessionTest {
    private fun plan(dir: String) = LaunchPlan(
        profileId = "p1", profileName = "Test", versionId = "1.21.11", mainClass = "Main",
        javaHome = dir, javaMajor = 21, javaExecutable = "java", libjvm = null,
        classpath = emptyList(), nativeDirs = emptyList(), jvmArgs = emptyList(), gameArgs = emptyList(),
        workingDir = dir, env = emptyMap(), rendererId = "test", rendererContext = "test",
        rendererLibraries = emptyMap(), controlLayoutId = "default", sessionDir = dir,
        logFile = "$dir/game.log", width = 1280, height = 720,
    )

    @Test fun lateLogLinesCannotReviveAnExitedSession() {
        val dir = Files.createTempDirectory("game-session")
        val session = GameSession(plan(dir.toString()), null, 1234)
        session.exited(0)
        session.onLine("Sound engine started")
        val record = SessionTracker.readSession(dir)!!
        assertEquals(LaunchState.EXITED, record.state)
        assertNotNull(record.endedAtMs)
        assertEquals(1234, record.processId ?: -1)
    }

    @Test fun forcedCloseIsIntentionalAndNeverAReportedCrash() {
        val dir = Files.createTempDirectory("game-stop")
        val session = GameSession(plan(dir.toString()), null, 1234)
        session.onLine("Sound engine started")
        session.exited(137, stoppedByUser = true)
        session.onLine("---- Minecraft Crash Report ----")
        val record = SessionTracker.readSession(dir)!!
        assertEquals(LaunchState.EXITED, record.state)
        assertTrue(record.stoppedByUser)
        assertNotNull(record.endedAtMs)
        assertNull(record.failedAt)
    }

    @Test fun logAndExitRaceLeavesTerminalState() {
        repeat(20) {
            val dir = Files.createTempDirectory("game-race")
            val session = GameSession(plan(dir.toString()), null, 1234)
            val latch = CountDownLatch(1)
            val log = thread { latch.await(); repeat(10) { session.onLine("Sound engine started") } }
            val exit = thread { latch.await(); session.exited(0) }
            latch.countDown(); log.join(); exit.join()
            val record = SessionTracker.readSession(dir)!!
            assertEquals(LaunchState.EXITED, record.state)
            assertNotNull(record.endedAtMs)
        }
    }
}
