package io.github.jack4b.leelboxpilot

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class Operation(
    val id: Long,
    val title: String,
    val done: Long = 0,
    val total: Long = 0,
    val bytesPerSecond: Long = 0,
    val isWaiting: Boolean = false,
) {
    val progress: Float? get() = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else null
}

/** Pasek postępu dla jednego kroku. Prędkość to średnia z ostatnich sekund, więc nie skacze. */
class ProgressReporter(private val now: () -> Long = System::nanoTime, private val publish: (done: Long, total: Long, speed: Long) -> Unit) {
    private var total = 0L
    private var base = 0L
    private var lastTime = 0L
    private var lastDone = 0L
    private var speed = 0.0

    fun start(total: Long) {
        this.total = total
        base = 0
        lastTime = now()
        lastDone = 0
        speed = 0.0
        publish(0, total, 0)
    }

    /** Zamyka jeden plik z kilku; kolejne wartości liczą się od niego. */
    fun advance(bytes: Long) {
        base += bytes
        update(0)
    }

    fun update(transferred: Long) {
        val done = base + transferred
        val time = now()
        val elapsed = (time - lastTime) / 1e9
        if (elapsed < 0.25 && done < total) return
        if (elapsed > 0) {
            val current = (done - lastDone) / elapsed
            speed = if (speed == 0.0) current else speed * 0.7 + current * 0.3
        }
        lastTime = time
        lastDone = done
        publish(done, total, speed.toLong())
    }
}

/**
 * Długie zadania: wysyłanie, instalacja, nagrywanie. Idą po kolei, bo wszystkie dzielą jedno łącze 100 Mb/s,
 * i żyją dłużej niż ekran, z którego ruszyły.
 */
class Operations(private val scope: CoroutineScope, private val onError: (Throwable) -> Unit) {
    private val _active = MutableStateFlow<List<Operation>>(emptyList())
    val active: StateFlow<List<Operation>> = _active.asStateFlow()

    private val jobs = HashMap<Long, Job>()
    private val turn = Mutex()
    private var nextId = 1L

    @Synchronized
    fun start(title: String, exclusive: Boolean = true, block: suspend (ProgressReporter) -> Unit): Job {
        val id = nextId++
        _active.update { it + Operation(id, title, isWaiting = exclusive && turn.isLocked) }
        val job = scope.launch {
            try {
                if (exclusive) turn.withLock { run(id, block) } else run(id, block)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onError(e)
            }
        }
        jobs[id] = job
        job.invokeOnCompletion {
            _active.update { all -> all.filterNot { it.id == id } }
            synchronized(this) { jobs.remove(id) }
        }
        return job
    }

    fun cancel(id: Long) = synchronized(this) { jobs[id] }?.cancel()

    private suspend fun run(id: Long, block: suspend (ProgressReporter) -> Unit) {
        edit(id) { it.copy(isWaiting = false) }
        block(ProgressReporter { done, total, speed -> edit(id) { it.copy(done = done, total = total, bytesPerSecond = speed) } })
    }

    private fun edit(id: Long, change: (Operation) -> Operation) = _active.update { all -> all.map { if (it.id == id) change(it) else it } }
}
