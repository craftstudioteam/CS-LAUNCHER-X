package pro.cslauncher.core

import kotlinx.serialization.json.*
import pro.cslauncher.core.account.InMemorySecretStore
import pro.cslauncher.core.friends.*
import pro.cslauncher.core.net.HttpResponse
import pro.cslauncher.core.net.HttpTransport
import java.nio.file.Files
import java.security.MessageDigest
import java.util.Base64
import kotlin.test.*

/** CS Friends core: wire format shared with CS Launcher Plus, inbox rules, cross-process store, hosting helpers. */
class FriendsCoreTest {
    /** Records requests; answers from [routes] (first key contained in the URL wins). */
    private class FakeHttp(val routes: Map<String, Pair<Int, ByteArray>>) : HttpTransport {
        val calls = mutableListOf<Triple<String, Map<String, String>, String?>>()
        override fun open(url: String, headers: Map<String, String>, method: String, body: ByteArray?): HttpResponse {
            calls += Triple(url, headers, body?.decodeToString())
            val (code, bytes) = routes.entries.firstOrNull { url.contains(it.key) }?.value ?: (404 to ByteArray(0))
            return HttpResponse(code, emptyMap(), bytes.inputStream()) {}
        }
    }
    private fun text(code: Int, s: String) = code to s.toByteArray()

    // ------------------------------------------------------------------ API + parser

    @Test fun rpcCallUsesAnonHeadersAndReadsErrors() {
        val http = FakeHttp(mapOf(
            "cs_account_login" to text(200, """{"token":"abcdefghijklmnopqrstuvwxyz","username":"steve_1","name":"Steve","code":"AB12CD","id":"u1"}"""),
            "cs_get_skins" to text(200, """[{"name":"Alex"}]"""),
            "cs_add_friend" to text(400, """{"code":"P0001","message":"No player has that code","hint":null}"""),
            "cs_respond" to text(500, """oops"""),
        ))
        val api = FriendsApi(http, "test-client-key")
        val r = api.call("cs_account_login", rpcArgs("p_username" to "steve_1", "p_password" to "secret1"))
        val (url, headers, body) = http.calls.single()
        assertEquals("${FriendsApi.BASE}/rest/v1/rpc/cs_account_login", url)
        assertEquals("test-client-key", headers["apikey"]); assertEquals("Bearer test-client-key", headers["Authorization"])
        assertEquals("application/json", headers["Content-Type"])
        assertEquals("steve_1", Json.parseToJsonElement(body!!).jsonObject["p_username"]!!.jsonPrimitive.content)
        val (token, me) = FriendsParser.session(r)!!
        assertEquals("abcdefghijklmnopqrstuvwxyz", token); assertEquals(CsProfile("u1", "steve_1", "Steve", "AB12CD"), me)
        // arrays come back under "value", like CSL2's wrapper
        assertTrue(api.call("cs_get_skins", rpcArgs("p_names" to listOf("Alex")))["value"] is JsonArray)
        assertEquals("No player has that code", assertFailsWith<FriendsApi.ApiException> { api.call("cs_add_friend", rpcArgs("p_code" to "X")) }.message)
        assertEquals(500, assertFailsWith<FriendsApi.ApiException> { api.call("cs_respond", rpcArgs()) }.code)
        assertNull(FriendsParser.session(buildJsonObject { put("token", "short") }))
    }

    @Test fun unconfiguredFriendsDoesNotSendCredentialsOrNetworkRequests() {
        val http = FakeHttp(emptyMap())
        assertFailsWith<FriendsApi.ApiException> { FriendsApi(http).call("cs_sync", rpcArgs()) }
        assertTrue(http.calls.isEmpty())
    }

