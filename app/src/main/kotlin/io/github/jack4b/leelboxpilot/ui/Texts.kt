package io.github.jack4b.leelboxpilot.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import io.github.jack4b.leelboxpilot.EventKind
import io.github.jack4b.leelboxpilot.R
import io.github.jack4b.leelboxpilot.data.LinkError
import io.github.jack4b.leelboxpilot.tools.ExitReason
import io.github.jack4b.leelboxpilot.tools.RiskLevel
import io.github.jack4b.leelboxpilot.design.R as Icons

@get:StringRes
val LinkError.text: Int
    get() = when (this) {
        LinkError.UNREACHABLE -> R.string.link_unreachable
        LinkError.NOT_APPROVED -> R.string.link_not_approved
        LinkError.NOT_PAIRED -> R.string.link_not_paired
        LinkError.PUBLIC_ADDRESS -> R.string.link_public_address
        LinkError.NO_LAN -> R.string.link_no_lan
        LinkError.NO_PERMISSION -> R.string.link_no_permission
        LinkError.DIFFERENT_DEVICE -> R.string.link_different_device
        LinkError.PROTOCOL -> R.string.link_protocol
    }

@get:StringRes
val EventKind.text: Int
    get() = when (this) {
        EventKind.CONNECTED -> R.string.event_connected
        EventKind.INSTALLED -> R.string.event_installed
        EventKind.SNAPSHOT -> R.string.event_snapshot
        EventKind.DEBLOAT -> R.string.event_debloat
        EventKind.ROLLBACK -> R.string.event_rollback
        EventKind.CACHE -> R.string.event_cache
        EventKind.REPORT -> R.string.event_report
        EventKind.MACRO -> R.string.event_macro
        EventKind.BACKUP -> R.string.event_backup
        EventKind.GUARD -> R.string.event_guard
    }

@get:StringRes
val RiskLevel.text: Int
    get() = when (this) {
        RiskLevel.RECOMMENDED -> R.string.risk_recommended
        RiskLevel.ADVANCED -> R.string.risk_advanced
        RiskLevel.EXPERT -> R.string.risk_expert
        RiskLevel.UNSAFE -> R.string.risk_unsafe
    }

@get:StringRes
val ExitReason.text: Int
    get() = when (this) {
        ExitReason.LOW_MEMORY -> R.string.exit_low_memory
        ExitReason.CRASH, ExitReason.INIT_FAILURE -> R.string.exit_crash
        ExitReason.NATIVE_CRASH -> R.string.exit_native_crash
        ExitReason.ANR -> R.string.exit_anr
        ExitReason.EXCESSIVE_RESOURCES -> R.string.exit_resources
        ExitReason.USER_REQUESTED, ExitReason.USER_STOPPED -> R.string.exit_user
        ExitReason.SELF -> R.string.exit_self
        ExitReason.SIGNALED -> R.string.exit_signaled
        ExitReason.PERMISSION_CHANGE -> R.string.exit_permission
        ExitReason.DEPENDENCY_DIED -> R.string.exit_dependency
        ExitReason.UNKNOWN, ExitReason.OTHER, ExitReason.FREEZER -> R.string.exit_other
    }

/** Ikony makr zapisujemy nazwą, więc nieznana nazwa z importu dostaje domyślną. */
val MACRO_ICONS: Map<String, Int> = mapOf(
    "bolt" to Icons.drawable.ic_bolt, "theaters" to Icons.drawable.ic_theaters, "lan" to Icons.drawable.ic_lan,
    "bug_report" to Icons.drawable.ic_bug_report, "music" to Icons.drawable.ic_music_note, "live" to Icons.drawable.ic_live_tv,
    "night" to Icons.drawable.ic_bedtime, "clean" to Icons.drawable.ic_cleaning_services, "rocket" to Icons.drawable.ic_rocket_launch,
)

@DrawableRes
fun macroIcon(name: String): Int = MACRO_ICONS[name] ?: Icons.drawable.ic_bolt
