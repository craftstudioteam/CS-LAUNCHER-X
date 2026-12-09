package pro.cslauncher.core

import kotlinx.serialization.json.*
import pro.cslauncher.core.engine.*
import pro.cslauncher.core.profile.GameDirMode
import pro.cslauncher.core.profile.Profile
import pro.cslauncher.core.profile.ProfileStore
import pro.cslauncher.core.profile.ProfileValidator
import kotlin.test.*

class CsEngineTest {
    private val now = 1_000_000L

    @Test fun stagesMapToOverallWindows() {
        fun st(stage: String, done: Long, total: Long) = CsEngineInstallState(CsEngineInstallState.RUNNING, stage, done, total, null, now)
        assertEquals(0, st("Checking game files", 0, 0).overallPercent(now))
        assertEquals(2, st("Downloading assets", 0, 100).overallPercent(now))
        assertEquals(37, st("Downloading assets", 50, 100).overallPercent(now))
        assertEquals(CsEngineInstallState.STAGE_CONTROLS, st("Downloading touch controls", 1, 2).stageIndex)
        assertEquals(95, st("Downloading touch controls", 1, 2).overallPercent(now))
        assertEquals(81, st("Unpacking", 1, 2).overallPercent(now))
        assertEquals(99, st("Verifying installation", 0, 0).overallPercent(now))
        assertEquals(100, CsEngineInstallState(CsEngineInstallState.DONE).overallPercent(now))
        assertEquals("120 / 480 MB", st("Downloading", 120L * 1048576, 480L * 1048576).detailLabel)
        assertEquals("3 / 9 files", st("Unpacking", 3, 9).detailLabel)
    }

    @Test fun staleRunningStateIsInterrupted() {
        val s = CsEngineInstallState(CsEngineInstallState.RUNNING, "Downloading", 1, 2, null, now)
        assertTrue(s.isRunning(now + 10_000))
        assertTrue(s.isInterrupted(now + 46_000))
        assertEquals(0, s.overallPercent(now + 46_000))
        assertEquals(CsEngineProfileState.FAILED, CsEngineProfileState.of(false, s, now + 46_000))
        assertEquals(CsEngineProfileState.DOWNLOADING, CsEngineProfileState.of(false, s, now + 1))
        assertEquals(CsEngineProfileState.READY, CsEngineProfileState.of(true, s, now + 46_000))
        assertEquals(CsEngineProfileState.NOT_INSTALLED, CsEngineProfileState.of(false, CsEngineInstallState(), now))
        assertEquals(CsEngineProfileState.VERIFYING, CsEngineProfileState.of(false, s.copy(stage = "Unpacking"), now))
        assertEquals(CsEngineProfileState.PREPARING, CsEngineProfileState.of(false, s.copy(stage = "Preparing world data"), now))
    }

    @Test fun launchJsonHasTheEngineFields() {
        val r = CsEngineLaunchRequest("/h", "/c", "/g", "/h/.local/horizon-client/26.3", "/h/engine-data.zip", offlineName = "Steve",
            server = " abc.e4mc.link ", renderer = "vulkan", renderScale = 75, skin = "/s.png", skinModel = "slim")
        val o = Json.parseToJsonElement(r.toJson()).jsonObject
        assertEquals("/g", o["game_home"]!!.jsonPrimitive.content)
        assertEquals("Steve", o["offline_name"]!!.jsonPrimitive.content)
        assertNull(o["session_file"])
        assertEquals("abc.e4mc.link", o["server"]!!.jsonPrimitive.content)
        assertEquals("vulkan", o["renderer"]!!.jsonPrimitive.content)
        assertEquals(75, o["render_scale"]!!.jsonPrimitive.int)
        assertTrue(o["host_input"]!!.jsonPrimitive.boolean)
        assertEquals("slim", o["skin_model"]!!.jsonPrimitive.content)
        assertEquals("", o["cape"]!!.jsonPrimitive.content)
        assertEquals(0, o["extra_arguments"]!!.jsonArray.size)
        // engine default renderer / bad scale are left out
        val d = Json.parseToJsonElement(r.copy(renderer = null, renderScale = 0, server = null, sessionFile = "/h/sessions/s.json").toJson()).jsonObject
        assertNull(d["renderer"]); assertNull(d["render_scale"]); assertNull(d["server"]); assertNull(d["offline_name"])
        assertEquals("/h/sessions/s.json", d["session_file"]!!.jsonPrimitive.content)
        val sess = Json.parseToJsonElement(CsEngineLaunchRequest.sessionJson(CsEngineAccount.Microsoft("Alex", "0123-4567-89ab", "tok", ""))).jsonObject
        assertEquals("0123456789ab", sess["uuid"]!!.jsonPrimitive.content)
        assertEquals("msa", sess["user_type"]!!.jsonPrimitive.content)
        assertNull(sess["xuid"])
    }

