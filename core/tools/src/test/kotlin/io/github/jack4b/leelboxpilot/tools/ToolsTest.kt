package io.github.jack4b.leelboxpilot.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipInputStream


class ParsersTest {
    private val specs = DeviceSpecs.parse(fixture("props"), fixture("meminfo"), "Physical size: 1920x1080", "Physical density: 320")

    @Test fun `parametry urzadzenia`() {
        assertEquals(31, specs.sdk)
        assertEquals(listOf("x86", "armeabi-v7a", "armeabi"), specs.abis)
        assertTrue(specs.is32Bit)
        assertEquals("12", specs.androidRelease)
        assertEquals(3044340L * 1024, specs.ramBytes)
        assertFalse(DeviceModule.LEELBOX_L1.matches(specs))
        assertFalse("ta sama płytka, inna marka", DeviceModule.LEELBOX_L1.matches(specs.copy(fingerprint = "MECOOL/HPR311-MECOOL/RMQ:12/STTB.220726.001/C1.0.8_20250325:user/release-keys")))
        assertTrue(DeviceModule.LEELBOX_L1.matches(specs.copy(fingerprint = "Leelbox/HPR322-Leelbox/RMQ:12/STTB.220726.001/C1.0.8_20250325:user/release-keys")))
        // Brak danych nie może udawać poprawnych wartości.
        assertEquals(0, DeviceSpecs.parse("", "", "", "").sdk)
    }

    @Test fun `statystyki na zywo`() {
        fun sample(uptime: String, stat: String, net: String) =
            StatsSample.parse(uptime, stat, fixture("meminfo"), fixture("df"), fixture("thermal"), "", net)
        val a = sample("100.0 1", "cpu 100 0 0 100 0 0 0 0\ncpu0 100 0 0 100 0 0 0 0", "eth0: 1000 1 0 0 0 0 0 0 500 1\nlo: 5 1 0 0 0 0 0 0 5 1")
        val b = sample("102.0 1", "cpu 130 0 0 170 0 0 0 0\ncpu0 130 0 0 170 0 0 0 0", "eth0: 21000 1 0 0 0 0 0 0 1500 1\nlo: 99999 1 0 0 0 0 0 0 5 1")
        val live = LiveStats.between(a, b)
        assertEquals(30f, live.cpuPercent, 0.01f)
        assertEquals(listOf(30f), live.coresPercent)
        assertEquals(10_000L to 500L, live.receivedPerSecond to live.sentPerSecond)
        assertEquals(30.8f, live.temperature!!.celsius, 0.01f)
        assertEquals(9877440L * 1024, live.disk!!.free)
        val real = sample("1", fixture("stat"), fixture("netdev"))
        assertEquals(5, real.cpu.size)
        assertTrue("eth0" in real.traffic)
    }

    @Test fun `temperatury ze stref jadra`() {
        val t = Temperature.parse("", "cpu-thermal 52300\ngpu-thermal 48000\nzly -274000")
        assertEquals(listOf(52.3f, 48f), t.map { it.celsius })
        assertEquals(Temperature.Kind.CPU, t[0].kind)
    }

    @Test fun `lista aplikacji i szczegoly`() {
        val apps = AppCatalog.parse(fixture("pkgsu"), fixture("pkgsd"), fixture("pkgs3"), fixture("pkgsu") + "\npackage:/product/app/X/X.apk=com.gone versionCode:5")
        val sample = apps.single { it.packageName == "com.example.tvsample" }
        assertFalse(sample.isSystem)
        assertEquals(21L, sample.versionCode)
        assertTrue(sample.path.endsWith("base.apk"))
        assertFalse(apps.single { it.packageName == "com.google.android.tvrecommendations" }.isEnabled)
        assertTrue(apps.single { it.packageName == "com.google.android.gms" }.isSystem)
        assertFalse(apps.single { it.packageName == "com.gone" }.isInstalled)

        val details = AppCatalog.parseDetails(fixture("dumpsys-package"), "com.example.tvsample")!!
        assertEquals("2.1", details.versionName)
        assertEquals(24 to 35, details.minSdk to details.targetSdk)
        assertEquals("fe4e029a", details.signatureHash)
        assertEquals("2026-12-28 07:03:39", details.lastUpdate)
        assertTrue(details.permissions.any { it.name == "android.permission.INTERNET" && it.granted && !it.isRuntime })
        assertNull(AppCatalog.parseDetails("Unable to find package: x", "x"))
    }

