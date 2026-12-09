package pro.cslauncher.app.files

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentIdsTest {
    private val root = "/storage/emulated/0/Android/data/pro.cslauncher.app/files/minecraft"

    @Test fun idsMapToPathsInsideTheRoot() {
        assertEquals("", DocumentIds.relativePath("cs:"))
        assertEquals("instances/p1/mods", DocumentIds.relativePath("cs:instances/p1/mods"))
        assertEquals("cs:", DocumentIds.idFor(root, root))
        assertEquals("cs:instances/p1/saves", DocumentIds.idFor(root, "$root/instances/p1/saves"))
    }

    @Test fun climbingOutIsRejected() {
        for (bad in listOf("cs:../secrets.json", "cs:instances/../../x", "cs:a//b", "cs:./a", "cs:a\\b", "other:abc", "cs:a\u0000b"))
            assertNull(bad, DocumentIds.relativePath(bad))
        assertTrue(runCatching { DocumentIds.idFor(root, "/data/data/pro.cslauncher.app/files/secrets.json") }.isFailure)
        assertTrue(runCatching { DocumentIds.idFor(root, "${root}2/x") }.isFailure)
    }

    @Test fun accountsAndActivationAreHidden() {
        assertTrue(DocumentIds.isHidden(root, "$root/launcher-config"))
        assertTrue(DocumentIds.isHidden(root, "$root/launcher-config/accounts.json"))
        assertFalse(DocumentIds.isHidden(root, root))
        assertFalse(DocumentIds.isHidden(root, "$root/instances/launcher-config"))
        assertFalse(DocumentIds.isHidden(root, "$root/launcher-configs"))
    }

    @Test fun minecraftFileTypes() {
        val none: (String) -> String? = { null }
        assertEquals("application/java-archive", DocumentIds.mimeForName("sodium-0.6.jar", none))
        assertEquals("application/zip", DocumentIds.mimeForName("Faithful.zip", none))
        assertEquals("application/zip", DocumentIds.mimeForName("pack.mrpack", none))
        assertEquals("text/plain", DocumentIds.mimeForName("latest.log", none))
        assertEquals("application/json", DocumentIds.mimeForName("pack.mcmeta", none))
        assertEquals("image/png", DocumentIds.mimeForName("2026-10-25_12.00.00.png") { if (it == "png") "image/png" else null })
        assertEquals("application/octet-stream", DocumentIds.mimeForName("level.dat", none))
        assertEquals("application/octet-stream", DocumentIds.mimeForName("README", none))
    }
}
