@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package io.github.jack4b.leelboxpilot.design

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Composable
fun PilotIcon(@DrawableRes icon: Int, description: String?, modifier: Modifier = Modifier, tint: Color = LocalContentColor.current) =
    Icon(painterResource(icon), description, modifier, tint)

/** Odcisk palca na przycisku pilota. Nic nie robi, gdy wibracje są wyłączone. */
@Composable
fun rememberTick(): () -> Unit {
    val haptics = LocalHapticFeedback.current
    val enabled = LocalHapticsEnabled.current
    return remember(haptics, enabled) { { if (enabled) haptics.performHapticFeedback(HapticFeedbackType.VirtualKey) } }
}

/** Nagłówek ekranu: duży tytuł i akcje po prawej. */
@Composable
fun ScreenHeader(title: String, modifier: Modifier = Modifier, onBack: (() -> Unit)? = null, backLabel: String = "", actions: @Composable RowScope.() -> Unit = {}) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 72.dp).padding(start = if (onBack == null) 24.dp else 8.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) IconAction(R.drawable.ic_arrow_back, backLabel, onBack)
        Text(
            title,
            Modifier.weight(1f).padding(start = if (onBack == null) 0.dp else 4.dp).semantics { heading() },
            style = MaterialTheme.typography.headlineMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        actions()
    }
}

@Composable
fun IconAction(@DrawableRes icon: Int, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, tint: Color = LocalContentColor.current) =
    IconButton(onClick, modifier.size(48.dp), enabled) { PilotIcon(icon, label, tint = if (enabled) tint else tint.copy(alpha = 0.38f)) }

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier.padding(start = 8.dp, top = 12.dp, bottom = 4.dp).semantics { heading() }, style = MaterialTheme.typography.titleMedium)

@Composable
fun PilotCard(
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.surfaceContainer,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    padding: PaddingValues = PaddingValues(20.dp),
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) = Surface(
    modifier.fillMaxWidth().clip(MaterialTheme.shapes.large).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
    shape = MaterialTheme.shapes.large,
    color = color,
    contentColor = contentColor,
) { Column(Modifier.padding(padding), content = content) }

/** Pozycja w zgrupowanej liście: zewnętrzne rogi duże, wewnętrzne małe. */
fun groupShape(index: Int, count: Int, outer: Dp = 24.dp, inner: Dp = 5.dp): Shape = RoundedCornerShape(
    topStart = if (index == 0) outer else inner, topEnd = if (index == 0) outer else inner,
    bottomStart = if (index == count - 1) outer else inner, bottomEnd = if (index == count - 1) outer else inner,
)

