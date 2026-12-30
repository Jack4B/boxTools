package io.github.jack4b.leelboxpilot.tools

import io.github.jack4b.leelboxpilot.adb.ApkSource
import io.github.jack4b.leelboxpilot.adb.install
import io.github.jack4b.leelboxpilot.adb.shell
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Pełne przejścia na prawdziwym Androidzie TV. CI uruchamia je na kilku wersjach systemu. */
class ToolsDeviceTest {
    @Test fun `debloat i powrot do migawki`() = withDevice { c ->
        val specs = DeviceSpecs.read(c)
        val guard = BootloopGuard.detect(c)
        val home = SystemCommands.parseComponents(c.shell(SystemCommands.CURRENT_HOME).stdout).first()
        val keyboard = c.shell("settings get secure default_input_method").stdout.trim()
        listOf(home, keyboard).forEach { assertTrue(it, '/' in it && guard.isProtected(it.substringBefore('/'))) }
        assertTrue(guard.isProtected("com.google.android.webview"))
        val base = Snapshot.take(c, specs, 0)
        // Dwa pakiety z naszej bazy, które są na tym systemie.
        val (first, second) = listOf("com.android.printspooler", "com.google.android.play.games", "com.google.android.videos", "com.android.wallpaperbackup", "com.google.android.tts", "com.google.android.youtube.tvmusic")
            .filter { name -> base.packages.any { it.packageName == name && it.isEnabled && it.isInstalled } }
        println("SDK ${specs.sdk}: $home, $first, $second")
        assertTrue(base.packages.size > 50 && base.settings.getValue("global").isNotEmpty())

        val disabled = DebloatPlan.create(listOf(first), guard, RemovalMethod.DISABLE)
        val removed = DebloatPlan.create(listOf(second), guard, RemovalMethod.UNINSTALL_FOR_USER)
        (disabled.commands + removed.commands).forEach { assertTrue(it.command, c.shell(it.command, 180_000).isSuccess) }

        val changed = AppCatalog.list(c)
        assertFalse(changed.single { it.packageName == first }.isEnabled)
        assertFalse(changed.single { it.packageName == second }.isInstalled)

        val plan = base.restorePlan(changed)
        assertEquals(2, plan.size)
        plan.forEach { assertTrue(it.command, c.shell(it.command, 180_000).isSuccess) }
        fun state(apps: List<InstalledApp>) = apps.associate { it.packageName to (it.isEnabled to it.isInstalled) }
        assertEquals(state(base.packages), state(AppCatalog.list(c)))
    }

    @Test fun `odczyty na zywym systemie`() = withDevice { c ->
        val a = StatsSample.read(c)
        val live = LiveStats.between(a, StatsSample.read(c))
        assertEquals(c.shell("ls -d /sys/devices/system/cpu/cpu[0-9]*").stdout.trim().lines().size, live.coresPercent.size)
        assertTrue(live.memory.total > 0 && live.disk != null)
        // Obraz Androida 9 nie ma czujników, a usługa temperatur pojawiła się dopiero w Androidzie 10.
        if (DeviceSpecs.read(c).sdk >= 29) assertTrue(live.temperature != null)
        assertTrue(SystemCommands.parseComponents(c.shell(HomeScreens.LIST).stdout).isNotEmpty())
        assertTrue(Processes.parseList(c.shell(Processes.LIST).stdout).any { it.packageName == "com.google.android.gms" })
        assertTrue(Processes.parsePss(c.shell(Processes.MEMINFO, 90_000).stdout).any { it.process == "system" })
        // Android 9 nie podaje listy kodeków; aplikacja mówi o tym wprost.
        assertEquals(DeviceSpecs.read(c).sdk >= 29, Media.parseCodecs(c.shell(Media.CODECS).stdout).isNotEmpty())
        // Ustawienia nie na każdym systemie mają ikonę, więc bierzemy pierwszą aplikację z ekranu głównego TV.
        val onTv = SystemCommands.parseComponents(c.shell("cmd package query-activities --brief --user 0 -a android.intent.action.MAIN -c android.intent.category.LEANBACK_LAUNCHER").stdout)
        val launched = c.shell(AppCommands.launch(onTv.first().substringBefore('/')), 60_000)
        assertTrue("$onTv\n$launched", launched.isSuccess)
        assertFalse(c.shell(AppCommands.launch("com.android.shell")).isSuccess)
        val change = SettingChange("system", "font_scale", "1.0", "1.3")
        DeviceSettings.restoreCommands(listOf(change)).forEach { assertTrue(c.shell(it).isSuccess) }
    }

