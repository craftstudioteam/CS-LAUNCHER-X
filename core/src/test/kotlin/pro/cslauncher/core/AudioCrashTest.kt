package pro.cslauncher.core

import pro.cslauncher.core.diagnostics.CrashAnalyzer
import pro.cslauncher.core.diagnostics.FailureKind
import kotlin.test.*

class AudioCrashTest {
    // Shape of the reported Minecraft 26.3 crash (LWJGL 3.4.3 on Java 25, OpenAL Soft 1.23.1), with the usual GL
    // capability lines that made the old analyzer say "Unsupported renderer".
    private val crash = """
        [Render thread/INFO]: Backend library: LWJGL version 3.4.3+1
        [Render thread/INFO]: OpenGL 3.2 core profile context, GL_ARB_vertex_attrib_binding GL_ARB_buffer_storage
        [Render thread/INFO]: Using optional rendering extensions: GL_ARB_buffer_storage, GL_ARB_direct_state_access
        ---- Minecraft Crash Report ----
        Description: Initializing game

        java.lang.IllegalArgumentException: Symbol is NULL
        	at java.base/jdk.internal.foreign.abi.SharedUtils.checkSymbol(SharedUtils.java:351)
        	at org.lwjgl.openal.SOFTSystemEvents.alcEventIsSupportedSOFT(SOFTSystemEvents.java:62)
        	at com.mojang.blaze3d.audio.CallbackDeviceTracker.isSupportedForPlaybackDevice(CallbackDeviceTracker.java:44)
        	at com.mojang.blaze3d.audio.CallbackDeviceTracker.isSupported(CallbackDeviceTracker.java:36)
    """.trimIndent()

    @Test fun openAlMissingSymbolIsASoundProblemNotARenderer() {
        val all = CrashAnalyzer.analyze(crash, 1)
        val top = all.first()
        assertEquals(FailureKind.AUDIO_ENGINE, top.kind)
        assertFalse(top.kind.rendererRelated, "must not count against the renderer in automatic mode")
        assertTrue("SOFTSystemEvents.alcEventIsSupportedSOFT" in top.explanation)
        assertTrue(top.evidence.any { "Symbol is NULL" in it })
        assertTrue(all.none { it.kind == FailureKind.UNSUPPORTED_RENDERER }, "GL capability lines are not an error")
    }

    @Test fun soundWarningsInAHealthyLogAreIgnored() {
        val warn = """
            [Sound engine/WARN]: Failed to check event 19aa, error: a004
            [Render thread/INFO]: OpenGL 3.2 core profile, GL_ARB_buffer_storage
            	at com.mojang.blaze3d.audio.Library.init(Library.java:120)
        """.trimIndent()
        assertTrue(CrashAnalyzer.analyze(warn, 0).isEmpty())
    }

    @Test fun realMissingGlFeaturesStillPointAtTheRenderer() {
        for (l in listOf("Minecraft requires OpenGL 3.2 or newer", "OpenGL 3.2 core profile is not supported",
                         "Missing required OpenGL extensions: GL_ARB_vertex_attrib_binding", "GL_ARB_buffer_storage is not supported"))
            assertEquals(FailureKind.UNSUPPORTED_RENDERER, CrashAnalyzer.analyze(l, 1).first().kind, l)
    }
}
