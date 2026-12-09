package pro.cslauncher.core

import pro.cslauncher.core.shortcuts.ShortcutId
import pro.cslauncher.core.shortcuts.ShortcutLinks
import pro.cslauncher.core.shortcuts.ShortcutRequest
import kotlin.test.*

/**
 * The link grammar is the one part of this system that other people's apps write by hand, so it is tested from both
 * directions: everything the launcher can name must round-trip through a link, and everything hostile or malformed
 * must be refused rather than repaired.
 */
class ShortcutLinksTest {
    @Test fun `every action builds a link that parses back to itself`() {
        for (id in ShortcutId.ALL) {
            val req = ShortcutRequest(id, profileId = if (id == ShortcutId.PLAY_PROFILE) "0f3a1e42-9c1b-4a5c-9a33-1f0b0d0a1122" else null, source = "test")
            val link = ShortcutLinks.uri(req)
            val back = ShortcutLinks.parse(link)
            assertNotNull(back, "refused its own link: $link")
            assertEquals(id, back.id)
            assertEquals(req.profileId, back.profileId)
            assertEquals("app", back.source, "the source is stamped by the entry point, never read from the link")
        }
    }

    @Test fun `profile id survives both the path and the query form`() {
        val id = "abc_123.def-42"
        assertEquals(id, ShortcutLinks.parse("cslauncher://play_profile/$id")?.profileId)
        assertEquals(id, ShortcutLinks.parse("cslauncher://play/$id")?.profileId)
        assertEquals(id, ShortcutLinks.parse("cslauncher://quick_play?profile=$id")?.profileId)
        assertEquals(id, ShortcutLinks.parse(ShortcutLinks.uri(ShortcutRequest(ShortcutId.QUICK_PLAY, id)))?.profileId)
    }

    @Test fun `https form is the same request and other hosts are refused`() {
        val req = ShortcutRequest(ShortcutId.TOGGLE_RECORD, source = "link")
        val web = ShortcutLinks.webUri(req)
        assertTrue(web.startsWith("https://cslauncher.pro/"), web)
        assertEquals(ShortcutId.TOGGLE_RECORD, ShortcutLinks.parse(web)?.id)
        assertNull(ShortcutLinks.parse("https://evil.example.com/quick_play"))
        assertNull(ShortcutLinks.parse("https://cslauncher.pro.evil.example/x"))
        assertNull(ShortcutLinks.parse("CSLauncher://quick_play"))      // the scheme is checked exactly
        assertEquals(ShortcutId.QUICK_PLAY, ShortcutLinks.parse("cslauncher://QUICK_PLAY")?.id)   // action names are not
        assertNull(ShortcutLinks.parse("minecraft://launch"))
        assertNull(ShortcutLinks.parse(""))
        assertNull(ShortcutLinks.parse(null))
    }

    @Test fun `handy aliases map onto real actions and unknown ones are refused`() {
        assertEquals(ShortcutId.QUICK_PLAY, ShortcutLinks.parse("cslauncher://play")?.id)
        assertEquals(ShortcutId.OPEN_WORLDS, ShortcutLinks.parse("cslauncher://worlds")?.id)
        assertEquals(ShortcutId.OPEN_MOD_BROWSER, ShortcutLinks.parse("cslauncher://mods")?.id)
        assertEquals(ShortcutId.OPEN_SETTINGS, ShortcutLinks.parse("cslauncher://settings")?.id)
        assertEquals(ShortcutId.OPEN_SKINS, ShortcutLinks.parse("cslauncher://skins")?.id)
        assertEquals(ShortcutId.OPEN_FRIENDS, ShortcutLinks.parse("cslauncher://friends")?.id)
        assertEquals(ShortcutId.JOIN_WORLD, ShortcutLinks.parse("cslauncher://join?code=play.example.net:25565")?.id)
        assertEquals("play.example.net:25565", ShortcutLinks.parse("cslauncher://join?code=play.example.net:25565")?.code)
        assertEquals(ShortcutId.TOGGLE_RECORD, ShortcutLinks.parse("cslauncher://record")?.id)
        assertEquals(ShortcutId.TOGGLE_BOOST, ShortcutLinks.parse("cslauncher://boost")?.id)
        assertEquals(ShortcutId.OPEN_CONTROLS, ShortcutLinks.parse("cslauncher://open/controls")?.id)
        assertNull(ShortcutLinks.parse("cslauncher://open/nope"))
        assertNull(ShortcutLinks.parse("cslauncher://delete_everything"))
    }

