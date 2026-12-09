package pro.cslauncher.core.content

import pro.cslauncher.core.download.DownloadManager
import pro.cslauncher.core.download.TaskState
import pro.cslauncher.core.util.FsUtil
import pro.cslauncher.core.util.Hashing
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path

/** Update only packs with a known catalog identity, never guess an unrelated project. */
class CatalogPackUpdater(private val downloads: DownloadManager) {
    suspend fun update(gameDir: Path, item: IndexedContent, latest: CatalogFile): Boolean {
        val kind = ProjectKind.valueOf(item.kind)
        require(kind == ProjectKind.RESOURCE_PACK || kind == ProjectKind.SHADER) { "Not a pack" }
        require(item.source == latest.source && item.projectId == latest.projectId) { "Project identity changed" }
        require(latest.sha1 != null || latest.sha512 != null) { "The catalog supplied no checksum for this update" }
        require(item.fileName == FsUtil.safeFileName(item.fileName)) { "Invalid installed pack name" }
        val dir = gameDir.resolve(ContentIndex.dirFor(kind))
        val old = dir.resolve(item.fileName)
        require(Files.isRegularFile(old, LinkOption.NOFOLLOW_LINKS)) { "The installed pack no longer exists" }
        val name = FsUtil.safeFileName(latest.fileName)
        require(name.endsWith(".zip", ignoreCase = true)) { "Catalog update is not a ZIP pack" }
        val target = dir.resolve(name)
        if (latest.sha1 != null && Hashing.sha1(old).equals(latest.sha1, ignoreCase = true)) return false
        require(target == old || !Files.exists(target, LinkOption.NOFOLLOW_LINKS)) { "Another pack already uses $name" }
        val stage = Files.createTempDirectory(dir, ".cs-pack-update-")
        val downloaded = stage.resolve(name)
        val backup = stage.resolve("original.backup")
        var oldMoved = false
        var newMoved = false
        var settingsChanged = false
        var committed = false
        var restored = false
        val resources = ResourcePackManager(gameDir)
        val oldOrder = if (kind == ProjectKind.RESOURCE_PACK) resources.enabled() else emptyList()
        val shaders = ShaderPackManager(gameDir)
        val loader = if (kind == ProjectKind.SHADER) shaders.detectLoader(ModManager(gameDir).list()) else ShaderLoader.NONE
        val activeShader = if (kind == ProjectKind.SHADER) shaders.active(loader) else null
        try {
            val result = downloads.downloadOne(latest.task(stage))
            check(result.state == TaskState.DONE || result.state == TaskState.SKIPPED) { result.error ?: "Download failed" }
            val info = PackInspector.inspect(downloaded, if (kind == ProjectKind.SHADER) "shaders" else null)
            require(info.valid) { "Downloaded pack is invalid: ${info.problem}" }
            Files.move(old, backup); oldMoved = true
            Files.move(downloaded, target); newMoved = true
            if (oldOrder.contains(item.fileName)) {
                resources.setEnabledOrder(oldOrder.map { if (it == item.fileName) name else it })
                settingsChanged = true
            } else if (activeShader == item.fileName) {
                shaders.setActive(loader, name)
                settingsChanged = true
            }
            ContentIndex(gameDir).record(listOf(item.copy(fileName = name, versionName = latest.versionName, atMs = System.currentTimeMillis())))
            committed = true
            return true
        } catch (e: Exception) {
            if (newMoved) runCatching { Files.deleteIfExists(target) }
            val restoreError = if (oldMoved) runCatching { Files.move(backup, old); restored = true }.exceptionOrNull() else null
            if (settingsChanged) runCatching {
                if (kind == ProjectKind.RESOURCE_PACK) resources.setEnabledOrder(oldOrder)
                else if (activeShader != null) shaders.setActive(loader, activeShader)
            }
            if (restoreError != null) throw IllegalStateException("Update failed; original pack remains in $backup", e)
            throw e
        } finally {
            // Never destroy the backup if restoring it failed.
            if (committed || !oldMoved || restored) runCatching { FsUtil.deleteTreeWithin(dir, stage) }
        }
    }
}