    @Test fun `logcat i filtr`() {
        val entries = fixture("logcat").lines().mapNotNull(Logcat::parse)
        assertTrue(entries.size > 40)
        assertEquals(LogEntry("12-28 07:01:08.779", 566, 1848, LogLevel.WARNING, "ActivityManager", entries[0].message), entries[0])
        assertNull(Logcat.parse("--------- beginning of main"))
        // Dwukropek w treści nie może uciąć znacznika ani wiadomości.
        assertEquals("a: b: c", Logcat.parse("12-28 07:01:08.779  1  2 I Tag: a: b: c")!!.message)
        assertTrue(entries.filter(LogFilter(minLevel = LogLevel.ERROR)::matches).all { it.level >= LogLevel.ERROR })
        assertEquals(entries.count { it.pid == 566 }, entries.count(LogFilter(pids = setOf(566))::matches))
        assertTrue(entries.any(LogFilter(query = "provider.*gms", isRegex = true)::matches))
        val broken = LogFilter(query = "(", isRegex = true)
        assertFalse(broken.isValid)
        assertTrue(broken.matches(entries[0]))
        val crash = listOf("FATAL EXCEPTION: main", "Process: a, PID: 1", "java.lang.IllegalStateException: x", "at a.b")
            .map { LogEntry("", 1, 1, LogLevel.ERROR, "AndroidRuntime", it) }
        assertEquals("java.lang.IllegalStateException: x", Logcat.crashSummary(crash))
    }

    @Test fun `zakonczenia procesow i ranking`() {
        val exits = Processes.parseExits(fixture("exitinfo"))
        val anr = exits.first { it.reason == ExitReason.ANR && it.description == "bg anr" && it.rssKb == 100L * 1024 }
        assertEquals("com.google.android.inputmethod.latin", anr.packageName)
        assertEquals("bg anr", anr.description)
        assertEquals(100L * 1024, anr.rssKb)
        assertTrue(exits.any { it.reason == ExitReason.DEPENDENCY_DIED })

        val processes = Processes.parseList(fixture("ps"))
        assertTrue(processes.any { it.name == "system_server" && !it.isApp })
        val gms = processes.first { it.packageName == "com.google.android.gms" }
        assertTrue(gms.isApp && gms.rssKb > 10_000)
        val pss = Processes.parsePss("Total PSS by process:\n    104,567K: com.google.android.gms (pid ${gms.pid} / activities)\n      1,000K: sh (pid 5)\n\nTotal PSS by OOM adjustment:\n    104,567K: x (pid 9)")
        assertEquals(listOf(104567L, 1000L), pss.map { it.pssKb })
        val ranked = Processes.rank(processes, pss, exits)
        assertTrue(ranked.zipWithNext().all { (a, b) -> a.memoryKb >= b.memoryKb })
        assertTrue(ranked.none { it.packageName == "system_server" })

        val moved = processes.map { if (it.pid == gms.pid && processes.count { p -> p.name == it.name } == 1) it.copy(pid = 99999) else it }
        assertEquals(gms.name, Processes.restarts(processes, moved).single().process)
        assertTrue(Processes.restarts(processes, processes).isEmpty())
    }

    @Test fun `ekran kodeki siec`() {
        val display = Media.parseDisplay(fixture("display"))
        assertEquals(DisplayMode(1920, 1080, 60f), display.active)
        assertTrue(display.hdr.isEmpty())
        val hdr = Media.parseDisplay("DisplayDeviceInfo{\"HDMI\": supportedModes [{id=1, width=3840, height=2160, fps=59.94, x}, {id=2, width=1920, height=1080, fps=23.976, x}], hdrCapabilities HdrCapabilities{mSupportedHdrTypes=[2, 3], mMaxLuminance=500.0}, type EXTERNAL}\n mActiveModeId=2")
        assertEquals(listOf(HdrType.HDR10, HdrType.HLG), hdr.hdr)
        assertEquals(DisplayMode(1920, 1080, 23.98f), hdr.active)

        val codecs = Media.parseCodecs(fixture("codecs"))
        val hevc = codecs.first { it.mime == "video/hevc" }
        assertEquals("4096x4096", hevc.maxSize)
        assertEquals(false, hevc.isHardware)
        assertTrue("Main/Main 5.1" in hevc.profiles)

        val wifi = "mWifiInfo SSID: \"Dom 5G\", BSSID: aa:bb:cc:dd:ee:ff, Wi-Fi standard: 6, RSSI: -52, Link speed: 1200Mbps, Tx Link speed: 1200Mbps, Max Supported Tx Link speed: 1201Mbps, Rx Link speed: 1080Mbps, Max Supported Rx Link speed: 1201Mbps, Frequency: 5180MHz"
        val ping = "5 packets transmitted, 5 received, 0% packet loss, time 1205ms\nrtt min/avg/max/mdev = 0.412/0.634/0.911/0.1 ms"
        val net = NetworkReport.parse("1.1.1.1 via 192.168.1.1 dev wlan0 table 1021 src 192.168.1.40 uid 2000", "-1", wifi, ping)
        assertEquals(LinkType.WIFI to "192.168.1.1", net.active to net.gateway)
        assertEquals(NetworkReport.Wifi("Dom 5G", -52, 1200, 1080, 5180, 6), net.wifi)
        assertEquals(NetworkReport.Ping(0.634f, 0.911f, 0), net.ping)
        assertNull(net.ethernetMbps)
        assertNull(NetworkReport.parse("", "100", fixture("wifi"), "").wifi)
    }

