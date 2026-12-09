package pro.cslauncher.core.content

import pro.cslauncher.core.install.SafeZip
import pro.cslauncher.core.util.*
import java.nio.channels.FileChannel
import java.nio.file.*
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

data class WorldInfo(val dir: Path, val folderName: String, val levelName: String?, val lastPlayedMs: Long?, val gameMode: Int?, val hardcore: Boolean?,
                     val versionName: String?, val hasIcon: Boolean, val sizeBytes: Long?, val readError: String?,
                     /** 0 peaceful … 3 hard; null when level.dat does not store it (newer versions may keep it elsewhere). */
                     val difficulty: Int? = null, val allowCommands: Boolean? = null, val seed: Long? = null)

/** One boolean game rule as stored in level.dat (older worlds: "true"/"false" strings, newer: bytes). */
data class GameRule(val key: String, val value: Boolean)

/** A world backup zip made by [WorldManager.backup]. */
data class WorldBackup(val file: Path, val worldFolder: String, val createdMs: Long, val sizeBytes: Long)

/** Datapack in a world's datapacks folder plus whether level.dat lists it as disabled. */
data class WorldDatapack(val info: PackInfo, val enabled: Boolean)

class WorldInUseException(name: String) : IllegalStateException("World '$name' is open in the game. Close it first.")

class WorldManager(private val gameDir: Path, private val backupsRoot: Path) {
    val savesDir: Path get() = gameDir.resolve("saves")

    fun list(computeSize: Boolean = false): List<WorldInfo> = if (!Files.isDirectory(savesDir)) emptyList() else
        Files.list(savesDir).use { s -> s.filter { Files.isRegularFile(it.resolve("level.dat")) }.collect(java.util.stream.Collectors.toList()) }.map { read(it, computeSize) }.sortedByDescending { it.lastPlayedMs ?: 0 }

    fun read(dir: Path, computeSize: Boolean = false): WorldInfo = try {
        val data = Nbt.readFile(dir.resolve("level.dat").toFile()).second.compound("Data") ?: error("level.dat has no Data")
        val ds = data.compound("difficulty_settings")
        WorldInfo(dir, dir.fileName.toString(), data.string("LevelName"), data.long("LastPlayed"), data.int("GameType"),
            (data.int("hardcore") ?: ds?.int("hardcore"))?.let { it != 0 },
            data.compound("Version")?.string("Name"), Files.isRegularFile(dir.resolve("icon.png")), if (computeSize) FsUtil.sizeOf(dir) else null, null,
            data.int("Difficulty") ?: ds?.string("difficulty")?.let { DIFFICULTIES.indexOf(it.lowercase()).takeIf { i -> i >= 0 } },
            data.int("allowCommands")?.let { it != 0 },
            data.compound("WorldGenSettings")?.long("seed") ?: data.long("RandomSeed"))
    } catch (e: Exception) { WorldInfo(dir, dir.fileName.toString(), null, null, null, null, null, false, null, "level.dat unreadable: ${e.message}") }

    /** Minecraft holds an exclusive lock on session.lock while a world is open. */
    fun isInUse(dir: Path): Boolean {
        val lock = dir.resolve("session.lock"); if (!Files.exists(lock)) return false
        return try { FileChannel.open(lock, StandardOpenOption.WRITE).use { ch -> val l = ch.tryLock(); if (l == null) true else { l.release(); false } } }
               catch (e: java.nio.channels.OverlappingFileLockException) { true } catch (e: Exception) { false }
    }
    private fun guard(dir: Path) { require(FsUtil.isInside(savesDir, dir)) { "Not a world of this profile" }; if (isInUse(dir)) throw WorldInUseException(dir.fileName.toString()) }

    /** Renames the display name (level.dat LevelName) after backing up level.dat. Folder name is unchanged. */
    fun rename(dir: Path, newName: String) {
        guard(dir); require(newName.isNotBlank() && newName.length <= 64)
        val f = dir.resolve("level.dat")
        Files.copy(f, dir.resolve("level.dat_cs_backup"), StandardCopyOption.REPLACE_EXISTING)
        val (rootName, root) = Nbt.readFile(f.toFile())
        val data = root.compound("Data") ?: error("level.dat has no Data")
        data.v["LevelName"] = Tag.TString(newName)
        Nbt.writeFile(f.toFile(), rootName, root, gzip = true)
    }

