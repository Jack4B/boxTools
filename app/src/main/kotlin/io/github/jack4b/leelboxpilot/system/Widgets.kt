package io.github.jack4b.leelboxpilot.system

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.color.ColorProviders
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.RowScope
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import io.github.jack4b.leelboxpilot.MainActivity
import io.github.jack4b.leelboxpilot.R
import io.github.jack4b.leelboxpilot.data.LinkState
import io.github.jack4b.leelboxpilot.graph
import io.github.jack4b.leelboxpilot.tools.Keys
import io.github.jack4b.leelboxpilot.design.R as Icons

private val KEY = ActionParameters.Key<Int>("key")

/** Wysyła klawisz. Gdy nie ma połączenia, najpierw łączy z ostatnią przystawką. */
class SendKey : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val code = parameters[KEY] ?: return
        val graph = context.graph
        if (graph.ensureRemote()) graph.input.click(code)
    }
}

suspend fun updateWidgets(context: Context) {
    RemoteWidget().updateAll(context)
    MacroWidget().updateAll(context)
}

/** D-pad, głośność, Wstecz i Home na ekranie głównym telefonu. */
class RemoteWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Responsive(setOf(DpSize(150.dp, 150.dp), DpSize(230.dp, 180.dp)))

    override suspend fun provideGlance(context: Context, id: GlanceId) = provideContent { GlanceTheme { Content() } }

    @Composable
    private fun Content() {
        val context = LocalContext.current
        val state by context.graph.link.state.collectAsState()
        Column(GlanceModifier.fillMaxSize().background(GlanceTheme.colors.widgetBackground).cornerRadius(28.dp).padding(8.dp)) {
            Row(GlanceModifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    (state as? LinkState.Connected)?.profile?.name ?: context.getString(R.string.state_disconnected),
                    GlanceModifier.defaultWeight().clickable(actionStartActivity(Intent(context, MainActivity::class.java))),
                    TextStyle(GlanceTheme.colors.onSurface, 13.sp, FontWeight.Medium), maxLines = 1,
                )
            }
            Line { Key(Icons.drawable.ic_arrow_back, R.string.key_back, Keys.BACK); Key(Icons.drawable.ic_keyboard_arrow_up, R.string.key_up, Keys.UP); Key(Icons.drawable.ic_volume_up, R.string.key_volume_up, Keys.VOLUME_UP) }
            Line { Key(Icons.drawable.ic_keyboard_arrow_left, R.string.key_left, Keys.LEFT); Key(null, R.string.key_ok, Keys.OK, true); Key(Icons.drawable.ic_keyboard_arrow_right, R.string.key_right, Keys.RIGHT) }
            Line { Key(Icons.drawable.ic_home_fill, R.string.key_home, Keys.HOME); Key(Icons.drawable.ic_keyboard_arrow_down, R.string.key_down, Keys.DOWN); Key(Icons.drawable.ic_volume_down, R.string.key_volume_down, Keys.VOLUME_DOWN) }
        }
    }

    @Composable
    private fun androidx.glance.layout.ColumnScope.Line(content: @Composable RowScope.() -> Unit) = Row(GlanceModifier.fillMaxWidth().defaultWeight(), content = content)

    @Composable
    private fun RowScope.Key(icon: Int?, label: Int, code: Int, primary: Boolean = false) {
        val context = LocalContext.current
        val background = if (primary) GlanceTheme.colors.primary else GlanceTheme.colors.secondaryContainer
        val content = if (primary) GlanceTheme.colors.onPrimary else GlanceTheme.colors.onSecondaryContainer
        Box(GlanceModifier.defaultWeight().fillMaxHeight().padding(2.dp)) {
            Box(
                GlanceModifier.fillMaxSize().background(background).cornerRadius(18.dp).clickable(actionRunCallback<SendKey>(actionParametersOf(KEY to code))),
                Alignment.Center,
            ) {
                if (icon == null) Text(context.getString(label), style = TextStyle(content, 16.sp, FontWeight.Bold))
                else Image(ImageProvider(icon), context.getString(label), GlanceModifier.size(26.dp), colorFilter = ColorFilter.tint(content))
            }
        }
    }
}

/** Makra jednym dotknięciem. Otwierają aplikację, bo kroki zmieniające system wymagają potwierdzenia. */
class MacroWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) = provideContent { GlanceTheme { Content() } }

    @Composable
    private fun Content() {
        val context = LocalContext.current
        val macros by context.graph.macros.macros.collectAsState(emptyList())
        Row(GlanceModifier.fillMaxSize().background(GlanceTheme.colors.widgetBackground).cornerRadius(28.dp).padding(8.dp)) {
            macros.filter { it.onDashboard }.take(3).forEach { saved ->
                val open = Intent(context, MacroActivity::class.java).setAction(Incoming.ACTION_MACRO).putExtra(Incoming.EXTRA_MACRO, saved.id)
                    .setData("macro:${saved.id}".toUri())
                Box(GlanceModifier.defaultWeight().fillMaxHeight().padding(2.dp)) {
                    Box(GlanceModifier.fillMaxSize().background(GlanceTheme.colors.secondaryContainer).cornerRadius(18.dp).clickable(actionStartActivity(open)).padding(6.dp), Alignment.Center) {
                        Text(saved.macro.name, style = TextStyle(GlanceTheme.colors.onSecondaryContainer, 13.sp, FontWeight.Medium), maxLines = 2)
                    }
                }
            }
        }
    }
}

class RemoteWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = RemoteWidget()
}

class MacroWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = MacroWidget()
}
