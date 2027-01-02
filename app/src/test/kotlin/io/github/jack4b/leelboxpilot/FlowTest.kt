package io.github.jack4b.leelboxpilot

import androidx.compose.ui.test.assertCountEquals
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import app.cash.turbine.test
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import io.github.jack4b.leelboxpilot.data.DiscoveryKind
import io.github.jack4b.leelboxpilot.data.LinkState
import io.github.jack4b.leelboxpilot.data.ThemeMode
import io.github.jack4b.leelboxpilot.feature.ConnectViewModel
import io.github.jack4b.leelboxpilot.feature.InstallSheet
import io.github.jack4b.leelboxpilot.feature.runShortcut
import io.github.jack4b.leelboxpilot.packages.TestApk
import io.github.jack4b.leelboxpilot.system.Incoming
import io.github.jack4b.leelboxpilot.tools.AppCommands
import io.github.jack4b.leelboxpilot.tools.FakeTv
import io.github.jack4b.leelboxpilot.tools.Keys
import io.github.jack4b.leelboxpilot.tools.MacroRecorder
import io.github.jack4b.leelboxpilot.tools.MacroStep
import io.github.jack4b.leelboxpilot.ui.PilotUi
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

/** Najważniejsze ścieżki od dotknięcia do polecenia na przystawce. */
@OptIn(ExperimentalRoborazziApi::class)
class FlowTest : ScreenTest() {
    @get:Rule val tmp = TemporaryFolder()

    private fun open() = compose.setContent { PilotRoot(app.graph) { PilotUi(emptyFlow()) } }

    @Test fun `pierwsze polaczenie po adresie IP`() {
        runBlocking { app.graph.settings.setWelcomed() }
        open()
        waitText("Podaj adres")
        compose.onNodeWithText("Adres IP").performTextInput("127.0.0.1:${tv.adbd.port}")
        compose.onAllNodes(hasText("Połącz")).onFirst().assertIsEnabled()
        click("Połącz", first = true)
        waitText("Android 12")
        assertTrue(app.graph.link.state.value is LinkState.Connected)
    }

    private fun check(file: java.io.File) {
        app.connect(tv)
        app.graph.installer.add(listOf(PackageSource.Local(listOf(file), file.name)))
        compose.setContent { PilotRoot(app.graph) { InstallSheet({}, {}) } }
    }

    @Test fun `Guard blokuje paczke 64-bitowa`() {
        check(TestApk.apk(tmp.root, "player.apk", abis = listOf("arm64-v8a")))
        waitText("arm64-v8a")
        shot("guard-blokada")
        assertEquals(0, app.graph.installer.queue.value.ready)
        assertTrue(compose.onAllNodes(hasText("Zainstaluj")).fetchSemanticsNodes().isEmpty())
    }

    @Test fun `Guard przepuszcza paczke 32-bitowa`() {
        check(TestApk.apk(tmp.root, "player.apk", abis = listOf("armeabi-v7a")))
        waitText("Zainstaluj")
        shot("guard-ok")
        assertEquals(1, app.graph.installer.queue.value.ready)
        assertTrue("nic nie poszło na TV bez zgody", tv.adbd.services.none { "install" in it })
    }