@Composable
fun ListRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    shape: Shape = groupShape(0, 1),
    enabled: Boolean = true,
    selected: Boolean = false,
    subtitleMono: Boolean = false,
    subtitleLines: Int = 2,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val container = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer
    Surface(
        modifier.fillMaxWidth().clip(shape).then(
            if (onClick != null) Modifier.combinedClickable(enabled = enabled, onLongClick = onLongClick, onClick = onClick) else Modifier,
        ),
        shape = shape,
        color = container,
    ) {
        Row(
            Modifier.heightIn(min = 68.dp).padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (leading != null) {
                Box(Modifier.alpha(if (enabled) 1f else 0.5f)) { leading() }
                Spacer(Modifier.width(14.dp))
            }
            Column(Modifier.weight(1f).alpha(if (enabled) 1f else 0.5f)) {
                Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (!subtitle.isNullOrEmpty()) {
                    Text(
                        subtitle,
                        style = if (subtitleMono) Mono else MaterialTheme.typography.bodyMedium,
                        color = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = subtitleLines,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (trailing != null) {
                Spacer(Modifier.width(8.dp))
                trailing()
            } else {
                Spacer(Modifier.width(8.dp))
            }
        }
    }
}

@Composable
fun IconTile(@DrawableRes icon: Int, modifier: Modifier = Modifier, container: Color = MaterialTheme.colorScheme.surfaceContainerHigh, tint: Color = MaterialTheme.colorScheme.primary, iconSize: Dp = 24.dp) =
    Box(modifier.size(44.dp).background(container, RoundedCornerShape(14.dp)), Alignment.Center) { PilotIcon(icon, null, Modifier.size(iconSize), tint = tint) }

@Composable
fun SwitchRow(title: String, checked: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier, subtitle: String? = null, shape: Shape = groupShape(0, 1), enabled: Boolean = true) =
    ListRow(
        title,
        modifier.clip(shape).toggleable(checked, enabled, Role.Switch, onValueChange = onChange),
        subtitle,
        shape,
        enabled,
        subtitleLines = 4,
        trailing = { Switch(checked, null, Modifier.padding(end = 8.dp), enabled = enabled) },
    )

@Composable
fun PillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    @DrawableRes icon: Int? = null,
    enabled: Boolean = true,
    primary: Boolean = false,
    danger: Boolean = false,
) {
    val colors: ButtonColors = when {
        danger -> ButtonDefaults.buttonColors(MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer)
        primary -> ButtonDefaults.buttonColors()
        else -> ButtonDefaults.buttonColors(MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.colorScheme.onSurface)
    }
    Button(onClick, ButtonDefaults.shapes(), modifier.heightIn(min = 52.dp), enabled, colors, contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp)) {
        if (icon != null) {
            PilotIcon(icon, null, Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** Wybór jednej z kilku opcji. Wybrana zaokrągla się do pigułki. */
@Composable
fun <T> Segments(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit, modifier: Modifier = Modifier) {
    val tick = rememberTick()
    Row(modifier.fillMaxWidth().selectableGroup(), Arrangement.spacedBy(3.dp)) {
        options.forEachIndexed { index, (value, label) ->
            val active = value == selected
            val spec = MaterialTheme.motionScheme.fastSpatialSpec<Dp>()
            val outerStart by animateDpAsState(if (active || index == 0) 24.dp else 6.dp, spec, label = "start")
            val outerEnd by animateDpAsState(if (active || index == options.lastIndex) 24.dp else 6.dp, spec, label = "end")
            val container by animateColorAsState(if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainer, label = "tło")
            val shape = RoundedCornerShape(
                outerStart.coerceAtLeast(0.dp), outerEnd.coerceAtLeast(0.dp), outerEnd.coerceAtLeast(0.dp), outerStart.coerceAtLeast(0.dp),
            )
            Box(
                Modifier.weight(1f).heightIn(min = 48.dp).clip(shape).background(container)
                    .selectable(active, role = Role.Tab) { tick(); onSelect(value) }.padding(horizontal = 6.dp, vertical = 12.dp),
                Alignment.Center,
            ) {
                Text(
                    label,
                    color = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.labelLarge,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
fun Tag(text: String, modifier: Modifier = Modifier, container: Color = MaterialTheme.colorScheme.surfaceContainerHigh, content: Color = MaterialTheme.colorScheme.onSurface) =
    Text(
        text,
        modifier.background(container, RoundedCornerShape(10.dp)).padding(horizontal = 10.dp, vertical = 5.dp),
        color = content,
        style = MaterialTheme.typography.labelMedium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )

enum class Tone { INFO, WARNING, ERROR }

/** Pasek z informacją i opcjonalną akcją. Ikona i tekst niosą znaczenie, kolor tylko je wzmacnia. */
@Composable
fun Banner(title: String, modifier: Modifier = Modifier, text: String? = null, tone: Tone = Tone.INFO, @DrawableRes icon: Int? = null, actions: (@Composable RowScope.() -> Unit)? = null) {
    val scheme = MaterialTheme.colorScheme
    val (container, content) = when (tone) {
        Tone.INFO -> scheme.primaryContainer to scheme.onPrimaryContainer
        Tone.WARNING -> scheme.tertiaryContainer to scheme.onTertiaryContainer
        Tone.ERROR -> scheme.errorContainer to scheme.onErrorContainer
    }
    val symbol = icon ?: when (tone) {
        Tone.INFO -> R.drawable.ic_info
        Tone.WARNING -> R.drawable.ic_warning
        Tone.ERROR -> R.drawable.ic_error
    }
    PilotCard(modifier, container, content, PaddingValues(16.dp)) {
        Row(verticalAlignment = Alignment.Top) {
            PilotIcon(symbol, null, Modifier.padding(top = 1.dp))
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                if (!text.isNullOrBlank()) Text(text, style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (actions != null) Row(Modifier.fillMaxWidth().padding(top = 12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically, actions)
    }
}

/** Pusty stan albo błąd: co się stało i co można zrobić. */
@Composable
fun Placeholder(@DrawableRes icon: Int, title: String, modifier: Modifier = Modifier, text: String? = null, action: Pair<String, () -> Unit>? = null) = Column(
    modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 48.dp),
    Arrangement.spacedBy(8.dp),
    Alignment.CenterHorizontally,
) {
    IconTile(icon, Modifier.size(72.dp))
    Text(title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
    if (!text.isNullOrBlank()) Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    if (action != null) PillButton(action.first, action.second, Modifier.padding(top = 8.dp), primary = true)
}

/** Szary kształt z przesuwającym się światłem, zanim pojawią się dane. */
fun Modifier.shimmer(shape: Shape = RoundedCornerShape(10.dp)): Modifier = composed {
    val progress by rememberInfiniteTransition(label = "shimmer").animateFloat(-1f, 2f, infiniteRepeatable(tween(1300, easing = LinearEasing)), label = "x")
    val base = MaterialTheme.colorScheme.surfaceContainerHigh
    val light = MaterialTheme.colorScheme.surfaceContainerHighest
    clip(shape).drawBehind {
        drawRect(Brush.linearGradient(listOf(base, light, base), Offset(size.width * progress, 0f), Offset(size.width * (progress + 1f), size.height)))
    }
}

@Composable
fun SkeletonRows(count: Int, modifier: Modifier = Modifier) = Column(modifier, Arrangement.spacedBy(3.dp)) {
    repeat(count) { index ->
        Surface(shape = groupShape(index, count), color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(16.dp, 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(44.dp).shimmer(RoundedCornerShape(14.dp)))
                Spacer(Modifier.width(14.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.width((130 + index * 37 % 70).dp).height(14.dp).shimmer())
                    Box(Modifier.width(90.dp).height(10.dp).shimmer())
                }
            }
        }
    }
}

/** Arkusz od dołu z tytułem. Treść przewija się, gdy nie mieści się na ekranie. */
@Composable
fun PilotSheet(onDismiss: () -> Unit, title: String? = null, scrollable: Boolean = true, content: @Composable ColumnScope.() -> Unit) = ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    containerColor = MaterialTheme.colorScheme.surface,
    contentWindowInsets = { WindowInsets(0) },
) {
    Column(
        // Odstęp na klawiaturę jest poza przewijaniem, więc zaznaczone pole i przyciski zostają nad nią.
        Modifier.imePadding().then(if (scrollable) Modifier.verticalScroll(rememberScrollState()) else Modifier).padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 16.dp),
        Arrangement.spacedBy(12.dp),
    ) {
        if (title != null) Text(title, Modifier.padding(horizontal = 8.dp).semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
        content()
    }
}

@Composable
fun ConfirmDialog(title: String, text: String, confirm: String, cancel: String, onConfirm: () -> Unit, onDismiss: () -> Unit, danger: Boolean = false, extra: (@Composable ColumnScope.() -> Unit)? = null) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(title) },
    text = {
        Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
            if (text.isNotEmpty()) Text(text)
            extra?.invoke(this)
        }
    },
    confirmButton = {
        TextButton({ onDismiss(); onConfirm() }) { Text(confirm, color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary) }
    },
    dismissButton = { TextButton(onDismiss) { Text(cancel) } },
)

@Composable
fun ProgressCard(title: String, progress: Float?, modifier: Modifier = Modifier, detail: String? = null, cancel: Pair<String, () -> Unit>? = null) = PilotCard(modifier, padding = PaddingValues(16.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (!detail.isNullOrEmpty()) Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (cancel != null) TextButton(cancel.second) { Text(cancel.first) }
    }
    Spacer(Modifier.height(10.dp))
    val bar = Modifier.fillMaxWidth().height(8.dp)
    if (progress == null) LinearProgressIndicator(bar) else LinearProgressIndicator({ progress.coerceIn(0f, 1f) }, bar, drawStopIndicator = {})
}

/** Klawisz pilota: zmienia kształt pod palcem i daje znać, kiedy jest trzymany. */
@Composable
fun RemoteKey(
    @DrawableRes icon: Int?,
    label: String,
    onPress: () -> Unit,
    onRelease: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    container: Color = MaterialTheme.colorScheme.surfaceContainer,
    content: Color = MaterialTheme.colorScheme.onSurface,
    text: String? = null,
    idleCorner: Dp = 20.dp,
    pressedCorner: Dp = 32.dp,
    textStyle: TextStyle = LocalTextStyle.current,
    iconSize: Dp = 28.dp,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val corner by animateDpAsState(if (pressed) pressedCorner else idleCorner, MaterialTheme.motionScheme.fastSpatialSpec(), label = "róg")
    val shape = RoundedCornerShape(corner.coerceAtLeast(0.dp))
    CompositionLocalProvider(LocalContentColor provides content) {
        Column(
            modifier.heightIn(min = 52.dp).clip(shape).background(container).alpha(if (enabled) 1f else 0.38f)
                .holdable(label, enabled, interaction, onPress, onRelease).padding(8.dp),
            Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
            Alignment.CenterHorizontally,
        ) {
            if (icon != null) PilotIcon(icon, null, Modifier.size(iconSize))
            if (text != null) Text(text, style = if (icon == null) textStyle else MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun CenteredBox(modifier: Modifier = Modifier, maxWidth: Dp = 640.dp, content: @Composable () -> Unit) =
    Box(modifier.fillMaxSize(), Alignment.TopCenter) { Box(Modifier.widthIn(max = maxWidth).fillMaxSize()) { content() } }

val PillShape: Shape = CircleShape
