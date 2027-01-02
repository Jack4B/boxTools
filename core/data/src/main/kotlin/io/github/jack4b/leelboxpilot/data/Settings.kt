package io.github.jack4b.leelboxpilot.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

enum class ThemeMode { SYSTEM, LIGHT, DARK, AMOLED }

/** Sposób dopasowania pionowych zdjęć do panoramicznego ekranu TV 16:9. */
enum class SlideFitMode { BLUR_BG, FIT, FILL, DIPTYCH }

/** Docelowa rozdzielczość przygotowywanych slajdów wysyłanych na TV. */
enum class SlideQuality(val width: Int, val height: Int) {
    HD_1080(1920, 1080),
    UHD_4K(3840, 2160),
}

data class SlideshowSettings(
    val intervalSec: Int = 8,
    val fitMode: SlideFitMode = SlideFitMode.BLUR_BG,
    val showExif: Boolean = false,
    val showMap: Boolean = false,
    val showClock: Boolean = false,
    val loop: Boolean = true,
    val shuffle: Boolean = false,
    val playVideos: Boolean = true,
    val quality: SlideQuality = SlideQuality.HD_1080,
    /** Wyłącznik czasowy w minutach; 0 = wyłączony. */
    val sleepTimerMin: Int = 0,
) {
    val intervalMs: Long get() = intervalSec.coerceIn(2, 120) * 1_000L

    companion object {
        val INTERVAL_OPTIONS = listOf(3, 5, 8, 12, 20, 30)
        val SLEEP_TIMER_OPTIONS = listOf(0, 15, 30, 60)
    }
}

/** Sposób wyświetlania modułu dodatkowego „Teraz odtwarzane” (Wariant A, Wariant C albo oba). */
enum class NowPlayingStyle {
    /** Wariant A: kompaktowy pasek u góry ekranu Pilota + arkusz szczegółów. */
    REMOTE,

    /** Wariant C: pasek nad dolną nawigacją w całej aplikacji + karta na Pulpicie. */
    EVERYWHERE,

    /** Oba warianty naraz (A na Pilocie, C na Pulpicie i pozostałych zakładkach). */
    BOTH,
}

data class NowPlayingSettings(
    val enabled: Boolean = false,
    val style: NowPlayingStyle = NowPlayingStyle.REMOTE,
) {
    val showOnRemote: Boolean get() = enabled && (style == NowPlayingStyle.REMOTE || style == NowPlayingStyle.BOTH)
    val showOnDashboard: Boolean get() = enabled && (style == NowPlayingStyle.EVERYWHERE || style == NowPlayingStyle.BOTH)
    val showGlobalBar: Boolean get() = enabled && (style == NowPlayingStyle.EVERYWHERE || style == NowPlayingStyle.BOTH)
}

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
    /** Zapamiętane ustawienia pokazu slajdów i wyświetlania zdjęć na TV. */
    val slideshow: SlideshowSettings = SlideshowSettings(),
    /** Moduł dodatkowy „Teraz odtwarzane” (TiviMate 6+, YouTube, Spotify, Kodi przez ADB MediaSession). */
    val nowPlaying: NowPlayingSettings = NowPlayingSettings(),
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
            slideshow = SlideshowSettings(
                intervalSec = (p[SLIDE_INTERVAL] ?: 8).coerceIn(2, 120),
                fitMode = SlideFitMode.entries.firstOrNull { it.name == p[SLIDE_FIT] } ?: SlideFitMode.BLUR_BG,
                showExif = p[SLIDE_EXIF] ?: false,
                showMap = p[SLIDE_MAP] ?: false,
                showClock = p[SLIDE_CLOCK] ?: false,
                loop = p[SLIDE_LOOP] ?: true,
                shuffle = p[SLIDE_SHUFFLE] ?: false,
                playVideos = p[SLIDE_VIDEOS] ?: true,
                quality = SlideQuality.entries.firstOrNull { it.name == p[SLIDE_QUALITY] } ?: SlideQuality.HD_1080,
                sleepTimerMin = (p[SLIDE_SLEEP] ?: 0).coerceIn(0, 240),
            ),
            nowPlaying = NowPlayingSettings(
                enabled = p[NOW_PLAYING_ENABLED] ?: false,
                style = NowPlayingStyle.entries.firstOrNull { it.name == p[NOW_PLAYING_STYLE] } ?: NowPlayingStyle.REMOTE,
            ),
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
    suspend fun setSlideshow(value: SlideshowSettings) = store.edit {
        it[SLIDE_INTERVAL] = value.intervalSec.coerceIn(2, 120)
        it[SLIDE_FIT] = value.fitMode.name
        it[SLIDE_EXIF] = value.showExif
        it[SLIDE_MAP] = value.showMap
        it[SLIDE_CLOCK] = value.showClock
        it[SLIDE_LOOP] = value.loop
        it[SLIDE_SHUFFLE] = value.shuffle
        it[SLIDE_VIDEOS] = value.playVideos
        it[SLIDE_QUALITY] = value.quality.name
        it[SLIDE_SLEEP] = value.sleepTimerMin.coerceIn(0, 240)
    }.let {}
    suspend fun setNowPlaying(value: NowPlayingSettings) = store.edit {
        it[NOW_PLAYING_ENABLED] = value.enabled
        it[NOW_PLAYING_STYLE] = value.style.name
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
        val SLIDE_INTERVAL = intPreferencesKey("slide_interval_sec")
        val SLIDE_FIT = stringPreferencesKey("slide_fit_mode")
        val SLIDE_EXIF = booleanPreferencesKey("slide_show_exif")
        val SLIDE_MAP = booleanPreferencesKey("slide_show_map")
        val SLIDE_CLOCK = booleanPreferencesKey("slide_show_clock")
        val SLIDE_LOOP = booleanPreferencesKey("slide_loop")
        val SLIDE_SHUFFLE = booleanPreferencesKey("slide_shuffle")
        val SLIDE_VIDEOS = booleanPreferencesKey("slide_play_videos")
        val SLIDE_QUALITY = stringPreferencesKey("slide_quality")
        val SLIDE_SLEEP = intPreferencesKey("slide_sleep_timer_min")
        val NOW_PLAYING_ENABLED = booleanPreferencesKey("now_playing_enabled")
        val NOW_PLAYING_STYLE = stringPreferencesKey("now_playing_style")

        /** Wersja 1.1.0 miała jeden moduł i zapisywała go jako przełącznik. */
        val OLD_MODULE = booleanPreferencesKey("leelbox_module")

        fun Preferences.modules(): Set<String> = this[MODULES] ?: if (this[OLD_MODULE] == true) setOf("leelbox_l1") else emptySet()
    }
}