    @Test fun rpcArgsKeepNullsAndTypes() {
        val a = rpcArgs("p_to" to null, "p_reply_to" to 42L, "p_accept" to true, "p_names" to listOf("a", "b"), "p_text" to "hi")
        assertEquals(JsonNull, a["p_to"]); assertEquals(42L, a["p_reply_to"]!!.jsonPrimitive.long)
        assertTrue(a["p_accept"]!!.jsonPrimitive.boolean); assertEquals(2, a["p_names"]!!.jsonArray.size)
        assertTrue(FriendsApi.validUsername("Steve_01")); assertFalse(FriendsApi.validUsername("st")); assertFalse(FriendsApi.validUsername("bad name"))
        assertTrue(FriendsApi.validPassword("123456")); assertFalse(FriendsApi.validPassword("12345"))
        assertEquals("${FriendsApi.BASE}/functions/v1/cs-skin/ab.png", FriendsApi.textureUrl("ab"))
    }

    private val syncJson = """
        {"me":{"id":"me","username":"steve_1","name":"Steve","code":"AAAA11"},
         "friends":[{"id":"f1","name":"Alex","code":"BBBB22","status":"hosting","address":"abc.e4mc.link","world":"Island","engine":"java","version":"1.21.4"},
                    {"id":"f2","name":"Kai","status":"offline","address":""}],
         "requests":[{"id":"r1","name":"Zed","incoming":true,"at":"2026-11-08T10:00:00.250+00:00"},{"id":"r2","name":"Out","incoming":false}],
         "invites":[{"id":"i1","from":"Alex","from_id":"f1","address":"abc.e4mc.link","world":"Island","engine":"java","version":"1.21.4","at":1700000000000}],
         "messages":[{"id":"7","from":"f1","to":"me","body":"hi","at":"2026-11-08T10:00:01+00:00"},
                     {"id":"8","from":"me","to":"f1","body":"yo","reply_to":7,"reply_from":"Alex","reply_body":"hi"},
                     {"id":"9","from":"f1","to":"me","body":"","image":"https://x/y.jpg"},
                     {"id":"10","from":"f1","to":"me","body":"","kind":"invite","meta":{"address":"abc.e4mc.link","world":"Island","engine":"java","version":"1.21.4"}}],
         "now":"2026-11-08T10:00:05Z"}
    """.trimIndent()

    @Test fun parsesSyncLikeCsl2() {
        val s = FriendsParser.sync(Json.parseToJsonElement(syncJson).jsonObject)
        assertEquals("Steve", s.me!!.displayName)
        val alex = s.friend("f1")!!
        assertTrue(alex.online); assertTrue(alex.hosting); assertEquals("1.21.4", alex.version)
        val kai = s.friend("f2")!!
        assertFalse(kai.online); assertFalse(kai.hosting) // empty address = not hosting
        assertEquals(1, s.incomingRequests)
        assertEquals(1_794_132_000_250L, s.requests[0].at)
        assertEquals("f1", s.invites.single().fromId)
        val reply = s.messages.first { it.id == "8" }
        assertEquals("7", reply.replyTo); assertEquals("Alex", reply.replyFrom)
        assertEquals("https://x/y.jpg", s.messages.first { it.id == "9" }.image)
        val inv = s.messages.first { it.id == "10" }
        assertTrue(inv.isInvite); assertEquals("abc.e4mc.link", inv.inviteAddress)
        assertTrue(inv.inviteLive(inv.at + 60_000)); assertFalse(inv.inviteLive(inv.at + 11 * 60_000))
        assertEquals(1_794_132_005_000L, s.now)
        assertEquals(0, FriendsParser.time(JsonPrimitive("garbage")))
    }

    // ------------------------------------------------------------------ inbox

