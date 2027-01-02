@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package io.github.jack4b.leelboxpilot.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteDefaults
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberDecoratedNavEntries
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import io.github.jack4b.leelboxpilot.R
import io.github.jack4b.leelboxpilot.data.LayoutSettings
import io.github.jack4b.leelboxpilot.design.PilotIcon
import io.github.jack4b.leelboxpilot.design.ProgressCard
import io.github.jack4b.leelboxpilot.design.R as Icons
import io.github.jack4b.leelboxpilot.feature.*
import io.github.jack4b.leelboxpilot.system.Incoming
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable

sealed interface Route : NavKey {
    @Serializable data object Dashboard : Route
    @Serializable data object Remote : Route
    @Serializable data object Apps : Route
    @Serializable data object Files : Route
    @Serializable data object Tools : Route
    @Serializable data object Connect : Route
    @Serializable data object Settings : Route
    @Serializable data class SettingsPage(val section: SettingsSection) : Route
    @Serializable data class Permissions(val packageName: String) : Route
    @Serializable data class Editor(val path: String) : Route
    @Serializable data class Terminal(val directory: String? = null) : Route
    @Serializable data object Debloat : Route
    @Serializable data class Qa(val packageName: String? = null) : Route
    @Serializable data object Macros : Route
    @Serializable data class MacroEditor(val id: Long) : Route
    @Serializable data object Backup : Route
    @Serializable data object Memory : Route
    @Serializable data object Network : Route
    @Serializable data object Codecs : Route
    @Serializable data object System : Route
    @Serializable data object Security : Route
    @Serializable data object MediaCast : Route
}

enum class Tab(val route: Route, val label: Int, val icon: Int, val selectedIcon: Int) {
    DASHBOARD(Route.Dashboard, R.string.tab_dashboard, Icons.drawable.ic_dashboard, Icons.drawable.ic_dashboard_fill),
    REMOTE(Route.Remote, R.string.tab_remote, Icons.drawable.ic_gamepad, Icons.drawable.ic_gamepad_fill),
    APPS(Route.Apps, R.string.tab_apps, Icons.drawable.ic_apps, Icons.drawable.ic_apps_fill),
    FILES(Route.Files, R.string.tab_files, Icons.drawable.ic_folder, Icons.drawable.ic_folder_fill),
    TOOLS(Route.Tools, R.string.tab_tools, Icons.drawable.ic_build, Icons.drawable.ic_build_fill),
}

/** Zakładki w kolejności wybranej przez użytkownika. Nowe, których zapis jeszcze nie zna, trafiają na koniec. */
val LayoutSettings.orderedTabs: List<Tab>
    get() = (tabOrder.mapNotNull { name -> Tab.entries.firstOrNull { it.name == name } } + Tab.entries).distinct()

/** Ustawienia otwiera się z Pulpitu i z Narzędzi, więc jedna z tych zakładek zawsze zostaje. */
val LayoutSettings.visibleTabs: List<Tab>
    get() = orderedTabs.filter { it.name !in hiddenTabs }.let { shown -> if (Tab.DASHBOARD in shown || Tab.TOOLS in shown) shown else listOf(Tab.DASHBOARD) + shown }

/** Ekran po uruchomieniu aplikacji i cel przycisku Wstecz. */
val LayoutSettings.homeTab: Tab get() = visibleTabs.run { firstOrNull { it.name == startTab } ?: firstOrNull { it == Tab.DASHBOARD } ?: first() }

/** Każda zakładka pamięta własny stos ekranów. Wstecz z innej zakładki wraca najpierw na ekran startowy. */
class Navigator(private val stacks: Map<Tab, NavBackStack<NavKey>>, tab: () -> Tab, private val home: () -> Tab, private val setTab: (Tab) -> Unit) {
    private val current = tab
    val tab get() = current()

    fun open(route: Route) {
        val stack = stacks.getValue(tab)
        if (stack.last() != route) stack.add(route)
    }

    fun select(target: Tab) {
        if (target == tab) stacks.getValue(target).let { while (it.size > 1) it.removeAt(it.lastIndex) } else setTab(target)
    }

    fun back() {
        val stack = stacks.getValue(tab)
        if (stack.size > 1) stack.removeAt(stack.lastIndex) else if (tab != home()) setTab(home())
    }

    fun openOn(target: Tab, route: Route) {
        setTab(target)
        val stack = stacks.getValue(target)
        if (stack.last() != route) stack.add(route)
    }
}

