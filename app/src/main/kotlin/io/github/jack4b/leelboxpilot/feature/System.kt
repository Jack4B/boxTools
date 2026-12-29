package io.github.jack4b.leelboxpilot.feature

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.jack4b.leelboxpilot.AppGraph
import io.github.jack4b.leelboxpilot.R
import io.github.jack4b.leelboxpilot.data.TvLink
import io.github.jack4b.leelboxpilot.design.*
import io.github.jack4b.leelboxpilot.tools.DeveloperOption
import io.github.jack4b.leelboxpilot.tools.DeveloperOptions
import io.github.jack4b.leelboxpilot.tools.DeveloperState
import io.github.jack4b.leelboxpilot.tools.HomeScreen
import io.github.jack4b.leelboxpilot.tools.HomeScreens
import io.github.jack4b.leelboxpilot.tools.Keys
import io.github.jack4b.leelboxpilot.tools.SettingsScreen
import io.github.jack4b.leelboxpilot.tools.SystemCommands
import io.github.jack4b.leelboxpilot.tools.batch
import io.github.jack4b.leelboxpilot.ui.*
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.IOException
import io.github.jack4b.leelboxpilot.design.R as Icons

data class SystemState(
    val homes: HomeScreens = HomeScreens(emptyList(), ""),
    val dnsMode: String = "",
    val dnsHost: String = "",
    val saverEnabled: Boolean = false,
    val savers: List<String> = emptyList(),
    val saver: String = "",
    val timeoutMinutes: Int = 0,
    val developer: DeveloperState = DeveloperState(emptySet(), 1f),
    val screens: List<SettingsScreen> = emptyList(),
)

class SystemViewModel(graph: AppGraph) : PilotViewModel(graph) {
    val state = MutableStateFlow<SystemState?>(null)

    init {
        onLink { link -> if (link == null) state.value = null else load(link) }
    }

    private suspend fun load(link: TvLink) {
        val homes = HomeScreens.read(link.connection)
        val (dns, savers, saver) = link.connection.batch(
            SystemCommands.DNS_STATE, SystemCommands.LIST_SCREENSAVERS, SystemCommands.SCREENSAVER_STATE,
        )
        val (developer, screens) = link.connection.batch(DeveloperOptions.STATE, SettingsScreen.FIND)
        fun List<String>.value(i: Int) = getOrNull(i)?.trim()?.takeIf { it != "null" }.orEmpty()
        val dnsLines = dns.lines()
        val saverLines = saver.lines()
        state.value = SystemState(
            homes, dnsLines.value(0), dnsLines.value(1),
            saverLines.value(0) != "0", SystemCommands.parseComponents(savers), saverLines.value(1), (saverLines.value(2).toLongOrNull() ?: 0).div(60_000).coerceAtMost(9_999).toInt(),
            DeveloperOptions.parse(developer), SettingsScreen.parse(screens),
        )
    }

    private fun change(vararg commands: String, verify: (SystemState) -> Boolean = { true }) = act {
        commands.forEach { graph.run(it) }
        load(graph.requireLink())
        // Zdarza się, że system przyjmuje polecenie i nic nie zmienia, więc sprawdzamy stan po fakcie.
        if (state.value?.let(verify) == false) throw IOException(graph.app.getString(R.string.error_not_applied))
        graph.message(R.string.changed)
    }

    /** Ekran, którego wybór czeka na zgodę, i ekrany, które trzeba dla niego wyłączyć. */
    val blocked = MutableStateFlow<Pair<HomeScreen, List<HomeScreen>>?>(null)

