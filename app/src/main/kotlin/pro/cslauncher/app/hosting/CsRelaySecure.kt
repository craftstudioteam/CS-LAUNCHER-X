package pro.cslauncher.app.hosting

import com.craftstudio.cslauncher.e4mc.CsRelayNative
import org.json.JSONObject
import java.io.Closeable
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager
import kotlin.concurrent.thread

/** Account tokens travel only over TLS authenticated by the relay's pinned certificate. */
internal object CsRelaySecure {
    private val pin = "96329f438e11d3a1af674378f6ccf1133d944f9e5aa3c5c814c83b188bad89c5"
        .chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private val ssl by lazy {
        val trust = object : X509TrustManager {
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = throw java.security.cert.CertificateException("Not a server")
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                val leaf = chain?.firstOrNull() ?: throw java.security.cert.CertificateException("Missing relay certificate")
                leaf.checkValidity()
                if (!MessageDigest.isEqual(pin, MessageDigest.getInstance("SHA-256").digest(leaf.encoded)))
                    throw java.security.cert.CertificateException("Relay identity mismatch")
            }
        }
        SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), SecureRandom()) }
    }
    /** Describe only the observed failure, never downgrade to plaintext or expose credentials. */
    internal fun connectionError(error: Exception, stage: String): String {
        val causes = generateSequence<Throwable>(error) { it.cause }.take(12).toList()
        return when {
            causes.any { it is java.security.cert.CertificateException || it is javax.net.ssl.SSLPeerUnverifiedException } ->
                "CS Relay certificate verification failed. Check the device date and contact the relay operator; do not bypass security."
            causes.any { it is java.net.UnknownHostException } ->
                "CS Relay DNS lookup failed. Check your internet connection and DNS settings."
            causes.any { it is java.net.SocketTimeoutException } ->
                "CS Relay $stage timed out. Check your network or ask the relay operator to check the server."
            causes.any { it is java.net.ConnectException } ->
                "CS Relay connection was refused or unreachable. Check your network and whether the relay is running."
            stage == "TLS handshake" ->
                "CS Relay closed or failed the secure handshake. The relay may need an update or restart; ask the operator to check TLS configuration."
            else -> "CS Relay $stage failed. Check your network and relay server logs."
        }
    }

    private fun connect(): SSLSocket {
        val plain = Socket()
        var stage = "connection"
        try {
            plain.connect(InetSocketAddress(CsRelayNative.DEFAULT_HOST, CsRelayNative.DEFAULT_PORT), 9000)
            stage = "TLS handshake"
            val socket = ssl.socketFactory.createSocket(plain, CsRelayNative.DEFAULT_HOST, CsRelayNative.DEFAULT_PORT, true) as SSLSocket
            socket.soTimeout = 15000
            socket.sslParameters = socket.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
            socket.startHandshake()
            return socket
        } catch (e: Exception) {
            runCatching { plain.close() }
            throw java.io.IOException(connectionError(e, stage), e)
        }
    }
    private fun line(socket: Socket, limit: Int = 4096): String {
        val out = java.io.ByteArrayOutputStream()
        while (out.size() <= limit) {
            val c = socket.getInputStream().read()
            if (c < 0) throw java.io.EOFException("Relay closed before responding. Ask the relay operator to check server logs.")
            if (c == 10) return out.toString("UTF-8").trimEnd('\r')
            out.write(c)
        }
        throw java.io.IOException("Relay response too long")
    }
    private fun request(socket: SSLSocket, token: String, action: String, name: String = ""): JSONObject {
        val data = JSONObject().put("token", token).put("action", action).put("name", name).toString() + "\n"
        socket.outputStream.write(data.toByteArray(Charsets.UTF_8)); socket.outputStream.flush()
        val response = JSONObject(line(socket))
        if (!response.optBoolean("ok")) throw java.io.IOException(response.optString("error", "Account verification failed"))
        return response
    }
    /** Call from a background thread. Empty result means the account has no lock. */
    fun manage(token: String, action: String, name: String = ""): String = connect().use {
        request(it, token, action, name).optString("name", "")
    }

    /** Bridges the native C client through TLS. A random one-use nonce protects the loopback port. */
    class Bridge(private val token: String, private val label: String) : Closeable {
        private val listener = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        private val nonce = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it.toInt() and 255) }
        val port get() = listener.localPort
        val nativeName get() = "$nonce:$label"
        @Volatile private var local: Socket? = null
        @Volatile private var remote: SSLSocket? = null
        @Volatile private var closed = false
        init {
            listener.soTimeout = 12000
            thread(name = "cs-relay-secure-bridge", isDaemon = true) {
                try {
                    val a = listener.accept(); local = a
                    if (closed) return@thread
                    a.soTimeout = 12000
                    val requestLine = line(a, 128)
                    if (requestLine != "HOST $nativeName") throw java.io.IOException("Invalid local connection")
                    val b = connect(); remote = b
                    if (closed) return@thread
                    request(b, token, "host")
                    b.outputStream.write("HOST $label\n".toByteArray(Charsets.UTF_8)); b.outputStream.flush()
                    a.soTimeout = 0; b.soTimeout = 0
                    thread(name = "cs-relay-secure-read", isDaemon = true) {
                        try { b.inputStream.copyTo(a.outputStream) } catch (_: Exception) {} finally { close() }
                    }
                    a.inputStream.copyTo(b.outputStream)
                } catch (e: Exception) {
                    // Preserve a useful error for the native handshake, without exposing tokens.
                    runCatching {
                        val msg = (e.message ?: "secure relay unavailable").replace('\n', ' ').replace('\r', ' ').take(160)
                        local?.outputStream?.write("ERR secure relay: $msg\n".toByteArray(Charsets.UTF_8))
                        local?.outputStream?.flush()
                    }
                } finally { close() }
            }
        }
        override fun close() {
            closed = true
            runCatching { listener.close() }; runCatching { local?.close() }; runCatching { remote?.close() }
        }
    }
}
