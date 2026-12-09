package pro.cslauncher.core

import kotlinx.serialization.json.*
import pro.cslauncher.core.account.*
import pro.cslauncher.core.launch.LaunchPlan
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.Base64
import javax.imageio.ImageIO
import kotlin.test.*

class OfflineSkinsTest {
    private fun png(w: Int, h: Int): ByteArray = ByteArrayOutputStream().also { ImageIO.write(BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB), "png", it) }.toByteArray()
    private val keys = KeyPairGenerator.getInstance("RSA").apply { initialize(1024) }.generateKeyPair()

    @Test fun pngChecks() {
        assertEquals(64 to 64, SkinImages.pngSize(png(64, 64)))
        assertNull(SkinImages.skinProblem(png(64, 64))); assertNull(SkinImages.skinProblem(png(64, 32)))
        assertNotNull(SkinImages.skinProblem(png(128, 128))); assertNotNull(SkinImages.skinProblem("GIF89a....".toByteArray()))
        assertNull(SkinImages.capeProblem(png(64, 32))); assertNull(SkinImages.capeProblem(png(128, 64))); assertNull(SkinImages.capeProblem(png(22, 17)))
        assertNotNull(SkinImages.capeProblem(png(64, 64)))
    }

    @Test fun storeKeepsFilesPerAccount() {
        val root = Files.createTempDirectory("skins")
        val st = OfflineSkinStore(root)
        assertFalse(st.hasAny("offline-steve"))
        st.setSkin("offline-steve", png(64, 64), slim = true, source = "file")
        st.setCape("offline-steve", png(64, 32), source = "premium:jeb_")
        assertTrue(st.meta("offline-steve").slim); assertEquals("premium:jeb_", st.meta("offline-steve").capeSource)
        assertFailsWith<IllegalArgumentException> { st.setSkin("offline-steve", png(10, 10), false, "file") }
        assertFailsWith<IllegalArgumentException> { st.skinFile("../evil") }
        st.clearCape("offline-steve"); assertNull(st.capeFile("offline-steve")); assertNotNull(st.skinFile("offline-steve"))
        st.clearAll("offline-steve"); assertFalse(st.hasAny("offline-steve"))
    }

    @Test fun midnightReferenceRevisionReplacesOnlyTheOldDefaultCache() {
        val root = Files.createTempDirectory("midnight-v2")
        val legacy = root.resolve(".csx-defaults-v1/csx-default-skin.png")
        Files.createDirectories(legacy.parent); Files.write(legacy, png(64, 64))
        val st = OfflineSkinStore(root)
        assertTrue(st.effectiveSkinFile("offline-new").toString().contains(".csx-defaults-v3"))
        assertTrue(st.effectiveCapeFile("offline-new")!!.toString().contains(".csx-defaults-v1"))
        val cape = Files.readAllBytes(st.effectiveCapeFile("offline-new")!!)
        assertEquals("41d652811d65a274cbb8f2b0fb4997a41325ffe32cf03d4097e9ce19d619dacf", SkinImages.sha256Hex(cape))
        val custom = png(64, 64); st.setSkin("offline-custom", custom, false, "file")
        assertContentEquals(custom, Files.readAllBytes(st.effectiveSkinFile("offline-custom")))
    }

    @Test fun referenceDefaultCapeAndSlimModelReachTheGameSkinServer() {
        val st = OfflineSkinStore(Files.createTempDirectory("csx-game-cape"))
        val id = "offline-cape-demo"
        val skin = Files.readAllBytes(st.effectiveSkinFile(id))
        val cape = Files.readAllBytes(st.effectiveCapeFile(id)!!)
        val uuid = OfflineIdentity.uuidFor("CapeDemo").toString()
        LocalSkinServer("CapeDemo", uuid, skin, st.effectiveSlim(id), cape, keys).use { srv ->
            val port = srv.start()
            val body = URL("http://127.0.0.1:$port/sessionserver/session/minecraft/profile/${uuid.replace("-", "")}").readText()
            val profile = Json.parseToJsonElement(body).jsonObject
            val value = profile["properties"]!!.jsonArray.first().jsonObject["value"]!!.jsonPrimitive.content
            val textures = Json.parseToJsonElement(String(Base64.getDecoder().decode(value))).jsonObject["textures"]!!.jsonObject
            assertEquals("slim", textures["SKIN"]!!.jsonObject["metadata"]!!.jsonObject["model"]!!.jsonPrimitive.content)
            val capeUrl = textures["CAPE"]!!.jsonObject["url"]!!.jsonPrimitive.content
            assertContentEquals(cape, URL(capeUrl).readBytes())
        }
    }

    @Test fun bundledDefaultsAreValidAndNeverOverwriteCustomTextures() {
        val root = Files.createTempDirectory("csx-defaults")
        val st = OfflineSkinStore(root)
        val id = "offline-midnight"
        assertFalse(st.hasAny(id))
        val defaultSkin = Files.readAllBytes(st.effectiveSkinFile(id))
        val defaultCape = Files.readAllBytes(st.effectiveCapeFile(id)!!)
        assertEquals(64 to 64, SkinImages.pngSize(defaultSkin))
        assertEquals(256 to 128, SkinImages.pngSize(defaultCape))
        assertNull(SkinImages.skinProblem(defaultSkin))
        assertNull(SkinImages.capeProblem(defaultCape))
        assertTrue(st.effectiveSlim(id), "Reference skin uses slim arms")
        val customSkin = png(64, 64); val customCape = png(64, 32)
        st.setSkin(id, customSkin, true, "file")
        assertContentEquals(customSkin, Files.readAllBytes(st.effectiveSkinFile(id)))
        assertTrue(st.effectiveSlim(id))
        assertNull(st.effectiveCapeFile(id))
        st.useDefaultCape(id)
        assertContentEquals(defaultCape, Files.readAllBytes(st.effectiveCapeFile(id)!!))
        st.setCape(id, customCape, "file")
        st.clearSkin(id)
        assertContentEquals(defaultSkin, Files.readAllBytes(st.effectiveSkinFile(id)))
        assertContentEquals(customCape, Files.readAllBytes(st.effectiveCapeFile(id)!!))
        st.clearCape(id)
        assertNull(OfflineSkinStore(root).effectiveCapeFile(id), "Hidden cape stays hidden after restart")
        st.useDefaultCape(id)
        assertContentEquals(defaultCape, Files.readAllBytes(st.effectiveCapeFile(id)!!))
        assertFailsWith<IllegalArgumentException> { st.effectiveSkinFile("../escape") }
        assertFailsWith<IllegalArgumentException> { st.effectiveCapeFile("../escape") }
    }

    @Test fun parsesSessionServerProfile() {
        val tex = """{"timestamp":1,"profileId":"853c80ef3c3749fdaa49938b674adae6","profileName":"jeb_","textures":{"SKIN":{"url":"http://textures.minecraft.net/texture/7fd9","metadata":{"model":"slim"}},"CAPE":{"url":"http://textures.minecraft.net/texture/9e50"}}}"""
        val root = buildJsonObject { put("id", "853c80ef3c3749fdaa49938b674adae6"); put("name", "jeb_")
            putJsonArray("properties") { addJsonObject { put("name", "textures"); put("value", Base64.getEncoder().encodeToString(tex.toByteArray())) } } }
        val p = PremiumSkinLookup.parseProfile(root)!!
        assertEquals("http://textures.minecraft.net/texture/7fd9", p.skinUrl); assertTrue(p.slim); assertEquals("http://textures.minecraft.net/texture/9e50", p.capeUrl)
    }

    @Test fun signingKeyRoundTrips() {
        val f = Files.createTempDirectory("k").resolve("auth/key.der")
        Files.createDirectories(f.parent); Files.write(f, keys.private.encoded)
        val back = SkinSigningKey.loadOrCreate(f)
        assertContentEquals(keys.public.encoded, back.public.encoded)
        assertTrue(SkinSigningKey.publicPem(back).startsWith("-----BEGIN PUBLIC KEY-----\n"))
    }

    @Test fun localServerAnswersLikeAYggdrasilServer() {
        val skin = png(64, 64); val cape = png(64, 32)
        val uuid = OfflineIdentity.uuidFor("Steve").toString()
        LocalSkinServer("Steve", uuid, skin, true, cape, keys).use { srv ->
            val port = srv.start()
            fun get(path: String, method: String = "GET", body: String? = null): Pair<Int, ByteArray> {
                val c = URL("http://127.0.0.1:$port$path").openConnection() as HttpURLConnection
                c.requestMethod = method
                if (body != null) { c.doOutput = true; c.setRequestProperty("Content-Type", "application/json"); c.outputStream.use { it.write(body.toByteArray()) } }
                val code = c.responseCode
                return code to (if (code == 204) ByteArray(0) else ((if (code < 400) c.inputStream else c.errorStream) ?: ByteArray(0).inputStream()).use { it.readBytes() })
            }
            val meta = Json.parseToJsonElement(get("/").second.decodeToString()).jsonObject
            assertEquals(listOf("127.0.0.1", "localhost"), meta["skinDomains"]!!.jsonArray.map { it.jsonPrimitive.content })
            assertTrue(meta["signaturePublickey"]!!.jsonPrimitive.content.contains("BEGIN PUBLIC KEY"))

            val id = uuid.replace("-", "")
            val (code, body) = get("/sessionserver/session/minecraft/profile/$id?unsigned=false")
            assertEquals(200, code)
            val prof = Json.parseToJsonElement(body.decodeToString()).jsonObject
            assertEquals("Steve", prof["name"]!!.jsonPrimitive.content)
            val prop = prof["properties"]!!.jsonArray.first { it.jsonObject["name"]!!.jsonPrimitive.content == "textures" }.jsonObject
            val value = prop["value"]!!.jsonPrimitive.content
            // the signature verifies with the advertised key, exactly as authlib checks it
            assertTrue(Signature.getInstance("SHA1withRSA").run { initVerify(keys.public); update(value.toByteArray()); verify(Base64.getDecoder().decode(prop["signature"]!!.jsonPrimitive.content)) })
            val tex = Json.parseToJsonElement(String(Base64.getDecoder().decode(value))).jsonObject["textures"]!!.jsonObject
            assertEquals("slim", tex["SKIN"]!!.jsonObject["metadata"]!!.jsonObject["model"]!!.jsonPrimitive.content)
            val skinUrl = tex["SKIN"]!!.jsonObject["url"]!!.jsonPrimitive.content
            assertTrue(skinUrl.startsWith("http://127.0.0.1:$port/textures/"))
            assertContentEquals(skin, get(skinUrl.removePrefix("http://127.0.0.1:$port")).second)
            assertContentEquals(cape, get(tex["CAPE"]!!.jsonObject["url"]!!.jsonPrimitive.content.removePrefix("http://127.0.0.1:$port")).second)
            // the nil UUID answers with our profile too (some mods ask with it); unknown ids / paths do not
            assertEquals(200, get("/sessionserver/session/minecraft/profile/00000000000000000000000000000000").first)
            assertEquals(204, get("/sessionserver/session/minecraft/profile/11111111111111111111111111111111").first)
            assertEquals(404, get("/textures/abc").first)
            assertEquals(204, get("/sessionserver/session/minecraft/join", "POST", "{}").first)
            assertEquals(200, get("/sessionserver/session/minecraft/hasJoined?username=Steve&serverId=x").first)
            // a guest joining a world this player hosts passes with their offline profile
            val (gc, gb) = get("/sessionserver/session/minecraft/hasJoined?username=Alex&serverId=x")
            assertEquals(200, gc)
            val alexId = OfflineIdentity.uuidFor("Alex").toString().replace("-", "")
            assertEquals(alexId, Json.parseToJsonElement(gb.decodeToString()).jsonObject["id"]!!.jsonPrimitive.content)
            assertEquals(204, get("/sessionserver/session/minecraft/hasJoined?username=bad%20name&serverId=x").first)
            for (bulk in listOf("/api/profiles/minecraft", "/minecraftservices/minecraft/profile/lookup/bulk/byname")) {
                val names = Json.parseToJsonElement(get(bulk, "POST", "[\"steve\",\"Alex\",\"no way\"]").second.decodeToString()).jsonArray
                assertEquals(listOf(id, alexId), names.map { it.jsonObject["id"]!!.jsonPrimitive.content })
            }
            assertEquals(200, get("/minecraftservices/minecraft/profile/lookup/name/Steve").first)
            assertEquals(204, get("/minecraftservices/minecraft/profile/lookup/name/x%20y").first)
        }
    }

    private class FakeRemote(private val skins: Map<String, RemoteSkin>) : RemoteSkinSource {
        val asked = mutableListOf<String>()
        override fun byName(name: String) = skins[name.lowercase()].also { asked += "name:$name" }
        override fun byUuid(uuidNoHyphens: String) = skins.values.firstOrNull { OfflineIdentity.uuidFor(it.name).toString().replace("-", "") == uuidNoHyphens }.also { asked += "uuid:$uuidNoHyphens" }
        override fun textureUrl(hash: String) = "https://cs.example/skin/$hash.png"
        override val textureDomain = "cs.example"
    }

    private fun texturesOf(body: ByteArray): JsonObject {
        val prop = Json.parseToJsonElement(body.decodeToString()).jsonObject["properties"]!!.jsonArray.first().jsonObject
        assertTrue(Signature.getInstance("SHA1withRSA").run { initVerify(keys.public); update(prop["value"]!!.jsonPrimitive.content.toByteArray()); verify(Base64.getDecoder().decode(prop["signature"]!!.jsonPrimitive.content)) })
        return Json.parseToJsonElement(String(Base64.getDecoder().decode(prop["value"]!!.jsonPrimitive.content))).jsonObject["textures"]!!.jsonObject
    }

    @Test fun remoteSkinsForFriendsAndPublishedOwnSkin() {
        val skin = png(64, 64); val friendSkin = png(64, 32)
        val good = SkinImages.sha256Hex(friendSkin)
        val remote = FakeRemote(mapOf(
            "alex" to RemoteSkin("Alex", friendSkin, true, null, good, null),
            // published hash does not match the bytes: served from this server instead of the public URL
            "kai" to RemoteSkin("Kai", friendSkin, false, null, "deadbeef", null),
        ))
        val uuid = OfflineIdentity.uuidFor("Steve").toString()
        val srv = LocalSkinServer("Steve", uuid, skin, false, null, keys, remote, publishedSkinHash = SkinImages.sha256Hex(skin))
        val meta = Json.parseToJsonElement(srv.handle("GET", "/").body.decodeToString()).jsonObject
        assertEquals(listOf("127.0.0.1", "localhost", "cs.example"), meta["skinDomains"]!!.jsonArray.map { it.jsonPrimitive.content })
        // own published skin → public URL
        val own = texturesOf(srv.handle("GET", "/sessionserver/session/minecraft/profile/${uuid.replace("-", "")}").body)
        assertEquals("https://cs.example/skin/${SkinImages.sha256Hex(skin)}.png", own["SKIN"]!!.jsonObject["url"]!!.jsonPrimitive.content)
        // a friend joining our world
        val alex = texturesOf(srv.handle("GET", "/sessionserver/session/minecraft/hasJoined?username=Alex&serverId=s").body)
        assertEquals("https://cs.example/skin/$good.png", alex["SKIN"]!!.jsonObject["url"]!!.jsonPrimitive.content)
        assertEquals("slim", alex["SKIN"]!!.jsonObject["metadata"]!!.jsonObject["model"]!!.jsonPrimitive.content)
        // a friend seen by offline UUID with a mismatching published hash → local copy
        val kaiId = OfflineIdentity.uuidFor("Kai").toString().replace("-", "")
        val kai = texturesOf(srv.handle("GET", "/sessionserver/session/minecraft/profile/$kaiId").body)
        val kaiUrl = kai["SKIN"]!!.jsonObject["url"]!!.jsonPrimitive.content
        assertTrue(kaiUrl.contains("/textures/"), kaiUrl)
        val served = srv.handle("GET", "/textures/" + kaiUrl.substringAfterLast('/'))
        assertEquals(200, served.code); assertContentEquals(friendSkin, served.body)
        // someone with no published skin still gets in, just without textures
        assertEquals(200, srv.handle("GET", "/sessionserver/session/minecraft/hasJoined?username=Nobody&serverId=s").code)
    }

    @Test fun sharedSkinKeyIsStable() {
        val a = CsSkinKey.keys; val b = CsSkinKey.keys
        assertSame(a, b)
        assertEquals("RSA", a.public.algorithm)
        val sig = Signature.getInstance("SHA1withRSA").run { initSign(a.private); update("x".toByteArray()); sign() }
        assertTrue(Signature.getInstance("SHA1withRSA").run { initVerify(a.public); update("x".toByteArray()); verify(sig) })
    }

    @Test fun launchArgsPlaceholder() {
        val args = LocalSkinLaunch.jvmArgs(java.nio.file.Paths.get("/x/authlib-injector.jar"))
        assertEquals("-javaagent:/x/authlib-injector.jar=${LocalSkinLaunch.ADDRESS_PLACEHOLDER}", args[0])
    }
}
