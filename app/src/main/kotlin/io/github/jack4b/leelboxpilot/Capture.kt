package io.github.jack4b.leelboxpilot

import io.github.jack4b.leelboxpilot.adb.AdbConnection
import io.github.jack4b.leelboxpilot.adb.ShellSession
import io.github.jack4b.leelboxpilot.adb.exec
import io.github.jack4b.leelboxpilot.adb.openShell
import io.github.jack4b.leelboxpilot.adb.shell
import io.github.jack4b.leelboxpilot.ui.stamp
import io.github.jack4b.leelboxpilot.tools.FileCommands
import io.github.jack4b.leelboxpilot.tools.SystemCommands
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** Gotowy zrzut lub film, czekający na decyzję użytkownika. */
data class CaptureResult(val file: File, val mime: String)

data class Recording(val startedAt: Long, val isStopping: Boolean = false)

class Capture(private val graph: AppGraph) {
    private val _result = MutableStateFlow<CaptureResult?>(null)
    val result: StateFlow<CaptureResult?> = _result.asStateFlow()

    private val _recording = MutableStateFlow<Recording?>(null)
    val recording: StateFlow<Recording?> = _recording.asStateFlow()
    @Volatile private var recorderPid: Int? = null

    fun dismiss() {
        _result.value?.file?.delete()
        _result.value = null
    }

    fun screenshot() = graph.operations.start(graph.app.getString(R.string.op_screenshot), exclusive = false) {
        val file = File(graph.files.shared, "tv-${stamp()}.png")
        screencap(graph.requireLink().connection, file)
        _result.value = CaptureResult(file, "image/png")
    }

    fun record() {
        if (_recording.value != null) return
        _recording.value = Recording(System.currentTimeMillis())
        graph.launch {
            val connection = graph.requireLink().connection
            val name = "tv-${stamp()}.mp4"
            val remote = "/sdcard/Movies/$name"
            try {
                connection.shell(FileCommands.makeDirectory("/sdcard/Movies"))
                val error = withContext(Dispatchers.IO) { runRecorder(connection, remote) }
                _recording.value = _recording.value?.copy(isStopping = true)
                if (error.isNotEmpty()) throw IOException(error)
                graph.operations.start(graph.app.getString(R.string.op_downloading, name)) { progress ->
                    val file = File(graph.files.shared, name)
                    graph.transfers.download(connection, remote, file, progress)
                    connection.shell(FileCommands.delete(listOf(remote)))
                    _result.value = CaptureResult(file, "video/mp4")
                }.join()
            } finally {
                recorderPid = null
                _recording.value = null
            }
        }
    }

    /** Zwraca treść błędu albo pusty tekst. Kończy się po zatrzymaniu lub po 180 s. */
    private suspend fun runRecorder(connection: AdbConnection, path: String): String = runInterruptible {
        connection.openShell("echo $$; exec ${SystemCommands.record(path)}").use { session ->
            val output = StringBuilder()
            var code = 0
            while (true) {
                when (val event = session.next() ?: break) {
                    is ShellSession.Event.Output -> {
                        output.append(event.data.decodeToString())
                        if (recorderPid == null) recorderPid = output.lineSequence().first().trim().toIntOrNull()
                    }
                    is ShellSession.Event.Exit -> {
                        code = event.code
                        break
                    }
                }
            }
            if (code == 0) "" else output.lines().drop(1).joinToString("\n").trim().ifEmpty { graph.app.getString(R.string.error_recording) }
        }
    }

    /** SIGINT, bo tylko wtedy screenrecord domyka plik i film da się odtworzyć. */
    fun stopRecording() {
        val pid = recorderPid ?: return
        _recording.value = _recording.value?.copy(isStopping = true)
        graph.launch { graph.shell("kill -2 $pid") }
    }

    companion object {
        suspend fun screencap(connection: AdbConnection, target: File) = runInterruptible(Dispatchers.IO) {
            target.parentFile?.mkdirs()
            connection.exec("screencap -p").use { stream -> target.outputStream().use { stream.inputStream.copyTo(it) } }
            if (target.length() < 100) throw IOException("screencap")
        }
    }
}
