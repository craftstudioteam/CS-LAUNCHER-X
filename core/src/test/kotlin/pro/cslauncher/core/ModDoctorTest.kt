package pro.cslauncher.core

import kotlinx.coroutines.runBlocking
import pro.cslauncher.core.content.*
import pro.cslauncher.core.download.DownloadManager
import pro.cslauncher.core.net.HttpResponse
import pro.cslauncher.core.net.HttpTransport
import pro.cslauncher.core.util.Hashing
import java.io.ByteArrayInputStream
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.*

class ModDoctorTest {
    private class FakeHttp(val respond: (url: String, method: String, body: String) -> Pair<Int, String>) : HttpTransport {
        val calls = mutableListOf<String>()
        override fun open(url: String, headers: Map<String, String>, method: String, body: ByteArray?): HttpResponse {
            calls += "$method $url"
            val (code, text) = respond(url, method, body?.decodeToString() ?: "")
            return HttpResponse(code, emptyMap(), ByteArrayInputStream(text.toByteArray())) {}
        }
    }

    private fun jar(dir: Path, name: String, entries: Map<String, ByteArray>): Path =
        dir.resolve(name).also { Files.createDirectories(dir); Files.write(it, zipBytes(entries)) }
    private fun fabric(dir: Path, name: String, json: String, extra: Map<String, ByteArray> = emptyMap()) = jar(dir, name, mapOf("fabric.mod.json" to json.toByteArray()) + extra)
    private fun list(game: Path) = ModManager(game).list()

    @Test fun curseForgeFingerprintMatchesTheirAlgorithm() {
        // Vectors from a reference implementation that was checked against api.curseforge.com (jei-26.3-neoforge-31.17.0.113.jar -> 1430156027).
        assertEquals(1540447798L, CurseFingerprint.of(ByteArray(0)))
        assertEquals(626045324L, CurseFingerprint.of("a".toByteArray()))
        assertEquals(1692487918L, CurseFingerprint.of("ab".toByteArray()))
        assertEquals(1621425345L, CurseFingerprint.of("abc".toByteArray()))
        assertEquals(3376380438L, CurseFingerprint.of("abcd".toByteArray()))
        assertEquals(4167329294L, CurseFingerprint.of("hello world\n\tCS Launcher".toByteArray()))
        assertEquals(2094645347L, CurseFingerprint.of(ByteArray(256) { it.toByte() }))
    }

    @Test fun findsTheProblemsThatStopAModdedGame() {
        val game = tempDir("doctor"); val mods = game.resolve("mods")
        fabric(mods, "sodium-0.5.jar", """{"id":"sodium","version":"0.5.8","name":"Sodium","depends":{"minecraft":"1.20.1","fabric-api":">=0.90"}}""")
        fabric(mods, "old-sodium.jar", """{"id":"sodium","version":"0.4.10","name":"Sodium","depends":{"minecraft":"1.20.1"}}""")
        fabric(mods, "farmers.jar", """{"id":"farmers","version":"1","name":"Farmer's","depends":{"minecraft":"1.19.2"}}""")
        fabric(mods, "needs-cloth.jar", """{"id":"needy","version":"1","name":"Needy","depends":{"cloth-config":"*","fabricloader":">=0.14","java":">=17"}}""")
        jar(mods, "jei-forge.jar", mapOf("META-INF/mods.toml" to "[[mods]]\nmodId=\"jei\"\nversion=\"15\"\ndisplayName=\"JEI\"\n".toByteArray()))
        Files.write(mods.resolve("broken.jar"), "not a zip".toByteArray())
        // fabric-api 0.80 supplies fabric-api plus nested modules (jar-in-jar)
        val nested = zipBytes(mapOf("fabric.mod.json" to """{"id":"fabric-resource-loader-v0","version":"0.11.0"}""".toByteArray()))
        fabric(mods, "fabric-api.jar", """{"id":"fabric-api","version":"0.80.0+1.20.1","name":"Fabric API","jars":[{"file":"META-INF/jars/rl.jar"}]}""", mapOf("META-INF/jars/rl.jar" to nested))
        fabric(mods, "uses-module.jar", """{"id":"usesmodule","version":"1","name":"Uses module","depends":{"fabric-resource-loader-v0":"*"}}""")
        // breaks with a range that does NOT match the installed version -> no problem
        fabric(mods, "iris.jar", """{"id":"iris","version":"1.6","name":"Iris","breaks":{"sodium":"<0.5"}}""")

        val problems = ModDoctor.check(list(game), "1.20.1", LoaderTypeId.FABRIC)
        val byKind = problems.groupBy { it.kind }
        assertEquals(listOf("broken.jar"), byKind[ModProblemKind.BROKEN_FILE]!!.map { it.file.fileName.toString() })
        assertEquals(listOf("JEI"), byKind[ModProblemKind.WRONG_LOADER]!!.map { it.modName })
        assertEquals(listOf("Farmer's"), byKind[ModProblemKind.WRONG_MINECRAFT]!!.map { it.modName })
        assertEquals(listOf("cloth-config"), byKind[ModProblemKind.MISSING_DEPENDENCY]!!.map { it.dependencyId }, "nested module counts as installed, loader/java are built in")
        val outdated = byKind[ModProblemKind.OUTDATED_DEPENDENCY]!!.single()
        assertEquals("fabric-api", outdated.dependencyId); assertEquals("fabric-api.jar", outdated.targets.single().fileName.toString())
        val dup = byKind[ModProblemKind.DUPLICATE]!!.single()
        assertEquals("sodium-0.5.jar", dup.file.fileName.toString(), "the newest copy is kept")
        assertEquals(listOf("old-sodium.jar"), dup.targets.map { it.fileName.toString() })
        assertNull(byKind[ModProblemKind.INCOMPATIBLE], "Iris only breaks Sodium < 0.5")
    }