@Composable
fun PilotUi(incoming: Flow<Incoming>) {
    val graph = LocalGraph.current
    val settings by graph.appSettings.collectAsStateWithLifecycle()
    val current = settings ?: return
    if (!current.welcomed) {
        WelcomeScreen()
        return
    }

    val stacks = Tab.entries.associateWith { rememberNavBackStack(it.route) }
    val home = current.layout.homeTab
    var tab by rememberSaveable { mutableStateOf(home) }
    val latestHome by rememberUpdatedState(home)
    val navigator = remember(stacks) { Navigator(stacks, { tab }, { latestHome }) { tab = it } }
    val snackbar = remember { SnackbarHostState() }
    val voice = rememberVoiceController()
    var typed by rememberSaveable { mutableStateOf<String?>(null) }
    var installing by rememberSaveable { mutableStateOf(false) }
    var macroRequest by rememberSaveable { mutableStateOf<Long?>(null) }

    LaunchedEffect(Unit) { graph.macros.installBuiltIn() }
    LaunchedEffect(incoming) {
        incoming.collect { content ->
            when (content) {
                Incoming.Remote -> navigator.select(Tab.REMOTE)
                is Incoming.Text -> { typed = content.value; if (tab != Tab.REMOTE) navigator.select(Tab.REMOTE) }
                is Incoming.Link -> {
                    graph.ensureTv()
                    val opened = graph.openOnTv(content.url)
                    if (opened) {
                        graph.message(R.string.link_opened_on_tv, content.service ?: content.url)
                        if (tab != Tab.REMOTE) navigator.select(Tab.REMOTE)
                    } else {
                        typed = content.fallbackText
                        if (tab != Tab.REMOTE) navigator.select(Tab.REMOTE)
                        graph.message(R.string.link_fallback_keyboard)
                    }
                }
                is Incoming.Macro -> macroRequest = content.id
                is Incoming.Packages -> {
                    if (content.rejected > 0) graph.message(R.string.share_rejected, content.rejected)
                    if (content.sources.isNotEmpty()) {
                        graph.installer.add(content.sources)
                        installing = true
                    }
                }
                is Incoming.Media -> {
                    if (content.rejected > 0) graph.message(R.string.share_rejected, content.rejected)
                    if (content.uris.isNotEmpty()) {
                        navigator.open(Route.MediaCast)
                        graph.ensureTv()
                        graph.mediaCast.castUris(content.uris, replace = true)
                    }
                }
            }
        }
    }
    LaunchedEffect(navigator) { graph.macros.recorded.collect { navigator.openOn(Tab.TOOLS, Route.MacroEditor(0)) } }
    LaunchedEffect(Unit) { graph.macroRequests.collect { macroRequest = it } }
    LaunchedEffect(snackbar) {
        graph.messages.collect { snackbar.showSnackbar(it.text, withDismissAction = it.isError, duration = if (it.isError) SnackbarDuration.Long else SnackbarDuration.Short) }
    }

    val provider = entryProvider<NavKey> {
        entry<Route.Dashboard> { DashboardScreen(navigator, onInstall = { installing = true }) }
        entry<Route.Remote> { RemoteScreen(navigator, typed) { typed = null } }
        entry<Route.Apps> { AppsScreen(navigator, onInstall = { installing = true }) }
        entry<Route.Files> { FilesScreen(navigator, onInstall = { installing = true }) }
        entry<Route.Tools> { ToolsScreen(navigator) }
        entry<Route.Connect> { ConnectScreen(navigator::back) { navigator.open(Route.Settings) } }
        entry<Route.Settings> { SettingsScreen(navigator) }
        entry<Route.SettingsPage> { SettingsPageScreen(it.section, navigator) }
        entry<Route.Permissions> { PermissionsScreen(it.packageName, navigator::back) }
        entry<Route.Editor> { EditorScreen(it.path, navigator::back) }
        entry<Route.Terminal> { TerminalScreen(it.directory, navigator::back) }
        entry<Route.Debloat> { DebloatScreen(navigator) }
        entry<Route.Qa> { QaScreen(it.packageName, navigator) }
        entry<Route.Macros> { MacrosScreen(navigator) }
        entry<Route.MacroEditor> { MacroEditorScreen(it.id, navigator::back) }
        entry<Route.Backup> { BackupScreen(navigator, onInstall = { installing = true }) }
        entry<Route.Memory> { MemoryScreen(navigator) }
        entry<Route.Network> { NetworkScreen(navigator::back) }
        entry<Route.Codecs> { CodecsScreen(navigator::back) }
        entry<Route.System> { SystemScreen(navigator::back) }
        entry<Route.Security> { SecurityScreen(navigator) }
        entry<Route.MediaCast> { MediaCastScreen(navigator) }
    }
    val entries = stacks.mapValues { (_, stack) ->
        rememberDecoratedNavEntries(stack, listOf(rememberSaveableStateHolderNavEntryDecorator(), rememberViewModelStoreNavEntryDecorator()), provider)
    }

    val keyboardOpen = WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current) > 0
    androidx.compose.runtime.CompositionLocalProvider(LocalVoiceController provides voice) {
    NavigationSuiteScaffold(
        navigationSuiteItems = {
            current.layout.visibleTabs.forEach { item ->
                item(
                    selected = item == tab,
                    onClick = { navigator.select(item) },
                    icon = { PilotIcon(if (item == tab) item.selectedIcon else item.icon, if (current.layout.tabLabels) null else t(item.label)) },
                    label = if (!current.layout.tabLabels) null else { -> Text(t(item.label), maxLines = 1, softWrap = false, autoSize = TextAutoSize.StepBased(9.sp, MaterialTheme.typography.labelMedium.fontSize, 0.5.sp)) },
                )
            }
        },
        layoutType = if (keyboardOpen) androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType.None else androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffoldDefaults.navigationSuiteType(androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2()),
        navigationSuiteColors = NavigationSuiteDefaults.colors(navigationBarContainerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        containerColor = MaterialTheme.colorScheme.background,
    ) {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbar) },
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top),
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).windowInsetsPadding(if (keyboardOpen) WindowInsets.ime else WindowInsets(0)), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.weight(1f).widthIn(max = 720.dp)) {
                    NavDisplay(
                        entries = (if (tab == home) emptyList() else entries.getValue(home).take(1)) + entries.getValue(tab),
                        onBack = navigator::back,
                        transitionSpec = { forward() },
                        popTransitionSpec = { backward() },
                        predictivePopTransitionSpec = { backward() },
                    )
                }
                val topRoute = stacks.getValue(tab).lastOrNull()
                val castState by graph.mediaCast.state.collectAsStateWithLifecycle()
                MediaCastBar(
                    visible = topRoute != Route.MediaCast,
                    onOpen = { navigator.open(Route.MediaCast) },
                    modifier = Modifier.widthIn(max = 720.dp).padding(horizontal = 16.dp, vertical = 8.dp),
                )
                val hideGlobalForRemoteA = topRoute == Route.Remote && current.nowPlaying.showOnRemote
                val hideGlobalForDashboard = topRoute == Route.Dashboard && current.nowPlaying.showOnDashboard
                NowPlayingGlobalBar(
                    visible = current.nowPlaying.showGlobalBar && !castState.isActive && !hideGlobalForRemoteA && !hideGlobalForDashboard,
                    modifier = Modifier.widthIn(max = 720.dp).padding(horizontal = 16.dp, vertical = 8.dp),
                )
                MacroRecordingBar(Modifier.widthIn(max = 720.dp).padding(horizontal = 16.dp, vertical = 8.dp))
                RecordingBar(Modifier.widthIn(max = 720.dp).padding(horizontal = 16.dp, vertical = 8.dp))
                OperationsBar(Modifier.widthIn(max = 720.dp))
            }
        }
    }

    if (installing) InstallSheet(onDismiss = { installing = false; graph.installer.clear() }, onLogcat = { installing = false; navigator.openOn(Tab.TOOLS, Route.Qa(it)) })
    CaptureSheet()
    MacroSheets(macroRequest) { macroRequest = null }
    VoiceSheet(voice)
    NowPlayingSheet()
    }
}