    @Test fun `anonimizacja`() {
        val r = Redactor(listOf("RTD1325ABC", "Salon Kowalskich"))
        val text = """
            host 192.168.1.40 gw 10.0.0.1 pub 83.12.4.5 local 127.0.0.1 mac aa:bb:cc:dd:ee:ff ver 12.1.0.3301
            SSID: "Dom 5G", BSSID: aa:bb:cc:dd:ee:00 serial RTD1325ABC tv salon kowalskich
            Account {name=jan@example.com, type=com.google} jan.k@poczta.example.pl fe80::5054:ff:fe12:3456
            /sdcard/Download/umowa-kowalski.pdf /storage/emulated/0/Android/data/com.x/files
            [ro.serialno]: [XYZ123]
        """.trimIndent()
        val out = r.redact(text)
        listOf("1.40", "10.0.0.1", "83.12", "aa:bb", "Dom 5G", "RTD1325ABC", "owalski", "jan", "5054", "XYZ123").forEach { assertFalse("$it w: $out", it in out) }
        listOf("192.168.x.x", "127.0.0.1", "Android/data/com.x/files", "12.1.0.3301").forEach { assertTrue("$it w: $out", it in out) }
        val zip = ByteArrayOutputStream().also { ReportArchive.write(it, mapOf("a.txt" to text), r) }
        val stored = ZipInputStream(zip.toByteArray().inputStream()).run { nextEntry; readBytes().decodeToString() }
        assertEquals(out, stored)
    }

    @Test fun `raport markdown`() {
        val md = BugReport(specs, "com.a.b", null, Processes.parseExits(fixture("exitinfo")), fixture("logcat").lines().mapNotNull(Logcat::parse), "2026-12-28").markdown()
        assertTrue("# Raport: com.a.b" in md && "ANR" in md)
    }

    @Test fun `parser dumpsys media_session podaje pozycje z tej chwili`() {
        val dump = """
            1001.00 3000.00
            MEDIA SESSION SERVICE (dumpsys media_session)
            Sessions Stack - have 2 sessions:
              TiviMate ar.tvplayer.tv/TiviMateSession (userId=0)
                ownerPid=4112, ownerUid=10142, userId=0
                package=ar.tvplayer.tv
                active=true
                state=PlaybackState {state=PLAYING(3), position=4360000, buffered position=4390000, speed=1.0, updated=991000, actions=822}
                metadata: size=4, description=Canal+ Sport, Liga Mistrzów: Real Madryt – Bayern, null
              Spotify com.spotify.tv.android/SpotifySession (userId=0)
                package=com.spotify.tv.android
                active=true
                state=PlaybackState {state=2, position=134000, speed=0.0}
                metadata: size=3, description=Małomiasteczkowy, Dawid Podsiadło, null
            Audio player states:
              none
        """.trimIndent()

        val t0 = 1_000_000_000_000L
        val wall0 = 1_750_000_000_000L
        val all = MediaSessions.parse(dump, nowNanos = t0, nowWallMs = wall0)
        assertEquals(2, all.size)

        val active = MediaSessions.parseActive(dump, nowNanos = t0, nowWallMs = wall0)!!
        assertEquals("ar.tvplayer.tv", active.packageName)
        assertEquals("Canal+ Sport", active.title)
        assertEquals("Liga Mistrzów: Real Madryt – Bayern", active.subtitle)
        assertEquals(TvPlaybackState.PLAYING, active.state)
        // Od chwili `updated` na zegarze TV minęło 10 s. Czasu trwania dumpsys nie podaje.
        assertEquals(4_370_000L, active.positionMs)
        assertFalse(active.hasTimeline)
        assertEquals("wstrzymany stoi w miejscu", 134_000L, all[1].positionMs)
        assertEquals("bez zegara TV pozycja zostaje taka, jak w zapisie", 4_360_000L, MediaSessions.parseActive(dump.substringAfter('\n'))!!.positionMs)
    }