    @Test fun duplicatesUseTheNewestCopyWhateverTheFileOrder() {
        for ((oldName, newName) in listOf("a-old.jar" to "z-new.jar", "z-old.jar" to "a-new.jar")) {
            val game = tempDir("dup"); val mods = game.resolve("mods")
            fabric(mods, oldName, """{"id":"sodium","version":"0.4.10","name":"Sodium"}""")
            fabric(mods, newName, """{"id":"sodium","version":"0.5.8","name":"Sodium"}""")
            fabric(mods, "iris.jar", """{"id":"iris","version":"1.6","name":"Iris","breaks":{"sodium":"<0.5"},"depends":{"sodium":">=0.5"}}""")
            val problems = ModDoctor.check(list(game), "1.20.1", LoaderTypeId.FABRIC)
            assertEquals(listOf(ModProblemKind.DUPLICATE), problems.map { it.kind }, "$oldName/$newName")
            assertEquals(newName, problems.single().file.fileName.toString())
        }
    }

    @Test fun breaksAndLoaderRules() {
        val game = tempDir("doctor2"); val mods = game.resolve("mods")
        fabric(mods, "a.jar", """{"id":"a","version":"1","name":"A","breaks":{"b":"*"}}""")
        fabric(mods, "b.jar", """{"id":"b","version":"2","name":"B"}""")
        assertEquals(listOf(ModProblemKind.INCOMPATIBLE), ModDoctor.check(list(game), "1.20.1", LoaderTypeId.FABRIC).map { it.kind })
        assertTrue(ModDoctor.check(list(game), "1.20.1", LoaderTypeId.QUILT).none { it.kind == ModProblemKind.WRONG_LOADER }, "Quilt runs Fabric mods")
        assertEquals(2, ModDoctor.check(list(game), "1.20.1", LoaderTypeId.FORGE).count { it.kind == ModProblemKind.WRONG_LOADER })
        // A turned-off mod is ignored.
        ModManager(game).list().first { it.modId == "a" }.let { ModManager(game).setEnabled(it, false) }
        assertTrue(ModDoctor.check(list(game), "1.20.1", LoaderTypeId.FABRIC).isEmpty())
        // Vanilla-style ranges that can't be evaluated are not reported.
        fabric(mods, "snap.jar", """{"id":"snap","version":"1","name":"Snap","depends":{"minecraft":"23w31a"}}""")
        assertTrue(ModDoctor.check(list(game), "1.20.1", LoaderTypeId.FABRIC).isEmpty())
    }

