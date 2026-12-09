package pro.cslauncher.core

import pro.cslauncher.core.controls.*
import java.nio.file.Files
import kotlin.io.path.exists
import kotlin.io.path.listDirectoryEntries
import kotlin.test.*

/** The visible `controlmap` folder: layouts copied into it are imported automatically and nothing is ever lost. */
class ControlMapFolderTest {
    private val pojav = """{"version":6,"scaledAt":50,"mControlDataList":[{"name":"E","keycodes":[69,0,0,0],"dynamicX":"10","dynamicY":"10","width":25,"height":25}]}"""

    @Test fun droppedPojavLayoutIsImportedAndTheOriginalKept() {
        val dir = tempDir("controlmap")
        Files.writeString(dir.resolve("My Mojo Layout.json"), pojav)
        val store = ControlLayoutStore(dir)
        val ids = store.list().map { it.id }
        assertTrue("my-mojo-layout" in ids, "imported: $ids")
        assertEquals(listOf("My Mojo Layout"), store.lastImported)
        assertTrue(dir.resolve("my-mojo-layout.json").exists())
        assertFalse(dir.resolve("My Mojo Layout.json").exists())
        assertEquals(pojav, Files.readString(dir.resolve(".originals/My Mojo Layout.json")))
        // Listing again changes nothing.
        assertEquals(ids, store.list().map { it.id }); assertEquals(emptyList(), store.lastImported)
    }

    @Test fun aDroppedFileWithTheSameNameAsItsLayoutIsNotOverwritten() {
        val dir = tempDir("controlmap")
        Files.writeString(dir.resolve("mylayout.json"), pojav)   // converts to id "mylayout" = the same file name
        val store = ControlLayoutStore(dir)
        val l = store.load("mylayout")
        assertEquals("mylayout", l.id)
        assertEquals(pojav, Files.readString(dir.resolve(".originals/mylayout.json")))
        assertTrue(ControlLayoutCodec.decode(Files.readString(dir.resolve("mylayout.json"))).id == "mylayout")
    }

    @Test fun anExportWithAnotherFileNameIsImportedAndBrokenFilesMoveAside() {
        val dir = tempDir("controlmap")
        val src = ControlLayoutStore(tempDir("other"))
        Files.writeString(dir.resolve("from my friend.json"), src.export(ControlLayoutStore.DEFAULT_ID))
        Files.writeString(dir.resolve("notes.json"), "{not a layout")
        val store = ControlLayoutStore(dir)
        assertEquals(2, store.list().size)                       // built-in default + the friend's copy
        assertTrue(dir.resolve("not-imported/notes.json").exists())
        assertTrue(dir.resolve("not-imported/notes.json.txt").exists())
        assertEquals(1, dir.resolve(".originals").listDirectoryEntries().size)
    }

    @Test fun oldPrivateFolderMovesIntoControlmap() {
        val root = tempDir("mc")
        val old = root.resolve("launcher-config/controls"); Files.createDirectories(old)
        val store = ControlLayoutStore(old)
        store.save(DefaultLayouts.defaultTouch().copy(id = "mine", name = "Mine"))
        val map = root.resolve("controlmap"); Files.createDirectories(map)
        Files.writeString(map.resolve("keep.json"), "x")
        ControlLayoutStore.migrate(old, map)
        assertTrue(map.resolve("mine.json").exists()); assertFalse(old.exists())
        assertEquals("x", Files.readString(map.resolve("keep.json")))
        assertTrue(ControlLayoutStore(map).list().any { it.id == "mine" })
    }
}
