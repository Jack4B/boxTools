package io.github.jack4b.leelboxpilot.feature

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.jack4b.leelboxpilot.BuildConfig
import io.github.jack4b.leelboxpilot.R
import io.github.jack4b.leelboxpilot.ShizukuStatus
import io.github.jack4b.leelboxpilot.UpdateState
import io.github.jack4b.leelboxpilot.data.AccentColor
import io.github.jack4b.leelboxpilot.data.AppSettings
import io.github.jack4b.leelboxpilot.data.HelperState
import io.github.jack4b.leelboxpilot.data.LayoutSettings
import io.github.jack4b.leelboxpilot.data.ThemeMode
import io.github.jack4b.leelboxpilot.design.*
import io.github.jack4b.leelboxpilot.tools.DeviceModule
import io.github.jack4b.leelboxpilot.ui.*
import io.github.jack4b.leelboxpilot.design.R as Icons

/** Działy ustawień. Każdy ma własny ekran, a lista działów mówi, co jest w środku. */
enum class SettingsSection(val title: Int, val text: Int, val icon: Int) {
    LOOK(R.string.settings_look, R.string.settings_look_text, Icons.drawable.ic_palette),
    LAYOUT(R.string.settings_layout, R.string.settings_layout_text, Icons.drawable.ic_dashboard),
    REMOTE(R.string.settings_remote, R.string.settings_remote_text, Icons.drawable.ic_gamepad),
    CONNECTION(R.string.settings_connection, R.string.settings_connection_text, Icons.drawable.ic_lan),
    MODULES(R.string.settings_modules, R.string.settings_modules_text, Icons.drawable.ic_widgets),
    UPDATES(R.string.settings_updates, R.string.update_auto_text, Icons.drawable.ic_sync),
    ABOUT(R.string.settings_about, R.string.privacy_short, Icons.drawable.ic_shield),
}

@Composable
fun SettingsScreen(navigator: Navigator) {
    val settings = LocalGraph.current.appSettings.collectAsStateWithLifecycle().value ?: AppSettings()
    Column(Modifier.fillMaxSize()) {
        ScreenHeader(t(R.string.settings), onBack = navigator::back, backLabel = t(R.string.key_back))
        ScreenList(spacing = 3.dp) {
            SettingsSection.entries.forEachIndexed { index, section ->
                item(section.name) {
                    val modules = listOfNotNull(
                        t(R.string.now_playing_short).takeIf { settings.nowPlaying.enabled },
                        "Shizuku".takeIf { settings.shizuku },
                    ) + DeviceModule.entries.filter { it.id in settings.modules }.map { it.device }
                    val text = when (section) {
                        SettingsSection.MODULES -> if (modules.isEmpty()) t(section.text) else t(R.string.settings_modules_on, modules.joinToString())
                        SettingsSection.ABOUT -> t(R.string.app_version, BuildConfig.VERSION_NAME)
                        else -> t(section.text)
                    }
                    ListRow(
                        t(section.title), subtitle = text, shape = groupShape(index, SettingsSection.entries.size), subtitleLines = 3,
                        leading = { IconTile(section.icon) }, trailing = { PilotIcon(Icons.drawable.ic_chevron_right, null) },
                        onClick = { navigator.open(Route.SettingsPage(section)) },
                    )
                }
            }
        }
    }
}

@Composable
fun SettingsPageScreen(section: SettingsSection, navigator: Navigator) {
    val settings = LocalGraph.current.appSettings.collectAsStateWithLifecycle().value ?: AppSettings()
    Column(Modifier.fillMaxSize()) {
        ScreenHeader(t(section.title), onBack = navigator::back, backLabel = t(R.string.key_back))
        when (section) {
            SettingsSection.LOOK -> LookPage(settings)
            SettingsSection.LAYOUT -> LayoutPage(settings.layout)
            SettingsSection.REMOTE -> RemotePage(settings)
            SettingsSection.CONNECTION -> ConnectionPage(settings, navigator)
            SettingsSection.MODULES -> ModulesPage(settings)
            SettingsSection.UPDATES -> UpdatesPage(settings)
            SettingsSection.ABOUT -> AboutPage()
        }
    }
}

