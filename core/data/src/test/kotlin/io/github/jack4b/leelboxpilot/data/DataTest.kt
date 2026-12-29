package io.github.jack4b.leelboxpilot.data

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import org.robolectric.RuntimeEnvironment
import app.cash.turbine.test
import io.github.jack4b.leelboxpilot.adb.FakeAdbd
import io.github.jack4b.leelboxpilot.adb.testTls
import io.github.jack4b.leelboxpilot.remote.FakeTvRemote
import io.github.jack4b.leelboxpilot.remote.HidRemote
import io.github.jack4b.leelboxpilot.tools.FakeTv
import io.github.jack4b.leelboxpilot.tools.Keys
import io.github.jack4b.leelboxpilot.tools.TextDelta
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.GeneralSecurityException

private object XorSealer : Sealer {
    private fun flip(data: ByteArray) = ByteArray(data.size) { (data[it].toInt() xor 0x5a).toByte() }
    override fun seal(plain: ByteArray) = flip(plain)
    override fun open(sealed: ByteArray) = flip(sealed)
}

private class TestLan(override var isPermitted: Boolean = true, override var isAvailable: Boolean = true) : LanAccess {
    override val changes: Flow<Boolean> = emptyFlow()
    override fun newSocket() = Socket()
    override fun discover(): Flow<DiscoveredDevice> = emptyFlow()
    override fun scan(): Flow<ScanProgress> = emptyFlow()
}

@RunWith(RobolectricTestRunner::class)
class LinkTest {
    @get:Rule val tmp = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val db = PilotDatabase.inMemory(RuntimeEnvironment.getApplication())
    private val lan = TestLan()
    private val settings = MutableStateFlow(AppSettings())
    private val link by lazy { LinkManager(scope, KeyVault(tmp.root, XorSealer), lan, db.profiles(), settings, testTls, { throw IOException("brak pomocnika") }) }

    @After fun close() { scope.cancel(); db.close() }

    private suspend fun connected() = withTimeout(10_000) { link.state.first { it is LinkState.Connected } as LinkState.Connected }
    private suspend fun failed() = withTimeout(10_000) { link.state.first { it is LinkState.Disconnected && it.error != null } as LinkState.Disconnected }

    @Test fun `modul wlaczony w 1_1_0 zostaje po aktualizacji`() = runBlocking {
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val file = File.createTempFile("ustawienia", ".preferences_pb").apply { delete() }
        try {
            val store = PreferenceDataStoreFactory.create(scope = scope) { file }
            val settings = SettingsStore(store)
            assertEquals(emptySet<String>(), settings.settings.first().modules)
            store.edit { it[booleanPreferencesKey("leelbox_module")] = true }
            assertEquals(setOf("leelbox_l1"), settings.settings.first().modules)
            settings.setModule("inny", true)
            settings.setModule("leelbox_l1", false)
            assertEquals(setOf("inny"), settings.settings.first().modules)
        } finally {
            scope.cancel()
            file.delete()
        }
    }

    @Test fun `polaczenie zapisuje profil a kolejne uruchomienie laczy samo`() = runBlocking {
        FakeTv().use { tv ->
            link.connect(" 127.0.0.1 ", tv.adbd.port)
            val profile = connected().link.profile
            assertEquals("TV Box 4K", profile.name)
            assertNotNull(profile.identity)
            assertEquals(profile, db.profiles().last())
            link.disconnect()
            assertNull(link.link)
            link.autoConnect()
            assertEquals(profile.id, connected().link.profile.id)
        }
    }

    @Test fun `zerwane polaczenie wraca samo`() = runBlocking {
        FakeTv().use { tv ->
            link.connect("127.0.0.1", tv.adbd.port)
            val first = connected().link
            tv.adbd.dropClient()
            withTimeout(5_000) { link.state.first { it is LinkState.Disconnected && it.retryInMs != null } }
            link.retryNow()
            assertTrue(connected().link !== first)
        }
    }

