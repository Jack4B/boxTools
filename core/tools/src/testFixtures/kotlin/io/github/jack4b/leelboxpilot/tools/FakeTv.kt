package io.github.jack4b.leelboxpilot.tools

import io.github.jack4b.leelboxpilot.adb.FakeAdbd
import io.github.jack4b.leelboxpilot.adb.ShellResult
import java.io.Closeable
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/** Pliki w `fixtures` to prawdziwe wyniki poleceń z Google TV 12 (API 31). */
fun fixture(name: String): String = object {}.javaClass.getResource("/fixtures/$name")!!.readText()

/** Symulowany TV box: odpowiada na polecenia aplikacji i pamięta, co wyłączono. */
class FakeTv(auth: FakeAdbd.Auth = FakeAdbd.Auth.NONE, private val serial: String = "L1TEST0001", port: Int = 0, private val override: (String) -> String? = { null }) : Closeable {
    val commands = CopyOnWriteArrayList<String>()
    val disabled: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    val removed: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    val settings = java.util.concurrent.ConcurrentHashMap<String, String>(
        mapOf(
            "global/private_dns_mode" to "opportunistic", "secure/screensaver_enabled" to "1", "system/screen_off_timeout" to "900000",
            "secure/screensaver_components" to "com.google.android.apps.tv.dreamx/.service.Backdrop", "global/window_animation_scale" to "1.0",
        ),
    )
    /** Strażnik zainstalowany na TV. */
    @Volatile var boxGuard = false
    /** Odcisk systemu z prawdziwego Leelboxa L1. */
    @Volatile var leelbox = false
    /** Pakiet z plikiem o tej sumie, jak backdoor w fabrycznym systemie. */
    @Volatile var backdoor: Pair<String, String>? = null
    private val factoryApp get() = backdoor?.let { "\npackage:/system/priv-app/app_xcpe_preset/app_xcpe_preset.apk=${it.first} versionCode:12 uid:1000" }.orEmpty()
    private val ticks = AtomicInteger()
    val adbd = FakeAdbd(auth, port = port, shell = ::reply)

    private fun reply(command: String): ShellResult {
        if (MARK !in command) return single(command)
        return ShellResult(0, command.split("\necho; echo $MARK\n").joinToString("\n\n$MARK\n") { single(it.removePrefix("(").removeSuffix(") 2>/dev/null")).stdout }, "")
    }

    private fun single(command: String): ShellResult {
        commands += command
        val output = override(command) ?: answer(command)
        return ShellResult(0, output, "")
    }

    private fun packages(text: String, keep: (String) -> Boolean) = text.lines().filter { it.startsWith("package:") && keep(name(it)) }.joinToString("\n")
    private fun name(line: String) = line.removePrefix("package:").substringBefore(" versionCode:").substringAfterLast('=')

    /** Aplikacja widoczna na TV. */
    @Volatile var foreground = "com.google.android.apps.tv.launcherx"

    /** Pakiet z [disabled], który wyłączył sam system. */
    @Volatile var asleep: String? = null

    /** Symulowany wynik `dumpsys media_session` (domyślnie pusty — nic nie gra). */
    @Volatile var mediaSession: String = ""

    private fun homes(all: Boolean) = listOf(2 to "com.google.android.apps.tv.launcherx/.home.HomeActivity", 1 to "com.google.android.tungsten.setupwraith/.RecoveryActivity", 0 to "com.example.launcher/.Main")
        .filter { all || it.second.substringBefore('/') !in disabled }

    private fun homeList(homes: List<Pair<Int, String>>) = homes.joinToString("\n") { (priority, name) -> "    priority=$priority preferredOrder=0 match=0x108000 specificIndex=-1 isDefault=true\n    $name" }

