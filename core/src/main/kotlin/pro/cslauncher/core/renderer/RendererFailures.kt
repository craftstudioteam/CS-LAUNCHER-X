package pro.cslauncher.core.renderer

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import pro.cslauncher.core.util.CsJson
import pro.cslauncher.core.util.FsUtil
import java.nio.file.Files
import java.nio.file.Path

/** A renderer the user picked for a profile that could not start the game on this device. */
@Serializable
data class RendererFailure(val profileId: String, val rendererId: String, val reason: String, val atMs: Long)

/**
 * Remembers renderers chosen explicitly in a profile that failed to start the game (graphics initialisation), so the
 * pre-launch check can offer to switch that profile to automatic selection instead of failing the same way again.
 * A successful start with the renderer clears its entry.
 */
class RendererFailureLog(private val file: Path) {
    @Synchronized fun all(): List<RendererFailure> = runCatching {
        if (!Files.isRegularFile(file)) emptyList()
        else CsJson.decodeFromString(ListSerializer(RendererFailure.serializer()), String(Files.readAllBytes(file), Charsets.UTF_8))
    }.getOrDefault(emptyList())

    fun find(profileId: String, rendererId: String): RendererFailure? =
        all().lastOrNull { it.profileId == profileId && it.rendererId == rendererId }

    @Synchronized fun record(f: RendererFailure) =
        save((all().filterNot { it.profileId == f.profileId && it.rendererId == f.rendererId } + f).takeLast(MAX))

    @Synchronized fun clear(profileId: String, rendererId: String? = null) {
        val cur = all()
        val left = cur.filterNot { it.profileId == profileId && (rendererId == null || it.rendererId == rendererId) }
        if (left.size != cur.size) save(left)
    }

    private fun save(list: List<RendererFailure>) {
        Files.createDirectories(file.parent)
        FsUtil.writeAtomic(file, CsJson.encodeToString(ListSerializer(RendererFailure.serializer()), list))
    }

    private companion object { const val MAX = 50 }
}
