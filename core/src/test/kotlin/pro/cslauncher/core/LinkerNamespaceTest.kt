package pro.cslauncher.core

import pro.cslauncher.core.diagnostics.CrashAnalyzer
import pro.cslauncher.core.diagnostics.FailureKind
import pro.cslauncher.core.diagnostics.RepairAction
import kotlin.test.*

class LinkerNamespaceTest {
    // Reported log (build 79): Minecraft 26.1 Fabric with CSGE; the game then waited silently and was stopped (137).
    private val blocked = """
        [11:11:47] [Render thread/INFO]: Backend library: LWJGL version 3.4.3-snapshot
        [CSLauncher] dlopen /data/user/0/pro.cslauncher.app/files/components/csge/lib/libcsge.so failed: dlopen failed: library "/data/user/0/pro.cslauncher.app/files/components/csge/lib/libcsge.so" needed or dlopened by "/data/app/pro.cslauncher.app-Ar7UaJcr9hxkMjS9zPUPig==/lib/arm64/libcsglfw.so" is not accessible for the namespace "(anonymous)"
    """.trimIndent()

    @Test fun namespaceBlockIsNotReportedAsAMissingFile() {
        val d = CrashAnalyzer.analyze(blocked, 137).first()
        assertEquals(FailureKind.MISSING_NATIVE, d.kind)
        assertTrue(d.confidence > 0.9)
        assertTrue("(anonymous)" in d.explanation)
        assertTrue("update CS Launcher X" in d.explanation, d.explanation)
        assertTrue(d.repairs.none { it == RepairAction.RebuildNatives }, "rebuilding natives cannot fix a namespace block")
    }

    @Test fun reportsWhenTheFixWasAppliedButFailedAnyway() {
        val log = "[CSLauncher] LWJGL linker fix: ok (1 import routed through the app namespace)\n" + blocked
        val d = CrashAnalyzer.linkerNamespace(log.lines())!!
        assertTrue("was applied" in d.explanation)
    }

    @Test fun duplicateWindowLibraryIsDetected() {
        val log = "[CSLauncher] LWJGL linker fix: not applied (found=1, failed=1)\n" +
            "[CSLauncher] Android linker namespace problem: LWJGL loaded a second copy of libcsglfw.so that cannot receive the game window (CS_LINKER_DUPLICATE)."
        val d = CrashAnalyzer.linkerNamespace(log.lines())!!
        assertTrue("could not be applied" in d.explanation)
    }

    @Test fun healthyLogHasNoNamespaceDiagnosis() {
        assertNull(CrashAnalyzer.linkerNamespace(listOf("[CSLauncher] LWJGL linker fix: ok (1 import routed through the app namespace)", "Setting user: Player")))
    }
}
