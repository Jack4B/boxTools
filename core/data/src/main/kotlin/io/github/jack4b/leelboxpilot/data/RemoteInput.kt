package io.github.jack4b.leelboxpilot.data

import io.github.jack4b.leelboxpilot.adb.AdbConnection
import io.github.jack4b.leelboxpilot.adb.shell
import io.github.jack4b.leelboxpilot.remote.HidRemote
import io.github.jack4b.leelboxpilot.remote.KeyDirection
import io.github.jack4b.leelboxpilot.remote.WifiRemote
import io.github.jack4b.leelboxpilot.tools.KeyAction
import io.github.jack4b.leelboxpilot.tools.Keys
import io.github.jack4b.leelboxpilot.tools.TextDelta
import io.github.jack4b.leelboxpilot.tools.TextInput
import io.github.jack4b.leelboxpilot.tools.TvHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

/** Sposób, w jaki zdarzenia trafiają do TV. */
interface InputDriver {
    val supportsUnicode: Boolean
    val supportsMouse: Boolean
    fun supports(code: Int) = true
    suspend fun click(code: Int)
    suspend fun press(code: Int)
    suspend fun release(code: Int)
    suspend fun apply(delta: TextDelta)

    /** Usypia włączone TV i budzi uśpione. Nigdy nie wysyła przytrzymanego klawisza zasilania. */
    suspend fun power()
    suspend fun mouse(dx: Int, dy: Int, wheel: Int, pressed: Boolean) = Unit
}

/** Przez pomocnika: opóźnienie jednego pakietu, prawdziwe przytrzymanie, każdy znak. */
class HelperDriver(private val helper: TvHelper, private val connection: AdbConnection) : InputDriver {
    override val supportsUnicode get() = true
    override val supportsMouse get() = helper.hasMouse
    override suspend fun click(code: Int) = helper.key(code, KeyAction.CLICK)
    override suspend fun press(code: Int) = helper.key(code, KeyAction.DOWN)
    override suspend fun release(code: Int) = helper.key(code, KeyAction.UP)
    override suspend fun apply(delta: TextDelta) = helper.text(delta)
    override suspend fun power() { connection.shell(Keys.POWER_COMMAND) }
    override suspend fun mouse(dx: Int, dy: Int, wheel: Int, pressed: Boolean) = helper.mouse(dx, dy, wheel, pressed)
}

/** Samym poleceniem `input`. Przytrzymanie naśladujemy powtarzaniem albo `--longpress`. */
class ShellDriver(private val connection: AdbConnection, private val scope: CoroutineScope) : InputDriver {
    override val supportsUnicode get() = false
    override val supportsMouse get() = false
    private var held: Job? = null

    override suspend fun click(code: Int) {
        connection.shell("input keyevent $code")
    }

    private var pressedAt = 0L

    override suspend fun press(code: Int) {
        held?.cancel()
        pressedAt = System.nanoTime()
        // Pierwsze kliknięcie poza zadaniem, które puszczenie klawisza anuluje: krótkie stuknięcie nie może zginąć.
        if (code in REPEATABLE) click(code)
        held = scope.launch {
            try {
                delay(HOLD_MS)
                if (code !in REPEATABLE) connection.shell("input keyevent --longpress $code")
                // Kolejne powtórzenie dopiero po wykonaniu poprzedniego, żeby po puszczeniu nic nie nadbiegało.
                while (code in REPEATABLE) {
                    click(code)
                    delay(30)
                }
            } catch (_: IOException) {
                // Utratę połączenia pokazuje LinkManager.
            }
        }
    }

    override suspend fun release(code: Int) {
        held?.cancel()
        held = null
        if (code !in REPEATABLE && System.nanoTime() - pressedAt < HOLD_MS * 1_000_000) click(code)
    }

