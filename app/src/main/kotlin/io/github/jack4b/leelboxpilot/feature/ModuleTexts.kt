package io.github.jack4b.leelboxpilot.feature

import androidx.annotation.StringRes
import io.github.jack4b.leelboxpilot.R
import io.github.jack4b.leelboxpilot.tools.DeviceModule

/** Co moduł daje. Opis na liście w Ustawieniach. */
@get:StringRes
val DeviceModule.summary: Int get() = when (this) {
    DeviceModule.LEELBOX_L1 -> R.string.leelbox_l1_summary
}

/** Podpowiedź na pulpicie, gdy box pasuje do modułu. */
@get:StringRes
val DeviceModule.hint: Int get() = when (this) {
    DeviceModule.LEELBOX_L1 -> R.string.leelbox_l1_hint
}