    @Test fun `odczyt pomocnika podaje czas do konca`() {
        val t0 = 1_000_000_000_000L
        val wall0 = 1_750_000_000_000L
        val reply = "com.spotify.tv.android\t2\t134000\t0.0\t218000\tMałomiasteczkowy\tDawid Podsiadło\n" +
            "ar.tvplayer.tv\t3\t4360000\t1.0\t6300000\tCanal+ Sport\tLiga Mistrzów: Real Madryt – Bayern\n" +
            "ar.tvplayer.tv; reboot\t3\t0\t1.0\t0\tx\ty\nurwany wiersz\n"
        val sessions = MediaSessions.parseHelper(reply, nowNanos = t0, nowWallMs = wall0)
        assertEquals(2, sessions.size)
        val active = MediaSessions.pick(sessions, "com.spotify.tv.android")!!
        assertEquals("gra ważniejsze niż wstrzymane", "ar.tvplayer.tv", active.packageName)
        assertEquals("Liga Mistrzów: Real Madryt – Bayern", active.subtitle)

        // Po 10 sekundach szacowana pozycja rośnie, a pozostały czas maleje o 10 s.
        val t10 = t0 + 10_000_000_000L
        assertEquals(4_370_000L, active.estimatedPositionMs(t10))
        assertEquals(1_930_000L, active.remainingMs(t10))
        assertEquals(wall0 + 1_940_000L, active.estimatedEndWallMs(t10))
        assertTrue(active.progress(t10)!! in 0.69f..0.70f)

        val diag = MediaSessions.diagnosticSummary(sessions)
        assertTrue("package=ar.tvplayer.tv" in diag)
        assertTrue("title=Canal+ Sport" in diag)
        assertTrue("duration=6300000 ms" in diag)
    }

    @Test fun `kanal na zywo nie ma osi czasu`() {
        // Gdy aktywny jest tylko PAUSED bez duration (kanał live bez EPG duration):
        val liveNoDuration = """
            package=ar.tvplayer.tv
            active=true
            state=PlaybackState {state=3, position=0, speed=1.0}
            metadata: size=2, description=TVP 1 HD, Wiadomości, null
        """.trimIndent()
        val live = MediaSessions.parseActive(liveNoDuration)!!
        assertEquals("TVP 1 HD", live.title)
        assertEquals("Wiadomości", live.subtitle)
        assertFalse(live.hasTimeline)
        assertNull(live.remainingMs())
        assertNull(live.progress())
    }
}

class SafetyTest {
    @get:Rule val tmp = TemporaryFolder()
    private val guard = BootloopGuard(setOf("com.moj.launcher"))
    private fun app(name: String, enabled: Boolean = true, installed: Boolean = true, system: Boolean = true) = InstalledApp(name, 1, "/x", system, enabled, installed)

    @Test fun `pakiety krytyczne sa chronione`() {
        listOf(
            "android", "com.android.systemui", "com.google.android.gms", "com.google.android.gsf", "com.android.vending",
            "com.google.android.apps.tv.launcherx", "com.android.tv.settings", "com.google.android.webview", "com.google.android.trichromelibrary_12345",
            "com.google.android.packageinstaller", "com.android.bluetooth", "com.google.android.networkstack.tethering", "com.android.providers.settings",
            "com.google.android.wifi.resources", "com.realtek.ota", "com.vendor.systemupdate", "com.moj.launcher",
        ).forEach { assertTrue(it, guard.isProtected(it)) }
        listOf("com.android.printspooler", "com.netflix.ninja", "com.example.rotary").forEach { assertFalse(it, guard.isProtected(it)) }
        assertThrows(IllegalArgumentException::class.java) { DebloatPlan.create(listOf("com.netflix.ninja", "com.android.vending"), guard, RemovalMethod.DISABLE) }
    }

