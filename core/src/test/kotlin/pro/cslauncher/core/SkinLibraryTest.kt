package pro.cslauncher.core

import pro.cslauncher.core.content.*
import pro.cslauncher.core.net.HttpResponse
import pro.cslauncher.core.net.HttpTransport
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.Deflater
import kotlin.test.*

class SkinLibraryTest {
    private fun fixture(name: String) = SkinLibraryTest::class.java.getResource("/fixtures/$name")!!.readText()

    /** Records every request and answers from a table (path+query -> code/body). */
    private class FakeHttp(val answers: Map<String, Pair<Int, ByteArray>>) : HttpTransport {
        val requests = mutableListOf<Triple<String, Map<String, String>, ByteArray?>>()
        var method = ""
        override fun open(url: String, headers: Map<String, String>, method: String, body: ByteArray?): HttpResponse {
            requests += Triple(url, headers, body); this.method = method
            val key = answers.keys.firstOrNull { url.endsWith(it) || url.contains(it) }
            val (code, data) = key?.let { answers.getValue(it) } ?: (404 to ByteArray(0))
            return HttpResponse(code, emptyMap(), ByteArrayInputStream(data)) {}
        }
    }

    /** A real (tiny, valid) RGBA PNG of the given size. */
    private fun png(w: Int, h: Int): ByteArray {
        fun chunk(out: ByteArrayOutputStream, type: String, data: ByteArray) {
            out.write(java.nio.ByteBuffer.allocate(4).putInt(data.size).array())
            val td = type.toByteArray() + data
            out.write(td); val crc = CRC32().apply { update(td) }
            out.write(java.nio.ByteBuffer.allocate(4).putInt(crc.value.toInt()).array())
        }
        val raw = ByteArray(h * (1 + w * 4))
        val def = Deflater().apply { setInput(raw); finish() }
        val buf = ByteArray(raw.size + 64); val n = def.deflate(buf)
        return ByteArrayOutputStream().apply {
            write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
            chunk(this, "IHDR", java.nio.ByteBuffer.allocate(13).putInt(w).putInt(h).put(8).put(6).put(0).put(0).put(0).array())
            chunk(this, "IDAT", buf.copyOf(n)); chunk(this, "IEND", ByteArray(0))
        }.toByteArray()
    }

    @Test fun parsesLittleSkinPagesAndDropsUnusableTextures() {
        val page = SkinLibrary.parsePage(fixture("skinlib-skins.json"), SkinFilter.SKINS)
        assertEquals(6, page.items.size, "HD and private skins are not listed")
        assertTrue(page.hasMore); assertEquals(1, page.page)
        val first = page.items.first()
        assertEquals(15433L, first.id); assertEquals("alex", first.type); assertTrue(first.slim); assertFalse(first.isCape)
        assertEquals("wacks", first.uploader); assertTrue(first.likes > 0)
        assertTrue(page.items.none { it.id == 999001L || it.id == 999002L })

        val capes = SkinLibrary.parsePage(fixture("skinlib-capes.json"), SkinFilter.CAPES)
        assertTrue(capes.items.isNotEmpty() && capes.items.all { it.isCape }); assertFalse(capes.hasMore)
        // A cape answer for a skin filter (or the other way round) is never mixed in.
        assertTrue(SkinLibrary.parsePage(fixture("skinlib-capes.json"), SkinFilter.SKINS).items.isEmpty())
        assertFailsWith<SkinLibraryException> { SkinLibrary.parsePage("<html>maintenance</html>", SkinFilter.SKINS) }
    }

    @Test fun searchSendsFiltersAndBrowserAgent() {
        val http = FakeHttp(mapOf("/skinlib/list" to (200 to fixture("skinlib-skins.json").toByteArray())))
        val lib = SkinLibrary(http, "https://skins.test")
        lib.search(SkinFilter.ALEX, " creeper girl ", SkinSort.NEWEST, 3)
        val (url, headers) = http.requests.single()
        assertEquals("https://skins.test/skinlib/list?filter=alex&sort=time&page=3&keyword=creeper+girl", url)
        assertTrue(headers.getValue("User-Agent").startsWith("Mozilla/5.0"))
        val failing = SkinLibrary(FakeHttp(emptyMap()), "https://skins.test")
        assertFailsWith<SkinLibraryException> { failing.search(SkinFilter.SKINS, "", SkinSort.POPULAR, 1) }
    }

    @Test fun downloadsOnlyTexturesMinecraftAccepts() {
        val skin = png(64, 64); val cape = png(64, 32); val hd = png(128, 128)
        val http = FakeHttp(mapOf("/raw/1" to (200 to skin), "/raw/2" to (200 to cape), "/raw/3" to (200 to hd), "/raw/4" to (200 to "nope".toByteArray())))
        val lib = SkinLibrary(http, "https://skins.test")
        assertContentEquals(skin, lib.download(SkinLibraryItem(1, "a", "steve", 0, null)))
        assertContentEquals(cape, lib.download(SkinLibraryItem(2, "c", "cape", 0, null)))
        assertFailsWith<SkinLibraryException> { lib.download(SkinLibraryItem(3, "hd", "steve", 0, null)) }.also { assertTrue(it.message!!.contains("64×64")) }
        assertFailsWith<SkinLibraryException> { lib.download(SkinLibraryItem(4, "bad", "steve", 0, null)) }
        assertFailsWith<SkinLibraryException> { lib.download(SkinLibraryItem(1, "skin-as-cape", "cape", 0, null)) }
        assertFailsWith<SkinLibraryException> { lib.download(SkinLibraryItem(404, "gone", "steve", 0, null)) }
        assertEquals("https://skins.test/skinlib/show/7", lib.pageUrl(SkinLibraryItem(7, "x", "cape", 0, null)))
    }

    @Test fun microsoftSkinUploadIsMultipartWithVariant() {
        val answer = """{"id":"x","name":"Steve","skins":[{"id":"1","state":"INACTIVE","url":"http://textures.minecraft.net/texture/old"},{"id":"2","state":"ACTIVE","url":"http://textures.minecraft.net/texture/new","variant":"SLIM"}]}"""
        val http = FakeHttp(mapOf("/minecraft/profile/skins" to (200 to answer.toByteArray())))
        val skin = png(64, 64)
        assertEquals("http://textures.minecraft.net/texture/new", MinecraftSkinUploader(http, "https://api.test/minecraft/profile/skins").upload("TOKEN", skin, slim = true))
        val (url, headers, body) = http.requests.single()
        assertEquals("POST", http.method); assertEquals("https://api.test/minecraft/profile/skins", url)
        assertEquals("Bearer TOKEN", headers["Authorization"])
        val boundary = headers.getValue("Content-Type").substringAfter("boundary=")
        val text = String(body!!, Charsets.ISO_8859_1)
        assertTrue(text.contains("name=\"variant\"\r\n\r\nslim\r\n")); assertTrue(text.contains("filename=\"skin.png\""))
        assertTrue(text.endsWith("--$boundary--\r\n")); assertTrue(text.contains(String(skin, Charsets.ISO_8859_1)))
        val expired = MinecraftSkinUploader(FakeHttp(mapOf("/skins" to (401 to ByteArray(0)))), "https://api.test/skins")
        assertFailsWith<SkinLibraryException> { expired.upload("T", skin, false) }.also { assertTrue(it.message!!.contains("sign in again")) }
        assertFailsWith<SkinLibraryException> { MinecraftSkinUploader(http).upload("T", png(128, 128), false) }
    }
}
