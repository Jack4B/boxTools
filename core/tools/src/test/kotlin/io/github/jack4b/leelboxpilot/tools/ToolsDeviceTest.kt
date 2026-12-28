package io.github.jack4b.leelboxpilot.tools

import io.github.jack4b.leelboxpilot.adb.shell
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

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
        assertTrue(SystemCommands.parseComponents(c.shell(SystemCommands.LIST_HOMES).stdout).isNotEmpty())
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