    @Test fun updateCheckUsesModrinthHashesAndOnlyReportsNewerFiles() {
        val game = tempDir("upd"); val mods = game.resolve("mods")
        val lithium = fabric(mods, "lithium-0.11.jar", """{"id":"lithium","version":"0.11.0","name":"Lithium"}""")
        val ferrite = fabric(mods, "ferrite-6.jar", """{"id":"ferritecore","version":"6.0.0","name":"FerriteCore"}""")
        fabric(mods, "handmade.jar", """{"id":"handmade","version":"1","name":"Handmade"}""")
        val shaL = Hashing.sha1(lithium).lowercase(); val shaF = Hashing.sha1(ferrite).lowercase()
        val http = FakeHttp { url, method, body ->
            when {
                method == "POST" && url.endsWith("/v2/version_files") -> {
                    assertTrue(body.contains(shaL))
                    200 to """{"$shaL":{"id":"v1","project_id":"gvQqBUqZ","version_number":"0.11.0","date_published":"2024-01-01T00:00:00Z","dependencies":[]},
                              "$shaF":{"id":"f6","project_id":"uXXizFIs","version_number":"6.0.0","date_published":"2024-05-01T00:00:00Z","dependencies":[]}}"""
                }
                url.contains("/project/gvQqBUqZ/version") -> {
                    assertTrue(url.contains("game_versions=") && url.contains("fabric"))
                    200 to """[{"id":"v2","version_number":"0.11.2","version_type":"release","date_published":"2024-03-01T00:00:00Z","game_versions":["1.20.1"],"loaders":["fabric"],
                              "files":[{"primary":true,"url":"https://cdn.modrinth.com/l.jar","filename":"lithium-0.11.2.jar","hashes":{"sha1":"00"},"size":3}],"dependencies":[]}]"""
                }
                url.contains("/project/uXXizFIs/version") -> 200 to """[{"id":"f6","version_number":"6.0.0","version_type":"release","date_published":"2024-05-01T00:00:00Z","game_versions":["1.20.1"],"loaders":["fabric"],
                              "files":[{"primary":true,"url":"https://cdn.modrinth.com/f.jar","filename":"ferrite-6.jar","hashes":{"sha1":"$shaF"},"size":3}],"dependencies":[]}]"""
                else -> 404 to "{}"
            }
        }
        val r = ModSources(http, null).checkUpdates(list(game), "1.20.1", listOf("fabric"))
        assertEquals(listOf("Lithium"), r.updates.map { it.name })
        assertEquals("0.11.2", r.updates.single().latest.versionName)
        assertEquals(1, r.upToDate)
        assertEquals(listOf("handmade.jar"), r.unknown.map { it.fileName.toString() })
        assertTrue(http.calls.none { it.contains("curseforge") }, "no CurseForge key, no CurseForge calls")
    }

    @Test fun fixerTurnsOffWhatItCannotReplaceAndTrashesDuplicates() = runBlocking {
        val game = tempDir("fix"); val mods = game.resolve("mods"); val trash = tempDir("trash")
        jar(mods, "forge-only.jar", mapOf("META-INF/mods.toml" to "[[mods]]\nmodId=\"forgeonly\"\nversion=\"1\"\n".toByteArray()))
        fabric(mods, "x-1.jar", """{"id":"x","version":"1.0","name":"X"}""")
        fabric(mods, "x-2.jar", """{"id":"x","version":"2.0","name":"X"}""")
        val http = FakeHttp { _, _, _ -> 404 to "{}" }   // offline / unknown everywhere
        val problems = ModDoctor.check(list(game), "1.20.1", LoaderTypeId.FABRIC)
        assertEquals(setOf(ModProblemKind.WRONG_LOADER, ModProblemKind.DUPLICATE), problems.map { it.kind }.toSet())
        val out = ModFixer(ModSources(http, null), ModReplacer(DownloadManager(http), trash), game, trash, "1.20.1", LoaderTypeId.FABRIC).fix(problems)
        assertEquals(2, out.size)
        assertTrue(Files.exists(mods.resolve("forge-only.jar.disabled")), "turned off, not deleted")
        assertTrue(Files.exists(mods.resolve("x-2.jar")))
        assertFalse(Files.exists(mods.resolve("x-1.jar")))
        assertEquals(1, Files.list(trash).use { it.count() }, "the older copy is in the trash")
        assertTrue(ModDoctor.check(list(game), "1.20.1", LoaderTypeId.FABRIC).isEmpty(), "nothing left to fix")
    }