    fun setHome(home: HomeScreen, disableBlockers: Boolean = false) = act {
        val link = graph.requireLink()
        when (val result = HomeScreens.choose(link.connection, home.packageName, disableBlockers)) {
            is HomeScreens.Result.Blocked -> blocked.value = home to result.blockers
            HomeScreens.Result.Refused -> { load(link); throw IOException(graph.app.getString(R.string.launcher_refused)) }
            HomeScreens.Result.Done -> { load(link); graph.message(R.string.changed) }
        }
    }
    fun dnsOff() = change(SystemCommands.DNS_OFF) { it.dnsMode == "off" }
    fun dnsAuto() = change(SystemCommands.DNS_AUTO) { it.dnsMode == "opportunistic" }
    fun dnsHost(host: String) = change(SystemCommands.setDns(host)) { it.dnsHost == host }
    fun enableSaver(enabled: Boolean) = change(SystemCommands.enableScreensaver(enabled)) { it.saverEnabled == enabled }
    fun setSaver(component: String) = change(SystemCommands.setScreensaver(component)) { it.saver == component }
    fun setTimeout(minutes: Int) = change(SystemCommands.setScreenTimeout(minutes)) { it.timeoutMinutes == minutes }
    /** Odczyt wszystkich ustawień trwa, więc przełącznik zmienia się od razu, a po błędzie wraca. */
    fun developer(option: DeveloperOption, enabled: Boolean) = act {
        val before = state.value
        state.value = before?.copy(developer = before.developer.copy(enabled = if (enabled) before.developer.enabled + option else before.developer.enabled - option))
        try {
            graph.run(option.set(enabled))
            load(graph.requireLink())
        } catch (e: IOException) {
            state.value = before
            throw e
        }
        if ((option in state.value?.developer?.enabled.orEmpty()) != enabled) throw IOException(graph.app.getString(R.string.error_not_applied))
    }
    fun animations(scale: Float) = change(DeveloperOptions.setAnimations(scale)) { it.developer.animationScale == scale }
    fun open(screen: SettingsScreen) = act {
        graph.run(screen.openCommand)
        graph.message(R.string.opened_on_tv)
    }

    fun startSaver() = act { graph.run(SystemCommands.START_SCREENSAVER) }

    fun power(command: String) = graph.power(command)

    fun key(code: Int) = graph.input.click(code)
}

private val SettingsScreen.label: Int
    get() = when (this) {
        SettingsScreen.ALL -> R.string.screen_all
        SettingsScreen.DEVELOPER -> R.string.screen_developer
        SettingsScreen.NETWORK -> R.string.screen_network
        SettingsScreen.BLUETOOTH -> R.string.screen_bluetooth
        SettingsScreen.DISPLAY -> R.string.screen_display
        SettingsScreen.SOUND -> R.string.screen_sound
        SettingsScreen.APPS -> R.string.screen_apps
        SettingsScreen.STORAGE -> R.string.screen_storage
        SettingsScreen.UNKNOWN_SOURCES -> R.string.screen_unknown_sources
        SettingsScreen.OVERLAY -> R.string.screen_overlay
        SettingsScreen.USAGE_ACCESS -> R.string.screen_usage_access
        SettingsScreen.ACCESSIBILITY -> R.string.screen_accessibility
        SettingsScreen.KEYBOARD -> R.string.screen_keyboard
        SettingsScreen.LANGUAGE -> R.string.screen_language
        SettingsScreen.DATE -> R.string.screen_date
        SettingsScreen.LOCATION -> R.string.screen_location
        SettingsScreen.SECURITY -> R.string.screen_security
        SettingsScreen.ACCOUNTS -> R.string.screen_accounts
        SettingsScreen.HOME -> R.string.screen_home
        SettingsScreen.UPDATE -> R.string.screen_update
        SettingsScreen.ABOUT -> R.string.screen_about
    }

private fun componentName(component: String) = component.substringBefore('/')

@Composable
fun SystemScreen(onBack: () -> Unit) {
    val model = pilotViewModel { SystemViewModel(it) }
    val state by model.state.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize()) {
        ScreenHeader(t(R.string.tool_system), onBack = onBack, backLabel = t(R.string.key_back))
        val link = rememberLink()
        val s = state
        if (link == null) OfflineBanner(onBack, Modifier.padding(16.dp)) else if (s == null) SkeletonRows(8, Modifier.padding(16.dp)) else SystemContent(s, model)
    }
}