    override suspend fun apply(delta: TextDelta) {
        val commands = buildList {
            repeat(delta.deletions / DELETE_BATCH) { add(delete(DELETE_BATCH)) }
            if (delta.deletions % DELETE_BATCH > 0) add(delete(delta.deletions % DELETE_BATCH))
            addAll(TextInput.commands(TextInput.toPlain(delta.insertion)))
        }
        if (commands.isNotEmpty()) connection.shell(commands.joinToString(" && ")).let { if (!it.isSuccess) throw IOException(it.message) }
    }

    override suspend fun power() { connection.shell(Keys.POWER_COMMAND) }

    private fun delete(count: Int) = "input keyevent" + " ${Keys.DELETE}".repeat(count)

    private companion object {
        const val HOLD_MS = 450L
        const val DELETE_BATCH = 50
        val REPEATABLE = setOf(Keys.UP, Keys.DOWN, Keys.LEFT, Keys.RIGHT, Keys.DELETE, Keys.CHANNEL_UP, Keys.CHANNEL_DOWN)
    }
}

/** Przez Wi-Fi, tak jak aplikacja Google TV. TV widzi prawdziwego pilota, więc samo powtarza przytrzymany klawisz. Klawisze spoza tego pilota idą przez [adb]. */
class WifiDriver(private val remote: WifiRemote, private val adb: InputDriver?) : InputDriver {
    override val supportsUnicode get() = true
    override val supportsMouse get() = adb?.supportsMouse == true
    override fun supports(code: Int) = code in WifiRemote.KEYS || adb != null
    private fun other(code: Int) = if (code in WifiRemote.KEYS) null else adb ?: throw MissingKeyException()

    override suspend fun click(code: Int) = other(code)?.click(code) ?: remote.key(code, KeyDirection.CLICK)
    override suspend fun press(code: Int) = other(code)?.press(code) ?: remote.key(code, KeyDirection.DOWN)
    override suspend fun release(code: Int) = other(code)?.release(code) ?: remote.key(code, KeyDirection.UP)

    /** Usługa pilota pomija klawisze SLEEP i WAKEUP. Krótkie POWER usypia albo budzi, a okno otwiera dopiero przytrzymane. */
    override suspend fun power() = click(Keys.POWER)

    override suspend fun apply(delta: TextDelta) = remote.edit(delta.deletions, delta.insertion)

    override suspend fun mouse(dx: Int, dy: Int, wheel: Int, pressed: Boolean) { adb?.mouse(dx, dy, wheel, pressed) }
}

class MissingKeyException : IOException("Ten pilot nie ma tego klawisza")

/** Przez Bluetooth, jak zwykły pilot i klawiatura. [adb] wysyła klawisze, których tu nie ma, i umie sprawdzić, czy TV śpi. */
class BluetoothDriver(private val output: HidOutput, private val adb: InputDriver?) : InputDriver {
    override val supportsUnicode get() = false
    override val supportsMouse get() = true
    override fun supports(code: Int) = code in HidRemote.supported || adb != null

    override suspend fun click(code: Int) {
        if (code !in HidRemote.supported && adb != null) return adb.click(code)
        press(code)
        delay(TAP_MS)
        release(code)
    }

    override suspend fun press(code: Int) = HidRemote.press(code)?.let { output.send(it) } ?: adb?.press(code) ?: throw MissingKeyException()
    override suspend fun release(code: Int) { HidRemote.release(code)?.let { output.send(it) } ?: adb?.release(code) }
    override suspend fun power() = adb?.power() ?: click(Keys.POWER)

    override suspend fun apply(delta: TextDelta) {
        repeat(delta.deletions) { click(Keys.DELETE) }
        HidRemote.type(TextInput.toPlain(delta.insertion)).forEach { output.send(it); delay(TYPE_MS) }
    }

    override suspend fun mouse(dx: Int, dy: Int, wheel: Int, pressed: Boolean) = HidRemote.mouse(dx, dy, wheel, pressed).forEach { output.send(it) }