    /** Nagrywanie opiera się na nazwie widocznej aplikacji, a makro na tych poleceniach. */
    @Test fun `widoczna aplikacja i polecenia makr`() = withDevice { c ->
        suspend fun waitFor(name: String) {
            val seen = withTimeoutOrNull(60_000) {
                while (MacroRecorder.parseForeground(c.shell(MacroRecorder.FOREGROUND).stdout) != name) { closeDebuggingPrompt(c); delay(500) }
            }
            if (seen == null) error("Nie widać $name\n" + c.shell("dumpsys activity activities | grep -E 'ResumedActivity|Hist '").stdout)
        }
        val home = c.shell(SystemCommands.CURRENT_HOME).stdout.trim().substringBefore('/')
        for (step in Macro.forApp("Test", "com.example.probe", wake = true, freeMemory = true, restart = true).steps) {
            val result = c.shell(step.preview!!, 60_000)
            assertTrue("$step\n$result", result.isSuccess && "Exception" !in result.message)
        }
        waitFor("com.example.probe")
        assertTrue(c.shell(MacroStep.Key(Keys.VOLUME_DOWN, hold = true).preview!!, 60_000).isSuccess)
        assertTrue(c.shell(MacroStep.Key(Keys.HOME).preview!!, 60_000).isSuccess)
        waitFor(home)
    }

    /** Wybór innego ekranu musi zadziałać także po naciśnięciu Home, a powrót odtworzyć stan sprzed zmiany. */
    @Test fun `wlasny ekran glowny i powrot do systemowego`() = withDevice { c ->
        val apk = System.getenv("HOME_PROBE_APK")
        assumeTrue("brak HOME_PROBE_APK", apk != null)
        val probe = "com.example.probe.home"
        suspend fun homeOnScreen(name: String) {
            c.shell("input keyevent 224; input keyevent 3")
            val shown = withTimeoutOrNull(30_000) {
                while (true) {
                    val focus = c.shell("dumpsys window | grep -E 'mCurrentFocus|mFocusedApp'").stdout
                    if ("$name/" in focus) break
                    if ("UsbDebuggingActivity" in focus) { closeDebuggingPrompt(c); c.shell("input keyevent 3") }
                    delay(300)
                }
            }
            if (shown == null) error(
                "Home nie otworzył $name\n" + c.shell(
                    "dumpsys window | grep -E 'mCurrentFocus|mFocusedApp|mAwake'; dumpsys activity activities | grep -E 'ResumedActivity|Hist '; settings get secure user_setup_complete; settings get global device_provisioned; " +
                        "${SystemCommands.CURRENT_HOME}; logcat -d -t 4000 | grep -E 'ActivityTaskManager|WindowManager|AndroidRuntime|PackageManager' | tail -n 60", 60_000,
                ).stdout,
            )
        }
        suspend fun disabled() = c.shell(HomeScreens.DISABLED_PACKAGES).stdout.lines().toSet()
        val before = HomeScreens.read(c)
        val off = disabled()
        val file = File(apk!!)
        // Play Protect na Google TV 14 i nowszych pyta na ekranie o każdą nieznaną aplikację, a na emulatorze nikt nie odpowie.
        val verify = c.shell("settings get global verifier_verify_adb_installs").stdout.trim()
        c.shell("settings put global verifier_verify_adb_installs 0")
        try {
            c.install(listOf(ApkSource(file.name, file.length(), file::inputStream)))
            val screens = HomeScreens.read(c)
            println("Ekrany główne: $screens")
            val blockers = screens.blockers(screens.all.first { it.packageName == probe })
            val asked = HomeScreens.choose(c, probe, disableBlockers = false)
            if (blockers.isNotEmpty()) {
                assertEquals(HomeScreens.Result.Blocked(blockers), asked)
                assertEquals("bez zgody nic się nie zmienia", off, disabled())
                assertEquals(HomeScreens.Result.Done, HomeScreens.choose(c, probe, disableBlockers = true))
            } else assertEquals(HomeScreens.Result.Done, asked)
            homeOnScreen(probe)
            val now = HomeScreens.read(c)
            assertEquals("wyłączone ekrany zostają na liście", screens.all.map { it.packageName }.toSet(), now.all.map { it.packageName }.toSet())
            assertEquals(blockers.map { it.packageName }.toSet(), now.all.filter { !it.isEnabled }.map { it.packageName }.toSet())

            assertEquals(HomeScreens.Result.Done, HomeScreens.choose(c, before.currentPackage, disableBlockers = false))
            assertEquals(off, disabled())
            homeOnScreen(before.currentPackage)
        } finally {
            before.all.filter { it.isEnabled }.forEach { c.shell(AppCommands.enable(it.packageName)) }
            c.shell("pm uninstall $probe")
            c.shell(if (verify == "null") "settings delete global verifier_verify_adb_installs" else "settings put global verifier_verify_adb_installs $verify")
        }
        assertEquals(before, HomeScreens.read(c))
    }

