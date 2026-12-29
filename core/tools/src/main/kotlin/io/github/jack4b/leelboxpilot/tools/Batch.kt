package io.github.jack4b.leelboxpilot.tools

import io.github.jack4b.leelboxpilot.adb.AdbConnection
import io.github.jack4b.leelboxpilot.adb.shell

private const val MARK = "@@kanapilot@@"

/** Kilka odczytów w jednym poleceniu: jedna podróż przez sieć zamiast wielu. */
suspend fun AdbConnection.batch(vararg commands: String, timeoutMs: Long = 30_000): List<String> {
    val result = shell(commands.joinToString("\necho; echo $MARK\n") { "($it) 2>/dev/null" }, timeoutMs)
    val parts = result.stdout.split("\n$MARK\n")
    return List(commands.size) { parts.getOrElse(it) { "" }.trimEnd('\n') }
}