    @Test fun inboxAddsOnceAndDropsWhatIsNoLongerLive() {
        val now = FriendsParser.sync(Json.parseToJsonElement(syncJson).jsonObject)
        val r1 = FriendsInbox.apply(InboxState(), FriendsSnapshot(), now, "me", knownHosts = setOf("f1"), clock = 5)
        val kinds = r1.added.map { it.kind }
        assertEquals(1, kinds.count { it == FriendNote.Kind.HOSTING })
        assertEquals(1, kinds.count { it == FriendNote.Kind.INVITE })
        assertEquals(1, kinds.count { it == FriendNote.Kind.REQUEST }) // outgoing request ignored
        assertEquals(2, kinds.count { it == FriendNote.Kind.MESSAGE }) // own + chat-invite messages ignored
        assertEquals("sent a photo", r1.added.first { it.key == "msg:9" }.body)
        assertTrue(r1.added.first { it.kind == FriendNote.Kind.INVITE }.joinable)
        assertEquals(5, r1.state.unread); assertEquals(2, r1.state.unreadFrom("f1"))

        // same snapshot again: nothing new
        val r2 = FriendsInbox.apply(r1.state, now, now, "me", setOf("f1"))
        assertTrue(r2.added.isEmpty()); assertFalse(r2.changed)

        // invite expired, request answered, host stopped: transient notes leave, messages stay
        val later = now.copy(invites = emptyList(), requests = emptyList(), friends = now.friends.map { it.copy(address = null) }, messages = emptyList())
        val r3 = FriendsInbox.apply(r2.state, now, later, "me", setOf("f1"))
        assertTrue(r3.changed)
        assertEquals(setOf(FriendNote.Kind.MESSAGE), r3.state.notes.map { it.kind }.toSet())
        // a removed invite does not come back when the server repeats it (seen keys persist)
        assertTrue(FriendsInbox.apply(r3.state, later, now, "me", emptySet()).added.none { it.key == "inv:i1" })

        val read = FriendsInbox.markConversationRead(r3.state, "f1")
        assertEquals(0, read.unread)
        assertEquals(1, FriendsInbox.dismiss(read, "msg:7").notes.size)
    }

    @Test fun historyMergesByIdAndTracksSince() {
        val a = ChatMessage("5", "f1", "me", "a", at = 1); val b = ChatMessage("6", "me", "f1", "b", at = 2); val c = ChatMessage("7", "f2", "me", "c", at = 3)
        val (h1, s1) = FriendsInbox.mergeHistory(emptyList(), listOf(a, b), 0)
        assertEquals(6, s1)
        val (h2, s2) = FriendsInbox.mergeHistory(h1, listOf(b, c), s1, max = 2)
        assertEquals(listOf("6", "7"), h2.map { it.id }); assertEquals(7, s2)
        assertEquals(listOf("6"), FriendsInbox.conversation(h2, "f1").map { it.id })
    }

    // ------------------------------------------------------------------ store

    @Test fun storeIsSharedThroughFiles() {
        val dir = Files.createTempDirectory("friends")
        val secrets = InMemorySecretStore()
        val a = FriendsStore(dir, secrets); val b = FriendsStore(dir, secrets) // "two processes"
        assertFalse(a.signedIn)
        a.storeSession("abcdefghijklmnopqrstuvwxyz", CsProfile("u1", "steve_1", "Steve", "AB12CD"))
        assertTrue(b.signedIn); assertEquals("Steve", b.profile().name)
        assertFalse(Files.readAllBytes(dir.resolve("account.json")).decodeToString().contains("abcdefghijklmnop"), "token must not be in the JSON")

        a.setPinned("f1", true); assertEquals(setOf("f1"), b.pinned()); a.setPinned("f1", false); assertTrue(b.pinned().isEmpty())
        a.rememberHost("f1"); assertEquals(setOf("f1"), b.knownHosts())

        a.setPendingJoin(FriendsStore.PendingJoin("abc.e4mc.link", at = 1_000, version = "1.21.4", hostId = "f1"))
        assertNull(b.pendingJoin(now = 1_000 + FriendsStore.PENDING_JOIN_TTL_MS + 1))
        assertEquals("abc.e4mc.link", b.consumePendingJoin(now = 2_000)!!.address)
        assertNull(a.pendingJoin(now = 2_000))

        a.writePresence(FriendsStore.Presence("hosting", "abc.e4mc.link", "Island", "java", "1.21.4", heartbeat = 10_000))
        assertEquals("abc.e4mc.link", b.presence(now = 20_000)!!.address)
        assertNull(b.presence(now = 10_000 + FriendsStore.PRESENCE_STALE_MS + 1))

        val h = a.updateHostSettings { it.copy(maxPlayers = 9999, access = 7, relay = "  r.example:25565 ") }
        assertEquals(HostSettings.JAVA_MAX_PLAYERS, h.maxPlayers); assertEquals(HostSettings.ACCESS_ANYONE, h.access)
        assertEquals("r.example:25565", b.hostSettings().relayOrNull)

        a.setPinned("f2", true)
        b.signOut()
        assertFalse(a.signedIn); assertEquals(CsProfile(), a.profile())
        assertEquals(setOf("f2"), a.pinned(), "pins are a device preference and survive sign-out")
    }