    @Test fun `inne urzadzenie pod znanym adresem wymaga zgody`() = runBlocking {
        FakeTv(serial = "NOWE").use { tv ->
            val known = DeviceProfile(name = "Salon", host = "127.0.0.1", port = tv.adbd.port, identity = "STARE|L1", lastConnected = 1)
            link.connect(known.copy(id = db.profiles().save(known)))
            assertEquals(LinkError.DIFFERENT_DEVICE, failed().error)
            link.acceptDifferentDevice(db.profiles().last()!!)
            assertTrue("NOWE" in connected().link.specs.identity)
            assertEquals(1, db.profiles().all().first().size)
        }
    }

    @Test fun `powody niepowodzenia sa rozrozniane`() = runBlocking {
        val closed = ServerSocket(0).use { it.localPort }
        link.connect("127.0.0.1", closed)
        failed().let { assertEquals(LinkError.UNREACHABLE, it.error); assertNull("ręczna próba nie ponawia się sama", it.retryInMs) }
        link.connect("8.8.8.8", 5555)
        withTimeout(5_000) { link.state.first { it is LinkState.Disconnected && it.error == LinkError.PUBLIC_ADDRESS } }
        lan.isAvailable = false
        link.connect("127.0.0.1", closed)
        withTimeout(5_000) { link.state.first { it is LinkState.Disconnected && it.error == LinkError.NO_LAN } }
        lan.isPermitted = false
        link.connect("127.0.0.1", closed)
        withTimeout(5_000) { link.state.first { it is LinkState.Disconnected && it.error == LinkError.NO_PERMISSION } }
        Unit
    }

    @Test fun `odmowa na TV jest osobnym bledem`() = runBlocking {
        FakeTv(FakeAdbd.Auth.REJECT).use { tv ->
            link.connect("127.0.0.1", tv.adbd.port)
            assertEquals(LinkError.NOT_APPROVED, failed().error)
        }
    }

    @Test fun `automatyczne laczenie mozna wylaczyc`() = runBlocking {
        db.profiles().save(DeviceProfile(name = "Salon", host = "127.0.0.1", port = 1, lastConnected = 1))
        settings.value = AppSettings(autoConnect = false)
        link.state.test {
            assertEquals(LinkState.Disconnected(), awaitItem())
            link.autoConnect()
            expectNoEvents()
        }
    }

    @Test fun `kopii bazowej nie da sie usunac`() = runBlocking {
        val dao = db.snapshots()
        val base = dao.add(SnapshotRecord(device = "d", time = 1, isBase = true, packageCount = 1, json = "{}"))
        val other = dao.add(SnapshotRecord(device = "d", time = 2, isBase = false, packageCount = 1, json = "{}"))
        dao.delete(base)
        dao.delete(other)
        assertEquals(listOf(base), dao.list("d").first().map { it.id })
        assertEquals(base, dao.base("d")!!.id)
    }
}

@RunWith(RobolectricTestRunner::class)
class KeyVaultTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun `klucz jest zaszyfrowany i przezywa restart`() = runBlocking {
        val key = KeyVault(tmp.root, XorSealer).key()
        val stored = File(tmp.root, "adb.key").readBytes()
        assertFalse(stored.contentEquals(key.encoded()))
        assertArrayEquals(key.encoded(), KeyVault(tmp.root, XorSealer).key().encoded())
    }

    @Test fun `utrata klucza Keystore daje nowy klucz zamiast awarii`() = runBlocking {
        val old = KeyVault(tmp.root, XorSealer).key()
        val broken = object : Sealer by XorSealer {
            override fun open(sealed: ByteArray): ByteArray = throw GeneralSecurityException()
        }
        assertFalse(old.encoded().contentEquals(KeyVault(tmp.root, broken).key().encoded()))
        File(tmp.root, "adb.key").writeBytes(byteArrayOf(1, 2, 3))
        assertNotNull(KeyVault(tmp.root, XorSealer).key())
    }

    @Test fun `reset tworzy nowy klucz`() = runBlocking {
        val vault = KeyVault(tmp.root, XorSealer)
        val old = vault.key().encoded()
        vault.reset()
        assertFalse(old.contentEquals(vault.key().encoded()))
    }
}

