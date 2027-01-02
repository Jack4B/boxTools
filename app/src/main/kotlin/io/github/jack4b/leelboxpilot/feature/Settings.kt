package io.github.jack4b.leelboxpilot.feature

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.jack4b.leelboxpilot.BuildConfig
import io.github.jack4b.leelboxpilot.R
import io.github.jack4b.leelboxpilot.ShizukuStatus
import io.github.jack4b.leelboxpilot.UpdateState
import io.github.jack4b.leelboxpilot.data.AppSettings
import io.github.jack4b.leelboxpilot.data.HelperState
import io.github.jack4b.leelboxpilot.data.ThemeMode
import io.github.jack4b.leelboxpilot.design.*
import io.github.jack4b.leelboxpilot.tools.DeviceModule
import io.github.jack4b.leelboxpilot.ui.*
import io.github.jack4b.leelboxpilot.design.R as Icons

@Composable
fun SettingsScreen(navigator: Navigator) {
    val graph = LocalGraph.current
    val context = LocalContext.current
    val settings = graph.appSettings.collectAsStateWithLifecycle().value ?: AppSettings()
    val helper by graph.link.helper.collectAsStateWithLifecycle()
    val link = rememberLink()
    val store = graph.settings
    val elevated = graph.elevated
    val shizuku by elevated.status.collectAsStateWithLifecycle()
    val update by graph.updates.state.collectAsStateWithLifecycle()
    var batteryFree by remember { mutableStateOf(isBatteryFree(context)) }
    // Wracamy tu z Shizuku i z ustawień Androida, gdzie te stany mogły się zmienić.
    LifecycleResumeEffect(Unit) {
        elevated.refresh()
        batteryFree = isBatteryFree(context)
        onPauseOrDispose { }
    }
    var showHelper by remember { mutableStateOf(false) }
    var confirmKey by remember { mutableStateOf(false) }
    var showPrivacy by remember { mutableStateOf(false) }
    var showModules by remember { mutableStateOf(false) }
    var showNowPlaying by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(t(R.string.settings), onBack = navigator::back, backLabel = t(R.string.key_back))
        ScreenList(spacing = 3.dp) {
            item { SectionTitle(t(R.string.appearance)) }
            item {
                Segments(
                    listOf(ThemeMode.SYSTEM to t(R.string.theme_system), ThemeMode.LIGHT to t(R.string.theme_light), ThemeMode.DARK to t(R.string.theme_dark), ThemeMode.AMOLED to t(R.string.theme_amoled)),
                    settings.theme, { graph.launch { store.setTheme(it) } }, Modifier.padding(bottom = 9.dp),
                )
            }
            item { SwitchRow(t(R.string.dynamic_color), settings.dynamicColor, { graph.launch { store.setDynamicColor(it) } }, subtitle = t(R.string.dynamic_color_text), shape = groupShape(0, 3)) }
            item { SwitchRow(t(R.string.haptics), settings.haptics, { graph.launch { store.setHaptics(it) } }, subtitle = t(R.string.haptics_text), shape = groupShape(1, 3)) }
            item {
                val language = LocalConfiguration.current.locales[0].let { it.getDisplayLanguage(it).replaceFirstChar(Char::uppercase) }
                ListRow(t(R.string.language), subtitle = language, shape = groupShape(2, 3), leading = { IconTile(Icons.drawable.ic_language) }, onClick = {
                    val action = if (Build.VERSION.SDK_INT >= 33) Settings.ACTION_APP_LOCALE_SETTINGS else Settings.ACTION_LOCALE_SETTINGS
                    val intent = Intent(action).apply { if (Build.VERSION.SDK_INT >= 33) data = Uri.fromParts("package", context.packageName, null) }
                    runCatching { context.startActivity(intent) }
                })
            }

            item { SectionTitle(t(R.string.connection)) }
            item { ListRow(t(R.string.saved_devices), subtitle = link?.profile?.name, shape = groupShape(0, 4), onClick = { navigator.open(Route.Connect) }, leading = { IconTile(Icons.drawable.ic_tv_fill) }, trailing = { PilotIcon(Icons.drawable.ic_chevron_right, null) }) }
            item { SwitchRow(t(R.string.auto_connect), settings.autoConnect, { graph.launch { store.setAutoConnect(it) } }, subtitle = t(R.string.auto_connect_text), shape = groupShape(1, 4)) }
            item { SwitchRow(t(R.string.keep_background), settings.keepInBackground, { graph.launch { store.setKeepInBackground(it) } }, subtitle = t(R.string.keep_background_text), shape = groupShape(2, 4)) }
            item { ListRow(t(R.string.new_key), subtitle = t(R.string.new_key_text), shape = groupShape(3, 4), onClick = { confirmKey = true }, leading = { IconTile(Icons.drawable.ic_key) }) }

            item { SectionTitle(t(R.string.helper_section)) }
            item {
                val status = when (val h = helper) {
                    is HelperState.Ready -> t(R.string.helper_ready)
                    HelperState.Starting -> t(R.string.helper_starting)
                    is HelperState.Failed -> t(R.string.helper_failed, h.message)
                    HelperState.Off -> t(if (settings.helperAllowed == true) R.string.helper_waiting else R.string.helper_off)
                }
                SwitchRow(t(R.string.helper_title), settings.helperAllowed == true, { if (it) showHelper = true else graph.launch { graph.link.removeHelper() } }, subtitle = status)
            }

            item { SectionTitle(t(R.string.updates)) }
            item {
                SwitchRow(t(R.string.update_auto), settings.updates, { enabled ->
                    graph.launch { store.setUpdates(enabled) }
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

            item { SectionTitle(t(R.string.extras)) }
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
                }, subtitle = t(R.string.shizuku_text) + "\n" + status, shape = groupShape(0, 4))
            }
            item {
                SwitchRow(t(R.string.battery_free), batteryFree, { enabled ->
                    if (settings.shizuku && shizuku == ShizukuStatus.READY) graph.launch {
                        elevated.run("cmd deviceidle whitelist ${if (enabled) "+" else "-"}${context.packageName}")
                        batteryFree = isBatteryFree(context)
                    } else runCatching { context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
                }, subtitle = t(R.string.battery_free_text), shape = groupShape(1, 4))
            }
            item {
                val npSubtitle = if (settings.nowPlaying.enabled) {
                    t(R.string.now_playing_subtitle_on, nowPlayingStyleShortLabel(settings.nowPlaying.style))
                } else {
                    t(R.string.now_playing_subtitle_off)
                }
                ListRow(
                    t(R.string.now_playing_title),
                    subtitle = npSubtitle,
                    shape = groupShape(2, 4),
                    leading = { IconTile(Icons.drawable.ic_live_tv) },
                    trailing = { PilotIcon(Icons.drawable.ic_chevron_right, null) },
                    onClick = { showNowPlaying = true },
                )
            }
            item {
                val active = DeviceModule.entries.filter { it.id in settings.modules }.joinToString { it.device }
                ListRow(t(R.string.modules), subtitle = active.ifEmpty { t(R.string.modules_text) }, shape = groupShape(3, 4), leading = { IconTile(Icons.drawable.ic_tv_fill) }, trailing = { PilotIcon(Icons.drawable.ic_chevron_right, null) }, onClick = { showModules = true })
            }

            item { SectionTitle(t(R.string.about)) }
            item { ListRow(t(R.string.privacy), subtitle = t(R.string.privacy_short), shape = groupShape(0, 3), onClick = { showPrivacy = true }, leading = { IconTile(Icons.drawable.ic_shield) }) }
            item { ListRow(t(R.string.source_code), subtitle = "github.com/Jack4B/boxTools", shape = groupShape(1, 3), leading = { IconTile(Icons.drawable.ic_code) }, onClick = { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, REPOSITORY.toUri())) } }) }
            item { ListRow(t(R.string.app_name), subtitle = t(R.string.app_version, BuildConfig.VERSION_NAME), shape = groupShape(2, 3), leading = { IconTile(Icons.drawable.ic_info) }) }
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
    if (showNowPlaying) PilotSheet({ showNowPlaying = false }, t(R.string.now_playing_title)) {
        NowPlayingSettingsContent(
            settings = settings.nowPlaying,
            hasAdb = link != null,
            onUpdate = { next -> graph.launch { store.setNowPlaying(next) } },
            onDiagnose = { graph.nowPlaying.diagnose().second },
        )
    }
    if (showModules) PilotSheet({ showModules = false }, t(R.string.modules)) {
        Text(t(R.string.modules_intro), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            DeviceModule.entries.forEachIndexed { index, module ->
                SwitchRow(module.device, module.id in settings.modules, { graph.launch { store.setModule(module.id, it) } }, subtitle = t(module.summary), shape = groupShape(index, DeviceModule.entries.size))
            }
        }
        PillButton(t(R.string.modules_request), { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, "$REPOSITORY/issues/new?template=modul.yml".toUri())) } }, Modifier.fillMaxWidth(), Icons.drawable.ic_code)
    }
    if (showPrivacy) PilotSheet({ showPrivacy = false }, t(R.string.privacy)) {
        listOf(R.string.privacy_1, R.string.privacy_2, R.string.privacy_3, R.string.privacy_4).forEach { Bullet(Icons.drawable.ic_check, t(it)) }
        Text(t(R.string.licenses_text), style = MaterialTheme.typography.bodySmall, color = PilotColors.onSurfaceVariant)
        PillButton(t(R.string.done), { showPrivacy = false }, Modifier.fillMaxWidth(), primary = true)
    }
}

private fun isBatteryFree(context: android.content.Context) = context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)

private const val REPOSITORY = "https://github.com/Jack4B/boxTools"