    // ------------------------------------------------------------------ hosting

    @Test fun hostSettingsRules() {
        val h = HostSettings()
        assertEquals(8, h.javaMaxPlayers); assertEquals(7, h.guestLimit)
        assertEquals(10, h.stepMaxPlayers(1)); assertEquals(6, h.stepMaxPlayers(-1))
        val none = h.copy(maxPlayers = HostSettings.NO_LIMIT)
        assertEquals(0, none.guestLimit); assertEquals(HostSettings.JAVA_MAX_PLAYERS, none.javaMaxPlayers); assertEquals(200, none.stepMaxPlayers(-1))
        assertEquals(1, h.copy(maxPlayers = 2).guestLimit)
        assertNull(h.allowedNames(listOf("Alex"), listOf("Kai")))
        assertEquals(listOf("Alex"), h.copy(access = HostSettings.ACCESS_FRIENDS).allowedNames(listOf("Alex", ""), listOf("Kai")))
        val inv = h.copy(access = HostSettings.ACCESS_INVITED).noteJoined("Bo").noteJoined("Bo")
        assertEquals(listOf("Kai", "Bo"), inv.allowedNames(listOf("Alex"), listOf("Kai")))
        assertEquals(HostSettings.REFUSE_INVITED, inv.refusal()); assertEquals("", h.refusal())
        assertTrue(inv.forget("Bo").knownPlayers.isEmpty())
        assertNull(HostSettings.relayOrNull("host")); assertNull(HostSettings.relayOrNull("host:0")); assertNull(HostSettings.relayOrNull(":25565"))
        assertEquals("[::1]:25565", HostSettings.relayOrNull("[::1]:25565"))
    }

    @Test fun hostLogReadsVanillaAndAgentLines() {
        fun p(s: String) = HostLog.parse(s)
        assertEquals(HostLog.Event.Published(43117), p("[Server thread/INFO]: Started serving on 43117"))
        assertEquals(HostLog.Event.Published(51000), p("[Render thread/INFO]: Local game hosted on port 51000"))
        assertEquals(HostLog.Event.Published(2000), p("[cs-host] published=true port=2000"))
        assertNull(p("[cs-host] published=false port=2000"))
        assertEquals(HostLog.Event.World("My World"), p("[Server thread/INFO]: Preparing level \"My World\""))
        assertEquals(HostLog.Event.Stopped, p("[Server thread/INFO]: Stopping server"))
        assertEquals(HostLog.Event.Stopped, p("[cs-host] Stopping server publish"))
        assertNull(p("[Render thread/INFO]: Loaded 7 recipes"))
        assertNull(p("Started serving on 99999"))
    }