    fun backup(dir: Path): Path {
        guard(dir)
        val out = backupsRoot.resolve("worlds").resolve("${FsUtil.safeFileName(dir.fileName.toString())}-${System.currentTimeMillis()}.zip")
        zipDirectory(dir, out, dir.fileName.toString()); return out
    }
    fun export(dir: Path, target: Path) { guard(dir); zipDirectory(dir, target, dir.fileName.toString()) }

    /** Imports a world archive. Validates paths and the presence of level.dat; never overwrites an existing world. */
    fun import(archive: Path, preferredName: String? = null): WorldInfo {
        val entries = SafeZip.validatedEntries(archive)
        // Downloaded maps often wrap the world in one or two extra folders ("Map v2/World/level.dat").
        val levelDat = entries.filter { (it == "level.dat" || it.endsWith("/level.dat")) && it.count { c -> c == '/' } <= 3 && !it.startsWith("__MACOSX/") }
            .minWithOrNull(compareBy<String>({ it.count { c -> c == '/' } }, { it.length }))
            ?: throw IllegalArgumentException("Archive does not contain a Minecraft world (no level.dat)")
        val prefix = levelDat.removeSuffix("level.dat")
        val base = FsUtil.safeFileName(prefix.trimEnd('/').substringAfterLast('/').ifEmpty { preferredName ?: archive.fileName.toString().removeSuffix(".zip") })
        var name = base; var i = 2
        while (Files.exists(savesDir.resolve(name))) name = "$base ($i)".also { i++ }
        val target = savesDir.resolve(name)
        val staging = savesDir.resolve(".import-${System.nanoTime()}")
        try { SafeZip.extract(archive, staging, stripPrefix = prefix); Files.move(staging, target) }
        finally { if (Files.exists(staging)) FsUtil.deleteTreeWithin(savesDir, staging) }
        return read(target)
    }

    /** Restores a backup next to the existing world (never replaces it silently). */
    fun restore(backupZip: Path): WorldInfo = import(backupZip)

    fun delete(dir: Path) { guard(dir); FsUtil.deleteTreeWithin(savesDir, dir) }

    fun setIcon(dir: Path, png: ByteArray) {
        guard(dir); require(png.size > 8 && png[1] == 'P'.code.toByte() && png[2] == 'N'.code.toByte()) { "Icon must be a PNG image" }
        FsUtil.writeAtomic(dir.resolve("icon.png"), png)
    }

    /** Renames the world's folder (what the game uses as its id); the display name is unchanged. Returns the new folder. */
    fun renameFolder(dir: Path, newFolder: String): Path {
        guard(dir)
        val name = FsUtil.safeFileName(newFolder.trim()).trim().trimEnd('.')
        require(name.isNotBlank() && name.length <= 64 && !name.startsWith(".")) { "Enter a folder name" }
        if (name == dir.fileName.toString()) return dir
        val target = savesDir.resolve(name)
        if (Files.exists(target) && !(name.equals(dir.fileName.toString(), ignoreCase = true))) throw IllegalArgumentException("A world folder named \"$name\" already exists")
        return Files.move(dir, target)
    }

    /** Copies a world next to the original ("<folder> (copy)") and names it "<name> Copy". */
    fun duplicate(dir: Path): WorldInfo {
        guard(dir)
        val baseName = "${dir.fileName} (copy)"
        var name = baseName; var i = 2
        while (Files.exists(savesDir.resolve(name))) name = "${dir.fileName} (copy $i)".also { i++ }
        val target = savesDir.resolve(name)
        val staging = savesDir.resolve(".copy-${System.nanoTime()}")
        try {
            Files.walk(dir).use { st -> st.collect(java.util.stream.Collectors.toList()) }.forEach { src ->
                if (src.fileName?.toString() == "session.lock") return@forEach
                val dst = staging.resolve(dir.relativize(src).toString())
                if (Files.isDirectory(src, LinkOption.NOFOLLOW_LINKS)) Files.createDirectories(dst)
                else if (Files.isRegularFile(src, LinkOption.NOFOLLOW_LINKS)) Files.copy(src, dst)
            }
            Files.move(staging, target)
        } finally { if (Files.exists(staging)) FsUtil.deleteTreeWithin(savesDir, staging) }
        runCatching { val old = read(target).levelName ?: dir.fileName.toString(); rename(target, "$old Copy".take(64)) }
        return read(target)
    }

