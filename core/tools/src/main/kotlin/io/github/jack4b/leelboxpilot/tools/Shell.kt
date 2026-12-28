package io.github.jack4b.leelboxpilot.tools

import io.github.jack4b.leelboxpilot.packages.ApkFile

/** Jedyna droga, którą dane z zewnątrz trafiają do poleceń powłoki. */
object Shell {
    /** Cytuje dowolny tekst dla `sh`. W pojedynczych apostrofach nic nie ma specjalnego znaczenia. */
    fun quote(value: String): String {
        require('\u0000' !in value) { "Tekst zawiera znak zerowy" }
        return "'" + value.replace("'", "'\\''") + "'"
    }

    /** Ścieżka na TV. Musi być bezwzględna, więc nie zostanie wzięta za opcję polecenia. */
    fun path(value: String): String {
        require(value.startsWith("/")) { "Ścieżka musi być bezwzględna" }
        return quote(value)
    }

    fun isPackageName(value: String) = value.length <= 255 && ApkFile.PACKAGE_NAME.matches(value)

    /** Nazwa pakietu z białej listy znaków; nie wymaga cytowania. */
    fun pkg(value: String): String {
        require(isPackageName(value)) { "Nieprawidłowa nazwa pakietu" }
        return value
    }

    private val COMPONENT = Regex("[A-Za-z0-9_.]+/[A-Za-z0-9_.$]+")

    /** Komponent `pakiet/klasa`. Znak `$` klas wewnętrznych wymaga cytowania. */
    fun component(value: String): String {
        require(COMPONENT.matches(value) && isPackageName(value.substringBefore('/'))) { "Nieprawidłowy komponent" }
        return quote(value)
    }

    private val PERMISSION = Regex("[A-Za-z0-9_.]+")

    fun permission(value: String): String {
        require(PERMISSION.matches(value)) { "Nieprawidłowa nazwa uprawnienia" }
        return value
    }
}
