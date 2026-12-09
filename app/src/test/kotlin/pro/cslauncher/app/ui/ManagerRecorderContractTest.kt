package pro.cslauncher.app.ui

import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** Source-level checks complement core tests; real MediaProjection still needs a device test. */
class ManagerRecorderContractTest {
    private val root = listOf(File("src/main"), File("app/src/main")).first { it.exists() }
    private fun file(name: String) = File(root, name).readText()
    @Test fun managerRoutesThreeCategories() {
        val main = file("kotlin/pro/cslauncher/app/ui/MainActivity.kt")
        val manager = file("kotlin/pro/cslauncher/app/ui/screens/ManagerScreen.kt")
        assertTrue(main.contains("Tab.MANAGER -> ManagerScreen"))
        listOf("ContentSection.MODS", "ContentSection.RESOURCE_PACKS", "ContentSection.SHADERS").forEach { assertTrue(manager.contains(it)) }
    }
    @Test fun recordingRequestsAudioAndShowsStopAndCursor() {
        val activity = file("kotlin/pro/cslauncher/app/game/GameActivity.kt")
        val overlay = file("kotlin/pro/cslauncher/app/game/TouchOverlayView.kt")
        val native = file("cpp/record_gl.c")
        assertTrue(activity.contains("source == AudioSourceChoice.GAME_AUDIO"))
        assertTrue(activity.contains("wantsAudioPermission"))
        assertTrue(overlay.contains("onStopRecording()"))
        assertTrue(overlay.contains("onRecordCursor?.invoke"))
        assertTrue(native.contains("record_cursor(rw, rh)"))
    }
    @Test fun packCardsUseArtworkAndKeepStableSize() {
        val screen = file("kotlin/pro/cslauncher/app/ui/screens/ContentScreen.kt")
        val artwork = file("kotlin/pro/cslauncher/app/ui/screens/PackArtwork.kt")
        assertTrue(screen.contains("height(172.dp)"))
        assertTrue(screen.contains("PackArtwork(entry.path"))
        assertTrue(artwork.contains("PackInspector.iconBytes(path)"))
        assertTrue(artwork.contains("projectIconForFile(Hashing.sha1(path))"))
    }

}
