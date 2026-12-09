package pro.cslauncher.core

import org.junit.Assert.*
import org.junit.Test
import pro.cslauncher.core.servers.ServerDirectory

class ServerDirectoryTest {
    @Test fun sortsFeaturedAndParsesComingSoon() {
        val d = ServerDirectory.parse("""[{"id":"a","name":"Normal","address":"mc.example.com","sort_order":1},
            {"id":"b","name":"Top","address":"","coming_soon":true,"featured":true,"sort_order":99}]""")
        assertEquals(listOf("Top", "Normal"), d.map { it.name })
        assertTrue(d.first().comingSoon)
    }
    @Test fun rejectsUnsafeAddressesAndImages() {
        assertFalse(ServerDirectory.validAddress("example.com/path"))
        assertFalse(ServerDirectory.validAddress("example.com:65536"))
        assertTrue(ServerDirectory.validAddress("play.example.com:19100"))
        val d = ServerDirectory.parse("""[{"id":"a","name":"Unsafe","address":"evil/xxx"},
            {"id":"b","name":"OK","address":"example.com","banner_url":"http://bad.example/a.png"}]""")
        assertEquals(1, d.size); assertEquals("", d[0].bannerUrl)
    }
    @Test fun emptyIsAuthoritative() { assertTrue(ServerDirectory.parse("[]").isEmpty()) }
}
