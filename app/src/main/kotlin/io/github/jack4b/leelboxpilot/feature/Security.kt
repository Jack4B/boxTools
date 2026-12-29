package io.github.jack4b.leelboxpilot.feature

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
import io.github.jack4b.leelboxpilot.AppGraph
import io.github.jack4b.leelboxpilot.R
import io.github.jack4b.leelboxpilot.data.TvLink
import io.github.jack4b.leelboxpilot.design.*
import io.github.jack4b.leelboxpilot.tools.Backdoor
import io.github.jack4b.leelboxpilot.tools.SystemCommands
import io.github.jack4b.leelboxpilot.tools.batch
import io.github.jack4b.leelboxpilot.ui.*
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.IOException
import io.github.jack4b.leelboxpilot.design.R as Icons

data class SecurityState(val verifierOff: Boolean, val safeDns: Boolean)

class SecurityViewModel(graph: AppGraph) : PilotViewModel(graph) {
    val state = MutableStateFlow<SecurityState?>(null)
    val scan = MutableStateFlow<Backdoor.Scan?>(null)
    val progress = MutableStateFlow<Float?>(null)
    val threats = graph.threats

    init {
        onLink { link ->
            state.value = null
            scan.value = null
            if (link != null) load(link)
        }
    }

    private suspend fun load(link: TvLink) {
        val (verifier, dns) = link.connection.batch(Backdoor.VERIFIER_STATE, SystemCommands.DNS_STATE)
        val lines = dns.lines().map(String::trim)
        state.value = SecurityState(Backdoor.isVerifierOff(verifier), lines.getOrNull(0) == "hostname" && lines.getOrNull(1) == Backdoor.SAFE_DNS)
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
        } finally {
            progress.value = null
        }
    }

    fun secure() = act {
        val link = graph.requireLink()
        try {
            threats.value.filter { it.state != Backdoor.State.REMOVED || it.isRunning }.forEach { Backdoor.secure(link.connection, it.packageName) }
        } finally {
            refresh(link)
        }
        graph.message(R.string.security_done)
    }

    fun restore(finding: Backdoor.Finding) = act {
        val link = graph.requireLink()
        Backdoor.restore(link.connection, finding.packageName)
        refresh(link)
        graph.message(R.string.changed)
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
fun SecurityScreen(onBack: () -> Unit) {
    val model = pilotViewModel { SecurityViewModel(it) }
    val state by model.state.collectAsStateWithLifecycle()
    val scan by model.scan.collectAsStateWithLifecycle()
    val progress by model.progress.collectAsStateWithLifecycle()
    val threats by model.threats.collectAsStateWithLifecycle()
    var restoring by remember { mutableStateOf<Backdoor.Finding?>(null) }
    val isOffline = rememberLink() == null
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
            items(threats, key = { it.packageName }) { finding -> FindingCard(finding) { restoring = finding } }
            if (threats.isNotEmpty()) item { PillButton(t(R.string.security_share), { model.share() }, Modifier.fillMaxWidth(), Icons.drawable.ic_share) }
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
            if (s.verifierOff) item {
                Banner(t(R.string.verifier_off), text = t(R.string.verifier_off_text), tone = Tone.WARNING, actions = { PillButton(t(R.string.verifier_on), { model.enableVerifier() }, primary = true) })
            } else item { ListRow(t(R.string.verifier_ok), leading = { IconTile(Icons.drawable.ic_verified_user_fill) }) }
            item { SwitchRow(t(R.string.safe_dns), s.safeDns, { model.setSafeDns(it) }, subtitle = t(R.string.safe_dns_text)) }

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
    restoring?.let { finding ->
        ConfirmDialog(t(R.string.security_restore), t(R.string.security_restore_text, finding.packageName), t(R.string.security_restore), t(R.string.cancel), { model.restore(finding) }, { restoring = null }, danger = true)
    }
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
            val partly = threats.any { it.state == Backdoor.State.DISABLED }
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
        if (finding.state != Backdoor.State.ACTIVE) Row { PillButton(t(R.string.security_restore), onRestore) }
    }
}