private val AccentColor.label: Int
    get() = when (this) {
        AccentColor.TEAL -> R.string.accent_teal
        AccentColor.BLUE -> R.string.accent_blue
        AccentColor.VIOLET -> R.string.accent_violet
        AccentColor.ROSE -> R.string.accent_rose
        AccentColor.ORANGE -> R.string.accent_orange
        AccentColor.GREEN -> R.string.accent_green
        AccentColor.GRAPHITE -> R.string.accent_graphite
    }

@Composable
private fun LookPage(settings: AppSettings) {
    val graph = LocalGraph.current
    val context = LocalContext.current
    val store = graph.settings
    ScreenList(spacing = 3.dp) {
        item { SectionTitle(t(R.string.theme_section)) }
        item {
            Segments(
                listOf(ThemeMode.SYSTEM to t(R.string.theme_system), ThemeMode.LIGHT to t(R.string.theme_light), ThemeMode.DARK to t(R.string.theme_dark), ThemeMode.AMOLED to t(R.string.theme_amoled)),
                settings.theme, { graph.launch { store.setTheme(it) } }, Modifier.padding(bottom = 9.dp),
            )
        }
        item { SectionTitle(t(R.string.accent)) }
        item { AccentPicker(settings) { graph.launch { store.setAccent(it) } } }
        item { SwitchRow(t(R.string.dynamic_color), settings.dynamicColor, { graph.launch { store.setDynamicColor(it) } }, subtitle = t(R.string.dynamic_color_text), shape = groupShape(0, 2)) }
        item {
            val language = LocalConfiguration.current.locales[0].let { it.getDisplayLanguage(it).replaceFirstChar(Char::uppercase) }
            ListRow(t(R.string.language), subtitle = language, shape = groupShape(1, 2), leading = { IconTile(Icons.drawable.ic_language) }, onClick = {
                val action = if (Build.VERSION.SDK_INT >= 33) Settings.ACTION_APP_LOCALE_SETTINGS else Settings.ACTION_LOCALE_SETTINGS
                val intent = Intent(action).apply { if (Build.VERSION.SDK_INT >= 33) data = Uri.fromParts("package", context.packageName, null) }
                runCatching { context.startActivity(intent) }
            })
        }
    }
}

@Composable
private fun AccentPicker(settings: AppSettings, onSelect: (AccentColor) -> Unit) {
    val dark = settings.theme == ThemeMode.DARK || settings.theme == ThemeMode.AMOLED || (settings.theme == ThemeMode.SYSTEM && isSystemInDarkTheme())
    PilotCard(Modifier.padding(bottom = 9.dp)) {
        Row(Modifier.fillMaxWidth().selectableGroup().alpha(if (settings.dynamicColor) 0.38f else 1f), Arrangement.SpaceBetween) {
            AccentColor.entries.forEach { accent ->
                val name = t(accent.label)
                val selected = accent == settings.accent
                Box(
                    Modifier.size(40.dp).clip(CircleShape).selectable(selected, !settings.dynamicColor, Role.RadioButton) { onSelect(accent) }.semantics { contentDescription = name }
                        .background(PilotAccent.entries.first { it.name == accent.name }.sample(dark)),
                    Alignment.Center,
                ) { if (selected) PilotIcon(Icons.drawable.ic_check, null, tint = if (dark) androidx.compose.ui.graphics.Color.Black else androidx.compose.ui.graphics.Color.White) }
            }
        }
        Text(t(if (settings.dynamicColor) R.string.accent_dynamic else settings.accent.label), Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodyMedium, color = PilotColors.onSurfaceVariant)
    }
}