    @Test fun sodiumStackVersionedBreaksAndAliasesAreNeverFalseIncompatible() {
        // Real Minecraft 1.21.11 Fabric metadata from Modrinth (Sodium, Sodium Extra, Reese's Sodium Options, Iris,
        // Fabric API with nested modules, Continuity, MoreCulling, ETF + EMF, and an Indium-aware consumer).
        val game = tempDir("sodium12111"); val mods = game.resolve("mods")
        val fapiModules = listOf(
            "fabric-block-view-api-v2" to "1.0.10",
            "fabric-rendering-fluids-v1" to "3.1.20",
            "fabric-resource-loader-v0" to "3.0.10",
            "fabric-resource-loader-v1" to "1.0.4",
            "fabric-screen-api-v1" to "2.0.40",
        ).associate { (id, v) -> "META-INF/jars/$id.jar" to zipBytes(mapOf("fabric.mod.json" to """{"id":"$id","version":"$v"}""".toByteArray())) }
        fabric(mods, "fabric-api.jar", """{
            "id":"fabric-api","version":"0.141.6+1.21.11","name":"Fabric API",
            "provides":["fabric"],
            "depends":{"fabricloader":">=0.17.3","java":">=21","minecraft":">=1.21.11- <1.21.12-"}
        }""", fapiModules)
        fabric(mods, "sodium.jar", """{
            "id":"sodium","version":"0.8.15-beta.1+mc1.21.11","name":"Sodium",
            "provides":["indium"],
            "depends":{"fabricloader":">=0.16.0","fabric-block-view-api-v2":"*","fabric-rendering-fluids-v1":">=2.0.0","fabric-resource-loader-v0":"*"},
            "breaks":{"optifabric":"*","sodium-extra":"<0.8.0","reeses-sodium-options":"<2.0.2","iris":"<=1.10.7","fabric-api":"<0.140.0","moreculling":"<1.6.0-beta.2"}
        }""")
        fabric(mods, "sodium-extra.jar", """{
            "id":"sodium-extra","version":"0.9.6-beta.1+mc1.21.11","name":"Sodium Extra",
            "depends":{"fabricloader":">=0.20.1","sodium":"0.8.15-beta.1+mc1.21.11","minecraft":"1.21.11"},
            "breaks":{"iris":"<1.7.0","reeses-sodium-options":"<1.8.4"}
        }""")
        fabric(mods, "reeses-sodium-options.jar", """{
            "id":"reeses-sodium-options","version":"2.2.6-beta.1+mc1.21.11","name":"Reese's Sodium Options",
            "depends":{"minecraft":"=1.21.11","sodium":"=0.8.15-beta.1+mc1.21.11"},
            "breaks":{"iris":"<1.1.4","sodium-extra":"<0.5.3","sodium":"<0.5.8"}
        }""")
        fabric(mods, "iris.jar", """{
            "id":"iris","version":"1.10.8+mc1.21.11","name":"Iris",
            "depends":{"fabricloader":">=0.12.3","sodium":["0.8.x"]},
            "breaks":{"optifabric":"*","embeddium":"*"}
        }""")
        fabric(mods, "continuity.jar", """{
            "id":"continuity","version":"3.0.1-beta.1+1.21.11","name":"Continuity",
            "depends":{"minecraft":">=1.21.11","fabric-api":">=0.140.0","indium":">=1.0.30"},
            "breaks":{"sodium":"<0.8.2","indium":"<1.0.35"}
        }""")
        fabric(mods, "moreculling.jar", """{
            "id":"moreculling","version":"1.6.2","name":"More Culling",
            "depends":{"minecraft":">=1.21","java":">=21"},
            "breaks":{"sodium":"<=0.6.6"}
        }""")
        fabric(mods, "etf.jar", """{"id":"entity_texture_features","version":"7.2.7","name":"ETF","breaks":{"entity_model_features":"<3.3"}}""")
        fabric(mods, "emf.jar", """{"id":"entity_model_features","version":"3.3.12","name":"EMF","depends":{"entity_texture_features":">=7.2"},"breaks":{"entity_texture_features":"<7.2"}}""")

        val mm = ModManager(game)
        val compat = mm.checkCompatibility("1.21.11", pro.cslauncher.core.profile.LoaderType.FABRIC, 21)
        assertTrue(compat.isEmpty(), "Mods screen must report zero incompatibilities for a valid Sodium stack, got: $compat")
        val doctor = ModDoctor.check(mm.list(), "1.21.11", LoaderTypeId.FABRIC)
        assertTrue(doctor.isEmpty(), "ModDoctor must report zero problems for a valid Sodium stack, got: $doctor")

        // Installing an actually outdated Sodium Extra (0.7.1 < 0.8.0) IS caught by both checks.
        Files.delete(mods.resolve("sodium-extra.jar"))
        fabric(mods, "sodium-extra-old.jar", """{"id":"sodium-extra","version":"0.7.1","name":"Sodium Extra","depends":{"sodium":">=0.5.0"}}""")
        assertTrue(mm.checkCompatibility("1.21.11", pro.cslauncher.core.profile.LoaderType.FABRIC, 21)
            .any { it.message.contains("Sodium is incompatible with installed mod 'sodium-extra'") })
        assertTrue(ModDoctor.check(mm.list(), "1.21.11", LoaderTypeId.FABRIC)
            .any { it.kind == ModProblemKind.INCOMPATIBLE && it.dependencyId == "sodium-extra" })
    }