    private fun answer(command: String): String {
        Regex("settings put (\\w+) (\\S+) (.+?)(?:;|$)").findAll(command).forEach { settings["${it.groupValues[1]}/${it.groupValues[2]}"] = it.groupValues[3].trim('\'') }
        Regex("pm disable-user --user 0 (\\S+)").find(command)?.let { disabled += it.groupValues[1]; return "Package ${it.groupValues[1]} new state: disabled-user" }
        Regex("pm enable --user 0 (\\S+)").find(command)?.let { disabled -= it.groupValues[1]; return "Package ${it.groupValues[1]} new state: enabled" }
        Regex("pm uninstall -k --user 0 (\\S+)").find(command)?.let { removed += it.groupValues[1]; return "Success" }
        Regex("cmd package install-existing --user 0 (\\S+)").find(command)?.let { removed -= it.groupValues[1]; return "Package ${it.groupValues[1]} installed for user: 0" }
        val load = ticks.get()
        return when {
            command == "getprop" -> (if (leelbox) PROPS.replace("Test/box/box:12/TEST/1", "Leelbox/HPR322-Leelbox/RMQ:12/STTB.220726.001/C1.0.8_20250325") else PROPS) + "[ro.serialno]: [$serial]\n"
            command.startsWith("settings delete global ") -> "".also { command.split("; ").filter { it.startsWith("settings delete") }.forEach { settings -= "global/" + it.substringAfterLast(' ') }; if ("pm uninstall" in command) boxGuard = false }
            command.startsWith("cmd package install-create") -> "Success: created install session [1]"
            command.startsWith("cmd package install-write") -> "Success: streamed"
            command.startsWith("cmd package install-commit") -> "Success".also { boxGuard = true }
            command == "pm list packages --user 0 ${BoxGuard.PACKAGE}" -> if (boxGuard) "package:${BoxGuard.PACKAGE}" else ""
            command == MacroRecorder.FOREGROUND -> "  topResumedActivity=ActivityRecord{1f u0 $foreground/.Main t12}"
            command == "wm size" -> "Physical size: 1920x1080"
            command == "wm density" -> "Physical density: 320"
            command == "cat /proc/meminfo" -> "MemTotal:        4042876 kB\nMemFree:          412000 kB\nMemAvailable:    ${1_890_000 + (load % 7) * 21_000} kB\nSwapTotal:       2021436 kB\nSwapFree:        1700000 kB\n"
            command == "cat /proc/uptime" -> "${274_320 + ticks.incrementAndGet() * 2}.55 900000.00"
            command.startsWith("grep ^cpu") -> (listOf("") + (0..3).map { it.toString() }).joinToString("\n") { core ->
                val factor = if (core.isEmpty()) 4 else 1
                val busy = (0 until load).sumOf { 40 + (it * 37 + (core.toIntOrNull() ?: 0) * 29) % 70 }
                "cpu$core ${busy * factor} 0 0 ${(load * 200 - busy) * factor} 0 0 0 0 0 0"
            }
            command.startsWith("df -k") -> "Filesystem 1K-blocks Used Available Use% Mounted on\n/dev/block/dm-5 24905680 9126940 15778740 37% /data"
            command == "dumpsys thermalservice" -> "Current temperatures from HAL:\n\tTemperature{mValue=52.4, mType=0, mName=cpu-thermal, mStatus=0}\nCurrent cooling devices from HAL:\n"
            command == "cat /proc/net/dev" -> "eth0: ${load * 2_400_000L} 0 0 0 0 0 0 0 ${load * 310_000L} 0 0 0 0 0 0 0"
            command.startsWith("pm list packages -d") -> disabled.joinToString("\n") { "package:$it" }
            command == AppReview.COMMANDS[0] -> listOf("com.example.tvsample" to "null", "com.example.probe" to "com.android.vending").filter { it.first !in disabled }.joinToString("\n") { "package:${it.first}  installer=${it.second}" }
            command == AppReview.COMMANDS[5] -> "com.example.tvsample\ncom.example.probe\ncom.android.systemui"
            command.startsWith("pm list packages -3") -> fixture("pkgs3")
            command.startsWith("pm list packages -u") -> fixture("pkgsu") + USER_APPS + factoryApp
            command.startsWith("pm list packages") -> packages(fixture("pkgs") + USER_APPS + factoryApp) { it !in removed }
            command.startsWith("sha256sum ") -> Regex("'(/[^']+)'").findAll(command).joinToString("\n") { m ->
                "${if ("app_xcpe_preset" in m.groupValues[1]) backdoor!!.second else "0".repeat(64)}  ${m.groupValues[1]}"
            }
            command == "ps -A -o NAME" -> "NAME\nsystem_server\n" + backdoor?.first?.takeIf { it !in disabled }?.let { "$it:push" }.orEmpty()
            command == Backdoor.CONNECTIONS -> "  sl  local_address rem_address   st\n"
            command == AppCatalog.DISK_STATS -> "Package Names: [\"com.example.tvsample\",\"com.example.probe\"]\nApp Sizes: [84200000,1200000]\nApp Data Sizes: [31000000,20000]\nCache Sizes: [12500000,0]"
            command.startsWith("dumpsys package ") -> fixture("dumpsys-package")
            command.startsWith("dumpsys activity exit-info") -> fixture("exitinfo")
            command.startsWith("dumpsys meminfo") -> fixture("meminfo")
            command.startsWith("ps -A") -> fixture("ps")
            command.startsWith("dumpsys display") -> fixture("display")
            command.startsWith("dumpsys media.player") -> fixture("codecs")
            command == MediaSessions.COMMAND -> mediaSession
            command.startsWith("logcat -v") || command.startsWith("logcat -d") -> fixture("logcat")
            // Jak Google TV: ekran systemu wygrywa priorytetem, dopóki ktoś go nie wyłączy.
            command == SystemCommands.CURRENT_HOME -> homes(false).first().second
            "enabled=3" in command -> disabled.filter { it != asleep && it in command }.joinToString("\n")
            command == HomeScreens.LIST -> homeList(homes(false))
            command == HomeScreens.LIST_WITH_DISABLED -> homeList(homes(true))
            command == SystemCommands.LIST_SCREENSAVERS -> "com.google.android.apps.tv.dreamx/.service.Backdrop\ncom.android.dreams.basic/.Colors"
            command == SettingsScreen.FIND -> SettingsScreen.entries.filter { it != SettingsScreen.BLUETOOTH }.joinToString("\n") { "${it.name} com.android.tv.settings/.${it.name}" }
            command.startsWith("settings get secure default_input_method") -> "com.google.android.inputmethod.latin/.LatinIME"
            command == AppReview.COMMANDS[1] -> "com.example.tvsample/.Clicker:com.google.android.marvin.talkback/.TalkBackService"
            "settings get " in command -> Regex("settings get (\\w+) ([a-z_]+)").findAll(command).joinToString("\n") { settings["${it.groupValues[1]}/${it.groupValues[2]}"] ?: "null" }
            command.startsWith("settings list ") -> settings.filterKeys { it.startsWith(command.removePrefix("settings list ") + "/") }.map { "${it.key.substringAfter('/')}=${it.value}" }.joinToString("\n")
            command.startsWith("ip route get") -> "1.1.1.1 via 192.168.1.1 dev eth0 src 192.168.1.50 uid 2000"
            command.startsWith("cat /sys/class/net/eth0/speed") -> "1000"
            command.startsWith("ping ") -> "5 packets transmitted, 5 received, 0% packet loss, time 1204ms\nrtt min/avg/max/mdev = 0.412/0.638/0.921/0.170 ms"
            command == "ls -1 /storage" -> "emulated\nself\n1A2B-3C4D"
            command.startsWith("am get-standby-bucket") -> "com.google.android.gms: 5\ncom.google.android.youtube.tv: 10"
            else -> ""
        }
    }

    override fun close() = adbd.close()

    private companion object {
        val USER_APPS = listOf("com.example.tvsample", "com.example.probe").joinToString("") { "\npackage:/data/app/~~x==/$it-y==/base.apk=$it versionCode:12 uid:10101" }
        const val MARK = "@@kanapilot@@"
        const val PROPS = "[ro.product.model]: [TV Box 4K]\n[ro.product.manufacturer]: [Test]\n[ro.build.version.release]: [12]\n[ro.build.version.sdk]: [31]\n" +
            "[ro.product.cpu.abilist]: [armeabi-v7a,armeabi]\n[ro.board.platform]: [test]\n[ro.build.fingerprint]: [Test/box/box:12/TEST/1:user/release-keys]\n[persist.sys.locale]: [pl-PL]\n"
    }
}
