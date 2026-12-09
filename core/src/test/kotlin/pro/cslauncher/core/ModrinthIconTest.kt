package pro.cslauncher.core

import pro.cslauncher.core.content.ModrinthCatalog
import pro.cslauncher.core.net.HttpResponse
import pro.cslauncher.core.net.HttpTransport
import java.io.ByteArrayInputStream
import kotlin.test.*

class ModrinthIconTest {
    private class FakeHttp(val answers: Map<String, String>) : HttpTransport {
        val urls = mutableListOf<String>()
        override fun open(url: String, headers: Map<String, String>, method: String, body: ByteArray?): HttpResponse {
            urls += url
            val hit = answers.entries.firstOrNull { url.endsWith(it.key) }
            return HttpResponse(if (hit != null) 200 else 404, emptyMap(), ByteArrayInputStream((hit?.value ?: "{}").toByteArray())) {}
        }
    }

    private val sha = "0123456789abcdef0123456789abcdef01234567"

    @Test fun findsIconOfPackByHash() {
        val http = FakeHttp(mapOf(
            "/version_file/$sha?algorithm=sha1" to """{"id":"v1","project_id":"1KVo5zza","files":[]}""",
            "/project/1KVo5zza" to """{"id":"1KVo5zza","title":"Pack","icon_url":"https://cdn.modrinth.com/data/1KVo5zza/icon.png"}"""))
        assertEquals("https://cdn.modrinth.com/data/1KVo5zza/icon.png", ModrinthCatalog(http).projectIconForFile(sha.uppercase()))
        assertEquals(2, http.urls.size)
    }

    @Test fun unknownFileOrNoIconGivesNull() {
        assertNull(ModrinthCatalog(FakeHttp(emptyMap())).projectIconForFile(sha))
        val noIcon = FakeHttp(mapOf("/version_file/$sha?algorithm=sha1" to """{"project_id":"abc"}""", "/project/abc" to """{"icon_url":null}"""))
        assertNull(ModrinthCatalog(noIcon).projectIconForFile(sha))
        val insecure = FakeHttp(mapOf("/version_file/$sha?algorithm=sha1" to """{"project_id":"abc"}""", "/project/abc" to """{"icon_url":"http://x/i.png"}"""))
        assertNull(ModrinthCatalog(insecure).projectIconForFile(sha))
    }

    @Test fun rejectsBadHash() { assertFailsWith<IllegalArgumentException> { ModrinthCatalog(FakeHttp(emptyMap())).projectIconForFile("../x") } }

    private class SearchHttp(val answer: (String) -> String?) : HttpTransport {
        val urls = mutableListOf<String>()
        override fun open(url: String, headers: Map<String, String>, method: String, body: ByteArray?): HttpResponse {
            urls += url
            val a = answer(java.net.URLDecoder.decode(url, "UTF-8"))
            return HttpResponse(if (a != null) 200 else 404, emptyMap(), ByteArrayInputStream((a ?: "{}").toByteArray())) {}
        }
    }

    private fun hits(vararg titleId: Pair<String, String>) = titleId.joinToString(",", """{"hits":[""", "]}") { (t, id) ->
        """{"project_id":"$id","slug":"s","title":"$t","icon_url":"https://cdn.modrinth.com/data/$id/icon_96.webp"}"""
    }

    @Test fun projectForFileReturnsIdAndIcon() {
        val http = FakeHttp(mapOf(
            "/version_file/$sha?algorithm=sha1" to """{"project_id":"22jj8tHD"}""",
            "/project/22jj8tHD" to """{"id":"22jj8tHD","title":"Spunky Optimized","icon_url":"https://cdn.modrinth.com/data/22jj8tHD/a_96.webp"}"""))
        val ref = assertNotNull(ModrinthCatalog(http).projectForFile(sha))
        assertEquals("22jj8tHD", ref.id); assertEquals("https://cdn.modrinth.com/data/22jj8tHD/a_96.webp", ref.iconUrl)
    }

    @Test fun nameCandidatesDropATrailingVersion() {
        assertEquals(listOf("FPS Booster 26.3", "FPS Booster"), ModrinthCatalog.modpackNameCandidates("FPS Booster 26.3"))
        assertEquals(listOf("Pack v1.2.0+fabric", "Pack"), ModrinthCatalog.modpackNameCandidates("Pack v1.2.0+fabric"))
        assertEquals(listOf("Spunky X Vulkan"), ModrinthCatalog.modpackNameCandidates("Spunky X Vulkan"))
        assertEquals(listOf("Spunky PVP Plus (Mobile)"), ModrinthCatalog.modpackNameCandidates("Spunky PVP Plus (Mobile)"))
    }

    @Test fun titleMatchIsExactIgnoringCaseAndPunctuation() {
        assertTrue(ModrinthCatalog.modpackTitleMatches("Spunky PVP Plus (Mobile)", "spunky pvp plus mobile"))
        assertTrue(ModrinthCatalog.modpackTitleMatches("FPS Booster", "FPS Booster 26.3"))
        assertFalse(ModrinthCatalog.modpackTitleMatches("Supersonic FPS Booster", "FPS Booster 26.3"))
        assertFalse(ModrinthCatalog.modpackTitleMatches("Fabulously Optimized for PVP", "Fabulously Optimized"))
        assertFalse(ModrinthCatalog.modpackTitleMatches("", "x"))
    }

    @Test fun findsAnOldModpackByItsName() {
        val http = SearchHttp { u -> when {
            "query=FPS Booster 26.3" in u -> hits()
            "query=FPS Booster&" in u -> hits("Speed Of Light FPS Booster (SOL)" to "IKFwb2l5", "FPS Booster" to "B3qfdQCh")
            else -> null
        } }
        val ref = assertNotNull(ModrinthCatalog(http).findModpackByName("FPS Booster 26.3"))
        assertEquals("B3qfdQCh", ref.id)
        assertTrue(http.urls.all { "project_type:modpack" in java.net.URLDecoder.decode(it, "UTF-8") })
    }

    @Test fun noExactTitleMeansNoIcon() {
        val http = SearchHttp { hits("Fabulously Optimized for PVP" to "M7K2BMXW", "Amazingly Optimized" to "821viQz6") }
        assertNull(ModrinthCatalog(http).findModpackByName("Fabulously Optimized"))
    }

    @Test fun projectByIdRejectsOddIds() {
        val http = SearchHttp { null }
        assertNull(ModrinthCatalog(http).projectById("../etc"))
        assertTrue(http.urls.isEmpty())
        assertNull(ModrinthCatalog(http).projectById("gone1234"))
    }
}