    @Test fun `baza nie zawiera pakietow chronionych ani powtorzen`() {
        val entries = DebloatDatabase.builtIn.entries
        assertEquals(entries.size, entries.map { it.packageName }.distinct().size)
        entries.forEach { e ->
            assertFalse(e.packageName, BootloopGuard().isProtected(e.packageName))
            assertTrue(e.packageName, listOf(e.pl.name, e.pl.effect, e.en.name, e.en.effect).all(String::isNotBlank))
        }
        assertTrue(entries.filter { it.light }.all { it.level == RiskLevel.RECOMMENDED })
        assertThrows(IllegalArgumentException::class.java) { DebloatDatabase.parse("""{"version":1,"entries":[{"package":"a;reboot","level":"recommended","pl":{"name":"","effect":""},"en":{"name":"","effect":""}}]}""") }
    }

    @Test fun `profile pomijaja chronione wyjatki i nieznane`() {
        val apps = listOf("com.android.printspooler", "com.google.android.play.games", "com.google.android.tvrecommendations", "com.nieznany", "com.google.android.gms", "com.google.android.katniss").map { app(it) }
        val items = Debloat.items(apps, DebloatDatabase.builtIn.entries, guard, setOf("com.google.android.play.games"))
        assertEquals(setOf("com.android.printspooler"), Debloat.preset(DebloatProfile.LIGHT, items))
        assertEquals(setOf("com.android.printspooler", "com.google.android.tvrecommendations"), Debloat.preset(DebloatProfile.RECOMMENDED, items))
        assertTrue(Debloat.preset(DebloatProfile.CUSTOM, items).isEmpty())
    }

    @Test fun `aktywne pakiety z odczytu`() {
        val used = BootloopGuard.parseInUse("priority=0\ncom.a.home/.Main", "com.b.ime/.Service", "  Current WebView package (name, version): (com.google.android.webview, 90)", "")
        assertEquals(setOf("com.a.home", "com.b.ime", "com.google.android.webview"), used)
    }

    @Test fun `powrot do migawki odtwarza stan`() {
        val before = Snapshot(createdAt = 0, device = "d", fingerprint = "f", packages = listOf(app("com.a"), app("com.b"), app("com.c", enabled = false), app("com.d")))
        val now = listOf(app("com.a", enabled = false), app("com.b", installed = false), app("com.c"), app("com.nowa"))
        assertEquals(
            listOf("pm enable --user 0 com.a", "cmd package install-existing --user 0 com.b", "pm disable-user --user 0 com.c"),
            before.restorePlan(now).map { it.command },
        )
        assertEquals(listOf("com.d"), before.missing(now).map { it.packageName })
        assertTrue(before.restorePlan(before.packages).isEmpty())
        assertEquals(before, Snapshot.decode(before.encode()))
        assertThrows(IllegalArgumentException::class.java) { Snapshot.decode(before.encode().replace("com.a\"", "com.a;reboot\"")) }
    }

    @Test fun `skrypt ratunkowy naprawde wywoluje adb`() {
        val snapshot = Snapshot(createdAt = 0, device = "d", fingerprint = "f", packages = listOf(app("com.a"), app("com.b", enabled = false), app("com.c")))
        val log = File(tmp.root, "log")
        File(tmp.root, "adb").apply { writeText("#!/bin/sh\necho \"\$*\" >> '$log'\n"); setExecutable(true) }
        val script = File(tmp.root, "r.sh").apply { writeText(RescueScript.shell(snapshot, setOf("com.a", "com.b"))) }
        val process = ProcessBuilder("sh", script.path, "192.168.1.40").apply { environment()["PATH"] = "${tmp.root}:/usr/bin:/bin" }.redirectErrorStream(true).start()
        assertEquals(0, process.waitFor())
        assertEquals(
            listOf(
                "connect 192.168.1.40:5555", "-s 192.168.1.40:5555 wait-for-device",
                "-s 192.168.1.40:5555 shell cmd package install-existing --user 0 com.a; pm enable --user 0 com.a",
                "-s 192.168.1.40:5555 reboot",
            ),
            log.readLines(),
        )
        val bat = RescueScript.batch(snapshot)
        assertTrue("com.c" in bat && "com.b" !in bat && bat.lines().size > 5 && "\r\n" in bat)
    }

    @Test fun `przywracanie ustawien tylko z bialej listy`() {
        val a = mapOf("global" to mapOf("private_dns_mode" to "off", "adb_enabled" to "1"), "secure" to mapOf("x" to "1"))
        val b = mapOf("global" to mapOf("private_dns_mode" to "hostname", "adb_enabled" to "0"), "system" to mapOf("font_scale" to "1.3"))
        val changes = DeviceSettings.diff(a, b)
        assertEquals(4, changes.size)
        assertEquals(listOf("settings delete system font_scale", "settings put global private_dns_mode 'off'"), DeviceSettings.restoreCommands(changes))
    }