@Composable
private fun LayoutPage(layout: LayoutSettings) {
    val graph = LocalGraph.current
    fun update(change: (LayoutSettings) -> LayoutSettings) = graph.launch { graph.settings.updateLayout(change) }
    val tabs = layout.orderedTabs
    val shown = layout.visibleTabs
    ScreenList(spacing = 3.dp) {
        item { SectionTitle(t(R.string.tabs_title)) }
        item { Text(t(R.string.tabs_text), Modifier.padding(start = 8.dp, end = 8.dp, bottom = 8.dp), style = MaterialTheme.typography.bodyMedium, color = PilotColors.onSurfaceVariant) }
        tabs.forEachIndexed { index, tab ->
            item(tab.name) {
                val name = t(tab.label)
                val visible = tab in shown
                // Ostatniej z dwóch zakładek z ustawieniami nie da się wyłączyć.
                val needed = visible && (tab == Tab.DASHBOARD || tab == Tab.TOOLS) && shown.count { it == Tab.DASHBOARD || it == Tab.TOOLS } == 1
                fun move(by: Int) = update { now ->
                    val order = now.orderedTabs.toMutableList()
                    val from = order.indexOf(tab)
                    val to = from + by
                    if (to !in order.indices) now else now.copy(tabOrder = order.apply { add(to, removeAt(from)) }.map { it.name })
                }
                ListRow(name, Modifier.animateItem(), shape = groupShape(index, tabs.size + 1), leading = { IconTile(tab.icon) }, trailing = {
                    IconAction(Icons.drawable.ic_keyboard_arrow_up, t(R.string.tab_up, name), { move(-1) }, enabled = index > 0)
                    IconAction(Icons.drawable.ic_keyboard_arrow_down, t(R.string.tab_down, name), { move(1) }, enabled = index < tabs.lastIndex)
                    Switch(
                        visible, { on -> update { it.copy(hiddenTabs = if (on) it.hiddenTabs - tab.name else it.hiddenTabs + tab.name) } },
                        Modifier.padding(end = 8.dp).semantics { contentDescription = name }, enabled = !needed,
                    )
                })
            }
        }
        item { SwitchRow(t(R.string.tab_labels), layout.tabLabels, { on -> update { it.copy(tabLabels = on) } }, subtitle = t(R.string.tab_labels_text), shape = groupShape(tabs.size, tabs.size + 1)) }

        item { SectionTitle(t(R.string.start_screen)) }
        item { Text(t(R.string.start_screen_text), Modifier.padding(start = 8.dp, end = 8.dp, bottom = 8.dp), style = MaterialTheme.typography.bodyMedium, color = PilotColors.onSurfaceVariant) }
        shown.forEachIndexed { index, tab ->
            item("start-${tab.name}") {
                val selected = tab == layout.homeTab
                ListRow(t(tab.label), shape = groupShape(index, shown.size), selected = selected, onClick = { update { it.copy(startTab = tab.name) } }, leading = { IconTile(tab.icon) }, trailing = {
                    if (selected) PilotIcon(Icons.drawable.ic_check, null, tint = PilotColors.primary)
                })
            }
        }

        item { SectionTitle(t(R.string.dashboard_cards)) }
        DashboardCard.entries.forEachIndexed { index, card ->
            item("card-${card.name}") {
                SwitchRow(t(card.label), card.name !in layout.hiddenCards, { on -> update { it.copy(hiddenCards = if (on) it.hiddenCards - card.name else it.hiddenCards + card.name) } }, shape = groupShape(index, DashboardCard.entries.size))
            }
        }
        item {
            PillButton(t(R.string.layout_reset), {
                // Ustawienia pilota mają osobny ekran, więc ten przycisk ich nie rusza.
                update { LayoutSettings(remoteMode = it.remoteMode, moreKeys = it.moreKeys, playerKeys = it.playerKeys, shortcuts = it.shortcuts, keepScreenOn = it.keepScreenOn) }
                graph.message(R.string.layout_reset_done)
            }, Modifier.padding(top = 16.dp).fillMaxWidth(), Icons.drawable.ic_undo)
        }
    }
}

