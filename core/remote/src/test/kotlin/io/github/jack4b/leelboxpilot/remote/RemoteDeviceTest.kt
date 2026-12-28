package io.github.jack4b.leelboxpilot.remote

import io.github.jack4b.leelboxpilot.adb.AdbConnection
import io.github.jack4b.leelboxpilot.adb.AdbKey
import io.github.jack4b.leelboxpilot.adb.shell
import io.github.jack4b.leelboxpilot.tools.Keys
import io.github.jack4b.leelboxpilot.tools.Probe
import io.github.jack4b.leelboxpilot.tools.withDevice
import kotlinx.coroutines.delay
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
                if (attempt == 20) throw e
                delay(500)
            }
        }
        remote!!.use { r ->
            probe.open(button)
            block(c, probe, r)
        }
    }

    @Test fun `strzalki i przytrzymanie`() = withRemote { c, p, r ->
        r.key(Keys.DOWN, KeyDirection.CLICK)
        r.key(Keys.LEFT, KeyDirection.DOWN); r.key(Keys.LEFT, KeyDirection.UP)
        r.key(Keys.RIGHT, KeyDirection.DOWN); delay(1_200); r.key(Keys.RIGHT, KeyDirection.UP)
        val lines = p.lines { "PRE 22 a1 r0 longfalse" in it }
        println(lines.joinToString("\n"))
        println("stan: on=${r.isOn.value} app=${r.app.value} field=${r.field.value} vol=${r.volume.value}")
        println(c.shell("dumpsys input | grep -iE 'device [0-9-]+:|virtual|remote' | head -20").stdout)
        assertTrue(lines.toString(), "PRE 20 a1 r0 longfalse" in lines)
        assertTrue(lines.toString(), lines.any { it.startsWith("PRE 22 a0 r3") })
    }

    @Test fun `OK klika przycisk`() = withRemote(button = true) { _, p, r ->
        p.lines { "FOCUS true" in it }
        r.key(Keys.OK, KeyDirection.DOWN); r.key(Keys.OK, KeyDirection.UP)
        assertTrue("CLICK" in p.lines { "CLICK" in it })
        p.mark()
        r.key(Keys.OK, KeyDirection.DOWN); delay(900); r.key(Keys.OK, KeyDirection.UP)
        val lines = p.lines { l -> l.any { it.startsWith("PRE 23 a1") } }
        println(lines)
        assertEquals(1, lines.count { it == "LONGCLICK" })
    }

    @Test fun `tekst po polsku`() = withRemote { c, p, r ->
        delay(1_500)
        println("pole: ${r.field.value} ${r.app.value}")
        r.text("Zażółć 🎬")
        delay(1_500)
        println("pole po tekście: ${r.field.value}")
        repeat(2) { r.key(Keys.DELETE, KeyDirection.CLICK) }
        r.text("ń")
        delay(1_500)
        println("pole na końcu: ${r.field.value}")
        println(p.lines { false }.joinToString("\n"))
        println(c.shell("logcat -d -t 300 | grep -iE 'atv|remote|ime' | tail -60").stdout)
    }

    @Test fun `usypianie i budzenie`() = withRemote { c, _, r ->
        suspend fun state() = c.shell("dumpsys power | grep -m1 mWakefulness=").stdout.trim()
        for (key in listOf(Keys.SLEEP, Keys.WAKEUP, Keys.SLEEP, Keys.POWER, Keys.POWER, Keys.HOME)) {
            r.key(key, KeyDirection.CLICK)
            delay(2_500)
            println("po $key: ${state()} on=${r.isOn.value} zamknięte=${r.isClosed} ${c.shell("dumpsys window | grep mCurrentFocus").stdout.trim()}")
        }
        c.shell("input keyevent 224")
    }

    @Test fun `pilot bluetooth jako urzadzenie w jadrze`() = withDevice { c ->
        assumeTrue("brak polecenia hid", c.shell("ls /system/bin/hid").isSuccess)
        val p = Probe(c)
        p.open()
        fun json(data: ByteArray) = data.joinToString(",", "[", "]") { (it.toInt() and 0xff).toString() }
        fun report(r: HidRemote.Report) = """{"id":1,"command":"report","report":${json(byteArrayOf(r.id.toByte()) + r.data)}}"""
        fun pause(ms: Int) = """{"id":1,"command":"delay","duration":$ms}"""
        val codes = HidRemote.supported - setOf(Keys.HOME, Keys.POWER, Keys.SLEEP, Keys.APP_SWITCH, Keys.BACK)
        val commands = listOf(
            """{"id":1,"command":"register","name":"Pilot","vid":6353,"pid":11328,"bus":"bluetooth","descriptor":${json(HidRemote.DESCRIPTOR)}}""",
            pause(3_000),
        ) + HidRemote.type("Ala ma 2 \"koty\"! ~\\|{}").flatMap { listOf(report(it), pause(15)) } +
            codes.flatMap { listOf(report(HidRemote.press(it)!!), pause(30), report(HidRemote.release(it)!!), pause(60)) } +
            HidRemote.mouse(300, 200, 0, false).map(::report) + pause(500) +
            listOf(report(HidRemote.press(Keys.BACK)!!), pause(50), report(HidRemote.release(Keys.BACK)!!), pause(500))
        val script = commands.joinToString("\n")
        c.shell("cat > /data/local/tmp/pilot.json <<'KONIEC'\n$script\nKONIEC")
        c.shell("logcat -c")
        println(c.shell("ls -l /dev/uhid; id; wc /data/local/tmp/pilot.json; head -c 300 /data/local/tmp/pilot.json; (sleep 2.5; getevent -pl; dumpsys input | grep -A25 'Pilot') & hid /data/local/tmp/pilot.json; wait; rm /data/local/tmp/pilot.json", 60_000).stdout)
        println(c.shell("logcat -d | grep -iE 'hid|EventHub|InputReader|InputDispatcher' | tail -60; dmesg 2>&1 | grep -iE 'hid|input' | tail -20").stdout)
        val lines = p.lines { l -> l.any { it.startsWith("PRE 4 a1") } }
        val seen = lines.mapNotNull { Regex("PRE (\\d+) a0 .*").matchEntire(it)?.groupValues?.get(1)?.toInt() }.toSet()
        println("Nie dotarły do aplikacji: ${codes - seen}; mysz: ${lines.any { "src2002" in it }}")
        println(lines.filter { it.startsWith("TEXT") }.takeLast(3))
        assertTrue("TEXT[Ala ma 2 \"koty\"! ~\\|{}]" in lines)
    }
}
