package com.fahadali.onemusic.engine.cast

import java.io.BufferedInputStream
import java.io.DataInputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** An open line to a TV or speaker. [incoming] ends when the line does, whoever ended it. */
class CastLine private constructor(private val socket: SSLSocket) {

    // Its own, so that the last word still goes out when whoever used it is gone.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val heard = Channel<CastMessage>(Channel.UNLIMITED)
    private val said = Channel<CastMessage>(Channel.UNLIMITED)

    val incoming: ReceiveChannel<CastMessage> get() = heard

    /** This phone's address on the network the TV is on: where the TV can fetch songs from. */
    val here: InetAddress get() = socket.localAddress
    val there: InetAddress get() = socket.inetAddress

    init {
        scope.launch {
            try {
                val input = DataInputStream(BufferedInputStream(socket.inputStream))
                while (true) heard.trySend(CastWire.read(input) ?: break)
            } catch (_: Exception) {
                // Broken off, or nonsense: over either way.
            } finally {
                close()
            }
        }
        scope.launch {
            try {
                for (message in said) CastWire.write(socket.outputStream, message)
            } catch (_: Exception) {
                // The reader's end says so.
            } finally {
                close()
            }
        }
    }

    fun send(message: CastMessage) {
        said.trySend(message)
    }

    /** What was sent before still goes out. */
    fun finish() {
        said.close()
    }

    fun close() {
        heard.close()
        said.close()
        runCatching { socket.close() }
    }

    /**
     * A TV shows a certificate it signed itself and changes every other day, so there is no name or issuer to go by: the line is private,
     * but whoever answers at that address is taken at their word. What they are told is what plays and where to fetch it on this network.
     * The certificate has to be a sound one all the same: in date, and signed by the key in it.
     */
    private object SelfSigned : X509TrustManager {
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        override fun checkClientTrusted(chain: Array<out X509Certificate>, authType: String) = throw CertificateException("this side is never a server")
        override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String) {
            val own = chain.firstOrNull() ?: throw CertificateException("no certificate")
            // A TV without the right time (just switched on) makes one for another day; a week either way is let pass.
            val now = System.currentTimeMillis()
            if (now < own.notBefore.time - SLACK_MS || now > own.notAfter.time + SLACK_MS) throw CertificateException("out of date")
            if (own.issuerX500Principal == own.subjectX500Principal) {
                runCatching { own.verify(own.publicKey) }.onFailure { throw CertificateException("not signed by its own key", it) }
            }
        }

        private val SLACK_MS = TimeUnit.DAYS.toMillis(7)
    }

    companion object {
        /** A line to [host]; null when nobody answers there within [timeoutMs]. */
        suspend fun open(host: InetAddress, port: Int, timeoutMs: Int = 5_000): CastLine? = withContext(Dispatchers.IO) {
            val socket = SSLContext.getInstance("TLS").apply { init(null, arrayOf(SelfSigned), SecureRandom()) }.socketFactory.createSocket() as SSLSocket
            try {
                socket.connect(InetSocketAddress(host, port), timeoutMs)
                socket.soTimeout = timeoutMs
                socket.startHandshake()
                socket.soTimeout = 0
                socket.tcpNoDelay = true
                CastLine(socket)
            } catch (_: Exception) {
                runCatching { socket.close() }
                null
            }
        }
    }
}
