package io.github.jack4b.leelboxpilot.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

enum class ThemeMode { SYSTEM, LIGHT, DARK, AMOLED }

data class AppSettings(
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = false,
    val haptics: Boolean = true,
    val autoConnect: Boolean = true,
    val keepInBackground: Boolean = true,
    /** null: użytkownik jeszcze nie zdecydował. */
    val helperAllowed: Boolean? = null,
    val welcomed: Boolean = false,
    val lastApkUri: String? = null,
    /** Folder z paczkami wskazany przez użytkownika. */
    val apkFolder: String? = null,
    val neverTouch: Set<String> = emptySet(),
    /** Jedyna funkcja, która łączy się z internetem, dlatego domyślnie wyłączona. */
    val updates: Boolean = false,
    val shizuku: Boolean = false,
    /** Identyfikatory włączonych modułów dla konkretnych modeli boxów. */
    val modules: Set<String> = emptySet(),
    /** Pakiety, które mają zostać wyłączone, jako „urządzenie|pakiet”. */
    val guarded: Set<String> = emptySet(),
    /** Ostatnio używane TV przez Bluetooth. */
    val bluetoothTv: BluetoothTv? = null,
    /** Propozycja pilota przez Wi-Fi została odrzucona albo przyjęta. */
    val wifiOfferSeen: Boolean = false,
)

class SettingsStore(private val store: DataStore<Preferences>) {
    val settings: Flow<AppSettings> = store.data.map { p ->
        AppSettings(
            theme = ThemeMode.entries.firstOrNull { it.name == p[THEME] } ?: ThemeMode.SYSTEM,
            dynamicColor = p[DYNAMIC] ?: false,
            haptics = p[HAPTICS] ?: true,
            autoConnect = p[AUTO_CONNECT] ?: true,
            keepInBackground = p[BACKGROUND] ?: true,
            helperAllowed = p[HELPER],
            welcomed = p[WELCOMED] ?: false,
            lastApkUri = p[LAST_APK],
            apkFolder = p[APK_FOLDER],
            neverTouch = p[NEVER_TOUCH].orEmpty(),
            updates = p[UPDATES] ?: false,
            shizuku = p[SHIZUKU] ?: false,
            modules = p.modules(),
            guarded = p[GUARDED].orEmpty(),
            wifiOfferSeen = p[WIFI_OFFER] ?: false,
            bluetoothTv = p[BLUETOOTH]?.let { BluetoothTv(it.substringBefore('|'), it.substringAfter('|')) },
        )
    }

    suspend fun setTheme(value: ThemeMode) = store.edit { it[THEME] = value.name }.let {}
    suspend fun setDynamicColor(value: Boolean) = store.edit { it[DYNAMIC] = value }.let {}
    suspend fun setHaptics(value: Boolean) = store.edit { it[HAPTICS] = value }.let {}
    suspend fun setAutoConnect(value: Boolean) = store.edit { it[AUTO_CONNECT] = value }.let {}
    suspend fun setKeepInBackground(value: Boolean) = store.edit { it[BACKGROUND] = value }.let {}
    suspend fun setHelperAllowed(value: Boolean) = store.edit { it[HELPER] = value }.let {}
    suspend fun setWelcomed() = store.edit { it[WELCOMED] = true }.let {}
    suspend fun setLastApk(uri: String?) = store.edit { if (uri == null) it -= LAST_APK else it[LAST_APK] = uri }.let {}
    suspend fun setApkFolder(uri: String?) = store.edit { if (uri == null) it -= APK_FOLDER else it[APK_FOLDER] = uri }.let {}
    suspend fun setUpdates(value: Boolean) = store.edit { it[UPDATES] = value }.let {}
    suspend fun setShizuku(value: Boolean) = store.edit { it[SHIZUKU] = value }.let {}
    suspend fun setModule(id: String, enabled: Boolean) = store.edit { it[MODULES] = if (enabled) it.modules() + id else it.modules() - id }.let {}
    suspend fun setGuarded(device: String, packageName: String, guarded: Boolean) = store.edit {
        val entry = "$device|$packageName"
        it[GUARDED] = if (guarded) it[GUARDED].orEmpty() + entry else it[GUARDED].orEmpty() - entry
    }.let {}
    suspend fun setWifiOfferSeen() = store.edit { it[WIFI_OFFER] = true }.let {}
    suspend fun setBluetoothTv(value: BluetoothTv?) = store.edit { if (value == null) it.remove(BLUETOOTH) else it[BLUETOOTH] = "${value.address}|${value.name}" }.let {}
    suspend fun setNeverTouch(packageName: String, excluded: Boolean) = store.edit {
        val current = it[NEVER_TOUCH].orEmpty()
        it[NEVER_TOUCH] = if (excluded) current + packageName else current - packageName
    }.let {}

    private companion object {
        val THEME = stringPreferencesKey("theme")
        val DYNAMIC = booleanPreferencesKey("dynamic_color")
        val HAPTICS = booleanPreferencesKey("haptics")
        val AUTO_CONNECT = booleanPreferencesKey("auto_connect")
        val BACKGROUND = booleanPreferencesKey("keep_in_background")
        val HELPER = booleanPreferencesKey("helper_allowed")
        val WELCOMED = booleanPreferencesKey("welcomed")
        val LAST_APK = stringPreferencesKey("last_apk")
        val APK_FOLDER = stringPreferencesKey("apk_folder")
        val NEVER_TOUCH = stringSetPreferencesKey("never_touch")
        val UPDATES = booleanPreferencesKey("updates")
        val SHIZUKU = booleanPreferencesKey("shizuku")
        val WIFI_OFFER = booleanPreferencesKey("wifi_offer_seen")
        val BLUETOOTH = stringPreferencesKey("bluetooth_tv")
        val GUARDED = stringSetPreferencesKey("guarded")
        val MODULES = stringSetPreferencesKey("device_modules")

        /** Wersja 1.1.0 miała jeden moduł i zapisywała go jako przełącznik. */
        val OLD_MODULE = booleanPreferencesKey("leelbox_module")

        fun Preferences.modules(): Set<String> = this[MODULES] ?: if (this[OLD_MODULE] == true) setOf("leelbox_l1") else emptySet()
    }
}