@Composable
private fun RemotePage(settings: AppSettings) {
    val graph = LocalGraph.current
    val layout = settings.layout
    fun update(change: (LayoutSettings) -> LayoutSettings) = graph.launch { graph.settings.updateLayout(change) }
    ScreenList(spacing = 3.dp) {
        item { SectionTitle(t(R.string.remote_start_mode)) }
        item { Segments(RemoteMode.entries.map { it to t(it.label) }, layout.startMode, { mode -> update { it.copy(remoteMode = mode.name) } }, Modifier.padding(bottom = 9.dp)) }
        item { SectionTitle(t(R.string.remote_keys)) }
        item { SwitchRow(t(R.string.remote_player_keys), layout.playerKeys, { on -> update { it.copy(playerKeys = on) } }, subtitle = t(R.string.remote_player_keys_text), shape = groupShape(0, 3)) }
        item { SwitchRow(t(R.string.remote_shortcuts), layout.shortcuts, { on -> update { it.copy(shortcuts = on) } }, subtitle = t(R.string.remote_shortcuts_text), shape = groupShape(1, 3)) }
        item { SwitchRow(t(R.string.remote_more_keys), layout.moreKeys, { on -> update { it.copy(moreKeys = on) } }, subtitle = t(R.string.remote_more_keys_text), shape = groupShape(2, 3)) }
        item { SectionTitle(t(R.string.remote_behavior)) }
        item { SwitchRow(t(R.string.haptics), settings.haptics, { graph.launch { graph.settings.setHaptics(it) } }, subtitle = t(R.string.haptics_text), shape = groupShape(0, 3)) }
        item { SwitchRow(t(R.string.remote_screen_on), layout.keepScreenOn, { on -> update { it.copy(keepScreenOn = on) } }, subtitle = t(R.string.remote_screen_on_text), shape = groupShape(1, 3)) }
        item { SwitchRow(t(R.string.voice_on_request), settings.voiceOnRequest, { graph.launch { graph.settings.setVoiceOnRequest(it) } }, subtitle = t(R.string.voice_on_request_text), shape = groupShape(2, 3)) }
    }
}

