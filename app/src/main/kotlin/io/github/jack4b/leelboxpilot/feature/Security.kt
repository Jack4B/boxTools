package io.github.jack4b.leelboxpilot.feature

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.jack4b.leelboxpilot.adb.AdbConnection
import io.github.jack4b.leelboxpilot.adb.ApkSource
import io.github.jack4b.leelboxpilot.AppGraph
import io.github.jack4b.leelboxpilot.R
import io.github.jack4b.leelboxpilot.data.TvLink
import io.github.jack4b.leelboxpilot.design.*
import io.github.jack4b.leelboxpilot.tools.AppCommands
import io.github.jack4b.leelboxpilot.tools.AppReview
import io.github.jack4b.leelboxpilot.tools.Backdoor
import io.github.jack4b.leelboxpilot.tools.BootloopGuard
import io.github.jack4b.leelboxpilot.tools.BoxGuard
import io.github.jack4b.leelboxpilot.tools.Power
import io.github.jack4b.leelboxpilot.tools.ReviewedApp
import io.github.jack4b.leelboxpilot.tools.SystemCommands
import io.github.jack4b.leelboxpilot.tools.batch
import io.github.jack4b.leelboxpilot.ui.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date
import java.io.IOException
import io.github.jack4b.leelboxpilot.design.R as Icons

/** @property servers połączenia ze znanymi serwerami backdoora; null, gdy TV nie pozwala tego sprawdzić. */
data class SecurityState(val verifierOff: Boolean, val safeDns: Boolean, val servers: List<String>?)

class SecurityViewModel(graph: AppGraph) : PilotViewModel(graph) {
    val state = MutableStateFlow<SecurityState?>(null)
    val scan = MutableStateFlow<Backdoor.Scan?>(null)
    val progress = MutableStateFlow<Float?>(null)
    val threats = graph.threats
    val review = MutableStateFlow<List<ReviewedApp>?>(null)
    val guard = MutableStateFlow<BoxGuard.State?>(null)
    val isGuardChanging = MutableStateFlow(false)

    init {
        onLink { link ->
            state.value = null
            scan.value = null
            review.value = null
            guard.value = null
            if (link != null) {
                load(link)
                review.value = AppReview.read(link.connection)
                guard.value = BoxGuard.state(link.connection)
                // Po powrocie na ekran nadal widać, kiedy ktoś zatwierdzi zgodę na TV.
                awaitGuard(link)
            }
        }
    }

    private suspend fun load(link: TvLink) {
        val (verifier, dns, connections) = link.connection.batch(Backdoor.VERIFIER_STATE, SystemCommands.DNS_STATE, Backdoor.CONNECTIONS)
        val lines = dns.lines().map(String::trim)
        state.value = SecurityState(Backdoor.isVerifierOff(verifier), lines.getOrNull(0) == "hostname" && lines.getOrNull(1) == Backdoor.SAFE_DNS, Backdoor.parseConnections(connections))
    }

    private suspend fun refresh(link: TvLink) {
        // Pełne sprawdzenie mogło znaleźć coś pod inną nazwą, więc tych pakietów też pilnujemy.
        threats.value = Backdoor.quick(link.connection, Backdoor.PACKAGES + threats.value.map { it.packageName })
    }

    fun runScan() = act {
        progress.value = 0f
        try {
            val link = graph.requireLink()
            val result = Backdoor.scan(link.connection) { done, total -> progress.value = done.toFloat() / total.coerceAtLeast(1) }
            scan.value = result
            threats.value = result.findings
            load(link)
        } finally {
            progress.value = null
        }
    }

    fun secure() = act {
        val link = graph.requireLink()
        // Zapis przed zmianą: gdy połączenie padnie w połowie, strażnik dokończy przy następnym.
        threats.value.forEach { graph.settings.setGuarded(link.specs.identity, it.packageName, true) }
        try {
            threats.value.filter { it.state != Backdoor.State.DISABLED || it.isRunning }.forEach { Backdoor.secure(link.connection, it.packageName) }
            if (guard.value?.isInstalled == true) BoxGuard.watch(link.connection, threats.value.map { it.packageName })
        } finally {
            refresh(link)
        }
        graph.message(R.string.security_done)
    }

