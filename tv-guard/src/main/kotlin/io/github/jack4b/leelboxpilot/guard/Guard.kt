package io.github.jack4b.leelboxpilot.guard

import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import io.github.jack4b.leelboxpilot.adb.AdbAuthException
import io.github.jack4b.leelboxpilot.adb.AdbConnection
import io.github.jack4b.leelboxpilot.adb.AdbKey
import io.github.jack4b.leelboxpilot.adb.AdbTls
import io.github.jack4b.leelboxpilot.adb.shell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * Pilnuje, żeby wybrane pakiety były wyłączone. Zwykła aplikacja nie może wyłączyć innej, więc strażnik prosi o to
 * adbd tego samego urządzenia, tak jak robi to telefon.
 *
 * Listę trzyma w ustawieniach globalnych systemu: zmieni ją tylko ADB albo system, a nie inna aplikacja.
 */
object Guard {
    enum class Result { IDLE, OK, NO_ADB, NOT_ALLOWED, NOT_REMEMBERED, FAILED }

    private const val LIST = "kanapilot_guard"
    private const val SEEN = "kanapilot_guard_seen"
    private const val DAY_MS = 24 * 3_600_000L
    private val PACKAGE = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")
    private val single = Mutex()

    fun packages(context: Context): List<String> =
        Settings.Global.getString(context.contentResolver, LIST).orEmpty().split(',').filter(PACKAGE::matches)

    private fun returned(context: Context) = packages(context).filter {
        try {
            context.packageManager.getApplicationInfo(it, 0).enabled
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    }

    /**
     * @param force łączy się z adbd także wtedy, gdy nie ma czego wyłączać
     * @param port inny tylko w testach
     * @param ask może wywołać na TV pytanie o zgodę mimo wcześniejszej odmowy
     */
    suspend fun check(context: Context, force: Boolean, ask: Boolean, port: Int = AdbConnection.DEFAULT_PORT): Result = withContext(Dispatchers.IO) {
        single.withLock {
            if (packages(context).isEmpty()) return@withLock Result.IDLE
            val state = context.getSharedPreferences("state", Context.MODE_PRIVATE)
            // Android zapomina o zgodzie nieużywanej przez tydzień, dlatego łączymy się co najmniej raz dziennie.
            val isStale = System.currentTimeMillis() - state.getLong("connected", 0) !in 0..DAY_MS
            if (!force && !isStale && returned(context).isEmpty()) return@withLock Result.OK
            // Po odmowie nie pytamy w tle, bo okno zasłaniałoby TV co kwadrans.
            if (!ask && state.getBoolean("denied", false)) return@withLock Result.NOT_ALLOWED
            var result = Result.NOT_REMEMBERED
            try {
                // Pytanie przy drugim połączeniu oznacza, że zgody nie zapamiętano.
                for (attempt in 1..if (ask) 3 else 1) {
                    var asked = false
                    AdbConnection.connect("127.0.0.1", port, key(context), noTls(), "Kanapilot", { asked = true }).use { c ->
                        val commands = returned(context).map { "pm disable-user --user 0 $it && am force-stop $it" } +
                            "settings put global $SEEN \$(date +%s)"
                        c.shell(commands.joinToString("; "))
                    }
                    if (!asked || !ask) { result = Result.OK; break }
                }
            } catch (_: AdbAuthException) {
                result = Result.NOT_ALLOWED
            } catch (_: IOException) {
                return@withLock Result.NO_ADB
            }
            state.edit().putBoolean("denied", result != Result.OK).putLong("connected", System.currentTimeMillis()).apply()
            if (result != Result.NOT_ALLOWED && returned(context).isNotEmpty()) Result.FAILED else result
        }
    }

    private fun key(context: Context): AdbKey {
        val file = File(context.noBackupFilesDir, "adb.key")
        if (file.exists()) return AdbKey.decode(file.readBytes())
        return AdbKey.generate().also { key ->
            val part = File(file.path + ".part")
            part.writeBytes(key.encoded())
            if (!part.renameTo(file)) throw IOException("Nie udało się zapisać klucza")
        }
    }

    /** Port 5555 działa bez TLS. Inny wymagałby parowania przy każdej zmianie portu. */
    private fun noTls() = AdbTls({ throw IOException("TLS") }) { _, _, _ -> throw IOException("TLS") }
}
