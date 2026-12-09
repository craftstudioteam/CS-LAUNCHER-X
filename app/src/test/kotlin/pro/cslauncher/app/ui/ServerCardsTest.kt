package pro.cslauncher.app.ui

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class ServerCardsTest {
    private val source = listOf(File("src/main/kotlin"), File("app/src/main/kotlin")).first { it.exists() }
    private val res = listOf(File("src/main/res/drawable-nodpi"), File("app/src/main/res/drawable-nodpi")).first { it.exists() }
    @Test fun twoRealServersAndTwoColumnsRemainAvailable() {
        val screen = File(source, "pro/cslauncher/app/ui/screens/ServersScreen.kt").readText()
        assertTrue(screen.contains("\"mc.hypixel.net\""))
        assertTrue(screen.contains("\"donutsmp.net\""))
        assertTrue(screen.contains("\"EliteSMP\", \"play.elitesmp.fun\""))
        assertTrue(screen.contains("servers.chunked(columns)"))
        assertTrue(screen.contains("fetchDirectory()"))
        assertTrue(screen.contains("!server.comingSoon && ui.selected != null"))
        assertTrue(screen.contains("vm.playServer(server.address)"))
        assertTrue(screen.contains("LocalReduceMotion.current"))
        assertFalse(screen.contains("server_sky_banner"))
        assertTrue(screen.contains("ContentScale.Fit"))
    }
    @Test fun customBannerAndLiveIconUseCorrectRendering() {
        val screen = File(source, "pro/cslauncher/app/ui/screens/ServersScreen.kt").readText()
        assertTrue(screen.contains("ServerPing.query(Services.http"))
        assertTrue(screen.contains("if (status.icon != null)"))
        assertTrue(screen.contains("options.outWidth == 64 && options.outHeight == 64"))
        assertTrue(screen.contains("val bannerModifier = Modifier.fillMaxWidth().height(64.dp)"))
        assertTrue(screen.contains("val cardHeight = 250.dp"))
        assertTrue(screen.contains("if (maxWidth < 600.dp) 1 else 2"))
        assertTrue(screen.contains("modifier = bannerModifier, contentScale = ContentScale.Crop"))
    }
    @Test fun eliteSmpHasAnimatedAndReducedMotionArtwork() {
        val screen = File(source, "pro/cslauncher/app/ui/screens/ServersScreen.kt").readText()
        assertTrue(screen.contains("R.drawable.elitesmp_server_banner"))
        assertTrue(screen.contains("R.drawable.elitesmp_server_banner_still"))
        assertTrue(screen.contains("R.drawable.elitesmp_server_icon"))
        assertTrue(screen.contains("tallBanner = true"))
        assertTrue(screen.contains("!LocalReduceMotion.current && !inspection && resumed"))
        assertTrue(screen.contains("AnimatedServerScene(server.scene, motion"))
        assertTrue(screen.contains("vm.playServer(server.address)"))
        for (name in listOf("elitesmp_server_banner.gif", "elitesmp_server_banner_still.jpg", "elitesmp_server_icon.png"))
            assertTrue("Missing $name", File(res, name).isFile)
        val gif = File(res, "elitesmp_server_banner.gif").readBytes()
        assertEquals("GIF89a", String(gif, 0, 6))
        assertTrue("EliteSMP banner must actually animate", gifFrameCount(gif) > 1)
    }
    // Walk GIF blocks instead of treating compressed payload bytes as frame markers.
    private fun gifFrameCount(bytes: ByteArray): Int {
        fun byte(i: Int) = bytes[i].toInt() and 0xff
        var at = 13
        val global = byte(10)
        if (global and 0x80 != 0) at += 3 * (1 shl ((global and 7) + 1))
        fun blocks() {
            while (true) {
                val size = byte(at++)
                if (size == 0) return
                at += size
                require(at <= bytes.size)
            }
        }
        var count = 0
        while (at < bytes.size) {
            when (byte(at++)) {
                0x3b -> return count
                0x21 -> { at++; blocks() } // extension label + sub-blocks
                0x2c -> {
                    val flags = byte(at + 8)
                    at += 9
                    if (flags and 0x80 != 0) at += 3 * (1 shl ((flags and 7) + 1))
                    at++ // LZW minimum code size
                    blocks()
                    count++
                }
                else -> error("Invalid GIF block")
            }
        }
        error("Unterminated GIF")
    }
    @Test fun researchedArtworkIsBundled() {
        for (name in listOf("hypixel_server_banner.gif", "hypixel_server_banner_still.jpg", "donutsmp_server_banner.jpeg", "donutsmp_server_scene.jpg", "donutsmp_server_icon.png"))
            assertTrue("Missing $name", File(res, name).isFile)
        val gif = File(res, "hypixel_server_banner.gif").readBytes()
        assertEquals("GIF89a", String(gif, 0, 6))
        assertFalse(File(res, "server_sky_banner.jpg").exists())
    }
}
