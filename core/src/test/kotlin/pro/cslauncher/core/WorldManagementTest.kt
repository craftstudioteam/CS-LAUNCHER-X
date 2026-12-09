package pro.cslauncher.core

import pro.cslauncher.core.content.*
import pro.cslauncher.core.perf.DeviceFacts
import pro.cslauncher.core.perf.PerformanceAdvisor
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.exists
import kotlin.test.*

/** World management page: settings, game rules, datapack on/off, folder rename, duplicate, backups, nested imports. */
class WorldManagementTest {
    private fun world(dir: Path, name: String, extra: Map<String, Tag> = emptyMap()) {
        Files.createDirectories(dir)
        val data = linkedMapOf<String, Tag>("LevelName" to Tag.TString(name), "LastPlayed" to Tag.TLong(1_700_000_000_000), "GameType" to Tag.TInt(0),
            "hardcore" to Tag.TByte(0), "Difficulty" to Tag.TByte(2), "allowCommands" to Tag.TByte(0),
            "WorldGenSettings" to Tag.TCompound(linkedMapOf("seed" to Tag.TLong(-123456789L))),
            "GameRules" to Tag.TCompound(linkedMapOf("keepInventory" to Tag.TString("false"), "doDaylightCycle" to Tag.TString("true"), "randomTickSpeed" to Tag.TString("3"))))
        data.putAll(extra)
        Nbt.writeFile(dir.resolve("level.dat").toFile(), "", Tag.TCompound(linkedMapOf("Data" to Tag.TCompound(data))), true)
    }
    private fun datapackZip(): ByteArray = ByteArrayOutputStream().also { bo ->
        ZipOutputStream(bo).use { z ->
            z.putNextEntry(ZipEntry("pack.mcmeta")); z.write("""{"pack":{"pack_format":48,"description":"Test pack"}}""".toByteArray()); z.closeEntry()
            z.putNextEntry(ZipEntry("data/test/function/hi.mcfunction")); z.write("say hi".toByteArray()); z.closeEntry()
        }
    }.toByteArray()

    @Test fun settingsAndGameRules() {
        val game = tempDir("game"); val wm = WorldManager(game, tempDir("bk"))
        val w = game.resolve("saves/W"); world(w, "W")
        val info = wm.read(w)
        assertEquals(2, info.difficulty); assertEquals(false, info.allowCommands); assertEquals(-123456789L, info.seed)
        wm.editSettings(w, gameMode = 1, difficulty = 3, allowCommands = true, hardcore = true)
        val after = wm.read(w)
        assertEquals(1, after.gameMode); assertEquals(3, after.difficulty); assertEquals(true, after.allowCommands); assertEquals(true, after.hardcore)
        assertEquals("W", after.levelName, "other data is kept")
        assertTrue(w.resolve("level.dat_cs_backup").exists())
        assertFailsWith<IllegalArgumentException> { wm.editSettings(w, gameMode = 7) }

        val rules = wm.gameRules(w)
        assertEquals(listOf("doDaylightCycle", "keepInventory"), rules.map { it.key }, "only boolean rules are offered")
        wm.setGameRule(w, "keepInventory", true)
        assertTrue(wm.gameRules(w).first { it.key == "keepInventory" }.value)
        assertFailsWith<IllegalArgumentException> { wm.setGameRule(w, "nope", true) }
    }

    @Test fun newerDifficultyLayoutIsEditedInPlace() {
        val game = tempDir("game"); val wm = WorldManager(game, tempDir("bk"))
        val w = game.resolve("saves/N")
        world(w, "N", mapOf("difficulty_settings" to Tag.TCompound(linkedMapOf("difficulty" to Tag.TString("easy"), "hardcore" to Tag.TByte(0)))))
        // A world that stores difficulty only in difficulty_settings:
        val (rn, root) = Nbt.readFile(w.resolve("level.dat").toFile()); root.compound("Data")!!.v.remove("Difficulty"); Nbt.writeFile(w.resolve("level.dat").toFile(), rn, root, true)
        assertEquals(1, wm.read(w).difficulty)
        wm.editSettings(w, difficulty = 3)
        val data = Nbt.readFile(w.resolve("level.dat").toFile()).second.compound("Data")!!
        assertEquals("hard", data.compound("difficulty_settings")!!.string("difficulty"))
        assertNull(data.v["Difficulty"], "no second, conflicting difficulty is added")
    }