@Composable
private fun ConnectionPage(settings: AppSettings, navigator: Navigator) {
    val graph = LocalGraph.current
    val context = LocalContext.current
    val store = graph.settings
    val helper by graph.link.helper.collectAsStateWithLifecycle()
    val link = rememberLink()
    val elevated = graph.elevated
    val shizuku by elevated.status.collectAsStateWithLifecycle()
    var batteryFree by remember { mutableStateOf(isBatteryFree(context)) }
    // Wracamy tu z ustawień Androida, gdzie ten stan mógł się zmienić.
    LifecycleResumeEffect(Unit) {
        elevated.refresh()
        batteryFree = isBatteryFree(context)
        onPauseOrDispose { }
    }
    var showHelper by remember { mutableStateOf(false) }
    var confirmKey by remember { mutableStateOf(false) }

    ScreenList(spacing = 3.dp) {
        item { SectionTitle(t(R.string.connection)) }
        item { ListRow(t(R.string.saved_devices), subtitle = link?.profile?.name, shape = groupShape(0, 3), onClick = { navigator.open(Route.Connect) }, leading = { IconTile(Icons.drawable.ic_tv_fill) }, trailing = { PilotIcon(Icons.drawable.ic_chevron_right, null) }) }
        item { SwitchRow(t(R.string.auto_connect), settings.autoConnect, { graph.launch { store.setAutoConnect(it) } }, subtitle = t(R.string.auto_connect_text), shape = groupShape(1, 3)) }
        item { ListRow(t(R.string.new_key), subtitle = t(R.string.new_key_text), shape = groupShape(2, 3), onClick = { confirmKey = true }, leading = { IconTile(Icons.drawable.ic_key) }) }

        item { SectionTitle(t(R.string.background_section)) }
        item { SwitchRow(t(R.string.keep_background), settings.keepInBackground, { graph.launch { store.setKeepInBackground(it) } }, subtitle = t(R.string.keep_background_text), shape = groupShape(0, 2)) }
        item {
            SwitchRow(t(R.string.battery_free), batteryFree, { enabled ->
                if (settings.shizuku && shizuku == ShizukuStatus.READY) graph.launch {
                    elevated.run("cmd deviceidle whitelist ${if (enabled) "+" else "-"}${context.packageName}")
                    batteryFree = isBatteryFree(context)
                } else runCatching { context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
            }, subtitle = t(R.string.battery_free_text), shape = groupShape(1, 2))
        }

        item { Spacer(Modifier.height(12.dp)) }
        item {
            val status = when (val h = helper) {
                is HelperState.Ready -> t(R.string.helper_ready)
                HelperState.Starting -> t(R.string.helper_starting)
                is HelperState.Failed -> t(R.string.helper_failed, h.message)
                HelperState.Off -> t(if (settings.helperAllowed == true) R.string.helper_waiting else R.string.helper_off)
            }
            SwitchRow(t(R.string.helper_title), settings.helperAllowed == true, { if (it) showHelper = true else graph.launch { graph.link.removeHelper() } }, subtitle = status)
        }
    }
    if (showHelper) HelperSheet { showHelper = false }
    if (confirmKey) ConfirmDialog(t(R.string.new_key), t(R.string.new_key_confirm), t(R.string.new_key_create), t(R.string.cancel), {
        graph.launch {
            graph.link.disconnect()
            graph.vault.reset()
            graph.message(R.string.new_key_done)
        }
    }, { confirmKey = false }, danger = true)
}

@Composable
private fun ModulesPage(settings: AppSettings) {
    val graph = LocalGraph.current
    val context = LocalContext.current
    val store = graph.settings
    val link = rememberLink()
    val elevated = graph.elevated
    val shizuku by elevated.status.collectAsStateWithLifecycle()
    // Wracamy tu z Shizuku, gdzie ten stan mógł się zmienić.
    LifecycleResumeEffect(Unit) {
        elevated.refresh()
        onPauseOrDispose { }
    }
    var showNowPlaying by remember { mutableStateOf(false) }

    ScreenList(spacing = 3.dp) {
        item { SectionTitle(t(R.string.extras)) }
        item {
            val subtitle = if (settings.nowPlaying.enabled) t(R.string.now_playing_subtitle_on, nowPlayingStyleShortLabel(settings.nowPlaying.style)) else t(R.string.now_playing_subtitle_off)
            ListRow(
                t(R.string.now_playing_title), subtitle = subtitle, shape = groupShape(0, 2),
                leading = { IconTile(Icons.drawable.ic_live_tv) }, trailing = { PilotIcon(Icons.drawable.ic_chevron_right, null) }, onClick = { showNowPlaying = true },
            )
        }
        item {
            val status = t(when (shizuku) {
                ShizukuStatus.MISSING -> R.string.shizuku_missing
                ShizukuStatus.STOPPED -> R.string.shizuku_stopped
                ShizukuStatus.DENIED -> R.string.shizuku_denied
                ShizukuStatus.READY -> R.string.shizuku_ready
            })
            SwitchRow("Shizuku", settings.shizuku, { enabled ->
                graph.launch { store.setShizuku(enabled) }
                if (enabled) when (elevated.refresh()) {
                    ShizukuStatus.DENIED -> elevated.requestPermission()
                    ShizukuStatus.STOPPED -> elevated.openApp()
                    else -> Unit
                }
            }, subtitle = t(R.string.shizuku_text) + "\n" + status, shape = groupShape(1, 2))
        }
        item { SectionTitle(t(R.string.modules_boxes)) }
        item { Text(t(R.string.modules_intro), Modifier.padding(start = 8.dp, end = 8.dp, bottom = 8.dp), style = MaterialTheme.typography.bodyMedium, color = PilotColors.onSurfaceVariant) }
        DeviceModule.entries.forEachIndexed { index, module ->
            item(module.id) { SwitchRow(module.device, module.id in settings.modules, { graph.launch { store.setModule(module.id, it) } }, subtitle = t(module.summary), shape = groupShape(index, DeviceModule.entries.size)) }
        }
        item { PillButton(t(R.string.modules_request), { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, "$REPOSITORY/issues/new?template=modul.yml".toUri())) } }, Modifier.padding(top = 9.dp).fillMaxWidth(), Icons.drawable.ic_code) }
    }
    if (showNowPlaying) PilotSheet({ showNowPlaying = false }, t(R.string.now_playing_title)) {
        NowPlayingSettingsContent(
            settings = settings.nowPlaying,
            hasAdb = link != null,
            onUpdate = { next -> graph.launch { store.setNowPlaying(next) } },
            onDiagnose = { graph.nowPlaying.diagnose().second },
        )
    }
}