    @Test fun `untrusted arguments are dropped not sanitised`() {
        // Path traversal / shell metacharacters / oversized values must never reach a file path or a command.
        assertNull(ShortcutLinks.parse("cslauncher://import/world?file=../../etc/passwd")?.file)
        assertNull(ShortcutLinks.parse("cslauncher://import/world?file=/data/data/pro.cslauncher.app/x")?.file)
        assertEquals("content://a/b", ShortcutLinks.parse("cslauncher://import/world?file=content://a/b")?.file)
        assertNull(ShortcutLinks.parse("cslauncher://install/mrpack?url=http://insecure/x.mrpack")?.url)
        assertEquals("https://cdn.modrinth.com/x.mrpack", ShortcutLinks.parse("cslauncher://install/mrpack?url=https://cdn.modrinth.com/x.mrpack")?.url)
        assertNull(ShortcutLinks.parse("cslauncher://install/mod?slug=../etc")?.slug)
        assertEquals("fabric-api", ShortcutLinks.parse("cslauncher://install/mod?slug=fabric-api")?.slug)
        assertNull(ShortcutLinks.parse("cslauncher://join?code=" + "A".repeat(500))?.code)
        assertNull(ShortcutLinks.parse("cslauncher://quick_play?profile=" + "x".repeat(200))?.profileId)
        assertNull(ShortcutLinks.parse("cslauncher://quick_play?profile=../../x")?.profileId)
    }

    @Test fun `a fragment or extra slashes cannot smuggle a second action`() {
        val r = ShortcutLinks.parse("cslauncher://stop_game#../../x")
        assertEquals(ShortcutId.STOP_GAME, r?.id)
        assertNull(r?.profileId)
        assertEquals(ShortcutId.OPEN_WORLDS, ShortcutLinks.parse("cslauncher://open/worlds/")?.id)
        assertEquals(ShortcutId.QUICK_PLAY, ShortcutLinks.parse("cslauncher:///quick_play?profile=nope!")?.id)
        assertNull(ShortcutLinks.parse("cslauncher:///quick_play?profile=nope!")?.profileId)
    }

    @Test fun `a desired state survives the link and a junk value is ignored`() {
        val on = ShortcutRequest(ShortcutId.TOGGLE_RECORD, on = true, source = "tile")
        val off = ShortcutRequest(ShortcutId.TOGGLE_RECORD, on = false, source = "tile")
        assertEquals(true, ShortcutLinks.parse(ShortcutLinks.uri(on))?.on)
        assertEquals(false, ShortcutLinks.parse(ShortcutLinks.uri(off))?.on)
        assertEquals(null, ShortcutLinks.parse("cslauncher://toggle_record?on=maybe")?.on)
        assertEquals(null, ShortcutRequest(ShortcutId.TOGGLE_RECORD, source = "tile").on)
        assertTrue(on.describe().contains(" on"))
        assertFalse(off.describe().contains(" on"))
    }

    @Test fun `every friendly page name reaches a real action`() {
        // An alias that points at a name the catalog does not have is a silently dead link, so all of them are
        // checked by going through the parser, the only place a link is read.
        for (page in listOf("worlds", "mods", "mod-browser", "installed", "settings", "shortcuts", "skins", "screenshots",
                            "gallery", "clips", "downloads", "logs", "log", "accounts", "account", "friends", "controls",
                            "about", "menu", "fps", "perf", "performance"))
            assertNotNull(ShortcutId.ALL.find { it.api == ShortcutLinks.parse("cslauncher://open/$page")?.id?.api }, "$page")
        for (bare in listOf("play", "worlds", "mods", "settings", "skins", "friends", "join", "record", "boost", "mouse", "new", "fix"))
            assertNotNull(ShortcutLinks.parse("cslauncher://$bare"), bare)
        assertNull(ShortcutLinks.parse("cslauncher://open/not-a-page"))
        assertNull(ShortcutLinks.parse("cslauncher://open/../../etc/passwd"))
    }
}
