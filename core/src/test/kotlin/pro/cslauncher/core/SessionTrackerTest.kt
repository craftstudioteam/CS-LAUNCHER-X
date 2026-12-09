package pro.cslauncher.core

import pro.cslauncher.core.launch.*
import pro.cslauncher.core.util.CsJson
import pro.cslauncher.core.util.FsUtil
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.*

/**
 * Regression tests for launch/session state tracking so the launcher Play button never sticks on "Playing" after the
 * game closes, crashes, or finishes its exit-delay window while MainActivity resumes.
 */
class SessionTrackerTest {
    private fun writeSession(root: Path, name: String, rec: SessionRecord): Path {
        val dir = root.resolve(name)
        Files.createDirectories(dir)
        FsUtil.writeAtomic(dir.resolve("session.json"), CsJson.encodeToString(SessionRecord.serializer(), rec))
        return dir
    }

    @Test fun exitedSessionIsNotActiveWhileGameProcessFinishesShuttingDown() {
        val sessions = tempDir("sessions")
        // Running game -> active RUNNING ("Playing").
        val running = SessionRecord(
            profileId = "p1", versionId = "1.21.11", rendererId = "mobileglues",
            state = LaunchState.RUNNING, milestones = listOf(Milestone.READY),
            startedAtMs = 1_000L, endedAtMs = null,
        )
        writeSession(sessions, "20261116-120000", running)
        assertEquals(LaunchState.RUNNING, SessionTracker.activeGameState(sessions, processAlive = true))

        // Player clicks Quit Game: GameSession.exited(0) sets endedAtMs & EXITED, MainActivity resumes before killProcess fires.
        val exited = running.copy(state = LaunchState.EXITED, exitCode = 0, endedAtMs = 5_000L)
        writeSession(sessions, "20261116-120000", exited)
        assertNull(SessionTracker.activeGameState(sessions, processAlive = true), "must clear Playing immediately even while :game is still alive")
        assertFalse(SessionTracker.isSessionActive(exited, isLatest = true, processAlive = true))
    }

    @Test fun failedKilledOlderAndMissingSessionsNeverReportPlaying() {
        val sessions = tempDir("sessions2")
        assertNull(SessionTracker.activeGameState(sessions, processAlive = true), "empty sessions directory")

        // Older session that crashed without endedAtMs + newer session that exited cleanly: neither is active.
        val staleRunning = SessionRecord("p1", "1.21.11", "mobileglues", LaunchState.RUNNING, startedAtMs = 1_000L, endedAtMs = null)
        val latestFailed = SessionRecord("p1", "1.21.11", "mobileglues", LaunchState.FAILED, failedAt = LaunchState.LOADING_GAME, exitCode = 1, startedAtMs = 2_000L, endedAtMs = null)
        writeSession(sessions, "20261116-100000", staleRunning)
        writeSession(sessions, "20261116-110000", latestFailed)
        assertFalse(SessionTracker.isSessionActive(staleRunning, isLatest = false, processAlive = true))
        assertFalse(SessionTracker.isSessionActive(latestFailed, isLatest = true, processAlive = true))
        assertNull(SessionTracker.activeGameState(sessions, processAlive = true))

        // Process killed cleanly without writing endedAtMs -> processAlive = false clears active state immediately.
        writeSession(sessions, "20261116-120000", staleRunning)
        assertEquals(LaunchState.RUNNING, SessionTracker.activeGameState(sessions, processAlive = true))
        assertNull(SessionTracker.activeGameState(sessions, processAlive = false))
    }

    @Test fun differentGameProcessCannotReviveAnOldSession() {
        val rec = SessionRecord("p1", "1.21.11", "test", LaunchState.RUNNING,
            startedAtMs = 1000L, processId = 123)
        assertTrue(SessionTracker.isSessionActive(rec, true, true, 123))
        assertFalse(SessionTracker.isSessionActive(rec, true, true, 456))
        assertFalse(SessionTracker.isSessionActive(rec.copy(stoppedByUser = true, state = LaunchState.EXITED, endedAtMs = 2000), true, true, 123))
        // Legacy records have no PID and continue to use the process-liveness check.
        assertTrue(SessionTracker.isSessionActive(rec.copy(processId = null), true, true, 456))
    }

    @Test fun intentionalEngineStopIsPreservedAcrossCleanup() {
        val marker = tempDir("engine-force").resolve("cs-engine-playing")
        SessionTracker.writeEngineStarted(marker, "p", 1000)
        SessionTracker.markEngineEnded(marker, 2000, stoppedByUser = true)
        SessionTracker.markEngineEnded(marker, 3000)
        val result = SessionTracker.readEngineMarker(marker)!!
        assertTrue(result.stoppedByUser)
        assertEquals(2000L, result.endedAtMs)
        assertFalse(SessionTracker.isEngineActive(marker, true))
    }

    @Test fun engineSessionMarkerClearsImmediatelyOnExitWhileKeepingMetadata() {
        val marker = tempDir("engine").resolve("cs-engine-playing")
        assertFalse(SessionTracker.isEngineActive(marker, processAlive = true))

        SessionTracker.writeEngineStarted(marker, "horizon-prof", 123_456L)
        assertTrue(SessionTracker.isEngineActive(marker, processAlive = true))
        assertFalse(SessionTracker.isEngineActive(marker, processAlive = false))

        // Activity destroyed: marks ended before Process.killProcess, so launcher clears Playing immediately
        // while keeping profileId & startedAtMs to release LaunchLocks and inspect engine error logs.
        SessionTracker.markEngineEnded(marker, endedAtMs = 130_000L)
        assertFalse(SessionTracker.isEngineActive(marker, processAlive = true))
        val parsed = SessionTracker.readEngineMarker(marker)
        assertNotNull(parsed)
        assertEquals("horizon-prof", parsed.profileId)
        assertEquals(123_456L, parsed.startedAtMs)
        assertEquals(130_000L, parsed.endedAtMs)
        assertTrue(parsed.ended)
    }
}