@Composable
private fun SystemContent(s: SystemState, model: SystemViewModel) {
    val graph = LocalGraph.current
    val names by graph.labels.names.collectAsStateWithLifecycle()
    var confirm by remember { mutableStateOf<Pair<Int, String>?>(null) }
    var dns by remember(s.dnsHost) { mutableStateOf(s.dnsHost) }
    ScreenList(spacing = 3.dp) {
        item { SectionTitle(t(R.string.power)) }
        item {
            QuickGrid(
                listOf(
                    Quick(Icons.drawable.ic_bedtime, t(R.string.key_sleep)) { model.key(Keys.SLEEP) },
                    Quick(Icons.drawable.ic_bolt, t(R.string.key_wake)) { model.key(Keys.WAKEUP) },
                    Quick(Icons.drawable.ic_restart_alt, t(R.string.reboot)) { confirm = R.string.reboot_text to SystemCommands.REBOOT },
                    Quick(Icons.drawable.ic_power_settings_new, t(R.string.shutdown)) { confirm = R.string.shutdown_text to SystemCommands.SHUTDOWN },
                    Quick(Icons.drawable.ic_build, t(R.string.recovery)) { confirm = R.string.recovery_text to SystemCommands.REBOOT_RECOVERY },
                    Quick(Icons.drawable.ic_memory, t(R.string.bootloader)) { confirm = R.string.bootloader_text to SystemCommands.REBOOT_BOOTLOADER },
                ), true,
            )
        }

        item { SectionTitle(t(R.string.developer_options)) }
        item { SwitchRow(t(R.string.dev_menu), DeveloperOption.MENU in s.developer.enabled, { model.developer(DeveloperOption.MENU, it) }, subtitle = t(R.string.dev_menu_text), shape = groupShape(0, 4)) }
        item { SwitchRow(t(R.string.dev_awake), DeveloperOption.STAY_AWAKE in s.developer.enabled, { model.developer(DeveloperOption.STAY_AWAKE, it) }, subtitle = t(R.string.dev_awake_text), shape = groupShape(1, 4)) }
        item { SwitchRow(t(R.string.dev_touches), DeveloperOption.SHOW_TOUCHES in s.developer.enabled, { model.developer(DeveloperOption.SHOW_TOUCHES, it) }, shape = groupShape(2, 4)) }
        item { SwitchRow(t(R.string.dev_pointer), DeveloperOption.POINTER_LOCATION in s.developer.enabled, { model.developer(DeveloperOption.POINTER_LOCATION, it) }, shape = groupShape(3, 4)) }
        item { Text(t(R.string.dev_animations), Modifier.padding(8.dp), style = MaterialTheme.typography.titleSmall) }
        item { Segments(listOf(0f to t(R.string.animations_off), 0.5f to t(R.string.animations_fast), 1f to t(R.string.animations_normal)), s.developer.animationScale, { model.animations(it) }) }
        if (SettingsScreen.DEVELOPER in s.screens) {
            item { PillButton(t(R.string.dev_open), { model.developer(DeveloperOption.MENU, true); model.open(SettingsScreen.DEVELOPER) }, Modifier.fillMaxWidth().padding(vertical = 9.dp), Icons.drawable.ic_tv_fill) }
            item { Banner(t(R.string.dev_warning_title), text = t(R.string.dev_warning_text), tone = Tone.WARNING) }
        } else item { Text(t(R.string.dev_missing), Modifier.padding(8.dp), style = MaterialTheme.typography.bodySmall, color = PilotColors.onSurfaceVariant) }

        val screens = s.screens - SettingsScreen.DEVELOPER
        if (screens.isNotEmpty()) item { SectionTitle(t(R.string.hidden_screens)) }
        items(screens.size) { i ->
            ListRow(t(screens[i].label), shape = groupShape(i, screens.size), onClick = { model.open(screens[i]) }, trailing = { PilotIcon(Icons.drawable.ic_open_in_new, t(R.string.opens_on_tv)) })
        }
        if (screens.isNotEmpty()) item { Text(t(R.string.hidden_screens_text), Modifier.padding(8.dp, 6.dp), style = MaterialTheme.typography.bodySmall, color = PilotColors.onSurfaceVariant) }

        item { SectionTitle(t(R.string.launcher)) }
        val homes = s.homes.choices
        items(homes.size) { i ->
            val home = homes[i]
            Choice(graph.labels.name(home.packageName, names), if (home.isEnabled) home.component else t(R.string.launcher_disabled), home.packageName == s.homes.currentPackage, i, homes.size) { model.setHome(home) }
        }
        item { Text(t(R.string.launcher_text), Modifier.padding(8.dp, 6.dp), style = MaterialTheme.typography.bodySmall, color = PilotColors.onSurfaceVariant) }

        item { SectionTitle(t(R.string.private_dns)) }
        item { Choice(t(R.string.dns_auto), t(R.string.dns_auto_text), s.dnsMode == "opportunistic" || s.dnsMode.isEmpty(), 0, 2) { model.dnsAuto() } }
        item { Choice(t(R.string.dns_off), null, s.dnsMode == "off", 1, 2) { model.dnsOff() } }
        item {
            Column(Modifier.padding(top = 9.dp), Arrangement.spacedBy(8.dp)) {
                val valid = SystemCommands.isHostname(dns)
                Field(dns, { dns = it.trim() }, t(R.string.dns_host), Modifier.fillMaxWidth(), "dns.example.com", KeyboardType.Uri, error = if (dns.isNotEmpty() && !valid) t(R.string.dns_invalid) else null, mono = true)
                PillButton(t(if (s.dnsMode == "hostname" && dns == s.dnsHost) R.string.dns_active else R.string.dns_use), { model.dnsHost(dns) }, Modifier.fillMaxWidth(), primary = true, enabled = valid && !(s.dnsMode == "hostname" && dns == s.dnsHost))
                Text(t(R.string.dns_text), Modifier.padding(horizontal = 8.dp), style = MaterialTheme.typography.bodySmall, color = PilotColors.onSurfaceVariant)
            }
        }

        item { SectionTitle(t(R.string.screensaver)) }
        item { SwitchRow(t(R.string.screensaver_on), s.saverEnabled, { model.enableSaver(it) }, shape = groupShape(0, s.savers.size + 1)) }
        items(s.savers.size) { i ->
            val component = s.savers[i]
            Choice(graph.labels.name(componentName(component), names), component, component == s.saver, i + 1, s.savers.size + 1) { model.setSaver(component) }
        }
        item { PillButton(t(R.string.screensaver_start), { model.startSaver() }, Modifier.fillMaxWidth().padding(vertical = 9.dp), Icons.drawable.ic_play_arrow) }
        item { Text(t(R.string.screen_timeout), Modifier.padding(8.dp), style = MaterialTheme.typography.titleSmall) }
        item { Segments(listOf(5, 15, 30, 60, 120).map { it to if (it < 60) t(R.string.minutes_short, it) else t(R.string.hours_short, it / 60) }, s.timeoutMinutes, { model.setTimeout(it) }) }
    }
    val blocked by model.blocked.collectAsStateWithLifecycle()
    blocked?.let { (home, blockers) ->
        val name = graph.labels.name(home.packageName, names)
        val others = blockers.map { graph.labels.name(it.packageName, names) }
        ConfirmDialog(
            t(R.string.launcher_blocked_title), t(R.string.launcher_blocked_text, name, others.joinToString(", "), others.first()), t(R.string.launcher_blocked_confirm), t(R.string.cancel),
            { model.setHome(home, disableBlockers = true) }, { model.blocked.value = null },
        )
    }
    confirm?.let { (text, command) -> ConfirmDialog(t(R.string.power), t(text), t(R.string.confirm), t(R.string.cancel), { model.power(command) }, { confirm = null }, danger = true) }
}

@Composable
private fun Choice(title: String, subtitle: String?, selected: Boolean, index: Int, count: Int, onClick: () -> Unit) =
    ListRow(title, subtitle = subtitle, shape = groupShape(index, count), selected = selected, onClick = { if (!selected) onClick() }, leading = { RadioButton(selected, null) })
