package io.github.jack4b.leelboxpilot.remote

import io.github.jack4b.leelboxpilot.adb.AdbKey
import io.github.jack4b.leelboxpilot.adb.PublicAddressException
import io.github.jack4b.leelboxpilot.tools.Keys
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.security.auth.x500.X500Principal

private const val HOST = "127.0.0.1"

class RemoteTest {
    private val key = AdbKey.generate()

    private suspend fun FakeTvRemote.pairPhone(): String =
        WifiPairing.start(HOST, key, "Telefon", port = pairingPort).use { p -> p.finish(code!!) }

    private suspend fun until(condition: () -> Boolean) = withTimeout(5_000) { while (!condition()) delay(10) }

    @Test fun `parowanie i sterowanie`() = runBlocking {
        FakeTvRemote().use { tv ->
            val pin = tv.pairPhone()
            assertEquals("pair Telefon", tv.events.single())
            WifiRemote.connect(HOST, key, pin, port = tv.port).use { r ->
                r.key(Keys.UP, KeyDirection.DOWN)
                r.key(Keys.UP, KeyDirection.UP)
                r.field.first { it != null }
                r.edit(0, "Zażółć 🎬")
                until { tv.events.size == 4 && tv.pongs == 1 }
                assertEquals(listOf("key 19 1", "key 19 2", "text Zażółć 🎬 4/9"), tv.events.drop(1))
                assertEquals(TvVolume(15, 100, false), r.volume.value)
                assertEquals("com.example.probe", r.app.value)
                assertTrue(r.isOn.value)
                tv.dropClient()
                assertNotNull(withTimeout(5_000) { r.closed.await() })
            }
        }
    }

    @Test fun `tekst nie wyprzedza kasowania`() = runBlocking {
        FakeTvRemote().use { tv ->
            WifiRemote.connect(HOST, key, tv.pairPhone(), port = tv.port).use { r ->
                r.field.first { it != null }
                r.edit(0, "Zażółć 🎬")
                r.edit(2, "ń")
                r.edit(1, "")
                r.edit(0, "ń!")
                assertEquals("Zażółćń!", tv.screen)
            }
        }
    }

    @Test fun `nazwa TV pochodzi z certyfikatu`() {
        fun name(subject: String) = WifiPairing.nameOf(X500Principal(subject, mapOf("DNQ" to "2.5.4.46")))
        assertEquals("AOSP TV on x86", name("DNQ=sdk_google_atv/emulator_x86/AOSP TV on x86, CN=atvremote/01:00:00:BB:BB:BB"))
        assertEquals("SHIELD Android TV", name("CN=atvremote/darcy/darcy/SHIELD Android TV/01:00:00:BB:BB:BB"))
        assertEquals("Salon, góra", name("CN=\"atvremote/a/b/Salon, góra/01:00:00:BB:BB:BB\""))
        assertEquals("", name("CN=inne"))
    }

    @Test fun `literowka w kodzie nie konczy parowania`() = runBlocking {
        FakeTvRemote().use { tv ->
            WifiPairing.start(HOST, key, "Telefon", port = tv.pairingPort).use { p ->
                listOf("", "12345", "XYZ123", tv.code!!.dropLast(1) + "0").forEach { bad ->
                    assertThrows(bad, WrongCodeException::class.java) { runBlocking { p.finish(bad) } }
                }
                p.finish(" " + tv.code!!.lowercase())
            }
        }
        Unit
    }

    @Test fun `obcy telefon i podmieniony TV`() = runBlocking {
        FakeTvRemote().use { tv ->
            val pin = tv.pairPhone()
            assertThrows(RemoteNotPairedException::class.java) { runBlocking { WifiRemote.connect(HOST, key, "00".repeat(32), port = tv.port) } }
            tv.forgetPhones()
            assertThrows(RemoteNotPairedException::class.java) { runBlocking { WifiRemote.connect(HOST, key, pin, port = tv.port) } }
        }
        Unit
    }

    @Test fun `zacieta usluga pilota nie wstrzymuje laczenia bez konca`() = runBlocking {
        FakeTvRemote().use { tv ->
            val pin = tv.pairPhone()
            tv.stuck = true
            val error = withTimeout(20_000) { runCatching { WifiRemote.connect(HOST, key, pin, port = tv.port) }.exceptionOrNull() }
            assertTrue("$error", error is RemoteClosedException)
        }
    }

    @Test fun `nigdy poza siec lokalna`() {
        assertThrows(PublicAddressException::class.java) { runBlocking { WifiRemote.connect("8.8.8.8", key, "") } }
        assertThrows(PublicAddressException::class.java) { runBlocking { WifiPairing.start("8.8.8.8", key, "") } }
    }

