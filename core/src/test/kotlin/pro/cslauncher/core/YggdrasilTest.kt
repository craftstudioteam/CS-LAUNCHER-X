package pro.cslauncher.core

import kotlin.test.*
import kotlinx.serialization.json.*
import pro.cslauncher.core.account.*
import pro.cslauncher.core.net.HttpResponse
import pro.cslauncher.core.net.HttpTransport
import java.io.ByteArrayInputStream
import java.nio.file.Files
import java.nio.file.Paths
import java.util.Base64

class YggdrasilTest {
    private val meta = """{"meta":{"serverName":"LittleSkin","links":{"homepage":"https://littleskin.cn/","register":"https://littleskin.cn/auth/register"}},"skinDomains":["littleskin.cn"],"signaturePublickey":"-----BEGIN PUBLIC KEY-----"}"""

    private class Fake(val routes: (url: String, body: String?) -> Triple<Int, Map<String, String>, String>) : HttpTransport {
        val seen = mutableListOf<Pair<String, String?>>()
        override fun open(url: String, headers: Map<String, String>, method: String, body: ByteArray?): HttpResponse {
            val b = body?.decodeToString(); seen += url to b
            val (code, h, text) = routes(url, b)
            return HttpResponse(code, h.mapValues { listOf(it.value) }, ByteArrayInputStream(text.toByteArray())) {}
        }
    }

    @Test fun normalizeAddressForms() {
        assertEquals("https://littleskin.cn/", YggdrasilClient.normalize(" littleskin.cn "))
        assertEquals("https://authserver.ely.by/api/authlib-injector/", YggdrasilClient.normalize("authlib-injector:https://authserver.ely.by/api/authlib-injector"))
        assertFailsWith<IllegalArgumentException> { YggdrasilClient.normalize("http://insecure.example/api") }
        assertFailsWith<IllegalArgumentException> { YggdrasilClient.normalize("  ") }
        assertEquals("0123abcd-0000-1111-2222-333344445555", YggdrasilClient.hyphenate("0123ABCD000011112222333344445555"))
    }

    @Test fun resolveFollowsAliHeaderAndReadsMetadata() {
        val http = Fake { url, _ -> when (url) {
            "https://littleskin.cn/" -> Triple(200, mapOf("X-Authlib-Injector-API-Location" to "/api/yggdrasil"), "<html>")
            "https://littleskin.cn/api/yggdrasil/" -> Triple(200, emptyMap(), meta)
            else -> Triple(404, emptyMap(), "")
        } }
        val s = YggdrasilClient(http).resolve("littleskin.cn")
        assertEquals("https://littleskin.cn/api/yggdrasil/", s.apiRoot)
        assertEquals("LittleSkin", s.name); assertEquals("https://littleskin.cn/auth/register", s.register); assertEquals("littleskin.cn", s.host)
        assertEquals(meta, s.metadataJson)
    }

    @Test fun resolveRejectsNonYggdrasilPages() {
        val http = Fake { _, _ -> Triple(200, emptyMap(), """{"hello":"world"}""") }
        assertFailsWith<AuthException> { YggdrasilClient(http).resolve("example.com") }
        val html = Fake { _, _ -> Triple(200, emptyMap(), "<html></html>") }
        assertFailsWith<AuthException> { YggdrasilClient(html).resolve("example.com") }
    }