class RemoteInputTest {
    internal class FakeDriver(override val supportsUnicode: Boolean = true) : InputDriver {
        override val supportsMouse = true
        val log = java.util.concurrent.CopyOnWriteArrayList<String>()
        var screen = ""
        @Volatile var gate: CompletableDeferred<Unit>? = null
        @Volatile var fails = false
        override suspend fun click(code: Int) { log += "click $code" }
        override suspend fun press(code: Int) { log += "down $code" }
        override suspend fun release(code: Int) { log += "up $code" }
        override suspend fun power() { log += "power" }
        override suspend fun apply(delta: TextDelta) {
            gate?.await()
            if (fails) throw IOException("padło")
            log += "text"
            // Klawisz Delete na TV usuwa cały znak, także emoji złożone z dwóch jednostek UTF-16.
            screen = screen.substring(0, screen.offsetByCodePoints(screen.length, -delta.deletions)) + delta.insertion
        }
        override suspend fun mouse(dx: Int, dy: Int, wheel: Int, pressed: Boolean) { log += "mouse $dx $dy $wheel $pressed" }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @After fun close() = scope.cancel()

    private suspend fun RemoteInput.awaitText(status: TextStatus) = withTimeout(5_000) { textStatus.first { it == status } }

    @Test fun `szybkie pisanie zlewa sie w mniej wysylek a tresc sie zgadza`() = runBlocking {
        val driver = FakeDriver().apply { gate = CompletableDeferred() }
        val input = RemoteInput(scope) { driver }
        val text = "Zażółć gęślą jaźń 🎬"
        text.indices.forEach { input.setText(text.take(it + 1)) }
        driver.gate!!.complete(Unit)
        input.awaitText(TextStatus.SYNCED)
        assertEquals(text, driver.screen)
        assertTrue(driver.log.toString(), driver.log.size <= 3)
        input.setText("Zażółć")
        input.awaitText(TextStatus.SYNCED)
        assertEquals("Zażółć", driver.screen)
    }

    @Test fun `przytrzymana glosnosc rosnie az do puszczenia`() = runBlocking {
        val driver = FakeDriver()
        val input = RemoteInput(scope) { driver }
        input.press(Keys.VOLUME_UP); input.release(Keys.VOLUME_UP); input.click(Keys.OK)
        withTimeout(5_000) { while ("click ${Keys.OK}" !in driver.log) kotlinx.coroutines.delay(5) }
        assertEquals("krótkie stuknięcie to jeden krok", listOf("click ${Keys.VOLUME_UP}", "click ${Keys.OK}"), driver.log.toList())

        driver.log.clear()
        input.press(Keys.VOLUME_DOWN)
        withTimeout(5_000) { while (driver.log.size < 6) kotlinx.coroutines.delay(5) }
        input.release(Keys.VOLUME_DOWN); input.click(Keys.OK)
        withTimeout(5_000) { while ("click ${Keys.OK}" !in driver.log) kotlinx.coroutines.delay(5) }
        kotlinx.coroutines.delay(400)
        assertEquals("nic nie nadbiega po puszczeniu", "click ${Keys.OK}", driver.log.last())
        assertEquals(setOf("click ${Keys.VOLUME_DOWN}"), driver.log.dropLast(1).toSet())
    }

    @Test fun `nowe pole nie kasuje tekstu poprzedniego`() = runBlocking {
        val driver = FakeDriver().apply { gate = CompletableDeferred() }
        val input = RemoteInput(scope) { driver }
        input.setText("login")
        while (input.textStatus.value != TextStatus.SENDING) kotlinx.coroutines.delay(5)
        kotlinx.coroutines.delay(50)
        input.newField()
        driver.gate!!.complete(Unit)
        input.setText("ab")
        input.awaitText(TextStatus.SYNCED)
        assertEquals("loginab", driver.screen)
    }

    @Test fun `bez pomocnika litery sa upraszczane i widac to w stanie`() = runBlocking {
        val driver = FakeDriver(supportsUnicode = false)
        val input = RemoteInput(scope) { driver }
        input.setText("łąka")
        input.awaitText(TextStatus.SIMPLIFIED)
        assertEquals("laka", driver.screen)
    }

