package io.github.jack4b.leelboxpilot.tools

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
sealed interface MacroStep {
    /** Krok zmienia stan przystawki, więc makro wymaga potwierdzenia. */
    val modifies: Boolean

    @Serializable @SerialName("shell")
    data class Run(val command: String, override val modifies: Boolean = true) : MacroStep

    @Serializable @SerialName("key")
    data class Key(val code: Int, val hold: Boolean = false) : MacroStep { override val modifies get() = false }

    /** Pusty [packageName] znaczy, że aplikację trzeba dopiero wybrać. */
    @Serializable @SerialName("launch")
    data class Launch(val packageName: String) : MacroStep { override val modifies get() = false }

    @Serializable @SerialName("stop")
    data class Stop(val packageName: String) : MacroStep { override val modifies get() = true }

    @Serializable @SerialName("wait")
    data class Wait(val millis: Long) : MacroStep { override val modifies get() = false }

    @Serializable @SerialName("clear_cache")
    data object ClearCache : MacroStep { override val modifies get() = true }

    @Serializable @SerialName("clear_log")
    data object ClearLog : MacroStep { override val modifies get() = false }

    /** Guard, instalacja i uruchomienie ostatnio wybranego pliku. */
    @Serializable @SerialName("redeploy")
    data class Redeploy(val grantPermissions: Boolean = false) : MacroStep { override val modifies get() = true }

    @Serializable @SerialName("network_report")
    data object NetworkCheck : MacroStep { override val modifies get() = false }

    /** Zatrzymuje makro, jeśli wynik polecenia nie zawiera (lub, przy [negate], zawiera) tekstu. */
    @Serializable @SerialName("require")
    data class Require(val command: String, val contains: String, val negate: Boolean = false) : MacroStep { override val modifies get() = false }

    /** Dokładne polecenie do podglądu albo null, gdy krok nie jest jednym poleceniem. */
    val preview: String?
        get() = when (this) {
            is Run -> command
            is Key -> if (hold) "input keyevent --longpress $code" else Keys.command(code)
            is Launch -> if (packageName.isEmpty()) null else AppCommands.launch(packageName)
            is Stop -> AppCommands.stop(packageName)
            ClearCache -> AppCommands.TRIM_CACHES
            ClearLog -> Logcat.CLEAR
            is Require -> command
            is Wait, is Redeploy, NetworkCheck -> null
        }
}

@Serializable
data class Macro(val name: String, val steps: List<MacroStep>, val icon: String = "bolt") {
    val needsConfirmation get() = steps.any { it.modifies }

    /** Pierwszy krok, w którym trzeba jeszcze wybrać aplikację, albo -1. */
    val appToChoose get() = steps.indexOfFirst { it is MacroStep.Launch && it.packageName.isEmpty() }
    fun withApp(step: Int, packageName: String) = copy(steps = steps.mapIndexed { i, s -> if (i == step) MacroStep.Launch(packageName) else s })
    fun encode(): String = json.encodeToString(serializer(), this)

    companion object {
        /** Zamyka aplikacje w tle, których system i tak może się pozbyć. Te, które coś robią, zostają. */
        const val FREE_MEMORY = "am kill-all"

        /** Makro dla jednej aplikacji. Bez [restart] nie zmienia niczego na stałe, więc rusza od razu, bez pytania. */
        fun forApp(name: String, packageName: String, wake: Boolean, freeMemory: Boolean, restart: Boolean) = Macro(
            name,
            buildList {
                if (wake) add(MacroStep.Key(Keys.WAKEUP))
                if (restart) add(MacroStep.Stop(packageName))
                if (freeMemory) add(MacroStep.Run(FREE_MEMORY, modifies = false))
                add(MacroStep.Launch(packageName))
            },
            "live",
        )

        private val json = Json { ignoreUnknownKeys = true; classDiscriminator = "type" }
        fun decode(text: String): Macro = json.decodeFromString(serializer(), text)
    }
}

sealed interface MacroEvent {
    val index: Int

    data class Started(override val index: Int) : MacroEvent
    data class Finished(override val index: Int, val output: String) : MacroEvent
    data class Failed(override val index: Int, val message: String) : MacroEvent
}

/** To, czego makro potrzebuje od reszty aplikacji. */
interface MacroHost {
    suspend fun shell(command: String): io.github.jack4b.leelboxpilot.adb.ShellResult
    suspend fun wait(millis: Long)
    suspend fun redeploy(grantPermissions: Boolean): String
    suspend fun networkReport(): String
}

object MacroRunner {
    /** Zatrzymuje się na pierwszym błędzie, bo kolejne kroki zwykle od niego zależą. */
    fun run(macro: Macro, host: MacroHost): Flow<MacroEvent> = flow {
        macro.steps.forEachIndexed { index, step ->
            emit(MacroEvent.Started(index))
            val outcome = try {
                Result.success(execute(step, host))
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
            outcome.fold(
                onSuccess = { emit(MacroEvent.Finished(index, it)) },
                onFailure = {
                    emit(MacroEvent.Failed(index, it.message ?: it.javaClass.simpleName))
                    return@flow
                },
            )
        }
    }

    private suspend fun execute(step: MacroStep, host: MacroHost): String = when (step) {
        is MacroStep.Wait -> { host.wait(step.millis.coerceIn(0, 600_000)); "" }
        is MacroStep.Redeploy -> host.redeploy(step.grantPermissions)
        MacroStep.NetworkCheck -> host.networkReport()
        is MacroStep.Require -> {
            val output = host.shell(step.command).stdout.trim()
            check((step.contains in output) != step.negate) { "Warunek niespełniony: $output" }
            output
        }
        else -> {
            val result = host.shell(checkNotNull(step.preview) { "Najpierw wybierz aplikację" })
            check(result.isSuccess) { result.message.ifEmpty { "Kod wyjścia ${result.exitCode}" } }
            result.message
        }
    }
}