    /**
     * Changes game mode (0 survival, 1 creative, 2 adventure, 3 spectator), difficulty (0-3), cheats and hardcore.
     * Only values level.dat actually stores are written (null = leave unchanged); level.dat is backed up first.
     */
    fun editSettings(dir: Path, gameMode: Int? = null, difficulty: Int? = null, allowCommands: Boolean? = null, hardcore: Boolean? = null) {
        guard(dir)
        gameMode?.let { require(it in 0..3) }; difficulty?.let { require(it in 0..3) }
        editLevel(dir) { data ->
            gameMode?.let { data.v["GameType"] = Tag.TInt(it) }
            val ds = data.compound("difficulty_settings")
            difficulty?.let { d ->
                if (ds != null && ds.v["difficulty"] is Tag.TString) ds.v["difficulty"] = Tag.TString(DIFFICULTIES[d]) else data.v["Difficulty"] = Tag.TByte(d.toByte())
            }
            allowCommands?.let { data.v["allowCommands"] = Tag.TByte(if (it) 1 else 0) }
            hardcore?.let { h ->
                if (ds != null && ds.v.containsKey("hardcore")) ds.v["hardcore"] = Tag.TByte(if (h) 1 else 0) else data.v["hardcore"] = Tag.TByte(if (h) 1 else 0)
            }
        }
    }

    /** Boolean game rules stored in level.dat (empty when this version keeps them elsewhere). */
    fun gameRules(dir: Path): List<GameRule> = runCatching {
        val data = Nbt.readFile(dir.resolve("level.dat").toFile()).second.compound("Data") ?: return emptyList()
        val rules = data.compound("GameRules") ?: data.compound("game_rules") ?: return emptyList()
        rules.v.mapNotNull { (k, t) ->
            when (t) {
                is Tag.TString -> when (t.v) { "true" -> GameRule(k, true); "false" -> GameRule(k, false); else -> null }
                is Tag.TByte -> GameRule(k, t.v.toInt() != 0)
                else -> null
            }
        }.sortedBy { it.key.lowercase() }
    }.getOrDefault(emptyList())

    fun setGameRule(dir: Path, key: String, value: Boolean) {
        guard(dir)
        editLevel(dir) { data ->
            val rules = data.compound("GameRules") ?: data.compound("game_rules") ?: error("This world keeps its game rules outside level.dat")
            when (rules.v[key]) {
                is Tag.TString -> rules.v[key] = Tag.TString(value.toString())
                is Tag.TByte -> rules.v[key] = Tag.TByte(if (value) 1 else 0)
                else -> throw IllegalArgumentException("Unknown game rule $key")
            }
        }
    }