    @Test fun joinArgsPickQuickPlayOrServerPort() {
        assertEquals(listOf("--quickPlayMultiplayer", "abc.e4mc.link"), JoinArgs.gameArgs(" abc.e4mc.link ", "1.21.4"))
        assertEquals(listOf("--quickPlayMultiplayer", "x:1"), JoinArgs.gameArgs("x:1", "26.3"))
        assertEquals(listOf("--server", "abc.e4mc.link", "--port", "25565"), JoinArgs.gameArgs("abc.e4mc.link", "1.19.4"))
        assertEquals(listOf("--server", "10.0.0.2", "--port", "4000"), JoinArgs.gameArgs("10.0.0.2:4000", "1.16.5"))
        assertTrue(JoinArgs.supportsQuickPlay("23w14a")); assertFalse(JoinArgs.supportsQuickPlay("23w13a"))
        assertTrue(JoinArgs.supportsQuickPlay("fabric-loader-0.16.9-1.21.4")); assertFalse(JoinArgs.supportsQuickPlay("1.18.2-forge-40.2.0"))
    }

    // ------------------------------------------------------------------ cross version

    private fun sha1(b: ByteArray) = MessageDigest.getInstance("SHA-1").digest(b).joinToString("") { "%02x".format(it) }
    private fun modrinth(slug: String, jar: ByteArray, name: String) = "project/$slug/version" to text(200,
        """[{"version_type":"beta","files":[{"primary":true,"filename":"beta.jar","url":"https://cdn/beta","hashes":{"sha1":"0"}}]},
            {"version_type":"release","files":[{"primary":true,"filename":"$name","url":"https://cdn/$slug.jar","hashes":{"sha1":"${sha1(jar)}"}}]}]""")

    @Test fun crossVersionInstallsTheRightTranslator() {
        assertTrue(CrossVersion.compare("1.21.4", "1.21") > 0); assertTrue(CrossVersion.compare("1.20.1", "26.3") < 0)
        assertEquals(0, CrossVersion.compare("1.21", "1.21.0")); assertEquals(769, CrossVersion.protocolNumber("1.21.4"))

        val vfp = "vfp".toByteArray(); val vf = "vf".toByteArray(); val vb = "vb".toByteArray()
        val http = FakeHttp(mapOf(
            modrinth("viafabricplus", vfp, "ViaFabricPlus-4.0.jar"), modrinth("viafabric", vf, "viafabric-0.4.jar"), modrinth("viabackwards", vb, "ViaBackwards-5.jar"),
            "cdn/viafabricplus.jar" to (200 to vfp), "cdn/viafabric.jar" to (200 to vf), "cdn/viabackwards.jar" to (200 to vb),
        ))
        val cv = CrossVersion(http)
        val game = Files.createTempDirectory("game"); val mods = game.resolve("mods")

        // same version: nothing to do
        assertEquals(CrossVersion.Outcome(false, null), cv.prepare(game, "1.21.4", "fabric", "1.21.4"))
        assertTrue(http.calls.isEmpty())

        // Fabric joining an older host → ViaFabricPlus aimed at the host version
        val older = cv.prepare(game, "1.21.4", "fabric", "1.20.1")
        assertTrue(older.changed, older.message)
        assertContentEquals(vfp, Files.readAllBytes(mods.resolve("ViaFabricPlus-4.0.jar")))
        val settings = Json.parseToJsonElement(Files.readString(game.resolve("config/viafabricplus/settings.json"))).jsonObject
        assertEquals("1.20.1", settings["selected-protocol-version"]!!.jsonPrimitive.content)
        assertTrue(http.calls.any { it.first.contains("loaders=%5B%22fabric%22%5D") && it.first.contains("game_versions=%5B%221.21.4%22%5D") })

        // Fabric joining a newer host → ViaFabric + ViaBackwards; ViaFabricPlus parked, not deleted
        val newer = cv.prepare(game, "1.21.4", "fabric", "26.3")
        assertTrue(newer.changed, newer.message)
        assertTrue(Files.exists(mods.resolve("viafabric-0.4.jar"))); assertTrue(Files.exists(mods.resolve("ViaBackwards-5.jar")))
        assertFalse(Files.exists(mods.resolve("ViaFabricPlus-4.0.jar")))
        assertTrue(Files.exists(mods.resolve(CrossVersion.PARKED).resolve("ViaFabricPlus-4.0.jar")))

        // back to an older host: the parked jar returns without a download
        val before = http.calls.size
        assertTrue(cv.prepare(game, "1.21.4", "fabric", "1.20.1").changed)
        assertEquals(before, http.calls.size)

        assertEquals(CrossVersion.forgeNewer("26.3"), cv.prepare(game, "1.20.1", "forge", "26.3").message)
        assertEquals(CrossVersion.vanilla("1.20.1"), cv.prepare(game, "1.21.4", "vanilla", "1.20.1").message)
    }