    @Test fun `sprawdzenie backdoora i zabezpieczenie`() = withDevice { c ->
        val scan = Backdoor.scan(c)
        println("Sprawdzone: ${scan.checked}, bez dostępu: ${scan.unreadable}")
        assertEquals("obraz Google jest czysty", emptyList<Backdoor.Finding>(), scan.findings)
        assertTrue(scan.unreadable.toString(), scan.checked > 50 && scan.unreadable.isEmpty())
        // Zwykły pakiet systemowy zamiast backdoora: liczy się to, że zamki działają i dają się cofnąć.
        val app = AppCatalog.list(c).first { it.isSystem && it.isEnabled && it.isInstalled && it.packageName in setOf("com.android.printspooler", "com.google.android.play.games", "com.google.android.videos", "com.android.wallpaperbackup", "com.google.android.tts") }
        val names = setOf(app.packageName)
        try {
            assertEquals(Backdoor.State.DISABLED, Backdoor.secure(c, app.packageName))
            Backdoor.quick(c, names).single().let { assertEquals(Backdoor.State.DISABLED, it.state); assertFalse(it.isRunning); assertTrue(it.sha256 != null) }
            // Na tym opiera się wybór samego wyłączenia: odinstalowanie je kasuje.
            c.shell(AppCommands.uninstallKeepingData(app.packageName))
            c.shell(AppCommands.restore(app.packageName))
            assertEquals(Backdoor.State.ACTIVE, Backdoor.quick(c, names).single().state)
            c.shell(AppCommands.uninstallKeepingData(app.packageName))
            assertEquals(Backdoor.State.DISABLED, Backdoor.secure(c, app.packageName))
        } finally {
            assertEquals(Backdoor.State.ACTIVE, Backdoor.restore(c, app.packageName))
        }
        assertEquals(app, AppCatalog.list(c).single { it.packageName == app.packageName })

        assertEquals("połączenia da się odczytać", emptyList<String>(), Backdoor.parseConnections(c.shell(Backdoor.CONNECTIONS).stdout))
        val before = c.shell("settings get global package_verifier_user_consent").stdout.trim()
        c.shell("settings put global package_verifier_user_consent -1")
        assertTrue(Backdoor.isVerifierOff(c.shell(Backdoor.VERIFIER_STATE).stdout))
        assertTrue(c.shell(Backdoor.VERIFIER_ON).isSuccess)
        assertFalse(Backdoor.isVerifierOff(c.shell(Backdoor.VERIFIER_STATE).stdout))
        if (before == "null") c.shell("settings delete global package_verifier_user_consent") else c.shell("settings put global package_verifier_user_consent $before")
    }

    @Test fun `przeglad uprawnien aplikacji`() = withDevice { c ->
        val probe = "com.example.probe"
        fun found(apps: List<ReviewedApp>) = apps.firstOrNull { it.packageName == probe }?.powers.orEmpty()
        c.shell("cmd appops set --user 0 $probe SYSTEM_ALERT_WINDOW allow; cmd appops set --user 0 $probe REQUEST_INSTALL_PACKAGES allow")
        try {
            val apps = AppReview.read(c)
            println("Przegląd: $apps")
            assertTrue("$apps", Power.OVERLAY in found(apps))
            assertFalse("z ADB, a nie ze sklepu", apps.first { it.packageName == probe }.fromStore)
        } finally {
            c.shell("cmd appops reset --user 0 $probe")
        }
        assertFalse(Power.OVERLAY in found(AppReview.read(c)))
    }

    @Test fun `opcje programisty`() = withDevice { c ->
        suspend fun state() = DeveloperOptions.parse(c.shell(DeveloperOptions.STATE, 60_000).stdout)
        val before = state()
        for (enabled in listOf(false, true)) {
            assertTrue(c.shell(DeveloperOption.MENU.set(enabled)).isSuccess)
            assertEquals(enabled, DeveloperOption.MENU in state().enabled)
        }
        assertTrue(c.shell(DeveloperOptions.setAnimations(0.5f)).isSuccess)
        assertEquals(0.5f, state().animationScale)
        c.shell(DeveloperOptions.setAnimations(before.animationScale))
        val screens = SettingsScreen.parse(c.shell(SettingsScreen.FIND, 90_000).stdout)
        assertTrue(screens.toString(), SettingsScreen.DEVELOPER in screens && SettingsScreen.UNKNOWN_SOURCES in screens && SettingsScreen.BLUETOOTH !in screens)
        assertTrue(c.shell(SettingsScreen.DEVELOPER.openCommand, 60_000).isSuccess)
    }
}