    @Test fun authenticateRefreshAndErrors() {
        val server = AuthServer("https://skin.example/api/yggdrasil/", "Example", metadataJson = meta)
        var mode = "ok"
        val http = Fake { url, body -> when {
            url.endsWith("authserver/authenticate") && mode == "ok" -> Triple(200, emptyMap(),
                """{"accessToken":"TOKEN","clientToken":"${Json.parseToJsonElement(body!!).jsonObject["clientToken"]!!.jsonPrimitive.content}","availableProfiles":[{"id":"0123abcd000011112222333344445555","name":"Steve"}],"selectedProfile":{"id":"0123abcd000011112222333344445555","name":"Steve"}}""")
            url.endsWith("authserver/authenticate") && mode == "noprofile" -> Triple(200, emptyMap(), """{"accessToken":"T","clientToken":"c","availableProfiles":[]}""")
            url.endsWith("authserver/authenticate") -> Triple(403, emptyMap(), """{"error":"ForbiddenOperationException","errorMessage":"Invalid credentials. Invalid username or password."}""")
            url.endsWith("authserver/refresh") -> Triple(200, emptyMap(), """{"accessToken":"TOKEN2","clientToken":"c1","selectedProfile":{"id":"0123abcd000011112222333344445555","name":"Steve"}}""")
            url.endsWith("authserver/validate") -> Triple(if (body!!.contains("TOKEN2")) 204 else 403, emptyMap(), "")
            else -> Triple(404, emptyMap(), "")
        } }
        val c = YggdrasilClient(http)
        val s = c.authenticate(server, "steve@example.com", "pw", "c1")
        assertEquals("TOKEN", s.accessToken); assertEquals("c1", s.clientToken); assertEquals("Steve", s.profileName)
        assertEquals("0123abcd-0000-1111-2222-333344445555", s.profileId)
        val sent = Json.parseToJsonElement(http.seen.last().second!!).jsonObject
        assertEquals("Minecraft", sent["agent"]!!.jsonObject["name"]!!.jsonPrimitive.content)
        assertEquals("TOKEN2", c.refresh(server, "TOKEN", "c1").accessToken)
        assertTrue(c.validate(server, "TOKEN2", "c1")); assertFalse(c.validate(server, "TOKEN", "c1"))
        mode = "noprofile"; assertEquals("NoProfile", assertFailsWith<YggdrasilServerException> { c.authenticate(server, "a", "b") }.error)
        mode = "bad"; val e = assertFailsWith<YggdrasilServerException> { c.authenticate(server, "a", "b") }
        assertEquals(403, e.httpCode); assertTrue(e.message!!.contains("Invalid credentials"))
    }

    @Test fun texturesFromSessionServer() {
        val payload = Base64.getEncoder().encodeToString("""{"textures":{"SKIN":{"url":"https://skin.example/t/abc","metadata":{"model":"slim"}},"CAPE":{"url":"https://skin.example/t/cape"}}}""".toByteArray())
        val http = Fake { url, _ -> if ("sessionserver/session/minecraft/profile/0123" in url) Triple(200, emptyMap(), """{"id":"0123","name":"Steve","properties":[{"name":"textures","value":"$payload"}]}""") else Triple(404, emptyMap(), "") }
        val t = YggdrasilClient(http).textures(AuthServer("https://skin.example/api/", "x"), "0123")!!
        assertEquals("https://skin.example/t/abc", t.skinUrl); assertTrue(t.slim); assertEquals("https://skin.example/t/cape", t.capeUrl)
    }

    @Test fun storeAgentArgsAndSession() {
        val dir = Files.createTempDirectory("ygg")
        val store = AuthServerStore(dir.resolve("auth_servers.json"))
        assertTrue(store.list().isEmpty())
        val a = store.add(AuthServer("https://a.example/api/", "A", metadataJson = meta))
        store.add(AuthServer("https://b.example/", "B"))
        store.add(a.copy(name = "A2"))
        assertEquals(listOf("A2", "B"), store.list().map { it.name })
        assertEquals("A2", store.find("HTTPS://A.EXAMPLE/API/")?.name)
        store.remove("https://b.example/"); assertEquals(1, store.list().size)

        val args = YggdrasilClient.agentArgs(Paths.get("/data/authlib.jar"), a)
        assertEquals("-javaagent:/data/authlib.jar=https://a.example/api/", args[0])
        assertEquals(meta, String(Base64.getDecoder().decode(args[1].substringAfter("prefetched="))))

        val secrets = InMemorySecretStore()
        val repo = AccountRepository(dir.resolve("accounts.json"), secrets)
        val acc = Account("ygg-1", AccountType.CUSTOM, "Steve", "0123abcd-0000-1111-2222-333344445555", authServer = a.apiRoot, authServerName = "A2")
        repo.upsert(acc); repo.storeYggdrasilTokens(acc.id, "SECRET-TOKEN", "client")
        assertFalse(Files.readString(dir.resolve("accounts.json")).contains("SECRET-TOKEN"))
        val session = repo.session(acc, "")
        assertEquals("SECRET-TOKEN", session.accessToken); assertEquals("mojang", session.userType); assertFalse(session.isOffline)
        repo.remove(acc.id); assertNull(secrets.get("ygg-1.yggClient")); assertNull(secrets.get("ygg-1.mc"))
    }
}
