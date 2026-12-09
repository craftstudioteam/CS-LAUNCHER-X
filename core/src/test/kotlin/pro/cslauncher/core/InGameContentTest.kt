package pro.cslauncher.core

import kotlin.test.*
import pro.cslauncher.core.content.*
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class InGameContentTest {
    private fun project(cats: List<String> = emptyList(), versions: List<String> = emptyList()) =
        CatalogProject("modrinth", "id1", "slug", "Title", "", 10, null, "me", cats, versions)
    private fun file(vararg versions: String, name: String = "f.zip") = CatalogFile("modrinth", "id1", "v", name, "https://x/$name", null, null, null, versions.toList(), emptyList(), emptyList())
    private fun zip(dir: Path, name: String, vararg entries: String): Path {
        val p = dir.resolve(name)
        ZipOutputStream(Files.newOutputStream(p)).use { z -> entries.forEach { z.putNextEntry(ZipEntry(it)); z.write("x".toByteArray()); z.closeEntry() } }
        return p
    }

    @Test fun detectsShaderLoaders() {
        val dir = Files.createTempDirectory("igc")
        assertFalse(GameContentContext.detect(dir, "1.21.4", "fabric").hasIris)
        Files.createDirectories(dir.resolve("mods")); Files.write(dir.resolve("mods/iris-fabric-1.8.8.jar"), byteArrayOf(1))
        val ctx = GameContentContext.detect(dir, "1.21.4", "fabric")
        assertTrue(ctx.hasIris); assertFalse(ctx.hasOptiFine); assertEquals("Iris", ctx.shaderLoader); assertTrue(ctx.supportsMods)
        assertTrue(GameContentContext.detect(dir, "1.20.1", "optifine").hasOptiFine)
        assertFalse(GameContentContext.detect(dir, "1.20.1", "").supportsMods)
    }

    @Test fun compatibility() {
        val iris = GameContentContext("1.21.4", "fabric", Path.of("/x"), hasIris = true, hasOptiFine = false)
        val plain = iris.copy(hasIris = false)
        val k = GameContentKind.RESOURCE_PACK
        assertEquals(CompatLevel.COMPATIBLE, GameContent.evaluate(project(versions = listOf("1.21.4", "1.21.5")), k, iris).level)
        assertEquals(CompatLevel.POSSIBLE, GameContent.evaluate(project(versions = listOf("1.21.1")), k, iris).level)
        assertEquals(CompatLevel.MISMATCH, GameContent.evaluate(project(versions = listOf("1.8.9")), k, iris).level)
        assertEquals(CompatLevel.UNKNOWN, GameContent.evaluate(project(), k, iris).level)
        val shader = project(listOf("iris", "optifine"), listOf("1.21.4"))
        assertEquals(CompatLevel.COMPATIBLE, GameContent.evaluate(shader, GameContentKind.SHADER, iris).level)
        val needs = GameContent.evaluate(project(listOf("iris"), listOf("1.21.4")), GameContentKind.SHADER, plain)
        assertEquals(CompatLevel.NEEDS_SHADER_LOADER, needs.level); assertTrue(needs.note!!.contains("Iris"))
        assertEquals(CompatLevel.COMPATIBLE, GameContent.evaluate(project(listOf("vanilla"), listOf("1.21.4")), GameContentKind.SHADER, plain).level)
        assertEquals(CompatLevel.MISMATCH, GameContent.evaluate(project(listOf("forge"), listOf("1.21.4")), GameContentKind.MOD, iris).level)
        assertEquals(CompatLevel.COMPATIBLE, GameContent.evaluate(project(listOf("fabric"), listOf("1.21.4")), GameContentKind.MOD, iris.copy(loader = "quilt")).level)
        assertEquals("26.3", GameContent.family("26.3.1")); assertNull(GameContent.family("25w14a"))
    }

    @Test fun picksTheBestFile() {
        val files = listOf(file("1.21.5", name = "new"), file("1.21.4", name = "exact"), file("1.21.1", name = "fam"), file("1.20.1", name = "old"))
        assertEquals("exact", GameContent.pickBest(files, "1.21.4")?.fileName)
        assertEquals("new", GameContent.pickBest(files, "1.21.3")?.fileName)
        assertEquals("new", GameContent.pickBest(files, "1.8.9")?.fileName)
        assertNull(GameContent.pickBest(emptyList(), "1.21.4"))
        assertEquals("fabric", GameContent.loaderFilter(GameContentKind.MOD, GameContentContext("1.21.4", "fabric", Path.of("/x"), false, false)))
        assertNull(GameContent.loaderFilter(GameContentKind.SHADER, GameContentContext("1.21.4", "fabric", Path.of("/x"), false, false)))
    }

    @Test fun validatesArchives() {
        val dir = Files.createTempDirectory("igcz")
        assertNull(GameContent.validate(zip(dir, "rp.zip", "pack.mcmeta", "assets/minecraft/x.png"), GameContentKind.RESOURCE_PACK))
        assertNotNull(GameContent.validate(zip(dir, "bad.zip", "assets/x.png"), GameContentKind.RESOURCE_PACK))
        assertNull(GameContent.validate(zip(dir, "sh.zip", "shaders/composite.fsh"), GameContentKind.SHADER))
        assertNull(GameContent.validate(zip(dir, "sh2.zip", "BSL_v8/shaders/composite.fsh"), GameContentKind.SHADER))
        assertNotNull(GameContent.validate(zip(dir, "sh3.zip", "readme.txt"), GameContentKind.SHADER))
        assertNull(GameContent.validate(zip(dir, "m.jar", "fabric.mod.json"), GameContentKind.MOD))
        assertNotNull(GameContent.validate(zip(dir, "evil.zip", "pack.mcmeta", "../../evil"), GameContentKind.RESOURCE_PACK))
        Files.write(dir.resolve("txt.zip"), "not a zip".toByteArray())
        assertNotNull(GameContent.validate(dir.resolve("txt.zip"), GameContentKind.RESOURCE_PACK))
    }

    @Test fun installAndIndex() {
        val game = Files.createTempDirectory("igcg")
        val ctx = GameContentContext("1.21.4", "fabric", game, false, false)
        val tmp = zip(Files.createTempDirectory("t"), "a.zip", "pack.mcmeta")
        val target = GameContent.install(tmp, ctx, GameContentKind.RESOURCE_PACK, "Faithful 32x.zip", replace = false)
        assertTrue(Files.isRegularFile(target)); assertEquals(game.resolve("resourcepacks"), target.parent)
        val tmp2 = zip(Files.createTempDirectory("t"), "b.zip", "pack.mcmeta")
        assertFailsWith<FileAlreadyExistsException> { GameContent.install(tmp2, ctx, GameContentKind.RESOURCE_PACK, "Faithful 32x.zip", replace = false) }
        GameContent.install(tmp2, ctx, GameContentKind.RESOURCE_PACK, "Faithful 32x.zip", replace = true)

        val index = ContentInstallIndex(game)
        index.record(ContentInstallIndex.Entry("P1", GameContentKind.RESOURCE_PACK.name, target.fileName.toString(), "Faithful"))
        index.record(ContentInstallIndex.Entry("P2", GameContentKind.SHADER.name, "gone.zip"))
        assertEquals(setOf("P1"), index.installedIds(GameContentKind.RESOURCE_PACK))
        assertTrue(index.installedIds(GameContentKind.SHADER).isEmpty())   // file not on disk
        Files.delete(target); assertTrue(index.installedIds(GameContentKind.RESOURCE_PACK).isEmpty())

        assertNull(GameContent.validate(zip(Files.createTempDirectory("w"), "w.zip", "MyWorld/level.dat"), GameContentKind.WORLD))
        assertNotNull(GameContent.validate(zip(Files.createTempDirectory("w2"), "bad.zip", "readme.txt"), GameContentKind.WORLD))
    }
}