    fun restore(finding: Backdoor.Finding) = act {
        val link = graph.requireLink()
        graph.settings.setGuarded(link.specs.identity, finding.packageName, false)
        // Najpierw lista strażnika na boxie, bo inaczej wyłączyłby pakiet z powrotem.
        if (guard.value?.isInstalled == true) BoxGuard.watch(link.connection, threats.value.filter { it != finding && it.state == Backdoor.State.DISABLED }.map { it.packageName })
        Backdoor.restore(link.connection, finding.packageName)
        refresh(link)
        graph.message(R.string.changed)
    }

    fun setGuard(enabled: Boolean) = act {
        val link = graph.requireLink()
        isGuardChanging.value = true
        try {
            if (enabled) {
                val apk = withContext(Dispatchers.IO) { graph.app.assets.open("tv-guard.apk").use { it.readBytes() } }
                BoxGuard.enable(link.connection, ApkSource("tv-guard.apk", apk.size.toLong(), apk::inputStream), threats.value.map { it.packageName })
            } else BoxGuard.disable(link.connection)
        } finally {
            guard.value = BoxGuard.state(link.connection)
            isGuardChanging.value = false
        }
        if (enabled) awaitGuard(link) else graph.message(R.string.changed)
    }

    private suspend fun awaitGuard(link: TvLink) {
        while (guard.value?.let { it.isInstalled && it.lastCheck == null } == true) {
            delay(2_000)
            guard.value = BoxGuard.state(link.connection)
        }
    }

    fun disable(packageName: String) = act {
        val link = graph.requireLink()
        // Doinstalowany ekran główny albo klawiatura też mogą być na tej liście, a bez nich TV byłoby trudno obsłużyć.
        if (BootloopGuard.detect(link.connection).isProtected(packageName)) throw IOException(graph.app.getString(R.string.review_in_use))
        graph.run(AppCommands.disable(packageName))
        review.value = AppReview.read(link.connection)
        graph.message(R.string.review_disabled, graph.labels.name(packageName))
    }

    fun enableVerifier() = change(Backdoor.VERIFIER_ON) { !it.verifierOff }
    fun setSafeDns(enabled: Boolean) = change(if (enabled) SystemCommands.setDns(Backdoor.SAFE_DNS) else SystemCommands.DNS_AUTO) { it.safeDns == enabled }

    private fun change(command: String, verify: (SecurityState) -> Boolean) = act {
        graph.run(command)
        load(graph.requireLink())
        if (state.value?.let(verify) == false) throw IOException(graph.app.getString(R.string.error_not_applied))
        graph.message(R.string.changed)
    }

    fun share() = act { graph.files.shareText(Backdoor.report(graph.requireLink().specs, threats.value)) }
}

