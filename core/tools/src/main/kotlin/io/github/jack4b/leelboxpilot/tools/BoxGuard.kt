package io.github.jack4b.leelboxpilot.tools

import io.github.jack4b.leelboxpilot.adb.AdbConnection
import io.github.jack4b.leelboxpilot.adb.ApkSource
import io.github.jack4b.leelboxpilot.adb.install
import io.github.jack4b.leelboxpilot.adb.shell
import java.io.IOException

/**
 * Strażnik zainstalowany na TV (moduł `:tv-guard`). Działa bez telefonu: po starcie TV łączy się z jego własnym adbd
 * i wyłącza pakiety z [LIST], które się włączyły.
 */
object BoxGuard {
    const val PACKAGE = "io.github.jack4b.leelboxpilot.guard"
    private const val LIST = "kanapilot_guard"
    private const val SEEN = "kanapilot_guard_seen"

    /** @property lastCheck czas ostatniego udanego sprawdzenia w sekundach; null, dopóki nikt nie potwierdził zgody na TV. */
    data class State(val isInstalled: Boolean, val lastCheck: Long?)

    suspend fun state(c: AdbConnection): State {
        val (installed, seen) = c.batch("pm list packages --user 0 $PACKAGE", "settings get global $SEEN")
        return State("package:$PACKAGE" in installed.lines().map(String::trim), seen.trim().toLongOrNull())
    }

    suspend fun enable(c: AdbConnection, apk: ApkSource, packages: Collection<String>) {
        watch(c, packages)
        c.shell("settings delete global $SEEN")
        c.install(listOf(apk))
        // Pierwsze uruchomienie musi być widoczne: na TV pojawia się pytanie o zgodę, a Android nie budzi nigdy nieotwartych aplikacji.
        c.run("am start -n $PACKAGE/.Main")
    }

    /** Zmienia listę. Pusta oznacza, że strażnik niczego już nie rusza. */
    suspend fun watch(c: AdbConnection, packages: Collection<String>) {
        c.run(if (packages.isEmpty()) "settings delete global $LIST" else "settings put global $LIST ${packages.joinToString(",") { Shell.pkg(it) }}")
    }

    suspend fun disable(c: AdbConnection) {
        watch(c, emptyList())
        c.shell("settings delete global $SEEN; pm uninstall $PACKAGE", 60_000)
        if (state(c).isInstalled) throw IOException("Nie udało się odinstalować strażnika")
    }

    private suspend fun AdbConnection.run(command: String) {
        val result = shell(command)
        if (!result.isSuccess || result.stderr.startsWith("Error")) throw IOException(result.message)
    }
}
