package io.github.jack4b.leelboxpilot.tools

import io.github.jack4b.leelboxpilot.adb.AdbConnection

/** Uprawnienia, z których złośliwa aplikacja korzysta najchętniej. Uczciwe też ich używają, więc to nie jest wyrok. */
enum class Power { ACCESSIBILITY, ADMIN, VPN, INSTALL, NOTIFICATIONS, OVERLAY }

/** @property fromStore zainstalowana przez Google Play. */
data class ReviewedApp(val packageName: String, val powers: Set<Power>, val fromStore: Boolean)

object AppReview {
    private fun allowed(op: String) = "cmd appops query-op --user 0 $op allow"

    val COMMANDS = arrayOf(
        "pm list packages -3 -e -i --user 0",
        "settings get secure enabled_accessibility_services",
        "settings get secure enabled_notification_listeners",
        "settings get secure always_on_vpn_app",
        "dumpsys device_policy",
        allowed("REQUEST_INSTALL_PACKAGES"),
        allowed("SYSTEM_ALERT_WINDOW"),
    )

    /** Doinstalowane i włączone aplikacje, które mają choć jedno z tych uprawnień. Najpierw te, które mogą najwięcej. */
    suspend fun read(c: AdbConnection): List<ReviewedApp> = parse(c.batch(*COMMANDS))

    fun parse(answers: List<String>): List<ReviewedApp> {
        fun components(text: String) = text.trim().split(':').filter { '/' in it }.map { it.substringBefore('/') }.toSet()
        fun lines(text: String) = text.lines().map(String::trim).toSet()
        val holders = mapOf(
            Power.ACCESSIBILITY to components(answers[1]),
            Power.NOTIFICATIONS to components(answers[2]),
            Power.VPN to lines(answers[3]),
            Power.ADMIN to Regex("^ +([\\w.]+)/[\\w.$]+:$", RegexOption.MULTILINE).findAll(answers[4]).map { it.groupValues[1] }.toSet(),
            Power.INSTALL to lines(answers[5]),
            Power.OVERLAY to lines(answers[6]),
        )
        return Regex("^package:(\\S+)(?: +installer=(\\S+))?", RegexOption.MULTILINE).findAll(answers[0]).map { m ->
            val name = m.groupValues[1]
            ReviewedApp(name, Power.entries.filter { name in holders.getValue(it) }.toSet(), m.groupValues[2] == "com.android.vending")
        }.filter { it.powers.isNotEmpty() }.sortedWith(compareBy({ it.fromStore }, { -it.powers.size }, { it.packageName })).toList()
    }
}
