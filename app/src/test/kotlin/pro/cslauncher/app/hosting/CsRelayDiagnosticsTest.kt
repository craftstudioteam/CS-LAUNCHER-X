package pro.cslauncher.app.hosting

import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.cert.CertificateException
import javax.net.ssl.SSLHandshakeException

class CsRelayDiagnosticsTest {
    @Test fun reportsObservedFailuresWithoutGuessing() {
        assertTrue(CsRelaySecure.connectionError(UnknownHostException(), "connection").contains("DNS"))
        assertTrue(CsRelaySecure.connectionError(SocketTimeoutException(), "TLS handshake").contains("timed out"))
        assertTrue(CsRelaySecure.connectionError(SSLHandshakeException("EOF"), "TLS handshake").contains("may need"))
        val pin = SSLHandshakeException("failure").apply { initCause(CertificateException("bad pin")) }
        assertTrue(CsRelaySecure.connectionError(pin, "TLS handshake").contains("certificate verification failed"))
    }
}
