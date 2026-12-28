package io.github.jack4b.leelboxpilot.adb

import java.io.IOException

open class AdbException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** Odpowiedź niezgodna z protokołem. */
class AdbProtocolException(message: String) : AdbException(message)

/** Połączenie zostało zerwane. */
class AdbClosedException(message: String, cause: Throwable? = null) : AdbException(message, cause)

/** Przystawka nie zaakceptowała klucza tego telefonu. */
class AdbAuthException(val reason: Reason) : AdbException("Brak autoryzacji ADB: $reason") {
    enum class Reason { NOT_APPROVED, NOT_PAIRED }
}

/** Parowanie się nie udało; najczęściej kod jest błędny. */
class AdbPairingException(message: String, cause: Throwable? = null) : AdbException(message, cause)

/** Przystawka odrzuciła usługę (np. nieznaną). */
class AdbServiceException(val service: String) : AdbException("Usługa odrzucona: $service")

/** Błąd zgłoszony przez usługę sync. */
class AdbSyncException(message: String) : AdbException(message)

/** Adres nie należy do sieci lokalnej, więc połączenie jest zablokowane. */
class PublicAddressException(val host: String) : AdbException("Adres spoza sieci lokalnej: $host")
