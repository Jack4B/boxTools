package io.github.jack4b.leelboxpilot.adb

import org.conscrypt.Conscrypt
import javax.net.ssl.SSLContext

/** JDK nie eksportuje klucza sesji TLS, więc testy używają Conscrypt, czyli tego samego kodu co Android. */
val testTls = AdbTls(
    contextFactory = { SSLContext.getInstance("TLSv1.3", Conscrypt.newProvider()) },
    exporter = { socket, label, length -> Conscrypt.exportKeyingMaterial(socket, label, null, length) },
)

val testKey: AdbKey by lazy { AdbKey.generate() }
