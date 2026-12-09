package pro.cslauncher.app.controls

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import pro.cslauncher.core.net.HttpResponse
import pro.cslauncher.core.net.HttpTransport
import java.io.ByteArrayInputStream

/** The catalog payload, the download-counter call and the pack URL rules are the parts the UI depends on. */
class ControlsBrowserClientTest {

    private val sample = """
        {
          "status": "success",
          "data": [
            {
              "id": "ctrl_1e40ce97",
              "slug": "pojavxpain",
              "title": "PojavXPain",
              "category": "PvP",
              "device_type": "phone",
              "short_description": "PojavXPain best Controls",
              "description": "PojavXPain best Controls",
              "downloads": 1,
              "rating_avg": 5,
              "rating_count": 2,
              "is_featured": true,
              "icon_url": "https://control.craftstudios.site/api/v1/cdn/media/a.png",
              "preview_url": null,
              "screenshots": ["https://control.craftstudios.site/api/v1/cdn/media/b.png"],
              "external_download_url": null,
              "download_source_type": "file",
              "created_at": "2026-11-26T10:20:30.000Z",
              "updated_at": null,
              "author": { "username": "hunterhk", "display_name": "HunterHK", "avatar_url": "https://i.ibb.co/a.png" }
            }
          ],
          "meta": { "total": 12, "limit": 20, "offset": 0, "attribution": "Author name and profile link must be shown." }
        }
    """.trimIndent()

    private class FakeTransport(val reply: (url: String, method: String) -> Pair<Int, String>) : HttpTransport {
        val calls = mutableListOf<String>()
        var lastHeaders: Map<String, String> = emptyMap()
        override fun open(url: String, headers: Map<String, String>, method: String, body: ByteArray?): HttpResponse {
            calls += "$method $url"
            lastHeaders = headers
            val (code, text) = reply(url, method)
            return HttpResponse(code, emptyMap(), ByteArrayInputStream(text.toByteArray()), {})
        }
    }

    @Test fun listParsesTheCatalogAndSendsTheApiKeyHeader() {
        val http = FakeTransport { url, method ->
            assertEquals("GET", method)
            assertTrue(url, url.contains("/controls?limit=20&offset=0&category=PvP&featured=1"))
            assertTrue(url.startsWith(ControlsBrowser.BASE))
            200 to sample
        }
        val page = ControlsBrowserClient(http, "csk_test").list(limit = 20, offset = 0, category = "PvP", featured = true)
        assertEquals("csk_test", http.lastHeaders["x-api-key"])
        assertEquals(12, page.total)
        assertEquals(1, page.items.size)
        val item = page.items.first()
        assertEquals("ctrl_1e40ce97", item.id)
        assertEquals("PojavXPain", item.title)
        assertEquals("PvP", item.category)
        assertEquals(2, item.ratingCount)
        assertTrue(item.featured)
        assertEquals("HunterHK", item.author?.displayName)
        assertEquals("Author name and profile link must be shown.", page.attribution)
        // No preview_url: the square icon is the hero.
        assertEquals(item.iconUrl, item.heroUrl)
        assertEquals("https://control.craftstudios.site/api/v1/cdn/files/ctrl_1e40ce97.json", item.packUrl)
    }

    @Test fun externalLinksWinForLinkAndBoth() {
        val base = """
            {"id":"ctrl_abc","slug":"x","title":"X","download_source_type":"%s",
             "external_download_url":"https://creator.example/pack.json","author":{"username":"u"}}
        """.trimIndent()
        val link = parseControlItem(pro.cslauncher.core.util.parseJsonObject(base.format("link"), "test"))!!
        assertEquals("https://creator.example/pack.json", link.packUrl)
        val both = parseControlItem(pro.cslauncher.core.util.parseJsonObject(base.format("both"), "test"))!!
        assertEquals("https://creator.example/pack.json", both.packUrl)
        val file = parseControlItem(pro.cslauncher.core.util.parseJsonObject(base.format("file"), "test"))!!
        assertEquals("https://control.craftstudios.site/api/v1/cdn/files/ctrl_abc.json", file.packUrl)
    }

    @Test fun noKeyFailsBeforeAnyRequest() {
        val http = FakeTransport { _, _ -> 200 to "{}" }
        try {
            ControlsBrowserClient(http, null).list()
            fail("expected a 401")
        } catch (e: ControlsApiException) {
            assertEquals(401, e.code)
        }
        assertTrue(http.calls.isEmpty())
    }

    @Test fun downloadCounterIsAPostAndReturnsTheNewCount() {
        val http = FakeTransport { url, method ->
            assertEquals("POST", method)
            assertTrue(url.endsWith("/controls/ctrl_1e40ce97/download"))
            200 to """{"status":"success","data":{"id":"ctrl_1e40ce97","downloads":43}}"""
        }
        assertEquals(43L, ControlsBrowserClient(http, "csk_test").registerDownload("ctrl_1e40ce97"))
    }

    @Test fun rateLimitIsReportedWithTheRetryHint() {
        val http = object : HttpTransport {
            override fun open(url: String, headers: Map<String, String>, method: String, body: ByteArray?): HttpResponse =
                HttpResponse(429, mapOf("Retry-After" to listOf("12")), ByteArrayInputStream("""{"message":"slow down"}""".toByteArray()), {})
        }
        try {
            ControlsBrowserClient(http, "csk_test").list()
            fail("expected a 429")
        } catch (e: ControlsApiException) {
            assertEquals(429, e.code)
            assertEquals(12L, e.retryAfterSeconds)
            assertEquals("slow down", e.serverMessage)
        }
    }

    @Test fun missingRatingShowsAsNew() {
        val item = parseControlItem(pro.cslauncher.core.util.parseJsonObject(
            """{"id":"ctrl_x","slug":"x","title":"X","rating_avg":0,"rating_count":0}""", "test"))!!
        assertEquals(0, item.ratingCount)
        assertNull(item.author)
        assertEquals(0.0, item.ratingAvg, 0.0001)
    }
}