@Composable
fun SecurityScreen(navigator: Navigator) {
    val graph = LocalGraph.current
    val onBack = navigator::back
    val model = pilotViewModel { SecurityViewModel(it) }
    val state by model.state.collectAsStateWithLifecycle()
    val scan by model.scan.collectAsStateWithLifecycle()
    val progress by model.progress.collectAsStateWithLifecycle()
    val threats by model.threats.collectAsStateWithLifecycle()
    val review by model.review.collectAsStateWithLifecycle()
    val names by graph.labels.names.collectAsStateWithLifecycle()
    val guard by model.guard.collectAsStateWithLifecycle()
    val isGuardChanging by model.isGuardChanging.collectAsStateWithLifecycle()
    val link = rememberLink()
    var chosen by remember { mutableStateOf<ReviewedApp?>(null) }
    var restoring by remember { mutableStateOf<Backdoor.Finding?>(null) }
    val isOffline = link == null
    Column(Modifier.fillMaxSize()) {
        ScreenHeader(t(R.string.tool_security), onBack = onBack, backLabel = t(R.string.key_back))
        ScreenList {
            if (isOffline) item { OfflineBanner(onBack) }
            val s = state
            if (s == null) {
                if (!isOffline) item { SkeletonRows(4) }
                return@ScreenList
            }
            item { Verdict(threats, scan, { model.secure() }) }
            if (!s.servers.isNullOrEmpty()) item { Banner(t(R.string.servers_found), text = t(R.string.servers_found_text, s.servers.joinToString()), tone = Tone.ERROR) }
            items(threats, key = { it.packageName }) { finding -> FindingCard(finding) { restoring = finding } }
            if (threats.isNotEmpty()) item { PillButton(t(R.string.security_share), { model.share() }, Modifier.fillMaxWidth(), Icons.drawable.ic_share) }
            if (threats.isNotEmpty() && threats.all { it.state == Backdoor.State.DISABLED }) guard?.let { state ->
                // Strażnik zna tylko zwykły port ADB. Debugowanie bezprzewodowe zmienia port i wymaga parowania.
                val isPossible = link?.connection?.isTls == false && link.profile.port == AdbConnection.DEFAULT_PORT
                item { GuardCard(state, isPossible, isGuardChanging, { model.setGuard(it) }) }
            }
            item {
                progress?.let { ProgressCard(t(R.string.security_scanning), it, detail = t(R.string.security_scanning_text)) }
                    ?: PillButton(t(R.string.security_scan), { model.runScan() }, Modifier.fillMaxWidth(), Icons.drawable.ic_search, primary = threats.none { it.state == Backdoor.State.ACTIVE })
            }
            scan?.let { result ->
                item {
                    val unread = result.unreadable.size
                    Text(t(R.string.security_scanned, result.checked) + if (unread > 0) "\n" + t(R.string.security_unreadable, unread) else "", Modifier.padding(horizontal = 8.dp), style = MaterialTheme.typography.bodySmall, color = PilotColors.onSurfaceVariant)
                }
            }

            item { SectionTitle(t(R.string.security_more)) }
            if (s.servers.isNullOrEmpty()) item {
                ListRow(t(if (s.servers == null) R.string.servers_unknown else R.string.servers_none), subtitle = t(R.string.servers_text), leading = { IconTile(Icons.drawable.ic_lan) })
            }
            if (s.verifierOff) item {
                Banner(t(R.string.verifier_off), text = t(R.string.verifier_off_text), tone = Tone.WARNING, actions = { PillButton(t(R.string.verifier_on), { model.enableVerifier() }, primary = true) })
            } else item { ListRow(t(R.string.verifier_ok), leading = { IconTile(Icons.drawable.ic_verified_user_fill) }) }
            item { SwitchRow(t(R.string.safe_dns), s.safeDns, { model.setSafeDns(it) }, subtitle = t(R.string.safe_dns_text)) }

            item { SectionTitle(t(R.string.review_title)) }
            when (val apps = review) {
                null -> item { SkeletonRows(2) }
                else -> {
                    item { Text(t(if (apps.isEmpty()) R.string.review_empty else R.string.review_text), Modifier.padding(horizontal = 8.dp), style = MaterialTheme.typography.bodyMedium, color = PilotColors.onSurfaceVariant) }
                    if (apps.isNotEmpty()) item {
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            apps.forEachIndexed { i, app -> ListRow(graph.labels.name(app.packageName, names), subtitle = app.summary(), shape = groupShape(i, apps.size), onClick = { chosen = app }, trailing = { PilotIcon(Icons.drawable.ic_chevron_right, null) }) }
                        }
                    }
                }
            }

            if (threats.isNotEmpty()) {
                item { SectionTitle(t(R.string.security_you)) }
                item {
                    PilotCard {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            listOf(R.string.security_you_1, R.string.security_you_2, R.string.security_you_3).forEach { Bullet(Icons.drawable.ic_check, t(it)) }
                        }
                    }
                }
                item { Text(t(R.string.security_limits), Modifier.padding(8.dp), style = MaterialTheme.typography.bodySmall, color = PilotColors.onSurfaceVariant) }
            }
        }
    }
    chosen?.let { app ->
        PilotSheet({ chosen = null }, graph.labels.name(app.packageName, names)) {
            Text(app.packageName, style = MaterialTheme.typography.bodySmall, color = PilotColors.onSurfaceVariant)
            app.powers.forEach { Bullet(Icons.drawable.ic_info, t(it.detail)) }
            Text(t(R.string.review_advice), style = MaterialTheme.typography.bodyMedium)
            PillButton(t(R.string.disable), { chosen = null; model.disable(app.packageName) }, Modifier.fillMaxWidth(), Icons.drawable.ic_block, primary = true)
            PillButton(t(R.string.permissions), { chosen = null; navigator.open(Route.Permissions(app.packageName)) }, Modifier.fillMaxWidth(), Icons.drawable.ic_shield)
        }
    }
    restoring?.let { finding ->
        ConfirmDialog(t(R.string.security_restore), t(R.string.security_restore_text, finding.packageName), t(R.string.security_restore), t(R.string.cancel), { model.restore(finding) }, { restoring = null }, danger = true)
    }
}