    @Test fun `format wiadomosci`() {
        val m = ProtoMessage.parse(proto { int(1, 300); string(2, "ą"); message(3) { int(1, 1) }; int(4, -1) })
        assertEquals(300, m.int(1))
        assertEquals("ą", m.string(2))
        assertEquals(1, m.message(3)!!.int(1))
        assertEquals(-1, m.int(4))
        assertNull(m.message(9))
        listOf(byteArrayOf(0x12, 0x7f, 1), byteArrayOf(0x08), byteArrayOf(0x0b), ByteArray(12) { -1 }).forEach { broken ->
            assertThrows(RemoteProtocolException::class.java) { ProtoMessage.parse(broken) }
        }
    }

    @Test fun `raporty bluetooth`() {
        fun hex(r: HidRemote.Report?) = r!!.data.joinToString("") { "%02x".format(it) }
        assertEquals("0000520000000000", hex(HidRemote.press(Keys.UP)))
        assertEquals("0000000000000000", hex(HidRemote.release(Keys.UP)))
        assertEquals("2402", hex(HidRemote.press(Keys.BACK)))
        assertNull(HidRemote.press(Keys.HDMI_1))
        assertEquals(listOf("0200040000000000", "0000000000000000", "02001e0000000000", "0000000000000000"), HidRemote.type("A!").map(::hex))
        assertEquals(95, (' '..'~').onEach { HidRemote.type(it.toString()) }.count())
        assertEquals(listOf("017f8100", "0149ff00"), HidRemote.mouse(200, -128, 0, true).map(::hex))
    }

    @Test fun `rozmiar paczki 100 ms i surowy format pola 31`() {
        assertEquals(1_600, voiceChunkSize(8_000))
        assertEquals(3_200, voiceChunkSize(16_000))
        assertEquals(9_600, voiceChunkSize(48_000))
        val pcm = ByteArray(1_600) { if (it % 2 == 0) 1 else 2 }
        // Tag pola 31 (wire type 2) to 0xfa 0x01, długość 1600 to 0xc0 0x0c, dalej bezpośrednio surowe próbki PCM.
        val encoded = proto { bytes(31, pcm) }
        assertEquals("fa01c00c", encoded.copyOf(4).joinToString("") { "%02x".format(it) })
        assertTrue(pcm.contentEquals(encoded.copyOfRange(4, encoded.size)))
    }

    @Test fun `strumien glosowy po wifi`() = runBlocking {
        FakeTvRemote().use { tv ->
            WifiRemote.connect(HOST, key, tv.pairPhone(), port = tv.port).use { r ->
                assertTrue(r.supportsVoice)
                val session = r.startVoice(timeoutMs = 2_000)
                assertNotNull(session)
                assertEquals(16_000, session!!.sampleRate)
                assertEquals(3_200, session.chunkSize)
                // 7001 bajtów: dwie pełne paczki po 3200 B + 600 B ogona przy finish() (nieparzysty bajt odrzucony).
                val samples = ByteArray(7_001) { (it and 0x7f).toByte() }
                assertTrue(session.send(samples))
                session.finish()
                until { tv.events.any { it.startsWith("voice_end ") } }
                assertEquals(
                    listOf("key 84 3", "voice_begin 1 16000/16/2", "voice_payload 3200", "voice_payload 3200", "voice_payload 600", "voice_end 1"),
                    tv.events.filterNot { it.startsWith("pair ") },
                )
                val received = tv.voiceBytes.toByteArray()
                assertEquals(7_000, received.size)
                assertTrue(samples.copyOf(7_000).contentEquals(received))
            }
        }
    }

    @Test fun `brak obslugi glosu zwraca null`() = runBlocking {
        FakeTvRemote().use { tv ->
            tv.voiceEnabled = false
            WifiRemote.connect(HOST, key, tv.pairPhone(), port = tv.port).use { r ->
                assertTrue(!r.supportsVoice)
                assertNull(r.startVoice())
            }
        }
        FakeTvRemote().use { tv ->
            tv.voiceReply = false
            WifiRemote.connect(HOST, key, tv.pairPhone(), port = tv.port).use { r ->
                assertTrue(r.supportsVoice)
                assertNull(r.startVoice(timeoutMs = 150))
            }
        }
    }

    @Test fun `spozniona odpowiedz na anulowane szukanie nie wlacza mikrofonu`() = runBlocking {
        FakeTvRemote().use { tv ->
            tv.voiceDelayMs = 400
            WifiRemote.connect(HOST, key, tv.pairPhone(), port = tv.port).use { r ->
                assertNull(r.startVoice(timeoutMs = 100))
                until { "voice_end 1" in tv.events }
                assertNull(r.voiceRequest.value)
                assertTrue(tv.events.none { it.startsWith("voice_begin ") })
                // Następna prośba przychodzi już od aplikacji na TV.
                tv.requestVoiceFromTv(60, "ar.tvplayer.tv")
                val request = withTimeout(5_000) { r.voiceRequest.first { it != null } }!!
                assertTrue(request.isFresh())
                assertTrue(!request.isFresh(request.receivedAtNanos + 60_000_000_000L))
            }
        }
    }

