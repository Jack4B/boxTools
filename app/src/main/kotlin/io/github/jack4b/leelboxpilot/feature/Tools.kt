package io.github.jack4b.leelboxpilot.feature

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.jack4b.leelboxpilot.R
import io.github.jack4b.leelboxpilot.design.*
import io.github.jack4b.leelboxpilot.ui.*
import io.github.jack4b.leelboxpilot.design.R as Icons

private class Tool(val title: Int, val text: Int, val icon: Int, val route: Route)

private val TOOLS = listOf(
    Tool(R.string.tool_media, R.string.tool_media_text, Icons.drawable.ic_cast, Route.MediaCast),
    Tool(R.string.tool_debloat, R.string.tool_debloat_text, Icons.drawable.ic_cleaning_services, Route.Debloat),
    Tool(R.string.tool_security, R.string.tool_security_text, Icons.drawable.ic_shield, Route.Security),
    Tool(R.string.tool_qa, R.string.tool_qa_text, Icons.drawable.ic_bug_report, Route.Qa()),
    Tool(R.string.tool_macros, R.string.tool_macros_text, Icons.drawable.ic_bolt, Route.Macros),
    Tool(R.string.tool_backup, R.string.tool_backup_text, Icons.drawable.ic_settings_backup_restore, Route.Backup),
    Tool(R.string.tool_memory, R.string.tool_memory_text, Icons.drawable.ic_memory, Route.Memory),
    Tool(R.string.tool_network, R.string.tool_network_text, Icons.drawable.ic_lan, Route.Network),
    Tool(R.string.tool_codecs, R.string.tool_codecs_text, Icons.drawable.ic_hd, Route.Codecs),
    Tool(R.string.tool_system, R.string.tool_system_text, Icons.drawable.ic_tune, Route.System),
    Tool(R.string.terminal, R.string.tool_terminal_text, Icons.drawable.ic_terminal, Route.Terminal()),
)

@Composable
fun ToolsScreen(navigator: Navigator) = Column(Modifier.fillMaxSize()) {
    ScreenHeader(t(R.string.tab_tools)) { IconAction(Icons.drawable.ic_settings, t(R.string.settings), { navigator.open(Route.Settings) }) }
    ScreenList(spacing = 3.dp) {
        itemsIndexed(TOOLS) { index, tool ->
            ListRow(
                t(tool.title), subtitle = t(tool.text), shape = groupShape(index, TOOLS.size), onClick = { navigator.open(tool.route) },
                leading = { IconTile(tool.icon) }, trailing = { PilotIcon(Icons.drawable.ic_chevron_right, null) },
            )
        }
    }
}