    /** Pliki telefonu i obcego menedżera plików, który nazwę podaje bez rozszerzenia. */
    private class FakeDocuments(private val children: List<Triple<String, Long, Long>>, private val apk: java.io.File) : ContentProvider() {
        override fun onCreate() = true
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, order: String?): Cursor =
            if (uri.lastPathSegment == "children") MatrixCursor(projection!!).apply { children.forEach { (name, size, time) -> addRow(arrayOf<Any>(name, name, size, "application/octet-stream", time)) } }
            else MatrixCursor(projection!!).apply { addRow(arrayOf<Any>(uri.lastPathSegment!!, apk.length())) }
        override fun getType(uri: Uri) = if (uri.lastPathSegment == "bez-nazwy") "application/vnd.android.package-archive" else "text/plain"
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor = ParcelFileDescriptor.open(apk, ParcelFileDescriptor.MODE_READ_ONLY)
        override fun insert(uri: Uri, values: ContentValues?) = null
        override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0
    }

    private fun documents(vararg children: Triple<String, Long, Long>): Uri {
        val provider = FakeDocuments(children.toList(), TestApk.apk(tmp.root, "player.apk", abis = listOf("armeabi-v7a")))
        ShadowContentResolver.registerProviderInternal("com.example.files", provider)
        return DocumentsContract.buildTreeDocumentUri("com.example.files", "primary:Download/Telegram")
    }

    @Test fun `wybor plikow pokazuje tez menedzery plikow`() {
        app.connect(tv)
        compose.setContent { PilotRoot(app.graph) { InstallSheet({}, {}) } }
        waitText("Także z menedżera plików"); shot("instalacja-zrodla")
        click("Pliki")
        val opened = generateSequence { shadowOf(app).nextStartedActivity }.first { it.hasCategory(Intent.CATEGORY_OPENABLE) }
        assertEquals("OPEN_DOCUMENT ukrywa Moje pliki na Samsungu", Intent.ACTION_GET_CONTENT, opened.action)
        assertTrue(opened.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false)); assertEquals("*/*", opened.type)
    }

    @Test fun `plik z menedzera bez rozszerzenia i bez stalego dostepu`() = runBlocking {
        documents()
        val uri = Uri.parse("content://com.example.files/document/bez-nazwy")
        val source = Incoming.document(uri, app.graph.files)!!
        assertEquals("bez-nazwy.apk", source.name)
        assertNull("to nie paczka", Incoming.document(Uri.parse("content://com.example.files/document/zdjecie.jpg"), app.graph.files))
        assertNull("prywatny plik aplikacji", Incoming.document(Uri.parse("file:///data/data/io.github.jack4b.leelboxpilot/x.apk"), app.graph.files))
        app.graph.installer.remember(source)
        assertEquals(source, app.graph.installer.lastSource())
    }

    @Test fun `zapamietany folder pokazuje najnowsze paczki`() {
        val day = 86_400_000L
        val tree = documents(Triple("stara.apk", 5_000_000, 20_000 * day), Triple("nowa.xapk", 84_000_000, 20_800 * day), Triple("notatki.txt", 100, 20_900 * day))
        runBlocking { app.graph.settings.setApkFolder(tree.toString()); withTimeout(5_000) { app.graph.appSettings.first { it?.apkFolder != null } } }
        app.connect(tv)
        compose.setContent { PilotRoot(app.graph) { InstallSheet({}, {}) } }
        waitText("Mój folder z paczkami"); click("Mój folder z paczkami")
        waitText("nowa.xapk"); waitText("Dodaj wszystkie: 2"); shot("instalacja-folder")
        val rows = compose.onAllNodes(hasText("a.", substring = true)).fetchSemanticsNodes().sortedBy { it.positionInRoot.y }.map { it.config[SemanticsProperties.Text].first().text }
        assertEquals(listOf("nowa.xapk", "stara.apk"), rows)
        click("stara.apk")
        compose.waitUntil(15_000) { app.graph.installer.queue.value.items.singleOrNull()?.source?.name == "stara.apk" }
    }

    @Test fun `debloat pokazuje polecenia zanim cokolwiek zmieni`() {
        start("Narzędzia", "Debloat")
        waitText("Utwórz kopię"); click("Utwórz kopię")
        waitText("Wyłącz 6 aplikacji"); click("Wyłącz 6 aplikacji")
        waitText("pm disable-user --user 0 com.android.printspooler")
        shot("debloat-dry-run")
        assertTrue(tv.disabled.isEmpty())
        click("Wyłącz 6 aplikacji")
        compose.waitUntil(15_000) { tv.disabled.size == 6 }
        assertTrue("com.android.printspooler" in tv.disabled)
    }

    @Test fun `opcje programisty wlaczaja sie jednym przelacznikiem`() {
        start("Narzędzia", "System")
        waitText("Włącz opcje programisty"); click("Włącz opcje programisty")
        compose.waitUntil(15_000) { tv.settings["global/development_settings_enabled"] == "1" }
    }

    @Test fun `inny ekran glowny wymaga zgody i da sie z niego wrocic`() {
        val system = setOf("com.google.android.apps.tv.launcherx", "com.google.android.tungsten.setupwraith")
        start("Narzędzia", "System")
        waitText("Włącz opcje programisty"); compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("com.example.launcher/.Main")); shot("ekran-glowny")
        click("com.example.launcher/.Main")
        waitText("Wyłącz i ustaw"); shot("ekran-glowny-zgoda")
        assertTrue("bez zgody nic się nie zmienia", tv.disabled.isEmpty())
        click("Wyłącz i ustaw")
        waitText("Wyłączony. Wybierz, żeby do niego wrócić"); shot("ekran-glowny-inny")
        assertEquals(system, tv.disabled.toSet())
        click("Wyłączony. Wybierz, żeby do niego wrócić", first = true)
        compose.waitUntil(15_000) { compose.onAllNodes(hasText("Wyłączony. Wybierz, żeby do niego wrócić")).fetchSemanticsNodes().isEmpty() }
        assertTrue(tv.disabled.isEmpty())
    }

    @Test fun `backdoor widac na pulpicie i da sie go zatrzymac`() {
        tv.backdoor = "com.oemservice" to "7316469fd5b9fa633d9474a14b72716b9ceb4bbf656725ab79409da608eda2be"
        start()
        waitText("Na tym boxie działa znany backdoor"); shot("backdoor-pulpit")
        click("Sprawdź i zabezpiecz")
        waitText("Zgodny ze znaną próbką"); shot("backdoor-wykryty")
        click("Zabezpiecz")
        waitText("Backdoor zatrzymany"); shot("backdoor-zatrzymany")
        assertTrue("com.oemservice" in tv.disabled && "com.oemservice" !in tv.removed)
        click("Pulpit")
        compose.waitUntil(15_000) { compose.onAllNodes(hasText("Na tym boxie działa znany backdoor")).fetchSemanticsNodes().isEmpty() }
    }

    @Test fun `straznik wylacza backdoora ktory wrocil`() {
        tv.backdoor = "com.oemservice" to "7316469fd5b9fa633d9474a14b72716b9ceb4bbf656725ab79409da608eda2be"
        start("Narzędzia", "Bezpieczeństwo")
        waitText("Zabezpiecz"); click("Zabezpiecz"); waitText("Backdoor zatrzymany")
        // Jak po przywróceniu ustawień fabrycznych: pakiet znów jest włączony, a telefon łączy się od nowa.
        tv.disabled -= "com.oemservice"
        runBlocking { app.graph.link.disconnect() }
        app.graph.launch { app.graph.link.autoConnect() }
        waitText("Strażnik ponownie wyłączył"); waitText("Backdoor zatrzymany"); assertTrue("com.oemservice" in tv.disabled)
        click("Włącz z powrotem"); waitText("znów zacznie działać"); click("Włącz z powrotem")
        waitText("Na tym boxie działa znany backdoor"); assertTrue("com.oemservice" !in tv.disabled)
        assertEquals(emptySet<String>(), runBlocking { app.graph.settings.settings.first() }.guarded)
    }

    @Test fun `przeglad aplikacji i wylaczenie`() {
        start("Narzędzia", "Bezpieczeństwo"); waitText("Nie znaleziono znanego")
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Aplikacje z dużymi uprawnieniami")); waitText("ułatwienia dostępu"); shot("bezpieczenstwo-przeglad")
        compose.onAllNodes(hasText("ułatwienia dostępu", substring = true)).onFirst().performClick(); waitText("Widzi zawartość ekranu"); shot("bezpieczenstwo-aplikacja")
        click("Wyłącz")
        waitText("Wyłączono: Tvsample"); assertTrue("com.example.tvsample" in tv.disabled)
    }

    @Test fun `czysty box po pelnym sprawdzeniu`() {
        start("Narzędzia", "Bezpieczeństwo")
        waitText("Nie znaleziono znanego backdoora"); click("Sprawdź wszystkie pliki")
        waitText("Sprawdzone aplikacje"); shot("bezpieczenstwo-czysto")
    }

    private fun savedMacros() = runBlocking { app.graph.macros.macros.first() }.map { it.macro }
    private fun press(label: String) = compose.onAllNodes(hasContentDescription(label)).onFirst().performClick()

    @Test fun `tryb kina pyta o aplikacje i daje ja zmienic`() {
        start("Narzędzia", "Makra")
        waitText("Tryb kina"); press("Uruchom makro: Tryb kina")
        waitText("Wybierz aplikację"); waitText("com.example.tvsample"); click("com.example.tvsample")
        waitText("Te kroki wykona aplikacja"); waitText("Uruchom: Tvsample"); shot("kino-uruchom")
        assertTrue("bez zgody nic nie rusza", tv.commands.none { "trim-caches" in it })
        click("Zmień"); waitText("com.example.probe"); click("com.example.probe")
        waitText("Uruchom: Probe"); click("Uruchom")
        compose.waitUntil(15_000) { AppCommands.launch("com.example.probe") in tv.commands }
        assertEquals(MacroStep.Launch("com.example.probe"), savedMacros().first { it.name == "Tryb kina" }.steps.last())
        assertTrue(tv.commands.none { it == AppCommands.launch("com.example.tvsample") })
    }

    @Test fun `makro dla aplikacji jednym wyborem`() {
        start("Narzędzia", "Makra"); waitText("Tryb kina")
        click("Nowe makro"); waitText("Nagraj pilotem"); shot("makro-kreator")
        click("Makro dla aplikacji"); waitText("com.example.tvsample"); click("com.example.tvsample")
        waitText("Zwolnij pamięć"); shot("makro-aplikacja"); click("Utwórz")
        waitText("jest gotowe")
        compose.waitUntil(15_000) { savedMacros().size == 4 }
        assertFalse("rusza jednym dotknięciem", savedMacros().last().needsConfirmation)
        press("Uruchom makro: Tvsample")
        compose.waitUntil(15_000) { AppCommands.launch("com.example.tvsample") in tv.commands }
        assertTrue("input keyevent 224" in tv.commands && "am kill-all" in tv.commands)
    }

    @Test fun `nagrane makro uruchamia aplikacje zamiast klikac po ekranie glownym`() {
        app.pairWifi()
        start("Narzędzia", "Makra"); waitText("Tryb kina")
        click("Nowe makro"); waitText("Nagraj pilotem"); click("Nagraj pilotem")
        waitText("Nagrywam makro"); waitText("Touchpad")
        compose.waitUntil(15_000) { app.remote.events.any { it.startsWith("key ${Keys.HOME} ") } && tv.commands.count { it == MacroRecorder.FOREGROUND } > 1 }
        press("W prawo"); press("OK")
        waitText("Nagrane kroki: 3"); shot("makro-nagrywanie")
        tv.foreground = "com.example.tvsample"
        waitText("Nagrane kroki: 1")
        press("Głośniej"); waitText("Nagrane kroki: 2")
        click("Zakończ")
        waitText("1. Uruchom: Tvsample"); waitText("Klawisz: Głośniej"); shot("makro-nagrane")
        click("Zapisz")
        compose.waitUntil(15_000) { savedMacros().size == 4 }
        assertEquals(listOf(MacroStep.Launch("com.example.tvsample"), MacroStep.Key(Keys.VOLUME_UP)), savedMacros().last().steps.filter { it !is MacroStep.Wait })
        assertNull(app.graph.macros.recording.value)
    }

    @Test fun `porzucone i puste nagranie niczego nie tworzy`() {
        start("Narzędzia", "Makra"); waitText("Tryb kina")
        click("Nowe makro"); waitText("Nagraj pilotem"); click("Nagraj pilotem"); waitText("Nagrywam makro")
        press("Porzuć nagranie"); compose.waitUntil(15_000) { app.graph.macros.recording.value == null }
        app.graph.macros.startRecording(); waitText("Nagrywam makro"); app.graph.macros.finishRecording()
        waitText("Nic się nie nagrało")
        assertNull(app.graph.macros.draft.value); assertEquals(3, savedMacros().size)
    }

    @Test fun `zmiana motywu dziala od razu i zostaje`() {
        start()
        for (mode in listOf(ThemeMode.LIGHT, ThemeMode.AMOLED)) {
            runBlocking { app.graph.settings.setTheme(mode); withTimeout(5_000) { app.graph.appSettings.filter { it?.theme == mode }.first() } }
            waitText("Procesor")
            shot("motyw-${mode.name.lowercase()}")
        }
    }

    @Test @Config(qualifiers = "en-w411dp-h891dp-night-420dpi")
    fun `angielski interfejs`() {
        app.connect(tv)
        open()
        waitText("Dashboard"); click("Tools"); waitText("Memory and processes")
        shot("en-tools")
    }

    @Test @Config(qualifiers = "pl-w411dp-h891dp-night-420dpi", fontScale = 1.5f)
    fun `duza czcionka miesci sie na ekranie`() { start("Pilot"); waitText("OK"); shot("duza-czcionka") }

    @Test @Config(qualifiers = "pl-w1000dp-h700dp-night-240dpi")
    fun `szeroki ekran`() { start("Narzędzia"); waitText("Debloat"); shot("szeroki") }

    @Test fun `skan pokazuje znalezione urzadzenia`() = runBlocking {
        val model = ConnectViewModel(app.graph)
        model.scan.test {
            assertNull(awaitItem().progress)
            model.startScan()
            shadowOf(Looper.getMainLooper()).idle()
            val done = expectMostRecentItem()
            assertEquals(false, done.isRunning)
            assertEquals(DiscoveryKind.ADB, done.progress!!.found.single().kind)
        }
    }

    @Test fun `tresc z zewnatrz jest sprawdzana`() = runBlocking {
        suspend fun parse(intent: Intent) = Incoming.parse(intent, app.graph.files)
        assertNull("makro bez znacznika procesu", parse(Intent(Incoming.ACTION_MACRO).putExtra(Incoming.EXTRA_MACRO, 1L)))
        assertEquals(Incoming.Macro(1), parse(Incoming.macroIntent(app, 1)))
        val private = Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, Uri.parse("file:///data/data/io.github.jack4b.leelboxpilot/no_backup/adb.key"))
        assertEquals(Incoming.Packages(emptyList(), 1), parse(private))
        val own = Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, Uri.parse("content://io.github.jack4b.leelboxpilot.files/x.apk"))
        assertEquals(Incoming.Packages(emptyList(), 1), parse(own))
        assertEquals(10_000, (parse(Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_TEXT, "a".repeat(50_000))) as Incoming.Text).value.length)
        assertNull(parse(Intent(Intent.ACTION_SEND)))
        assertNull(parse(Intent("cokolwiek")))
    }

    @Test fun `mikrofon otwiera systemowe rozpoznawanie gdy brak glosu po wifi`() {
        start("Pilot")
        waitText("Touchpad")
        compose.onNode(hasContentDescription("Sterowanie głosowe")).performClick()
        val opened = generateSequence { shadowOf(app).nextStartedActivity }.firstOrNull { it.action == android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH }
        assertEquals(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH, opened?.action)
        click("Klawiatura")
        waitText("Schowek")
        compose.onNode(hasContentDescription("Dyktuj do TV")).performClick()
        val dictated = generateSequence { shadowOf(app).nextStartedActivity }.firstOrNull { it.action == android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH }
        assertEquals(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH, dictated?.action)
    }

    @Test fun `udostepnienie zdjec i filmow sprawdza zrodlo i odrzuca prywatne pliki`() = runBlocking {
        val sample = java.io.File(tmp.root, "film.mp4").apply { writeBytes(ByteArray(32) { 1 }) }
        val mediaProvider = object : ContentProvider() {
            override fun onCreate() = true
            override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, order: String?): Cursor =
                MatrixCursor(projection!!).apply { addRow(arrayOf<Any>(uri.lastPathSegment ?: "media", sample.length())) }
            override fun getType(uri: Uri) = when {
                uri.lastPathSegment.orEmpty().endsWith(".jpg") -> "image/jpeg"
                uri.lastPathSegment.orEmpty().endsWith(".mp4") -> "video/mp4"
                else -> "application/octet-stream"
            }
            override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor = ParcelFileDescriptor.open(sample, ParcelFileDescriptor.MODE_READ_ONLY)
            override fun insert(uri: Uri, values: ContentValues?) = null
            override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
            override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0
        }
        ShadowContentResolver.registerProviderInternal("com.example.gallery", mediaProvider)

        val photoUri = Uri.parse("content://com.example.gallery/media/wakacje.jpg")
        val videoUri = Uri.parse("content://com.example.gallery/media/film.mp4")
        val forbiddenUri = Uri.parse("file:///data/data/io.github.jack4b.leelboxpilot/x.jpg")
        val ownUri = Uri.parse("content://io.github.jack4b.leelboxpilot.files/x.jpg")

        val single = Incoming.parse(
            Intent(Intent.ACTION_SEND).setType("image/jpeg").putExtra(Intent.EXTRA_STREAM, photoUri),
            app.graph.files,
        ) as Incoming.Media
        assertEquals(listOf(photoUri), single.uris)
        assertEquals(0, single.rejected)

        val mixed = Incoming.parse(
            Intent(Intent.ACTION_SEND_MULTIPLE).setType("video/*")
                .putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(videoUri, forbiddenUri, ownUri)),
            app.graph.files,
        ) as Incoming.Media
        assertEquals(listOf(videoUri), mixed.uris)
        assertEquals(2, mixed.rejected)
    }

    @Test fun `odtwarzanie filmu z galerii na TV przez lokalny serwer i Google Cast`() = runBlocking {
        val payload = ByteArray(128) { (it * 3).toByte() }
        val clip = java.io.File(tmp.root, "urodziny.mp4").apply { writeBytes(payload) }
        val provider = object : ContentProvider() {
            override fun onCreate() = true
            override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, order: String?): Cursor =
                MatrixCursor(projection!!).apply { addRow(arrayOf<Any>("urodziny.mp4", clip.length())) }
            override fun getType(uri: Uri) = "video/mp4"
            override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor = ParcelFileDescriptor.open(clip, ParcelFileDescriptor.MODE_READ_ONLY)
            override fun insert(uri: Uri, values: ContentValues?) = null
            override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
            override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0
        }
        provider.attachInfo(app, android.content.pm.ProviderInfo().apply { authority = "com.example.media" })
        ShadowContentResolver.registerProviderInternal("com.example.media", provider)
        app.connect(tv)
        val castTv = app.castTv

        app.graph.mediaCast.castUris(listOf(Uri.parse("content://com.example.media/urodziny.mp4")), replace = true)
        withTimeout(10_000) {
            app.graph.mediaCast.state.first { it.transport == CastTransport.CAST && !it.isLoading }
        }
        val url = castTv.loadedUrl!!
        assertTrue(url.startsWith("http://127.0.0.1:"))
        assertEquals("video/mp4", castTv.loadedType)
        // TV pobiera dokładnie te same bajty z lokalnego serwera HTTP telefonu.
        val served = java.net.URL(url).openStream().use { it.readBytes() }
        assertTrue(payload.contentEquals(served))

        app.graph.mediaCast.stop()
        withTimeout(5_000) { app.graph.mediaCast.state.first { !it.isActive } }
        Unit
    }

    @Test fun `udostepniony link YouTube i Spotify otwiera sie na TV po WiFi bez ADB`() = runBlocking {
        val yt = Incoming.parse(
            Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_TEXT, "Film https://youtu.be/dQw4w9WgXcQ"),
            app.graph.files,
        ) as Incoming.Link
        assertEquals("https://youtu.be/dQw4w9WgXcQ", yt.url)
        assertEquals("YouTube", yt.service)

        val plain = Incoming.parse(
            Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_TEXT, "zwykły tekst do wpisania"),
            app.graph.files,
        ) as Incoming.Text
        assertEquals("zwykły tekst do wpisania", plain.value)

        app.pairWifi()
        withTimeout(5_000) { app.graph.wifi.state.first { it is io.github.jack4b.leelboxpilot.data.WifiState.Connected } }
        assertTrue(app.graph.openOnTv("https://open.spotify.com/track/4cOdK2wGLETKBW3PvgPWqT"))
        withTimeout(5_000) {
            while ("app_link https://open.spotify.com/track/4cOdK2wGLETKBW3PvgPWqT" !in app.remote.events) kotlinx.coroutines.delay(10)
        }
    }

    @Test fun `udostepnienie przy rozlaczonym TV czeka na polaczenie`() {
        app.pairWifi()
        runBlocking {
            app.graph.disconnect()
            withTimeout(5_000) { app.graph.wifi.state.first { it !is io.github.jack4b.leelboxpilot.data.WifiState.Connected } }
        }
        compose.setContent { PilotRoot(app.graph) { PilotUi(kotlinx.coroutines.flow.flowOf(Incoming.Link("https://youtu.be/dQw4w9WgXcQ", "YouTube", "Film"))) } }
        compose.waitUntil(15_000) { "app_link https://youtu.be/dQw4w9WgXcQ" in app.remote.events }
    }

    @Test fun `skrot z adresem uzywa ADB ktore zna wynik`() = runBlocking {
        app.pairWifi()
        app.connect(tv)
        val shortcut = io.github.jack4b.leelboxpilot.data.RemoteShortcut(label = "x", type = io.github.jack4b.leelboxpilot.data.ShortcutType.INTENT, value = "package:com.example")
        app.graph.runShortcut(shortcut)
        assertTrue(tv.commands.any { it.startsWith("am start") && "package:com.example" in it })
        assertTrue(app.remote.events.none { it.startsWith("app_link") })
    }

    @Test fun `prosba o mikrofon z TiviMate otwiera arkusz a anulowanie nie przerywa fizycznego pilota`() {
        app.pairWifi()
        start("Pilot")
        waitText("Touchpad")
        app.remote.setActiveApp("ar.tvplayer.tv", fieldValue = "")
        waitText("TiviMate")
        waitText("EPG")
        waitText("Pole tekstowe na TV")

        // TV (TiviMate) wysyła niezamówione RemoteVoiceBegin; bez zgody RECORD_AUDIO pojawia się arkusz zgody.
        app.remote.requestVoiceFromTv(77, "ar.tvplayer.tv")
        waitText("TiviMate prosi o mikrofon")
        click("Anuluj")
        compose.waitUntil(5_000) {
            (app.graph.wifi.state.value as? io.github.jack4b.leelboxpilot.data.WifiState.Connected)?.remote?.voiceRequest?.value == null
        }
        assertTrue("odrzucenie prośby nie wysyła voice_end do TV", app.remote.events.none { it == "voice_end 77" })
    }

    @Test fun `wylaczona prosba o mikrofon z TV nie otwiera arkusza`() {
        runBlocking { app.graph.settings.setVoiceOnRequest(false) }
        app.pairWifi()
        start("Pilot")
        waitText("Touchpad")
        app.remote.setActiveApp("ar.tvplayer.tv", fieldValue = "")
        waitText("TiviMate")
        app.remote.requestVoiceFromTv(78, "ar.tvplayer.tv")
        val request = { (app.graph.wifi.state.value as? io.github.jack4b.leelboxpilot.data.WifiState.Connected)?.remote?.voiceRequest?.value }
        // Prośba pojawia się i od razu znika, więc jej nadejście potwierdza dopiero następna zmiana z TV.
        app.remote.setActiveApp("com.spotify.tv.android", fieldValue = "")
        waitText("Spotify")
        compose.waitUntil(5_000) { request() == null }
        compose.onAllNodes(androidx.compose.ui.test.hasText("prosi o mikrofon", substring = true)).assertCountEquals(0)
    }

    @Test fun `kompozytor slajdow 16 na 9 dyptyk nawigacja i sortowanie chronologiczne EXIF`() {
        val portraitA = android.graphics.Bitmap.createBitmap(180, 320, android.graphics.Bitmap.Config.ARGB_8888).apply {
            eraseColor(android.graphics.Color.rgb(30, 120, 160))
        }
        val portraitB = android.graphics.Bitmap.createBitmap(180, 320, android.graphics.Bitmap.Config.ARGB_8888).apply {
            eraseColor(android.graphics.Color.rgb(180, 90, 40))
        }
        val exif = PhotoExif(
            takenAtEpochMs = 1_750_000_000_000L,
            takenDisplay = "14.07.2026 · 19:42",
            camera = "Pixel 9 Pro",
            focalLength = "24 mm",
            aperture = "f/1.7",
            shutter = "1/500 s",
            iso = "ISO 64",
            width = 3000,
            height = 4000,
            latitude = 54.352,
            longitude = 18.646,
            locationLabel = "Gdańsk, Polska",
        )

        // Sprawdzenie wszystkich 4 trybów kadrowania + nakładek EXIF, mapy GPS offline i zegara.
        for (mode in io.github.jack4b.leelboxpilot.data.SlideFitMode.entries) {
            val settings = io.github.jack4b.leelboxpilot.data.SlideshowSettings(
                fitMode = mode,
                showExif = true,
                showMap = true,
                showClock = true,
                quality = io.github.jack4b.leelboxpilot.data.SlideQuality.HD_1080,
            )
            val composed = SlideRenderer.composeBitmap(
                primary = portraitA,
                companion = if (mode == io.github.jack4b.leelboxpilot.data.SlideFitMode.DIPTYCH) portraitB else null,
                exif = exif,
                settings = settings,
                clockNowMs = 1_750_000_000_000L,
            )
            assertEquals(1920, composed.width)
            assertEquals(1080, composed.height)
            // Rozmyte tło wypełnia boki ekranu kolorami zamiast czystej czerni.
            if (mode == io.github.jack4b.leelboxpilot.data.SlideFitMode.BLUR_BG) {
                assertTrue(composed.getPixel(12, 540) != android.graphics.Color.BLACK)
            }
            composed.recycle()
        }

        val rotated = SlideRenderer.rotateBitmap(
            android.graphics.Bitmap.createBitmap(100, 200, android.graphics.Bitmap.Config.ARGB_8888),
            90,
        )
        assertEquals(200, rotated.width)
        assertEquals(100, rotated.height)
        rotated.recycle()
        portraitA.recycle()
        portraitB.recycle()

        // Dyptyk 2×, pomijanie filmów, pętla i sortowanie chronologiczne EXIF.
        fun photoItem(id: String, name: String, w: Int, h: Int, epoch: Long? = null, rot: Int = 0) = CastMediaItem(
            id = id,
            uri = Uri.parse("content://example/$id"),
            name = name,
            mimeType = "image/jpeg",
            size = 1000L,
            kind = CastMediaKind.PHOTO,
            exif = PhotoExif(takenAtEpochMs = epoch, width = w, height = h),
            rotationDeg = rot,
        )
        val p1 = photoItem("p1", "z_pozniejsze.jpg", 3000, 4000, epoch = 2000L)
        val v1 = CastMediaItem("v1", Uri.parse("content://example/v1"), "klip.mp4", "video/mp4", 5000L, CastMediaKind.VIDEO)
        val p2 = photoItem("p2", "a_wczesniejsze.jpg", 3000, 4000, epoch = 1000L)
        val p3 = photoItem("p3", "poziome.jpg", 4000, 3000, epoch = 3000L)
        val queue = listOf(p1, v1, p2, p3)
        val order = queue.indices.toList()
        val diptychSettings = io.github.jack4b.leelboxpilot.data.SlideshowSettings(
            fitMode = io.github.jack4b.leelboxpilot.data.SlideFitMode.DIPTYCH,
            loop = true,
            playVideos = false,
        )
        // Z pomijaniem filmów pionowe p1 dobiera pionowe p2 jako partnera dyptyku!
        assertEquals(2, MediaCastManager.findDiptychPartner(queue, order, 0, diptychSettings, skipVideos = true))
        // Krok do przodu z p1 (partner p2) przeskakuje p2 i ląduje na p3.
        assertEquals(3, MediaCastManager.findStepIndex(queue, order, 0, delta = 1, loop = true, skipVideos = true, skipIndex = 2))
        // Obrót poziomego zdjęcia p3 o 90° czyni je pionowym.
        assertFalse(p3.effectivePortrait)
        assertTrue(p3.copy(rotationDeg = 90).effectivePortrait)
        // Sortowanie chronologiczne: najpierw najstarsze EXIF, na końcu brak daty (film v1).
        assertEquals(listOf("p2", "p1", "p3", "v1"), MediaCastManager.sortQueueChronologically(queue).map { it.id })
    }

    @Test fun `obrot zdjecia i zmiana opcji pokazu odswiezaja URL w Google Cast i zapisuja sie w ustawieniach`() = runBlocking {
        // Przygotowujemy prawdziwy plik PNG w tmp, aby ImageDecoder + SlideRenderer wyrenderowały slajd JPEG 16:9.
        val bmp = android.graphics.Bitmap.createBitmap(120, 200, android.graphics.Bitmap.Config.ARGB_8888).apply {
            eraseColor(android.graphics.Color.rgb(40, 150, 120))
        }
        val photoFile = java.io.File(tmp.root, "gory.png")
        photoFile.outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        bmp.recycle()

        val provider = object : ContentProvider() {
            override fun onCreate() = true
            override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, order: String?): Cursor =
                MatrixCursor(projection!!).apply { addRow(arrayOf<Any>("gory.png", photoFile.length())) }
            override fun getType(uri: Uri) = "image/png"
            override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor = ParcelFileDescriptor.open(photoFile, ParcelFileDescriptor.MODE_READ_ONLY)
            override fun insert(uri: Uri, values: ContentValues?) = null
            override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
            override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0
        }
        provider.attachInfo(app, android.content.pm.ProviderInfo().apply { authority = "com.example.photos" })
        ShadowContentResolver.registerProviderInternal("com.example.photos", provider)
        app.connect(tv)
        val castTv = app.castTv

        app.graph.mediaCast.castUris(listOf(Uri.parse("content://com.example.photos/gory.png")), replace = true)
        withTimeout(10_000) {
            app.graph.mediaCast.state.first { it.transport == CastTransport.CAST && !it.isLoading }
        }
        val firstUrl = castTv.loadedUrl!!
        assertTrue("URL zdjęcia powinien zawierać wersję cache-busting: $firstUrl", firstUrl.endsWith("_v0.jpg"))
        assertEquals("image/jpeg", castTv.loadedType)

        // Obrót o 90° podbija renderVersion i wymusza nowy URL na Chromecast.
        app.graph.mediaCast.rotateCurrent(90)
        withTimeout(10_000) {
            app.graph.mediaCast.state.first { it.renderVersion == 1 && !it.isLoading && it.current?.rotationDeg == 90 }
        }
        val rotatedUrl = castTv.loadedUrl!!
        assertTrue("Obrócone zdjęcie powinno mieć _v1.jpg: $rotatedUrl", rotatedUrl.endsWith("_v1.jpg"))
        val servedJpeg = java.net.URL(rotatedUrl).openStream().use { it.readBytes() }
        assertTrue("Serwer HTTP powinien podać niepuste bajty JPEG", servedJpeg.size > 500)

        // Zmiana ustawień pokazu zapisuje się trwale w DataStore i ponownie odświeża obraz na TV.
        app.graph.mediaCast.updateSettings {
            it.copy(intervalSec = 12, showClock = true, sleepTimerMin = 30)
        }
        withTimeout(10_000) {
            app.graph.settings.settings.first { it.slideshow.intervalSec == 12 && it.slideshow.showClock && it.slideshow.sleepTimerMin == 30 }
        }
        withTimeout(10_000) {
            app.graph.mediaCast.state.first { it.renderVersion == 2 && !it.isLoading && it.sleepEndsAtMillis != null }
        }
        assertTrue(castTv.loadedUrl!!.endsWith("_v2.jpg"))

        app.graph.mediaCast.stop()
        withTimeout(5_000) { app.graph.mediaCast.state.first { !it.isActive && it.sleepEndsAtMillis == null } }
        Unit
    }

    @Test fun `modul Teraz odtwarzane odczytuje TiviMate 6 przez ADB i przelacza warianty A i C`() = runBlocking {
        app.graph.visible.value = true
        tv.mediaSession = """
            1001.00 3000.00
            Sessions Stack - have 1 sessions:
              TiviMate ar.tvplayer.tv/TiviMateSession (userId=0)
                package=ar.tvplayer.tv
                active=true
                state=PlaybackState {state=PLAYING(3), position=4360000, buffered position=0, speed=1.0, updated=991000, actions=822}
                metadata: size=4, description=Canal+ Sport, Liga Mistrzów: Real – Bayern, null
        """.trimIndent()

        // Domyślnie moduł jest wyłączony: zero pollingu i brak sesji.
        app.connect(tv)
        assertNull(app.graph.nowPlaying.state.value)

        // Diagnostyka działa na żądanie nawet przed włączeniem modułu.
        val (diagSession, diagText) = app.graph.nowPlaying.diagnose()
        assertEquals("Canal+ Sport", diagSession?.title)
        assertTrue("package=ar.tvplayer.tv" in diagText)

        // Włączenie modułu w Wariancie A (Pilot) uruchamia odczyt i zapisuje ustawienie.
        app.graph.settings.setNowPlaying(
            io.github.jack4b.leelboxpilot.data.NowPlayingSettings(
                enabled = true,
                style = io.github.jack4b.leelboxpilot.data.NowPlayingStyle.REMOTE,
            ),
        )
        withTimeout(10_000) {
            app.graph.nowPlaying.state.first { it?.title == "Canal+ Sport" && it.positionMs == 4_370_000L }
        }

        // Dwa szybkie klawisze nie mogą schować paska ani zamknąć arkusza.
        app.graph.nowPlaying.openSheet()
        val reads = tv.commands.count { it == io.github.jack4b.leelboxpilot.tools.MediaSessions.COMMAND }
        repeat(4) {
            app.graph.nowPlaying.refreshSoon()
            kotlinx.coroutines.delay(150)
            assertEquals("Canal+ Sport", app.graph.nowPlaying.state.value?.title)
        }
        withTimeout(3_000) { while (tv.commands.count { it == io.github.jack4b.leelboxpilot.tools.MediaSessions.COMMAND } == reads) kotlinx.coroutines.delay(20) }
        assertTrue(app.graph.nowPlaying.sheetOpen.value)

        // Przy zgaszonym ekranie box ma spokój.
        app.graph.visible.value = false
        kotlinx.coroutines.delay(300)
        val quiet = tv.commands.count { it == io.github.jack4b.leelboxpilot.tools.MediaSessions.COMMAND }
        app.graph.nowPlaying.refreshSoon(0)
        kotlinx.coroutines.delay(4_500)
        assertEquals(quiet, tv.commands.count { it == io.github.jack4b.leelboxpilot.tools.MediaSessions.COMMAND })
        app.graph.visible.value = true

        // Zmiana na „W całej aplikacji” i „W obu miejscach” zapisuje się trwale w DataStore.
        app.graph.settings.setNowPlaying(
            io.github.jack4b.leelboxpilot.data.NowPlayingSettings(
                enabled = true,
                style = io.github.jack4b.leelboxpilot.data.NowPlayingStyle.EVERYWHERE,
            ),
        )
        withTimeout(5_000) {
            app.graph.settings.settings.first { it.nowPlaying.showOnDashboard && it.nowPlaying.showGlobalBar && !it.nowPlaying.showOnRemote }
        }

        app.graph.settings.setNowPlaying(
            io.github.jack4b.leelboxpilot.data.NowPlayingSettings(
                enabled = true,
                style = io.github.jack4b.leelboxpilot.data.NowPlayingStyle.BOTH,
            ),
        )
        withTimeout(5_000) {
            app.graph.settings.settings.first { it.nowPlaying.showOnRemote && it.nowPlaying.showOnDashboard && it.nowPlaying.showGlobalBar }
        }

        // Wyłączenie modułu natychmiast czyści stan.
        app.graph.settings.setNowPlaying(
            io.github.jack4b.leelboxpilot.data.NowPlayingSettings(enabled = false),
        )
        withTimeout(5_000) {
            app.graph.nowPlaying.state.first { it == null }
        }
        Unit
    }
}

