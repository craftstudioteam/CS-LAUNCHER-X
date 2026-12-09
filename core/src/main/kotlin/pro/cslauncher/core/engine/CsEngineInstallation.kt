package pro.cslauncher.core.engine

import kotlinx.serialization.json.*
import java.nio.file.Files
import java.nio.file.Path

/** Installation identity of the original Horizon/Rust distribution, not Starling's incompatible resource layout. */
object CsEngineInstallation {
    const val DISTRIBUTION = "horizon-rust-v1"
    fun resourcesLookComplete(home: Path): Boolean {
        val resources = home.resolve(".local/horizon-client/${CsEngineSpec.MINECRAFT_VERSION}")
        return listOf("horizon-resources.json", "android-downloads-v2.json", "asset-index.json")
            .all { Files.isRegularFile(resources.resolve(it)) }
    }
    fun markerMatches(marker: String?, bundledCommit: String?): Boolean = runCatching {
        if (marker == null || bundledCommit.isNullOrBlank()) return false
        val json = Json.parseToJsonElement(marker).jsonObject
        json["distribution"]?.jsonPrimitive?.contentOrNull == DISTRIBUTION &&
            json["commit"]?.jsonPrimitive?.contentOrNull == bundledCommit &&
            json["minecraft"]?.jsonPrimitive?.contentOrNull == CsEngineSpec.MINECRAFT_VERSION
    }.getOrDefault(false)
}
