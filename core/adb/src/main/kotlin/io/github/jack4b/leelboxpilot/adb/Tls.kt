package io.github.jack4b.leelboxpilot.adb

import java.io.Closeable
import java.net.Socket
import java.security.Principal
import java.security.PrivateKey
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509TrustManager

/**
 * TLS 1.3 na istniejącym gnieździe.
 *
 * @param contextFactory skąd wziąć [SSLContext]; na Androidzie systemowy, w testach Conscrypt
 * @param exporter eksport klucza sesji (RFC 8446 §7.5), którego JSSE nie ma we wspólnym API
 */
class AdbTls(
    private val contextFactory: () -> SSLContext,
    private val exporter: (socket: SSLSocket, label: String, length: Int) -> ByteArray,
) {
    internal inner class Session(val socket: SSLSocket) : Closeable by socket {
        /** Etykieta zawiera końcowy bajt zerowy, bo adb liczy ją przez `sizeof`. */
        fun exportKey(): ByteArray = exporter(socket, "adb-label\u0000", 64)
    }

    internal fun upgrade(socket: Socket, key: AdbKey, asServer: Boolean = false): Session {
        val context = contextFactory()
        context.init(arrayOf(SingleKeyManager(key)), arrayOf(AcceptAnyPeer), null)
        val tls = context.socketFactory
            .createSocket(socket, socket.inetAddress.hostAddress, socket.port, true) as SSLSocket
        tls.useClientMode = !asServer
        if (asServer) tls.needClientAuth = true
        tls.enabledProtocols = arrayOf("TLSv1.3")
        tls.startHandshake()
        return Session(tls)
    }
}

/** Zawsze przedstawia nasz certyfikat, bez względu na listę wystawców wysłaną przez adbd. */
private class SingleKeyManager(private val key: AdbKey) : X509ExtendedKeyManager() {
    override fun chooseClientAlias(types: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?) = ALIAS
    override fun chooseServerAlias(type: String?, issuers: Array<out Principal>?, socket: Socket?) = ALIAS
    override fun getClientAliases(type: String?, issuers: Array<out Principal>?) = arrayOf(ALIAS)
    override fun getServerAliases(type: String?, issuers: Array<out Principal>?) = arrayOf(ALIAS)
    override fun getCertificateChain(alias: String?): Array<X509Certificate> = arrayOf(key.certificate)
    override fun getPrivateKey(alias: String?): PrivateKey = key.privateKey

    private companion object {
        const val ALIAS = "adb"
    }
}

/**
 * adbd generuje nowy, losowy certyfikat przy każdym starcie, więc nie ma czego sprawdzać.
 * Przy parowaniu tożsamość obu stron potwierdza SPAKE2, związany z tą sesją TLS przez eksport klucza.
 * Potem przystawka uwierzytelnia telefon jego certyfikatem.
 */
@Suppress("CustomX509TrustManager", "TrustAllX509TrustManager")
private object AcceptAnyPeer : X509TrustManager {
    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}