    @Test fun highestNestedVersionAndNeoForgeIncompatibleRules() {
        // Two mods bundling different versions of the same jar-in-jar library: highest wins regardless of filename order.
        val game = tempDir("nestedver"); val mods = game.resolve("mods")
        fabric(mods, "a-older-bundle.jar", """{"id":"mod_a","version":"1.0","name":"A"}""",
            mapOf("META-INF/jars/lib.jar" to zipBytes(mapOf("fabric.mod.json" to """{"id":"sharedlib","version":"1.0.0"}""".toByteArray()))))
        fabric(mods, "z-newer-bundle.jar", """{"id":"mod_b","version":"1.0","name":"B"}""",
            mapOf("META-INF/jars/lib.jar" to zipBytes(mapOf("fabric.mod.json" to """{"id":"sharedlib","version":"2.1.0"}""".toByteArray()))))
        fabric(mods, "consumer.jar", """{"id":"consumer","version":"1.0","name":"Consumer","depends":{"sharedlib":">=2.0.0"},"breaks":{"sharedlib":"<1.5.0"}}""")
        assertTrue(ModManager(game).checkCompatibility("1.21.1", pro.cslauncher.core.profile.LoaderType.FABRIC, 21).isEmpty())
        assertTrue(ModDoctor.check(list(game), "1.21.1", LoaderTypeId.FABRIC).isEmpty())

        // NeoForge: server-only dependency ignored on client, versioned type="incompatible" checked by version.
        val neo = tempDir("neoforge"); val nmods = neo.resolve("mods")
        jar(nmods, "alpha.jar", mapOf("META-INF/neoforge.mods.toml" to """
            [[mods]]
            modId="alpha"
            version="2.0.0"
            displayName="Alpha"
            description='''
            multi-line with modId="ignored" and mandatory=true inside text
            '''
            [[dependencies.alpha]]
            modId="serveronly"
            type="required"
            side="SERVER"
            versionRange="*"
            [[dependencies.alpha]]
            modId="beta"
            type="incompatible"
            versionRange="[1.0,2.0)"
        """.trimIndent().toByteArray()))
        jar(nmods, "beta.jar", mapOf("META-INF/neoforge.mods.toml" to "[[mods]]\nmodId=\"beta\"\nversion=\"2.3.0\"\ndisplayName=\"Beta\"\n".toByteArray()))
        assertTrue(ModManager(neo).checkCompatibility("1.21.1", pro.cslauncher.core.profile.LoaderType.NEOFORGE, 21).isEmpty())
        assertTrue(ModDoctor.check(list(neo), "1.21.1", LoaderTypeId.NEOFORGE).isEmpty())
    }
}
