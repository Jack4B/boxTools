package io.github.jack4b.leelboxpilot.design

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.material3.ripple
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics

/**
 * Naciśnięcie i puszczenie jako osobne zdarzenia. [onRelease] jest wołane zawsze po [onPress],
 * także gdy gest został przerwany, więc klawisz na TV nie zostaje wciśnięty.
 */
fun Modifier.holdable(
    label: String,
    enabled: Boolean,
    interaction: MutableInteractionSource,
    onPress: () -> Unit,
    onRelease: () -> Unit,
): Modifier = composed {
    val press by rememberUpdatedState(onPress)
    val release by rememberUpdatedState(onRelease)
    val tick by rememberUpdatedState(rememberTick())
    semantics(mergeDescendants = true) {
        role = Role.Button
        contentDescription = label
        if (enabled) onClick { press(); release(); true } else disabled()
    }.indication(interaction, ripple()).pointerInput(enabled) {
        if (!enabled) return@pointerInput
        awaitEachGesture {
            val down = awaitFirstDown()
            down.consume()
            val event = PressInteraction.Press(down.position)
            interaction.tryEmit(event)
            tick()
            press()
            try {
                waitForUpOrCancellation()
            } finally {
                release()
                interaction.tryEmit(PressInteraction.Release(event))
            }
        }
    }
}