private fun forward() = ContentTransform(slideInHorizontally { it / 6 } + fadeIn(), slideOutHorizontally { -it / 10 } + fadeOut())
private fun backward() = ContentTransform(slideInHorizontally { -it / 10 } + fadeIn(), slideOutHorizontally { it / 6 } + scaleOut(targetScale = 0.94f) + fadeOut())

/** Postęp bieżącego zadania nad paskiem nawigacji, widoczny na każdym ekranie. */
@Composable
private fun OperationsBar(modifier: Modifier = Modifier) {
    val graph = LocalGraph.current
    val active by graph.operations.active.collectAsStateWithLifecycle()
    val shown = active.firstOrNull { !it.isWaiting } ?: active.firstOrNull()
    var last by remember { mutableStateOf(shown) }
    if (shown != null) last = shown
    AnimatedVisibility(shown != null, modifier, enter = slideInVertically { it } + fadeIn(), exit = slideOutVertically { it } + fadeOut()) {
        val operation = last ?: return@AnimatedVisibility
        val detail = buildList {
            if (operation.total > 0) add(t(R.string.progress_of, bytes(operation.done), bytes(operation.total)))
            if (operation.bytesPerSecond > 0) add(speed(operation.bytesPerSecond))
            if (active.size > 1) add(plural(R.plurals.operations_waiting, active.size - 1))
        }.joinToString(" · ")
        ProgressCard(operation.title, operation.progress, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), detail, t(R.string.stop) to { graph.operations.cancel(operation.id) })
    }
}