/** Strażnik na boxie działa tylko przy zwykłym porcie ADB, więc atrapa TV musi go zająć. */
class BoxGuardFlowTest : ScreenTest() {
    override fun newTv() = FakeTv(port = 5555).apply { backdoor = "com.oemservice" to "7316469fd5b9fa633d9474a14b72716b9ceb4bbf656725ab79409da608eda2be" }

    @Test fun `straznik na boxie od wlaczenia do cofniecia`() {
        start("Narzędzia", "Bezpieczeństwo")
        waitText("Zabezpiecz"); click("Zabezpiecz")
        waitText("Strażnik na boxie"); shot("straznik-wylaczony")
        click("Strażnik na boxie"); waitText("Spójrz na TV"); shot("straznik-zgoda")
        assertEquals("com.oemservice", tv.settings["global/kanapilot_guard"])
        tv.settings["global/kanapilot_guard_seen"] = "1766000000"
        waitText("Działa. Ostatnie połączenie"); shot("straznik-dziala")
        click("Włącz z powrotem"); waitText("znów zacznie działać"); click("Włącz z powrotem")
        waitText("Na tym boxie działa znany backdoor")
        assertNull("strażnik nie może wyłączyć pakietu, który użytkownik właśnie włączył", tv.settings["global/kanapilot_guard"])
    }
}
