package pro.cslauncher.core

import pro.cslauncher.core.content.*
import kotlin.test.*

class OptiFineDownloadsTest {
    private fun res(n: String) = javaClass.getResource("/fixtures/$n")!!.readText()

    @Test fun parsesTheOfficialDownloadsPage() {
        val builds = OptiFineDownloads.parseDownloadsPage(res("optifine-downloads.html"))
        assertTrue(builds.size >= 8, "found ${builds.size}")
        val first = builds.first()
        assertEquals("26.2", first.minecraftVersion); assertTrue(first.preview); assertEquals("HD_U_K2_pre5", first.edition)
        val j9 = builds.first { it.fileName == "OptiFine_1.21.11_HD_U_J9.jar" }
        assertEquals("1.21.11", j9.minecraftVersion); assertFalse(j9.preview); assertEquals("Forge 61.0.8", j9.forge); assertEquals("05.02.2026", j9.date)
        assertEquals("HD_U", j9.mirrorType); assertEquals("J9", j9.mirrorPatch)
        assertEquals("HD_U_K2", first.mirrorType); assertEquals("pre5", first.mirrorPatch)
        assertEquals(builds.size, builds.map { it.fileName }.toSet().size)
    }

    @Test fun findsTheOneTimeLinkOnTheMirrorPage() {
        val link = OptiFineDownloads.parseAdloadPage(res("optifine-adloadx.html"), "OptiFine_1.21.11_HD_U_J9.jar")
        assertNotNull(link)
        assertTrue(link.startsWith("https://optifine.net/downloadx?f=OptiFine_1.21.11_HD_U_J9.jar&x="), link)
        assertNull(OptiFineDownloads.parseAdloadPage(res("optifine-adloadx.html"), "OptiFine_1.8.9_HD_U_M5.jar"))
    }

    @Test fun parsesTheMirrorList() {
        val l = OptiFineDownloads.parseMirrorList(res("bmclapi-optifine-versionlist.json"))
        assertTrue(l.isNotEmpty())
        assertEquals("preview_OptiFine_26.2_HD_U_K2_pre5.jar", l.first().fileName)   // newest first
    }

    @Test fun fileNames() {
        assertNull(OptiFineBuild.fromFileName("OptiFine_1.4.6_HD_U_D5.zip"))
        assertEquals("1.20.1", OptiFineBuild.fromFileName("OptiFine_1.20.1_HD_U_I6.jar")!!.minecraftVersion)
        assertEquals("HD U I6", OptiFineBuild.fromFileName("OptiFine_1.20.1_HD_U_I6.jar")!!.title)
        assertNull(OptiFineBuild.fromFileName("../OptiFine_1.20.1_HD_U_I6.jar"))
    }
}
