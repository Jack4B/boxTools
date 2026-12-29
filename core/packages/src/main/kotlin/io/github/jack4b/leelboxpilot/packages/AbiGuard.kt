package io.github.jack4b.leelboxpilot.packages

import kotlinx.serialization.Serializable

/** Wersja aplikacji już obecnej na przystawce. */
data class InstalledVersion(val versionCode: Long, val signatureHash: String?)

@Serializable
enum class Severity { OK, WARNING, BLOCKED }

@Serializable
sealed interface Finding {
    val severity: Severity

    @Serializable
    data class WrongAbi(val packageAbis: List<String>, val deviceAbis: List<String>) : Finding {
        override val severity get() = Severity.BLOCKED

        /** Najczęstszy przypadek na tanich boxach: tylko kod 64-bitowy na systemie 32-bitowym. */
        val only64Bit get() = packageAbis.all { "64" in it } && deviceAbis.none { "64" in it }
    }

    @Serializable
    data class SdkTooLow(val required: Int, val device: Int) : Finding {
        override val severity get() = Severity.BLOCKED
    }

    @Serializable
    data class LowSpace(val required: Long, val free: Long) : Finding {
        override val severity get() = Severity.WARNING
    }

    @Serializable
    data class Downgrade(val installed: Long, val offered: Long) : Finding {
        override val severity get() = Severity.WARNING
    }

    @Serializable
    data object DifferentSignature : Finding {
        override val severity get() = Severity.WARNING
    }

    /** Aplikacja się zainstaluje, ale nie pokaże na ekranie głównym TV. */
    @Serializable
    data object NoTvLauncher : Finding {
        override val severity get() = Severity.OK
    }
}

@Serializable
data class GuardVerdict(val findings: List<Finding>) {
    val severity: Severity get() = findings.maxOfOrNull { it.severity } ?: Severity.OK
    val isBlocked get() = severity == Severity.BLOCKED
}

/** Ocenia paczkę przed wysłaniem. Niczego nie zakłada o przystawce: dostaje odczytane parametry. */
object AbiGuard {
    /** Instalacja potrzebuje miejsca na APK oraz na skompilowany kod i dane. */
    private const val SPACE_FACTOR = 2

    fun check(bundle: AppBundle, device: TargetDevice, installed: InstalledVersion? = null): GuardVerdict {
        val base = bundle.base.info
        val selected = bundle.select(device)
        return GuardVerdict(
            buildList {
                if (bundle.abis.isNotEmpty() && bundle.abis.none(device.abis::contains)) {
                    add(Finding.WrongAbi(bundle.abis.sorted(), device.abis))
                }
                val minSdk = selected.maxOf { it.info.minSdk }
                if (minSdk > device.sdk) add(Finding.SdkTooLow(minSdk, device.sdk))
                val needed = selected.sumOf { it.info.size } * SPACE_FACTOR + bundle.obb.sumOf { it.file.length() }
                if (device.freeBytes != null && needed > device.freeBytes) add(Finding.LowSpace(needed, device.freeBytes))
                if (installed != null) {
                    if (base.versionCode < installed.versionCode) add(Finding.Downgrade(installed.versionCode, base.versionCode))
                    val offered = base.certificate?.androidHash
                    if (offered != null && installed.signatureHash != null && offered != installed.signatureHash) {
                        add(Finding.DifferentSignature)
                    }
                }
                if (!base.hasTvLauncher) add(Finding.NoTvLauncher)
            },
        )
    }
}