    private companion object {
        const val TAP_MS = 40L
        const val TYPE_MS = 8L
    }
}

enum class TextStatus {
    IDLE, SENDING, SYNCED,

    /** Bez pomocnika litery diakrytyczne zamieniliśmy na podstawowe. */
    SIMPLIFIED,
    FAILED,
}

/**
 * Wejście pilota. Klawisze trafiają do jednej kolejki, więc zachowują kolejność.
 * Tekst jest porównywany z tym, co już dotarło: gdy TV nie nadąża, szybkie zmiany zlewają się w jedną.
 */
/** Co poszło na TV. [code] to null dla tekstu i kliknięcia myszą, których treści nikt nie powinien podglądać. */
class InputActivity(val code: Int?, val action: KeyAction = KeyAction.CLICK)

class RemoteInput(private val scope: CoroutineScope, private val driver: () -> InputDriver?) {
    private sealed interface Event {
        class Key(val code: Int, val action: KeyAction) : Event
        class Mouse(val pressed: Boolean) : Event
        data object Text : Event
        class Paste(val text: String) : Event
    }

    private val queue = Channel<Event>(Channel.UNLIMITED)
    private val _failures = MutableSharedFlow<IOException>(extraBufferCapacity = 4)
    val failures: SharedFlow<IOException> = _failures.asSharedFlow()

    private val _activity = MutableSharedFlow<InputActivity>(extraBufferCapacity = 64)
    val activity: SharedFlow<InputActivity> = _activity.asSharedFlow()

    private val _textStatus = MutableStateFlow(TextStatus.IDLE)
    val textStatus: StateFlow<TextStatus> = _textStatus.asStateFlow()

    private val lock = Any()
    private var target = ""
    private var delivered = ""
    private var field = 0
    private var dx = 0f
    private var dy = 0f
    private var wheel = 0f
    private var mouseQueued = false

    val supportsUnicode get() = driver()?.supportsUnicode == true
    val supportsMouse get() = driver()?.supportsMouse == true

    init {
        scope.launch { for (event in queue) handle(event) }
    }

    fun click(code: Int) = send(Event.Key(code, KeyAction.CLICK))
    fun press(code: Int) = send(Event.Key(code, KeyAction.DOWN))
    fun release(code: Int) = send(Event.Key(code, KeyAction.UP))

    /** Nowa treść pola na telefonie. */
    fun setText(value: String) {
        synchronized(lock) { target = value }
        _textStatus.value = TextStatus.SENDING
        send(Event.Text)
    }

    /** Zaczyna nowe pole: to, co już jest na TV, zostaje. */
    fun newField() {
        synchronized(lock) { target = ""; delivered = ""; field++ }
        _textStatus.value = TextStatus.IDLE
    }

    fun paste(text: String) {
        _textStatus.value = TextStatus.SENDING
        send(Event.Paste(text))
    }

    fun moveMouse(x: Float, y: Float) = queueMouse { dx += x; dy += y }
    fun scroll(amount: Float) = queueMouse { wheel += amount }
    fun mouseButton(pressed: Boolean) = send(Event.Mouse(pressed))

    private var buttonDown = false

    private fun queueMouse(change: () -> Unit) {
        val needed = synchronized(lock) {
            change()
            !mouseQueued.also { mouseQueued = true }
        }
        if (needed) send(Event.Mouse(buttonDown))
    }

    private fun send(event: Event) {
        queue.trySend(event)
    }

