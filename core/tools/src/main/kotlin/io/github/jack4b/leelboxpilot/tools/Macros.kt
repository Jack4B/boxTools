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
    data class Key(val code: Int) : MacroStep { override val modifies get() = false }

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
            is Key -> "input keyevent $code"
            is Launch -> AppCommands.launch(packageName)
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
    fun encode(): String = json.encodeToString(serializer(), this)

    companion object {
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
            val result = host.shell(step.preview!!)
            check(result.isSuccess) { result.message.ifEmpty { "Kod wyjścia ${result.exitCode}" } }
            result.message
        }
    }
}
