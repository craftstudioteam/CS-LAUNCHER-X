package pro.cslauncher.core

import kotlin.test.*
import pro.cslauncher.core.account.AuthException
import pro.cslauncher.core.account.MicrosoftAuthenticator
import pro.cslauncher.core.account.MsaRedirect
import pro.cslauncher.core.net.HttpResponse
import pro.cslauncher.core.net.HttpTransport
import java.io.ByteArrayInputStream

class MicrosoftAuthenticatorTest {
    private class Recorder(private val replies: ArrayDeque<Pair<Int, String>>) : HttpTransport {
        val requests = mutableListOf<Pair<String, String>>()
        override fun open(url: String, headers: Map<String, String>, method: String, body: ByteArray?): HttpResponse {
            requests += url to (body?.decodeToString() ?: "")
            val (code, text) = replies.removeFirst()
            return HttpResponse(code, emptyMap(), ByteArrayInputStream(text.toByteArray())) {}
        }
    }

    @Test fun authorizeUrlUsesPublicLauncherClientAndDesktopRedirect() {
        val u = MicrosoftAuthenticator.authorizeUrl()
        assertTrue(u.startsWith("https://login.live.com/oauth20_authorize.srf?"))
        assertTrue("client_id=00000000402b5328" in u)
        assertTrue("redirect_uri=https%3A%2F%2Flogin.live.com%2Foauth20_desktop.srf" in u)
        assertTrue("scope=service%3A%3Auser.auth.xboxlive.com%3A%3AMBI_SSL" in u)
    }

    @Test fun redirectParsing() {
        assertNull(MicrosoftAuthenticator.parseRedirect("https://login.live.com/oauth20_authorize.srf?code=x"))
        assertEquals(MsaRedirect.Code("M.C1_BAY.2.U.abc-def"), MicrosoftAuthenticator.parseRedirect("https://login.live.com/oauth20_desktop.srf?code=M.C1_BAY.2.U.abc-def&lc=1033"))
        assertEquals(MsaRedirect.Cancelled, MicrosoftAuthenticator.parseRedirect("https://login.live.com/oauth20_desktop.srf?error=access_denied&error_description=The+user+has+denied+access"))
        val f = MicrosoftAuthenticator.parseRedirect("https://login.live.com/oauth20_desktop.srf?error=server_error&error_description=Something+broke")
        assertEquals(MsaRedirect.Failed("Something broke"), f)
        assertEquals(MsaRedirect.Code("abc"), MicrosoftAuthenticator.parseRedirect("ms-xal-00000000402b5328://auth?code=abc"))
    }

    @Test fun codeExchangeAndRefreshPostTheLiveTokenForm() {
        val http = Recorder(ArrayDeque(listOf(
            200 to """{"access_token":"AT1","refresh_token":"RT1","expires_in":86400}""",
            200 to """{"access_token":"AT2"}""",
            400 to """{"error":"invalid_grant","error_description":"expired"}""",
        )))
        val auth = MicrosoftAuthenticator(http)
        val t = auth.exchangeCode("CODE-1")
        assertEquals("AT1", t.accessToken); assertEquals("RT1", t.refreshToken)
        val (url, form) = http.requests[0]
        assertEquals("https://login.live.com/oauth20_token.srf", url)
        assertTrue("grant_type=authorization_code" in form && "code=CODE-1" in form && "client_id=00000000402b5328" in form)
        // refresh keeps the old refresh token when Microsoft does not rotate it
        assertEquals("RT1", auth.refresh("RT1").refreshToken)
        assertTrue("grant_type=refresh_token" in http.requests[1].second)
        val e = assertFailsWith<AuthException> { auth.refresh("RT1") }
        assertTrue(e.message!!.contains("expired"))
    }
}