    private suspend fun handle(event: Event) {
        val driver = driver()
        if (driver != null) when (event) {
            is Event.Key -> _activity.tryEmit(InputActivity(event.code, event.action))
            is Event.Mouse -> if (event.pressed) _activity.tryEmit(InputActivity(null))
            Event.Text, is Event.Paste -> _activity.tryEmit(InputActivity(null))
        }
        if (event is Event.Key && event.code in STEPPED) {
            // Po puszczeniu nie może nadbiec już żaden krok, nawet gdy TV w tym czasie zniknęło.
            held?.cancelAndJoin()
            held = null
            if (event.action == KeyAction.UP) return
        }
        try {
            if (driver == null) throw IOException("")
            when (event) {
                // Przytrzymane zasilanie otwiera na TV okno wyłączania, a Android 12 potrafi się przy nim sam zrestartować.
                is Event.Key if event.code == Keys.POWER -> if (event.action != KeyAction.UP) driver.power()
                is Event.Key if event.code in STEPPED && event.action == KeyAction.DOWN -> hold(driver, event.code)
                is Event.Key -> when (event.action) {
                    KeyAction.CLICK -> driver.click(event.code)
                    KeyAction.DOWN -> driver.press(event.code)
                    KeyAction.UP -> driver.release(event.code)
                }
                is Event.Mouse -> sendMouse(driver, event)
                Event.Text -> syncText(driver)
                is Event.Paste -> {
                    driver.apply(TextDelta(0, event.text))
                    finishText(driver, event.text)
                }
            }
        } catch (e: IOException) {
            if (event is Event.Text || event is Event.Paste) _textStatus.value = TextStatus.FAILED
            if (event is Event.Mouse) synchronized(lock) { mouseQueued = false; dx = 0f; dy = 0f; wheel = 0f }
            _failures.tryEmit(e)
        }
    }

    private var held: Job? = null

    /**
     * Głośność nie idzie do aplikacji na TV, tylko do systemu, a ten bywa, że przytrzymany klawisz liczy jako jeden krok,
     * np. gdy przekazuje go telewizorowi przez HDMI. Dlatego powtarzamy zwykłe kliknięcia, dopóki trwa przytrzymanie.
     */
    private suspend fun hold(driver: InputDriver, code: Int) {
        driver.click(code)
        held = scope.launch {
            try {
                delay(HOLD_MS)
                while (true) {
                    // Przerwane kliknięcie zostawiłoby na TV wciśnięty klawisz.
                    withContext(NonCancellable) { driver.click(code) }
                    delay(STEP_MS)
                }
            } catch (e: IOException) {
                _failures.tryEmit(e)
            }
        }
    }

    private suspend fun syncText(driver: InputDriver) {
        val (from, to, startedIn) = synchronized(lock) { Triple(delivered, target, field) }
        val shown = if (driver.supportsUnicode) to else TextInput.toPlain(to)
        val delta = TextInput.delta(if (driver.supportsUnicode) from else TextInput.toPlain(from), shown)
        if (!delta.isEmpty) driver.apply(delta)
        val current = synchronized(lock) {
            // newField() mogło w tym czasie zacząć nowe pole.
            if (field == startedIn) delivered = to
            field == startedIn && target == to
        }
        if (current) finishText(driver, to)
    }

    private fun finishText(driver: InputDriver, text: String) {
        val simplified = !driver.supportsUnicode && !TextInput.isPlain(text)
        _textStatus.value = if (simplified) TextStatus.SIMPLIFIED else TextStatus.SYNCED
    }

    private suspend fun sendMouse(driver: InputDriver, event: Event.Mouse) {
        val (x, y, w) = synchronized(lock) {
            mouseQueued = false
            // Ułamki zostają na następny ruch, dzięki czemu wolny ruch palca też działa.
            val result = Triple(dx.toInt(), dy.toInt(), wheel.toInt())
            dx -= result.first
            dy -= result.second
            wheel -= result.third
            result
        }
        val buttonChanged = buttonDown != event.pressed
        buttonDown = event.pressed
        if (x != 0 || y != 0 || w != 0 || buttonChanged) driver.mouse(x, y, w, event.pressed)
    }

    private companion object {
        const val HOLD_MS = 400L
        const val STEP_MS = 100L
        val STEPPED = setOf(Keys.VOLUME_UP, Keys.VOLUME_DOWN)
    }
}