    @Test fun datapacksOnOffAddRemove() {
        val game = tempDir("game"); val wm = WorldManager(game, tempDir("bk"))
        val w = game.resolve("saves/W"); world(w, "W")
        val src = tempDir("dl").resolve("download.tmp"); Files.write(src, datapackZip())
        val added = wm.addDatapack(w, src, "Cool Pack.zip")
        assertEquals("Cool Pack.zip", added.path.fileName.toString())
        assertTrue(wm.datapackStates(w).single().enabled)
        wm.setDatapackEnabled(w, added.path, false)
        assertFalse(wm.datapackStates(w).single().enabled)
        val dp = Nbt.readFile(w.resolve("level.dat").toFile()).second.compound("Data")!!.compound("DataPacks")!!
        assertEquals(listOf("file/Cool Pack.zip"), (dp.v["Disabled"] as Tag.TList).v.map { (it as Tag.TString).v })
        wm.setDatapackEnabled(w, added.path, true)
        assertTrue(wm.datapackStates(w).single().enabled)
        assertFailsWith<IllegalArgumentException> { wm.addDatapack(w, src, "Cool Pack.zip") }
        wm.removeDatapack(w, added.path); assertTrue(wm.datapackStates(w).isEmpty())
    }

    @Test fun folderRenameDuplicateAndBackups() {
        val game = tempDir("game"); val wm = WorldManager(game, tempDir("bk"))
        val w = game.resolve("saves/Old"); world(w, "Castle"); Files.writeString(w.resolve("region.mca"), "chunks")
        Files.createDirectories(game.resolve("saves/Taken")); world(game.resolve("saves/Taken"), "Other")
        assertFailsWith<IllegalArgumentException> { wm.renameFolder(w, "Taken") }
        val moved = wm.renameFolder(w, "New: Castle")
        assertEquals("New_ Castle", moved.fileName.toString()); assertFalse(w.exists()); assertEquals("chunks", Files.readString(moved.resolve("region.mca")))

        val copy = wm.duplicate(moved)
        assertEquals("New_ Castle (copy)", copy.folderName); assertEquals("Castle Copy", copy.levelName)
        assertEquals("Castle", wm.read(moved).levelName, "the original keeps its name")
        assertEquals("New_ Castle (copy 2)", wm.duplicate(moved).folderName)

        assertTrue(wm.backups("New_ Castle").isEmpty())
        val b1 = wm.backup(moved); Thread.sleep(5); wm.backup(moved); wm.backup(copy.dir)
        val list = wm.backups("New_ Castle")
        assertEquals(2, list.size); assertTrue(list[0].createdMs >= list[1].createdMs)
        assertEquals(3, wm.backups().size)
        wm.deleteBackup(list.first { it.file == b1 }); assertEquals(1, wm.backups("New_ Castle").size)
    }

    @Test fun downloadedMapsWithExtraFoldersImport() {
        val game = tempDir("game"); val wm = WorldManager(game, tempDir("bk"))
        val src = tempDir("map"); world(src.resolve("inner"), "Skyblock")
        val bytes = ByteArrayOutputStream().also { bo -> ZipOutputStream(bo).use { z ->
            Files.walk(src.resolve("inner")).use { s -> s.filter { Files.isRegularFile(it) }.toList() }.forEach { f ->
                z.putNextEntry(ZipEntry("Skyblock v2/World/" + src.resolve("inner").relativize(f).toString())); Files.copy(f, z); z.closeEntry()
            }
            z.putNextEntry(ZipEntry("__MACOSX/Skyblock v2/World/level.dat")); z.write(byteArrayOf(0)); z.closeEntry()
            z.putNextEntry(ZipEntry("Skyblock v2/readme.txt")); z.write("hi".toByteArray()); z.closeEntry()
        } }.toByteArray()
        val zip = tempDir("dl").resolve("download.zip"); Files.write(zip, bytes)
        val w = wm.import(zip, "Skyblock Map")
        assertEquals("World", w.folderName); assertEquals("Skyblock", w.levelName)
        assertTrue(w.dir.resolve("level.dat").exists())
    }

    @Test fun ramCanGoUpToThePhonesMemory() {
        val eightGb = DeviceFacts(7_480, true, 34, 8, false)       // what Android reports on an 8 GB phone
        assertEquals(8192, PerformanceAdvisor.userMaxHeapMb(eightGb))
        assertTrue(PerformanceAdvisor.maxHeapMb(eightGb) < 8192, "the recommended limit stays lower (warning only)")
        assertEquals(12288, PerformanceAdvisor.userMaxHeapMb(DeviceFacts(11_500, true, 34, 8, false)))
        assertEquals(4096, PerformanceAdvisor.userMaxHeapMb(DeviceFacts(3_700, true, 34, 8, false)))
        assertEquals(1024, PerformanceAdvisor.userMaxHeapMb(DeviceFacts(8192, false, 30, 8, false)), "32-bit Java cannot use more")
    }
}