@Composable
private fun UpdatesPage(settings: AppSettings) {
    val graph = LocalGraph.current
    val context = LocalContext.current
    val update by graph.updates.state.collectAsStateWithLifecycle()
    ScreenList(spacing = 3.dp) {
        item {
            SwitchRow(t(R.string.update_auto), settings.updates, { enabled ->
                graph.launch { graph.settings.setUpdates(enabled) }
                // Bez tej zgody Android pyta przy każdej aktualizacji. Shizuku jej nie potrzebuje.
                if (enabled && !settings.shizuku && !context.packageManager.canRequestPackageInstalls()) {
                    runCatching { context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.fromParts("package", context.packageName, null))) }
                }
            }, subtitle = t(R.string.update_auto_text), shape = groupShape(0, 2))
        }
        item {
            val status = when (val u = update) {
                UpdateState.Idle -> t(R.string.update_check_text)
                UpdateState.Checking -> t(R.string.update_checking)
                UpdateState.Current -> t(R.string.update_current)
                is UpdateState.Downloading -> t(R.string.update_downloading, u.version, (u.progress * 100).toInt())
                is UpdateState.Installing -> t(R.string.update_installing, u.version)
                is UpdateState.NeedsConsent -> t(R.string.update_ready_text)
                is UpdateState.Failed -> u.message
            }
            ListRow(t(R.string.update_check), subtitle = status, shape = groupShape(1, 2), leading = { IconTile(Icons.drawable.ic_sync) }, onClick = { graph.launch { graph.updates.run() } })
        }
    }
}

@Composable
private fun AboutPage() {
    val context = LocalContext.current
    ScreenList(spacing = 3.dp) {
        item { SectionTitle(t(R.string.privacy)) }
        item {
            PilotCard {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    listOf(R.string.privacy_1, R.string.privacy_2, R.string.privacy_3, R.string.privacy_4).forEach { Bullet(Icons.drawable.ic_check, t(it)) }
                }
            }
        }
        item { SectionTitle(t(R.string.about)) }
        item { ListRow(t(R.string.app_name), subtitle = t(R.string.app_version, BuildConfig.VERSION_NAME), shape = groupShape(0, 2), leading = { IconTile(Icons.drawable.ic_info) }) }
        item { ListRow(t(R.string.source_code), subtitle = "github.com/Jack4B/boxTools", shape = groupShape(1, 2), leading = { IconTile(Icons.drawable.ic_code) }, onClick = { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, REPOSITORY.toUri())) } }) }
        item { Text(t(R.string.licenses_text), Modifier.padding(8.dp), style = MaterialTheme.typography.bodySmall, color = PilotColors.onSurfaceVariant) }
    }
}

private fun isBatteryFree(context: android.content.Context) = context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)

private const val REPOSITORY = "https://github.com/Jack4B/boxTools"