    private fun editLevel(dir: Path, change: (Tag.TCompound) -> Unit) {
        val f = dir.resolve("level.dat")
        Files.copy(f, dir.resolve("level.dat_cs_backup"), StandardCopyOption.REPLACE_EXISTING)
        val (rootName, root) = Nbt.readFile(f.toFile())
        change(root.compound("Data") ?: error("level.dat has no Data"))
        val tmp = dir.resolve("level.dat.cs-tmp")
        Nbt.writeFile(tmp.toFile(), rootName, root, gzip = true)
        Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING)
    }

    // ---- backups ----
    private val backupDir: Path get() = backupsRoot.resolve("worlds")

    /** Backups of [folderName] (or of every world when null), newest first. */
    fun backups(folderName: String? = null): List<WorldBackup> {
        if (!Files.isDirectory(backupDir)) return emptyList()
        val re = Regex("^(.+)-(\\d{10,})\\.zip$")
        return Files.list(backupDir).use { st -> st.collect(java.util.stream.Collectors.toList()) }.mapNotNull { f ->
            val m = re.find(f.fileName.toString()) ?: return@mapNotNull null
            if (folderName != null && m.groupValues[1] != FsUtil.safeFileName(folderName)) return@mapNotNull null
            WorldBackup(f, m.groupValues[1], m.groupValues[2].toLong(), runCatching { Files.size(f) }.getOrDefault(0))
        }.sortedByDescending { it.createdMs }
    }

    fun deleteBackup(b: WorldBackup) { require(FsUtil.isInside(backupDir, b.file)); Files.deleteIfExists(b.file) }

    // ---- datapacks ----
    /** Datapacks with their on/off state from level.dat ("file/<name>" in DataPacks.Disabled = off). */
    fun datapackStates(dir: Path): List<WorldDatapack> {
        val disabled = runCatching {
            val data = Nbt.readFile(dir.resolve("level.dat").toFile()).second.compound("Data")
            ((data?.compound("DataPacks")?.v?.get("Disabled") as? Tag.TList)?.v ?: emptyList()).mapNotNull { (it as? Tag.TString)?.v }.toSet()
        }.getOrDefault(emptySet())
        return datapacks(dir).map { WorldDatapack(it, "file/${it.path.fileName}" !in disabled) }.sortedBy { it.info.name.lowercase() }
    }

    /** Turns a datapack on or off for the next time the world loads (Minecraft enables unknown packs automatically). */
    fun setDatapackEnabled(dir: Path, pack: Path, enabled: Boolean) {
        guard(dir); require(FsUtil.isInside(dir.resolve("datapacks"), pack))
        val id = "file/${pack.fileName}"
        editLevel(dir) { data ->
            val dp = data.compound("DataPacks") ?: Tag.TCompound(LinkedHashMap()).also { data.v["DataPacks"] = it }
            fun list(k: String) = ((dp.v[k] as? Tag.TList)?.v ?: emptyList()).mapNotNull { (it as? Tag.TString)?.v }
            val en = list("Enabled").filter { it != id }.toMutableList(); val dis = list("Disabled").filter { it != id }.toMutableList()
            if (enabled) en += id else dis += id
            dp.v["Enabled"] = Tag.TList(8, en.map { Tag.TString(it) }); dp.v["Disabled"] = Tag.TList(8, dis.map { Tag.TString(it) })
        }
    }

    // ---- datapacks (files) ----
    fun datapacks(dir: Path): List<PackInfo> { val d = dir.resolve("datapacks"); return if (!Files.isDirectory(d)) emptyList() else
        Files.list(d).use { s -> s.filter { Files.isDirectory(it) || it.fileName.toString().endsWith(".zip") }.collect(java.util.stream.Collectors.toList()) }.map { PackInspector.inspect(it) } }
    fun addDatapack(dir: Path, source: Path, fileName: String? = null): PackInfo {
        guard(dir); val info = PackInspector.inspect(source); require(info.valid) { "Invalid datapack: ${info.problem}" }
        val zipOk = Files.isDirectory(source) || ZipFile(source.toFile()).use { z -> z.entries().asSequence().any { it.name.startsWith("data/") } }
        require(zipOk) { "Datapack has no data/ folder" }
        val d = dir.resolve("datapacks"); Files.createDirectories(d)
        val t = d.resolve(FsUtil.safeFileName(fileName ?: source.fileName.toString())); require(!Files.exists(t)) { "Datapack already installed" }
        Files.copy(source, t); return PackInspector.inspect(t)
    }
    fun removeDatapack(dir: Path, pack: Path) { guard(dir); require(FsUtil.isInside(dir.resolve("datapacks"), pack)); if (Files.isDirectory(pack)) FsUtil.deleteTreeWithin(dir.resolve("datapacks"), pack) else Files.delete(pack) }

    companion object {
        val DIFFICULTIES = listOf("peaceful", "easy", "normal", "hard")

        fun zipDirectory(dir: Path, out: Path, rootName: String) {
            Files.createDirectories(out.parent)
            val tmp = out.resolveSibling(out.fileName.toString() + ".part")
            ZipOutputStream(Files.newOutputStream(tmp)).use { zos ->
                Files.walk(dir).use { s -> s.filter { Files.isRegularFile(it, LinkOption.NOFOLLOW_LINKS) && it.fileName.toString() != "session.lock" }.collect(java.util.stream.Collectors.toList()) }.forEach { f ->
                    zos.putNextEntry(ZipEntry(rootName + "/" + dir.relativize(f).toString().replace('\\', '/'))); Files.copy(f, zos); zos.closeEntry()
                }
            }
            Files.move(tmp, out, StandardCopyOption.REPLACE_EXISTING)
        }
    }
}