    @Test fun `nieudane wyslanie mozna ponowic bez zgubienia znakow`() = runBlocking {
        val driver = FakeDriver().apply { fails = true }
        val input = RemoteInput(scope) { driver }
        input.failures.test {
            input.setText("abc")
            assertEquals("padło", awaitItem().message)
        }
        driver.fails = false
        input.setText("abcd")
        input.awaitText(TextStatus.SYNCED)
        assertEquals("abcd", driver.screen)
    }

    @Test fun `przytrzymane zasilanie to jedno bezpieczne nacisniecie`() = runBlocking {
        val driver = FakeDriver()
        val input = RemoteInput(scope) { driver }
        input.press(Keys.POWER); input.release(Keys.POWER); input.click(Keys.OK)
        withTimeout(5_000) { while (driver.log.size < 2) kotlinx.coroutines.delay(5) }
        assertEquals(listOf("power", "click ${Keys.OK}"), driver.log.toList())
    }

    @Test fun `klawisze trzymaja kolejnosc a wolny ruch myszy nie ginie`() = runBlocking {
        val driver = FakeDriver()
        val input = RemoteInput(scope) { driver }
        input.press(Keys.LEFT); input.release(Keys.LEFT); input.click(Keys.OK)
        withTimeout(5_000) { while (driver.log.size < 3) kotlinx.coroutines.delay(5) }
        assertEquals(listOf("down ${Keys.LEFT}", "up ${Keys.LEFT}", "click ${Keys.OK}"), driver.log.toList())
        repeat(10) { input.moveMouse(0.3f, 0f); kotlinx.coroutines.delay(5) }
        input.mouseButton(true)
        withTimeout(5_000) { while (driver.log.none { it.endsWith("true") }) kotlinx.coroutines.delay(5) }
        val moved = driver.log.filter { it.startsWith("mouse") }.sumOf { it.split(' ')[1].toInt() }
        assertTrue("$moved", moved in 2..3)
    }
}

@RunWith(RobolectricTestRunner::class)
class WifiLinkTest {
    @get:Rule val tmp = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val db = PilotDatabase.inMemory(RuntimeEnvironment.getApplication())
    private val target = MutableStateFlow<String?>(null)
    private val vault by lazy { KeyVault(tmp.root, XorSealer) }

    @After fun close() { scope.cancel(); db.close() }

    private fun link(tv: FakeTvRemote) = WifiLink(scope, vault, TestLan(), db.wifiTvs(), target, "Telefon", tv.port, tv.pairingPort)
    private suspend fun WifiLink.connected() = withTimeout(10_000) { state.first { it is WifiState.Connected } as WifiState.Connected }
    private suspend fun WifiLink.pair(tv: FakeTvRemote) = finishPairing("127.0.0.1", startPairing(" 127.0.0.1 "), tv.code!!)

    @Test fun `parowanie laczy a zerwane polaczenie wraca samo`() = runBlocking {
        FakeTvRemote().use { tv ->
            val wifi = link(tv)
            wifi.pair(tv)
            val first = wifi.connected()
            assertEquals("Atrapa", first.tv.name)
            tv.dropClient()
            withTimeout(5_000) { wifi.state.first { it is WifiState.Failed } }
            assertTrue(wifi.connected().remote !== first.remote)
            wifi.stop()
            withTimeout(5_000) { wifi.state.first { it == WifiState.Off } }
            assertTrue(first.remote.isClosed)
        }
    }

    @Test fun `zapomniany telefon prosi o parowanie i przestaje probowac`() = runBlocking {
        FakeTvRemote().use { tv ->
            val wifi = link(tv)
            wifi.pair(tv)
            wifi.connected()
            tv.forgetPhones()
            tv.dropClient()
            withTimeout(10_000) { wifi.state.first { it is WifiState.Failed && it.error == LinkError.NOT_PAIRED } }
            wifi.pair(tv)
            wifi.connected()
            Unit
        }
    }

    @Test fun `klawisze nie ida do innego TV niz polaczone przez ADB`() = runBlocking {
        FakeTvRemote().use { tv ->
            val wifi = link(tv)
            wifi.pair(tv)
            wifi.connected()
            target.value = "192.168.1.99"
            withTimeout(5_000) { wifi.state.first { it == WifiState.Off } }
            target.value = "127.0.0.1"
            wifi.connected()
            Unit
        }
    }