@Composable
private fun GuardCard(state: BoxGuard.State, isPossible: Boolean, isChanging: Boolean, onChange: (Boolean) -> Unit) {
    val text = when {
        isChanging -> t(R.string.guard_changing)
        state.isInstalled && state.lastCheck == null -> t(R.string.guard_waiting)
        state.isInstalled -> t(R.string.guard_works, DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(state.lastCheck!! * 1000)))
        !isPossible -> t(R.string.guard_impossible)
        else -> t(R.string.guard_text)
    }
    SwitchRow(t(R.string.guard_title), state.isInstalled, onChange, subtitle = text, enabled = !isChanging && (isPossible || state.isInstalled))
}

@Composable
private fun ReviewedApp.summary(): String {
    val list = powers.map { t(it.text) } + if (fromStore) emptyList() else listOf(t(R.string.review_sideloaded))
    return list.joinToString(" · ")
}

@get:StringRes
private val Power.text: Int
    get() = when (this) {
        Power.ACCESSIBILITY -> R.string.power_accessibility
        Power.ADMIN -> R.string.power_admin
        Power.VPN -> R.string.power_vpn
        Power.INSTALL -> R.string.power_install
        Power.NOTIFICATIONS -> R.string.power_notifications
        Power.OVERLAY -> R.string.power_overlay
    }

@get:StringRes
private val Power.detail: Int
    get() = when (this) {
        Power.ACCESSIBILITY -> R.string.power_accessibility_text
        Power.ADMIN -> R.string.power_admin_text
        Power.VPN -> R.string.power_vpn_text
        Power.INSTALL -> R.string.power_install_text
        Power.NOTIFICATIONS -> R.string.power_notifications_text
        Power.OVERLAY -> R.string.power_overlay_text
    }

@Composable
private fun Verdict(threats: List<Backdoor.Finding>, scan: Backdoor.Scan?, onSecure: () -> Unit) {
    val active = threats.any { it.state == Backdoor.State.ACTIVE }
    val confirmed = threats.any { it.sample != null }
    when {
        active -> Banner(
            t(if (confirmed) R.string.threat_title else R.string.threat_maybe_title), text = t(if (confirmed) R.string.threat_long else R.string.threat_maybe_long), tone = Tone.ERROR, icon = Icons.drawable.ic_warning,
            actions = { PillButton(t(R.string.security_secure), onSecure, primary = true) },
        )
        threats.isNotEmpty() -> {
            // Uruchomiony mimo wyłączenia: proces sprzed zmiany kończy dopiero restart.
            val running = threats.any { it.isRunning }
            val partly = threats.any { it.state == Backdoor.State.REMOVED }
            Banner(
                t(R.string.security_secured), text = t(if (running) R.string.security_running else if (partly) R.string.security_partly else R.string.security_secured_text),
                tone = if (running) Tone.WARNING else Tone.INFO, icon = Icons.drawable.ic_shield,
                actions = if (partly || running) ({ PillButton(t(R.string.security_stronger), onSecure, primary = true) }) else null,
            )
        }
        else -> Banner(t(R.string.security_none), text = t(if (scan == null) R.string.security_none_quick else R.string.security_none_full), icon = Icons.drawable.ic_shield)
    }
}

@Composable
private fun FindingCard(finding: Backdoor.Finding, onRestore: () -> Unit) = PilotCard {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(finding.packageName, style = MaterialTheme.typography.titleMedium)
        Text(
            t(when (finding.state) {
                Backdoor.State.ACTIVE -> R.string.finding_active
                Backdoor.State.DISABLED -> R.string.finding_disabled
                Backdoor.State.REMOVED -> R.string.finding_removed
            }) + " · " + t(if (finding.isRunning) R.string.finding_running else R.string.finding_idle),
            style = MaterialTheme.typography.bodyMedium,
            color = if (finding.state == Backdoor.State.ACTIVE) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
        )
        Text(finding.sample?.let { t(R.string.finding_known, it) } ?: t(R.string.finding_name_only), style = MaterialTheme.typography.bodyMedium)
        SelectionContainer { Text(listOfNotNull(finding.app.path, finding.sha256).joinToString("\n"), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        if (finding.state == Backdoor.State.DISABLED) Row { PillButton(t(R.string.security_restore), onRestore) }
    }
}