    @Test fun `tv moze zakonczyc sesje glosowa przez pole 31`() = runBlocking {
        FakeTvRemote().use { tv ->
            WifiRemote.connect(HOST, key, tv.pairPhone(), port = tv.port).use { r ->
                val first = r.startVoice(timeoutMs = 2_000)!!
                assertTrue(!first.isEnded)
                assertNull("druga sesja podczas pierwszej", r.startVoice(timeoutMs = 100))
                tv.endVoiceFromTv(first.sessionId)
                until { first.isEnded }
                assertTrue("po zakończeniu przez TV nie wysyła już próbek", !first.send(ByteArray(3_200)))
                first.finish()
                delay(50)
                assertTrue("nie odsyła voice_end po zakończeniu przez TV", tv.events.none { it == "voice_end 1" })
                val second = r.startVoice(sampleRate = WifiRemote.VOICE_FALLBACK_SAMPLE_RATE, timeoutMs = 2_000)
                assertNotNull("kolejna sesja po zakończeniu przez TV", second)
                assertEquals(8_000, second!!.sampleRate)
                second.finish()
                until { "voice_end 2" in tv.events }
                assertTrue("voice_begin 2 8000/16/2" in tv.events)
            }
        }
    }

    @Test fun `aplikacja na tv sama prosi o mikrofon np tivimate youtube spotify`() = runBlocking {
        val repeated = ProtoMessage.parse(proto { string(2, "ar.tvplayer.tv"); string(2, "com.google.android.katniss") })
        assertEquals(listOf("ar.tvplayer.tv", "com.google.android.katniss"), repeated.strings(2))

        FakeTvRemote().use { tv ->
            WifiRemote.connect(HOST, key, tv.pairPhone(), port = tv.port).use { r ->
                tv.requestVoiceFromTv(42, "ar.tvplayer.tv")
                val req = withTimeout(5_000) { r.voiceRequest.first { it != null } }!!
                assertEquals(42, req.sessionId)
                assertEquals(listOf("ar.tvplayer.tv"), req.packages)

                val session = r.acceptVoice(req)!!
                assertNull("przyjęcie czyści oczekującą prośbę", r.voiceRequest.value)
                assertTrue(session.initiatedByTv)
                assertEquals(listOf("ar.tvplayer.tv"), session.packages)
                assertTrue(session.send(ByteArray(3_200) { 7 }))
                session.finish()
                until { "voice_end 42" in tv.events }
                // Bez wysyłania KEYCODE_SEARCH — sesję rozpoczęło samo TV.
                assertEquals(
                    listOf("voice_begin 42 16000/16/2", "voice_payload 3200", "voice_end 42"),
                    tv.events.filterNot { it.startsWith("pair ") },
                )
            }
        }
    }

    @Test fun `odrzucenie i wygasniecie prosby o mikrofon oraz ponowne uzycie w startVoice`() = runBlocking {
        FakeTvRemote().use { tv ->
            WifiRemote.connect(HOST, key, tv.pairPhone(), port = tv.port).use { r ->
                // 1. TV przerywa prośbę zanim telefon ją przyjmie.
                tv.requestVoiceFromTv(50, "com.google.android.youtube.tv")
                withTimeout(5_000) { r.voiceRequest.first { it?.sessionId == 50 } }
                tv.endVoiceFromTv(50)
                withTimeout(5_000) { r.voiceRequest.first { it == null } }

                // 2. Lokalna odmowa nie zamyka sesji na TV (fizyczny pilot działa dalej).
                tv.requestVoiceFromTv(51, "com.spotify.tv.android")
                withTimeout(5_000) { r.voiceRequest.first { it?.sessionId == 51 } }
                r.dismissVoiceRequest(51)
                assertNull(r.voiceRequest.value)
                delay(50)
                assertTrue(tv.events.none { it == "voice_end 51" })

                // 3. Kliknięcie mikrofonu w aplikacji przy już oczekującej prośbie TV przejmuje ją bez ponownego KEYCODE_SEARCH.
                tv.requestVoiceFromTv(52, "ar.tvplayer.tv")
                withTimeout(5_000) { r.voiceRequest.first { it?.sessionId == 52 } }
                val reused = r.startVoice(timeoutMs = 1_000)!!
                assertEquals(52, reused.sessionId)
                assertTrue(reused.initiatedByTv)
                reused.finish()
                until { "voice_end 52" in tv.events }
                assertTrue(tv.events.none { it.startsWith("key 84 ") })
            }
        }
    }

    @Test fun `otwieranie linku w aplikacji na tv przez wifi bez adb`() = runBlocking {
        FakeTvRemote().use { tv ->
            WifiRemote.connect(HOST, key, tv.pairPhone(), port = tv.port).use { r ->
                assertTrue(r.supportsAppLinks)
                r.openLink("https://youtu.be/dQw4w9WgXcQ")
                until { "app_link https://youtu.be/dQw4w9WgXcQ" in tv.events }
            }
        }
    }
}