    @Test fun `polecenia plikowe odmawiaja kasowania calej pamieci`() {
        listOf("/", "/sdcard", "/sdcard/", "//sdcard//", "/storage/emulated/0", "/sdcard/x/..", "relatywna").forEach {
            assertThrows(it, IllegalArgumentException::class.java) { FileCommands.delete(listOf(it)) }
        }
        assertEquals("rm -rf -- '/sdcard/a'\\''; reboot'", FileCommands.delete(listOf("/sdcard/a'; reboot")))
        assertThrows(IllegalArgumentException::class.java) { SystemCommands.setDns("dns.example;reboot") }
        assertTrue(SystemCommands.isHostname("dns.quad9.net"))
        assertThrows(IllegalArgumentException::class.java) { NetworkReport.ping("1.1.1.1;reboot") }
    }

    @Test fun `makro zapis i zatrzymanie na bledzie`() {
        val macro = Macro("Test", listOf(MacroStep.Key(3), MacroStep.Require("getprop x", "tak"), MacroStep.ClearCache))
        assertEquals(macro, Macro.decode(macro.encode()))
        assertTrue(macro.needsConfirmation)
        val executed = mutableListOf<String>()
        val host = object : MacroHost {
            override suspend fun shell(command: String) = io.github.jack4b.leelboxpilot.adb.ShellResult(0, "nie", "").also { executed += command }
            override suspend fun wait(millis: Long) = Unit
            override suspend fun redeploy(grantPermissions: Boolean) = ""
            override suspend fun networkReport() = ""
        }
        val events = mutableListOf<MacroEvent>()
        kotlinx.coroutines.runBlocking { MacroRunner.run(macro, host).collect(events::add) }
        assertEquals(listOf("input keyevent 3", "getprop x"), executed)
        assertTrue(events.last() is MacroEvent.Failed)
        assertNotNull(events.firstOrNull { it is MacroEvent.Finished })
    }

    @Test fun `rozmiary aplikacji z diskstats`() {
        val text = "Data-Free: 1K\nApp Size: 3\nPackage Names: [\"com.a\",\"com.b\"]\nApp Sizes: [100,200]\nApp Data Sizes: [5,6]\nCache Sizes: [7,8]\n"
        assertEquals(mapOf("com.a" to AppSize(100, 5, 7), "com.b" to AppSize(200, 6, 8)), AppCatalog.parseSizes(text))
        assertEquals(emptyMap<String, AppSize>(), AppCatalog.parseSizes("Data-Free: 1K"))
    }

    @Test fun `budziki, zadania i poziom uspienia`() {
        val alarms = "  1000:android +1m running, 8 wakeups:\n  Alarm Stats:\n  1000:android +1m42s177ms running, 8 wakeups:\n    +46s 0 wakes 18 alarms, last -38s:\n  *ACTIVE* u0a36:com.android.providers.calendar 0 running, 1 wakeups:\n"
        assertEquals(mapOf("android" to 8, "com.android.providers.calendar" to 1), Processes.parseAlarms(alarms))
        assertEquals(mapOf("com.a" to 2, "android" to 1), Processes.parseJobs("  JOB #1000/1: 1482a31 com.a/.X\n  JOB #u0a5/2: ab com.a/.Y\n  JOB #1000/800: b03191b android/com.B\n"))
        assertEquals(mapOf("com.a" to 45), Processes.parseStandby("com.a: 45\nbzdura"))
    }

    @Test fun `opcje programisty i ukryte ekrany`() {
        assertEquals(setOf(DeveloperOption.MENU, DeveloperOption.STAY_AWAKE), DeveloperOptions.parse("1\n7\nnull\n0\n0.5").enabled)
        assertEquals(DeveloperState(emptySet(), 1f), DeveloperOptions.parse("null\nnull\nnull\nnull\nnull"))
        assertEquals("settings put global development_settings_enabled 1", DeveloperOption.MENU.set(true))
        val found = SettingsScreen.parse("DEVELOPER com.android.tv.settings/.system.development.DevelopmentActivity\nBLUETOOTH No activity found\nSECURITY com.x/.Stubs\$Stub\nAPPS android/com.android.internal.app.ResolverActivity")
        assertEquals(listOf(SettingsScreen.DEVELOPER), found)
    }
}