    @Test fun crossVersionRejectsABadDownload() {
        val http = FakeHttp(mapOf(modrinth("viafabricplus", "good".toByteArray(), "ViaFabricPlus.jar"), "cdn/viafabricplus.jar" to (200 to "evil".toByteArray())))
        val game = Files.createTempDirectory("game")
        val out = CrossVersion(http).prepare(game, "1.21.4", "fabric", "1.20.1")
        assertFalse(out.changed); assertEquals(CrossVersion.failed("1.20.1"), out.message)
        assertFalse(Files.list(game.resolve("mods")).use { s -> s.anyMatch { it.fileName.toString().endsWith(".jar") || it.fileName.toString().endsWith(".part") } })
    }

    // ------------------------------------------------------------------ remote skins

    @Test fun remoteSkinsParseAndCacheMisses() {
        val png = byteArrayOf(1, 2, 3)
        val b64 = Base64.getEncoder().encodeToString(png)
        var t = 0L
        val http = FakeHttp(mapOf(
            "cs_skin_by_name" to text(200, """{"name":"Alex","model":"slim","skin":"$b64","cape":null,"skin_hash":"h1","cape_hash":null}"""),
            "cs_skin_by_uuid" to text(200, """{}"""),
            "cs_get_skins" to text(200, """[{"name":"Alex","skin":"$b64"},{"name":"Kai","skin":null}]"""),
            "cs_set_skin3" to text(200, "null"),
        ))
        val rs = RemoteSkins(FriendsApi(http, "test-client-key")) { t }
        val alex = rs.byName("Alex")!!
        assertTrue(alex.slim); assertContentEquals(png, alex.skin); assertEquals("h1", alex.skinHash); assertNull(alex.cape)
        rs.byName("alex"); assertEquals(1, http.calls.size, "hits are cached")
        val id = "0123456789abcdef0123456789abcdef"
        assertNull(rs.byUuid(id)); assertNull(rs.byUuid(id)); assertEquals(2, http.calls.size, "misses are cached")
        t += RemoteSkins.NEGATIVE_TTL_MS + 1; assertNull(rs.byUuid(id)); assertEquals(3, http.calls.size)
        assertNull(rs.byUuid("not-a-uuid")); assertEquals(3, http.calls.size)
        assertEquals(setOf("alex"), rs.skinsOf(listOf("Alex", "Kai")).keys)

        val (sh, ch) = rs.publish("abcdefghijklmnopqrstuvwxyz", "Steve", "0123-4567-89AB-CDEF-0123456789abcdef", png, false, null)
        assertNotNull(sh); assertNull(ch)
        val args = Json.parseToJsonElement(http.calls.last().third!!).jsonObject
        assertEquals("classic", args["p_model"]!!.jsonPrimitive.content); assertEquals(JsonNull, args["p_cape"])
        assertEquals("0123456789abcdef0123456789abcdef", args["p_uuid"]!!.jsonPrimitive.content)
        assertEquals(b64, args["p_skin"]!!.jsonPrimitive.content)
    }
}
