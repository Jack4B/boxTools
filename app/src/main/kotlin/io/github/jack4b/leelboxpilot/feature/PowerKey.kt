package io.github.jack4b.leelboxpilot.feature

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.jack4b.leelboxpilot.R
import io.github.jack4b.leelboxpilot.design.*
import io.github.jack4b.leelboxpilot.tools.Keys
import io.github.jack4b.leelboxpilot.tools.SystemCommands
import io.github.jack4b.leelboxpilot.ui.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import io.github.jack4b.leelboxpilot.design.R as Icons

private const val HOLD_MS = 500L

/**
 * Stuknięcie usypia albo budzi TV, a przytrzymanie otwiera menu na telefonie. Przytrzymania nie wysyłamy na TV:
 * Android 12 potrafi się przy nim zrestartować, a nowsze Google TV wyłącza się bez pytania.
 */
@Composable
fun PowerKey(enabled: Boolean, modifier: Modifier = Modifier, container: Color = PilotColors.surfaceContainer, iconSize: Dp = 28.dp) {
    val input = LocalGraph.current.input
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    var menu by rememberSaveable { mutableStateOf(false) }
    var hold by remember { mutableStateOf<Job?>(null) }
    val label = t(R.string.power_menu)
    RemoteKey(
        Icons.drawable.ic_power_settings_new, t(R.string.key_power),
        onPress = {
            hold = scope.launch {
                delay(HOLD_MS)
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                menu = true
            }
        },
        onRelease = {
            if (hold?.isActive == true) input.click(Keys.POWER)
            hold?.cancel()
        },
        if (enabled) modifier.semantics { onLongClick(label) { menu = true; true } } else modifier,
        enabled, container, PilotColors.error, iconSize = iconSize,
    )
    if (menu) PowerSheet { menu = false }
}

@Composable
private fun PowerSheet(onDismiss: () -> Unit) = PilotSheet(onDismiss, t(R.string.power)) {
    val graph = LocalGraph.current
    val adb = rememberLink() != null
    val missing = t(R.string.power_needs_adb)
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        ListRow(t(R.string.key_power), shape = groupShape(0, 3), leading = { IconTile(Icons.drawable.ic_bedtime) }, onClick = { graph.input.click(Keys.POWER); onDismiss() })
        ListRow(t(R.string.reboot), subtitle = if (adb) t(R.string.reboot_text) else missing, shape = groupShape(1, 3), enabled = adb, leading = { IconTile(Icons.drawable.ic_restart_alt) }, onClick = { graph.power(SystemCommands.REBOOT); onDismiss() })
        ListRow(t(R.string.shutdown), subtitle = if (adb) t(R.string.shutdown_text) else missing, subtitleLines = 3, shape = groupShape(2, 3), enabled = adb, leading = { IconTile(Icons.drawable.ic_power_settings_new) }, onClick = { graph.power(SystemCommands.SHUTDOWN); onDismiss() })
    }
}