    @Test fun statusAndNoticeParse() {
        val s = CsEngineStatus.parse("multiplayer\t\tplay.example.net:25570\t3")!!
        assertEquals("play.example.net", s.serverHost); assertEquals(25570, s.serverPort); assertEquals(3, s.players)
        val v6 = CsEngineStatus.parse("multiplayer\t\t[::1]\t")!!
        assertEquals("[::1]", v6.serverHost); assertEquals(0, v6.serverPort); assertNull(v6.players)
        assertEquals("My World", CsEngineStatus.parse("singleplayer\tMy World")!!.world)
        assertNull(CsEngineStatus.parse(""))
        assertEquals(CsEngineNotice("Invite", "Sam invited you"), CsEngineNotice.parse("Invite\nSam invited you"))
        assertEquals(CsEngineNotice("CS Friends", "hello"), CsEngineNotice.parse("hello"))
    }

    @Test fun glfwKeysMapToMinecraftNames() {
        assertEquals("key.keyboard.w", CsEngineKeys.token(87))
        assertEquals("key.keyboard.space", CsEngineKeys.token(32))
        assertEquals("key.keyboard.left.shift", CsEngineKeys.token(340))
        assertEquals("key.keyboard.escape", CsEngineKeys.token(256))
        assertEquals("key.keyboard.f3", CsEngineKeys.token(292))
        assertEquals("key.keyboard.keypad.enter", CsEngineKeys.token(335))
        assertEquals("key.keyboard.left.win", CsEngineKeys.token(343))
        assertNull(CsEngineKeys.token(-1))
    }

    @Test fun registryParsesKindsAndAvailability() {
        val built = CsEngineRegistry.parseBuiltList("""{"built":[{"id":"minimap"}],"skipped":[{"id":"shaders","reason":"needs wgpu"}]}""")
        assertEquals(setOf("minimap"), built.built); assertEquals("needs wgpu", built.skipped["shaders"])
        assertEquals(setOf("a"), CsEngineRegistry.parseBuiltList("""[{"id":"a"}]""").built)
        assertTrue(CsEngineRegistry.parseBuiltList("not json").built.isEmpty())
        val index = """{"revoked":[{"id":"bad"}],"projects":[
            {"id":"minimap","kind":"native-mod","name":"Minimap","authors":["A","B"],"versions":[{"version":"1.0"}]},
            {"id":"shaders","kind":"native-mod","versions":[{"version":"2"}]},
            {"id":"fly","kind":"mod","summary":"Fly","icon":"https://x/i.png","versions":[{"version":"0.3","file":{"name":"fly.hmod","url":"https://x/fly.hmod","sha256":"AB"}}]},
            {"id":"evil","kind":"mod","versions":[{"version":"1","file":{"name":"../../x.hmod","url":"http://x"}}]},
            {"id":"pack","kind":"resourcepack","versions":[{"version":"1","file":{"name":"p.zip","url":"https://x/p.zip"}}]},
            {"id":"bad","kind":"mod","versions":[{"version":"1"}]},
            {"id":"empty","kind":"mod","versions":[]}]}"""
        val list = CsEngineRegistry.parseIndex(index, built)
        assertEquals(listOf("minimap", "shaders", "fly", "evil", "pack"), list.map { it.id })
        val m = list[0]; assertTrue(m.available); assertEquals("A, B", m.authors); assertEquals(CsEngineModEntry.Kind.NATIVE, m.kind)
        assertFalse(list[1].available); assertEquals("needs wgpu", list[1].unavailableReason)
        val fly = list[2]; assertTrue(fly.available); assertEquals("fly.hmod", fly.fileName); assertEquals("ab", fly.fileSha256); assertEquals(CsEngineModEntry.Kind.HMOD, fly.kind)
        val evil = list[3]; assertFalse(evil.available); assertEquals("x.hmod", evil.fileName)
        assertEquals(CsEngineModEntry.Kind.RESOURCE_PACK, list[4].kind)
        assertNull(CsEngineRegistry.safeFileName(".hidden")); assertNull(CsEngineRegistry.safeFileName(""))
    }

