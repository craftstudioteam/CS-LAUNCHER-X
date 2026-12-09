package pro.cslauncher.core

import pro.cslauncher.core.engine.CsEngineInstallation
import java.nio.file.Files
import kotlin.test.*

class CsEngineInstallationTest {
    @Test fun starlingLayoutNeverCountsAsRustReady() {
        val home = Files.createTempDirectory("rust-engine")
        val stale = home.resolve("resources/horizon-resources.json")
        Files.createDirectories(stale.parent); Files.write(stale, "{}".toByteArray())
        assertFalse(CsEngineInstallation.resourcesLookComplete(home))
        val dir = home.resolve(".local/horizon-client/26.3")
        Files.createDirectories(dir)
        for (name in listOf("horizon-resources.json", "android-downloads-v2.json")) Files.write(dir.resolve(name), "{}".toByteArray())
        assertFalse(CsEngineInstallation.resourcesLookComplete(home))
        Files.write(dir.resolve("asset-index.json"), "{}".toByteArray())
        assertTrue(CsEngineInstallation.resourcesLookComplete(home))
    }
    @Test fun engineMarkersMustMatchDistributionAndCommit() {
        val marker = """{"distribution":"horizon-rust-v1","commit":"abc","minecraft":"26.3"}"""
        assertTrue(CsEngineInstallation.markerMatches(marker, "abc"))
        assertFalse(CsEngineInstallation.markerMatches(marker, "def"))
        assertFalse(CsEngineInstallation.markerMatches(marker.replace("horizon-rust-v1", "starling"), "abc"))
        assertFalse(CsEngineInstallation.markerMatches("""{"minecraft":"26.3"}""", "abc"))
        assertFalse(CsEngineInstallation.markerMatches("not json", "abc"))
        assertFalse(CsEngineInstallation.markerMatches(null, "abc"))
        assertFalse(CsEngineInstallation.markerMatches(marker, null))
    }
}
