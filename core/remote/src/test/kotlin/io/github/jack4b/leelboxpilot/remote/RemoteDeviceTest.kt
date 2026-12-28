package io.github.jack4b.leelboxpilot.remote

import io.github.jack4b.leelboxpilot.adb.AdbConnection
import io.github.jack4b.leelboxpilot.adb.AdbKey
import io.github.jack4b.leelboxpilot.adb.shell
import io.github.jack4b.leelboxpilot.tools.Keys
import io.github.jack4b.leelboxpilot.tools.Probe
import io.github.jack4b.leelboxpilot.tools.withDevice
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Prawdziwa usługa pilota na emulatorze Google TV i prawdziwy sterownik HID w jego jądrze. */
class RemoteDeviceTest {
    private val port = System.getenv("WIFI_REMOTE_PORT")?.toInt() ?: WifiRemote.PORT
    private val pairingPort = System.getenv("WIFI_PAIRING_PORT")?.toInt() ?: WifiPairing.PORT

    /** Kod z ekranu TV, tak jak widzi go człowiek. */
    private suspend fun codeOnScreen(c: AdbConnection): String {
        var screen = ""
        repeat(20) {
            screen = c.shell("uiautomator dump /data/local/tmp/kod.xml >/dev/null 2>&1; cat /data/local/tmp/kod.xml; rm -f /data/local/tmp/kod.xml", 30_000).stdout
            val texts = Regex("text=\"([^\"]+)\"").findAll(screen).map { it.groupValues[1] }.toList()
            texts.firstOrNull { Regex("[0-9A-F]{6}").matches(it) }?.let { return it }
            // Niektóre wersje rysują każdy znak w osobnym polu.
            texts.filter { Regex("[0-9A-F]").matches(it) }.joinToString("").takeIf { it.length == 6 }?.let { return it }
            delay(500)
        }
        error("Nie widać kodu: ${Regex("text=\"[^\"]+\"").findAll(screen).map { it.value }.toList()}")
    }

    private fun withRemote(button: Boolean = false, block: suspend (AdbConnection, Probe, WifiRemote) -> Unit) = withDevice { c ->
        assumeTrue("brak usługi pilota na TV", "tv.remote.service" in c.shell("pm list packages").stdout)
        val key = AdbKey.generate()
        c.shell("input keyevent 224")
        val pin = WifiPairing.start("127.0.0.1", key, "Test", port = pairingPort).use { p ->
            println("Paruję z „${p.tvName}”")
            p.finish(codeOnScreen(c))
        }
        val probe = Probe(c)
        // Usługa pilota restartuje się po sparowaniu, więc pierwsze próby mogą trafić na zamknięty port.
        var remote: WifiRemote? = null
        for (attempt in 1..20) {
            try {
                remote = WifiRemote.connect("127.0.0.1", key, pin, port = port)
                println("Połączono za $attempt. razem")
                break
            } catch (e: RemoteException) {
                println("próba $attempt: $e / ${e.cause}")
                if (attempt == 1 || attempt == 20) println(c.shell("logcat -d -t 1500 | grep -E \" ($(pidof com.google.android.tv.remote.service | tr ' ' '|')) \" | tail -120; ss -tnp | head").stdout)
                if (attempt == 20) throw e
                delay(500)
            }
        }
        remote!!.use { r ->
            probe.open(button)
            block(c, probe, r)
        }
    }

    @Test fun `strzalki i przytrzymanie`() = withRemote { _, p, r ->
        r.key(Keys.DOWN, KeyDirection.CLICK)
        r.key(Keys.LEFT, KeyDirection.DOWN); r.key(Keys.LEFT, KeyDirection.UP)
        r.key(Keys.RIGHT, KeyDirection.DOWN); delay(1_200); r.key(Keys.RIGHT, KeyDirection.UP)
        val lines = p.lines { "PRE 22 a1 r0 longfalse" in it }
        assertTrue(lines.toString(), listOf("PRE 20 a1 r0 longfalse", "PRE 21 a1 r0 longfalse", "PRE 22 a0 r1 longtrue").all { it in lines })
        assertTrue(lines.toString(), lines.any { it.startsWith("PRE 22 a0 r3") })
    }

    @Test fun `OK klika a przytrzymane otwiera menu`() = withRemote(button = true) { _, p, r ->
        p.lines { "FOCUS true" in it }
        r.key(Keys.OK, KeyDirection.DOWN); r.key(Keys.OK, KeyDirection.UP)
        assertTrue("CLICK" in p.lines { "CLICK" in it })
        p.mark()
        r.key(Keys.OK, KeyDirection.DOWN); delay(900); r.key(Keys.OK, KeyDirection.UP)
        val lines = p.lines { l -> l.any { it.startsWith("PRE 23 a1") } }
        assertEquals(1, lines.count { it == "LONGCLICK" })
    }

    @Test fun `klawisze docieraja`() = withRemote(button = true) { c, p, r ->
        p.lines { "FOCUS true" in it }
        val codes = listOf(Keys.TAB, Keys.ENTER, Keys.MENU, Keys.PLAY_PAUSE, Keys.STOP, Keys.NEXT, Keys.PREVIOUS, Keys.REWIND, Keys.FAST_FORWARD, Keys.INFO, Keys.CHANNEL_UP, Keys.CHANNEL_DOWN, Keys.MOVE_END, Keys.VOLUME_UP, Keys.VOLUME_DOWN, Keys.MUTE)
        for (code in codes) { r.key(code, KeyDirection.CLICK); delay(150) }
        val lines = p.lines { l -> l.any { it.startsWith("PRE ${Keys.MOVE_END} a1") } }
        val missing = codes.filter { code -> lines.none { it.startsWith("PRE $code a1") } }
        println("Wi-Fi, nie dotarły: $missing; głośność ${r.volume.value}")
        println(c.shell("getevent -lp 2>/dev/null | grep -A45 virtual-remote").stdout)
        suspend fun level() = c.shell("cmd media_session volume --stream 3 --get 2>&1 | grep 'volume is'; dumpsys audio | grep -A6 'STREAM_MUSIC:' | head -7 | tr '\n' ' '").stdout.trim()
        println("głośność przed: ${r.volume.value} ${level()}")
        for (code in listOf(Keys.VOLUME_UP, Keys.VOLUME_UP, Keys.VOLUME_UP, Keys.VOLUME_DOWN, Keys.MUTE, Keys.MUTE)) {
            r.key(code, KeyDirection.CLICK); delay(700)
            println("głośność po $code: ${r.volume.value} ${level().take(60)}")
        }
        for (code in listOf(Keys.GUIDE, Keys.SEARCH, Keys.ASSIST, Keys.SETTINGS, Keys.INPUT_SOURCE, Keys.APP_SWITCH, Keys.HDMI_1, Keys.INFO, Keys.TAB)) for (wifi in listOf(true, false)) {
            p.open(button = true)
            if (wifi) r.key(code, KeyDirection.CLICK) else c.shell("input keyevent $code")
            delay(1_500)
            println("po $code wifi=$wifi: ${c.shell("dumpsys window | grep mCurrentFocus").stdout.trim()} ${p.lines { true }.filter { it.startsWith("PRE $code") }}")
        }
        assertTrue("$missing", (missing - setOf(Keys.VOLUME_UP, Keys.VOLUME_DOWN, Keys.MUTE)).isEmpty())
    }

    @Test fun `tekst w kolejnosci pisania`() = withRemote { _, p, r ->
        withTimeout(10_000) { r.field.first { it != null } }
        val start = System.nanoTime()
        r.edit(0, "Zażółć 🎬")
        r.edit(2, "ń")
        r.edit(1, "")
        r.edit(0, "ń!")
        println("4 zmiany: ${(System.nanoTime() - start) / 1_000_000} ms")
        assertTrue(p.lines { "TEXT[Zażółćń!]" in it }.last { it.startsWith("TEXT") } == "TEXT[Zażółćń!]")
        val long = "Długi tekst ze schowka. ".repeat(80)
        r.edit(0, long)
        assertTrue("długi tekst", p.lines { l -> l.any { "TEXT[Zażółćń!$long]" == it } }.any { it == "TEXT[Zażółćń!$long]" })
    }

    @Test fun `zasilanie usypia i budzi bez restartu`() = withRemote { c, _, r ->
        suspend fun awake() = "Awake" in c.shell("dumpsys power | grep -m1 mWakefulness=").stdout
        suspend fun until(on: Boolean) = withTimeout(10_000) { while (awake() != on) delay(200) }
        val system = c.shell("pidof system_server").stdout
        r.key(Keys.POWER, KeyDirection.CLICK)
        until(false)
        withTimeout(5_000) { r.isOn.first { !it } }
        r.key(Keys.POWER, KeyDirection.CLICK)
        until(true)
        withTimeout(5_000) { r.isOn.first { it } }
        repeat(5) {
            r.key(Keys.POWER, KeyDirection.CLICK)
            r.key(Keys.HOME, KeyDirection.CLICK)
            delay(1_000)
            c.shell("input keyevent 224")
            until(true)
        }
        assertEquals(system, c.shell("pidof system_server").stdout)
    }

    @Test fun `obcy telefon musi sie sparowac`() = withRemote { _, _, _ ->
        val error = runCatching { WifiRemote.connect("127.0.0.1", AdbKey.generate(), "00".repeat(32), port = port).close() }.exceptionOrNull()
        println("obcy: $error / ${error?.cause}")
        assertTrue("$error", error is RemoteNotPairedException)
    }

    @Test fun `pilot bluetooth jako urzadzenie w jadrze`() = withDevice { c ->
        assumeTrue("brak polecenia hid", c.shell("ls /system/bin/hid").isSuccess)
        fun json(data: ByteArray) = data.joinToString(",", "[", "]") { (it.toInt() and 0xff).toString() }
        fun report(r: HidRemote.Report) = """{"id":1,"command":"report","report":${json(byteArrayOf(r.id.toByte()) + r.data)}}"""
        fun pause(ms: Int) = """{"id":1,"command":"delay","duration":$ms}"""
        suspend fun play(commands: List<String>) {
            val register = """{"id":1,"command":"register","name":"Pilot","vid":4660,"pid":22136,"bus":"bluetooth","descriptor":${json(HidRemote.DESCRIPTOR)}}"""
            val script = (listOf(register, pause(3_000)) + commands + pause(500)).joinToString("\n")
            c.shell("cat > /data/local/tmp/pilot.json <<'KONIEC'\n$script\nKONIEC")
            c.shell("hid /data/local/tmp/pilot.json; rm /data/local/tmp/pilot.json", 60_000)
        }
        val p = Probe(c)
        p.open()
        play(HidRemote.type("Ala ma 2 \"koty\"! ~\\|{}").flatMap { listOf(report(it), pause(15)) })
        assertTrue("tekst", "TEXT[Ala ma 2 \"koty\"! ~\\|{}]" in p.lines { "TEXT[Ala ma 2 \"koty\"! ~\\|{}]" in it })

        // Te klawisze otwierają inne okna albo obsługuje je sam system.
        val codes = (HidRemote.supported - setOf(Keys.HOME, Keys.POWER, Keys.SLEEP, Keys.APP_SWITCH, Keys.BACK, Keys.SEARCH, Keys.GUIDE)).toList()
        p.open(button = true)
        play(HidRemote.mouse(300, 200, 0, false).map(::report) + pause(300) + codes.flatMap { listOf(report(HidRemote.press(it)!!), pause(40), report(HidRemote.release(it)!!), pause(100)) } + report(HidRemote.press(Keys.BACK)!!) + pause(50) + report(HidRemote.release(Keys.BACK)!!))
        val lines = p.lines { l -> l.any { it.startsWith("PRE 4 a") } }
        val missing = codes.filter { code -> lines.none { it.startsWith("PRE $code a1") } }
        println("Bluetooth, nie dotarły: $missing")
        assertTrue("mysz", lines.any { "src2002" in it })
        assertTrue("$missing", (missing - setOf(Keys.VOLUME_UP, Keys.VOLUME_DOWN, Keys.MUTE)).isEmpty())
    }
}