    @Test fun modsFileAndOptionsRoundTrip() {
        val m = CsEngineModsFile.parse("# x\nmod.minimap:true\nmod.fly:false\nbad\nmod.:true\n")
        assertEquals(linkedMapOf("minimap" to true, "fly" to false), m)
        m["fly"] = true; m["new"] = true
        assertEquals("mod.minimap:true\nmod.fly:true\nmod.new:true\n", CsEngineModsFile.render(m))

        assertEquals("resourcePacks:[\"vanilla\",\"file/p.zip\"]\n", CsEngineOptions.editPacks("", "p.zip", true))
        val opts = "fov:0.5\nresourcePacks:[\"vanilla\"]\nlang:en_us\n"
        val on = CsEngineOptions.editPacks(opts, "p.zip", true)
        assertEquals("fov:0.5\nresourcePacks:[\"vanilla\",\"file/p.zip\"]\nlang:en_us\n", on)
        assertEquals(opts, CsEngineOptions.editPacks(on, "p.zip", false))
        assertEquals("fov:0.5\nresourcePacks:[\"vanilla\",\"file/p.zip\"]\n", CsEngineOptions.editPacks("fov:0.5\n", "p.zip", true))
        assertEquals("fov:0.5\n", CsEngineOptions.editPacks("fov:0.5\n", "p.zip", false))
    }

    @Test fun buildJsonParses() {
        val b = CsEngineBuild.parse("""{"name":"CS Engine","version":"0.7.7","minecraft":"26.3","commit":"c4ae423e8ddf","run":"39","cs_engine_version":"1.0.0"}""")!!
        assertEquals("1.0.0 · c4ae423", b.label); assertEquals("26.3", b.minecraft)
        assertNull(CsEngineBuild.parse("{"))
    }

    @Test fun v2BuildUsesProductVersionNotUpstreamCoreVersion() {
        val b = CsEngineBuild.parse("""{"engine":"cs-engine","version":"0.7.7","minecraft":"26.3","commit":"99ad6842a5f78cb5536376fa45f89d0243e6479d","cs_engine_version":"2.0.0"}""")!!
        assertEquals("2.0.0", b.engineVersion)
        assertEquals("2.0.0 · 99ad684", b.label)
        assertEquals("0.7.7 · old", CsEngineBuild.parse("""{"version":"0.7.7","commit":"old"}""")!!.label)
    }

    @Test fun engineProfilesValidateAndPersist() {
        val p = Profile(name = "CS Engine", versionId = CsEngineSpec.VERSION_ID, engine = CsEngineSpec.ENGINE_ID, engineRenderer = "vulkan", engineRenderScale = 60)
        assertTrue(p.isCsEngine)
        assertTrue(ProfileValidator.validate(p).isEmpty(), ProfileValidator.validate(p).toString())
        assertTrue(ProfileValidator.validate(p.copy(engineRenderScale = 10)).any { it.field == "engineRenderScale" })
        assertTrue(ProfileValidator.validate(p.copy(engineRenderer = "dx12")).any { it.field == "engineRenderer" })
        assertTrue(ProfileValidator.validate(p.copy(gameDirMode = GameDirMode.SHARED)).any { it.field == "gameDirMode" })
        assertFalse(Profile(name = "J", versionId = "1.21").isCsEngine)
        val dir = java.nio.file.Files.createTempDirectory("cse")
        val dirs = pro.cslauncher.core.install.LauncherDirs(dir)
        val store = ProfileStore(dir.resolve("profiles.json"), dirs)
        store.upsert(p)
        val back = ProfileStore(dir.resolve("profiles.json"), dirs).load().profiles.first { it.id == p.id }
        assertEquals("horizon", back.engine); assertEquals("vulkan", back.engineRenderer); assertEquals(60, back.engineRenderScale)
    }
}