    @Test fun `sterownik wysyla przytrzymanie tekst i bezpieczny wlacznik`() = runBlocking {
        FakeTvRemote().use { tv ->
            val wifi = link(tv)
            wifi.pair(tv)
            val driver = WifiDriver(wifi.connected().remote, null)
            tv.events.clear()
            val input = RemoteInput(scope) { driver }
            input.press(Keys.LEFT); input.release(Keys.LEFT)
            input.press(Keys.POWER); input.release(Keys.POWER); input.click(Keys.POWER)
            input.setText("ąb")
            withTimeout(5_000) { while (tv.events.none { it.startsWith("text") }) kotlinx.coroutines.delay(5) }
            assertEquals(listOf("key 21 1", "key 21 2", "key ${Keys.POWER} 3", "key ${Keys.POWER} 3"), tv.events.take(4))
            assertTrue(tv.events.last().startsWith("text ąb"))
            assertTrue("POWER nigdy przytrzymany", tv.events.none { it == "key ${Keys.POWER} 1" })
        }
    }

    @Test fun `klawisz spoza pilota idzie przez ADB`() = runBlocking {
        FakeTvRemote().use { tv ->
            val wifi = link(tv)
            wifi.pair(tv)
            val adb = RemoteInputTest.FakeDriver()
            var driver = WifiDriver(wifi.connected().remote, adb)
            tv.events.clear()
            driver.press(Keys.INFO); driver.release(Keys.INFO); driver.click(Keys.HDMI_1)
            assertEquals(listOf("down ${Keys.INFO}", "up ${Keys.INFO}", "click ${Keys.HDMI_1}"), adb.log)
            assertTrue(tv.events.isEmpty())
            driver = WifiDriver(wifi.connected().remote, null)
            assertFalse(driver.supports(Keys.INFO))
            val input = RemoteInput(scope) { driver }
            val failure = async(start = CoroutineStart.UNDISPATCHED) { input.failures.first() }
            input.click(Keys.INFO)
            assertTrue(withTimeout(5_000) { failure.await() } is MissingKeyException)
        }
    }
}

class BluetoothDriverTest {
    private class Output : HidOutput {
        override val state = MutableStateFlow(BluetoothState.CONNECTED)
        val sent = mutableListOf<HidRemote.Report>()
        override suspend fun send(report: HidRemote.Report) { sent += report }
    }

    private val output = Output()
    private val driver = BluetoothDriver(output, null)

    @Test fun `kazde nacisniecie konczy sie puszczeniem`() = runBlocking {
        driver.click(Keys.UP)
        driver.power()
        driver.apply(TextDelta(1, "aż"))
        assertFalse(driver.supports(Keys.INFO))
        assertThrows(MissingKeyException::class.java) { runBlocking { driver.click(Keys.INFO) } }
        output.sent.groupBy { it.id }.values.forEach { reports -> assertTrue(reports.last().data.all { it == 0.toByte() }) }
        assertEquals(2 + 2 + 2 + 4, output.sent.size)
    }
}

class SubnetScanTest {
    private fun scan(address: String, prefix: Int) = SubnetScan.hosts(InetAddress.getByName(address).address, prefix)

    @Test fun `skan obejmuje podsiec bez wlasnego adresu`() {
        val hosts = scan("192.168.1.50", 24).map { it.hostAddress }
        assertEquals(253, hosts.size)
        assertEquals("192.168.1.1", hosts.first())
        assertEquals("192.168.1.254", hosts.last())
        assertFalse("192.168.1.50" in hosts)
    }

    @Test fun `telefon nie proponuje samego siebie`() {
        assertTrue(isOwnAddress(InetAddress.getByName("127.0.0.1")))
        assertFalse(isOwnAddress(InetAddress.getByName("192.0.2.77")))
    }

    @Test fun `duza podsiec jest ograniczona`() {
        val hosts = scan("10.20.30.40", 8).map { it.hostAddress }
        assertEquals(1021, hosts.size)
        assertTrue("10.20.28.1" in hosts && "10.20.31.254" in hosts)
    }
}
