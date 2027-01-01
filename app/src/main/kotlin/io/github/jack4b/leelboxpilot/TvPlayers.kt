package io.github.jack4b.leelboxpilot

import java.net.URI
import java.util.Locale

/** Kategoria aktywnej aplikacji na TV — dobiera właściwe klawisze sterowania w pilocie. */
enum class TvPlayerKind {
    /** Telewizja na żywo i IPTV (TiviMate, Televizo, OTT Navigator, Canal+, Pilot WP itd.). */
    LIVE_TV,

    /** Odtwarzacze muzyki (Spotify, YouTube Music, Tidal, Deezer, Apple Music). */
    MUSIC,

    /** Wideo i VOD (YouTube, SmartTube, Netflix, Plex, Kodi, Stremio, VLC, Disney+, Max itd.). */
    VIDEO,
}

data class TvPlayerInfo(val name: String, val kind: TvPlayerKind)

/** Rozpoznany link do treści (YouTube, Spotify, Twitch, strumień wideo/audio) z systemowego „Udostępnij”. */
data class MediaLink(val url: String, val serviceName: String?)

/**
 * Rozpoznawanie popularnych odtwarzaczy Android TV po nazwie pakietu oraz linków multimedialnych
 * udostępnianych z telefonu, aby pilot działał naturalnie bez konieczności łączenia ADB.
 */
object TvPlayers {
    private val EXACT_PLAYERS: Map<String, TvPlayerInfo> = mapOf(
        // IPTV i telewizja na żywo
        "ar.tvplayer.tv" to TvPlayerInfo("TiviMate", TvPlayerKind.LIVE_TV),
        "studio.scillarium.ottnavigator" to TvPlayerInfo("OTT Navigator", TvPlayerKind.LIVE_TV),
        "com.ottplay.ottplay" to TvPlayerInfo("OTT-Play", TvPlayerKind.LIVE_TV),
        "se.hedekonsult.sparkle" to TvPlayerInfo("Sparkle TV", TvPlayerKind.LIVE_TV),
        "com.google.android.tv" to TvPlayerInfo("Live Channels", TvPlayerKind.LIVE_TV),
        "com.megogo.application" to TvPlayerInfo("MEGOGO", TvPlayerKind.LIVE_TV),
        "com.zattoo.player" to TvPlayerInfo("Zattoo", TvPlayerKind.LIVE_TV),
        "de.exaring.waipu" to TvPlayerInfo("waipu.tv", TvPlayerKind.LIVE_TV),
        // Muzyka
        "com.spotify.tv.android" to TvPlayerInfo("Spotify", TvPlayerKind.MUSIC),
        "com.spotify.music" to TvPlayerInfo("Spotify", TvPlayerKind.MUSIC),
        "com.google.android.apps.youtube.music" to TvPlayerInfo("YouTube Music", TvPlayerKind.MUSIC),
        "com.aspiro.tidal" to TvPlayerInfo("TIDAL", TvPlayerKind.MUSIC),
        "deezer.android.tv" to TvPlayerInfo("Deezer", TvPlayerKind.MUSIC),
        "deezer.android.app" to TvPlayerInfo("Deezer", TvPlayerKind.MUSIC),
        "com.apple.android.music" to TvPlayerInfo("Apple Music", TvPlayerKind.MUSIC),
        "tunein.player" to TvPlayerInfo("TuneIn", TvPlayerKind.MUSIC),
        "tv.plex.labs.plexamp" to TvPlayerInfo("Plexamp", TvPlayerKind.MUSIC),
        // Wideo i VOD
        "com.google.android.youtube.tv" to TvPlayerInfo("YouTube", TvPlayerKind.VIDEO),
        "com.google.android.youtube.tvkids" to TvPlayerInfo("YouTube Kids", TvPlayerKind.VIDEO),
        "com.teamsmart.videomanager.tv" to TvPlayerInfo("SmartTube", TvPlayerKind.VIDEO),
        "com.liskovsoft.videomanager" to TvPlayerInfo("SmartTube", TvPlayerKind.VIDEO),
        "com.netflix.ninja" to TvPlayerInfo("Netflix", TvPlayerKind.VIDEO),
        "com.plexapp.android" to TvPlayerInfo("Plex", TvPlayerKind.VIDEO),
        "org.xbmc.kodi" to TvPlayerInfo("Kodi", TvPlayerKind.VIDEO),
        "com.stremio.one" to TvPlayerInfo("Stremio", TvPlayerKind.VIDEO),
        "org.videolan.vlc" to TvPlayerInfo("VLC", TvPlayerKind.VIDEO),
        "org.courville.nova" to TvPlayerInfo("Nova Video Player", TvPlayerKind.VIDEO),
        "org.jellyfin.androidtv" to TvPlayerInfo("Jellyfin", TvPlayerKind.VIDEO),
        "tv.emby.embyatv" to TvPlayerInfo("Emby", TvPlayerKind.VIDEO),
        "com.disney.disneyplus" to TvPlayerInfo("Disney+", TvPlayerKind.VIDEO),
        "com.wbd.stream" to TvPlayerInfo("Max", TvPlayerKind.VIDEO),
        "com.hbo.hbonow" to TvPlayerInfo("HBO", TvPlayerKind.VIDEO),
        "com.amazon.amazonvideo.livingroom" to TvPlayerInfo("Prime Video", TvPlayerKind.VIDEO),
        "com.apple.atve.androidtv.appletv" to TvPlayerInfo("Apple TV", TvPlayerKind.VIDEO),
        "com.skyshowtime.skyshowtime.google" to TvPlayerInfo("SkyShowtime", TvPlayerKind.VIDEO),
        "com.viaplay.android" to TvPlayerInfo("Viaplay", TvPlayerKind.VIDEO),
        "tv.twitch.android.app" to TvPlayerInfo("Twitch", TvPlayerKind.VIDEO),
        "com.fgl27.twitch" to TvPlayerInfo("SmartTV Client for Twitch", TvPlayerKind.VIDEO),
    )

    private val PREFIX_PLAYERS: List<Pair<String, TvPlayerInfo>> = listOf(
        "ar.tvplayer." to TvPlayerInfo("TiviMate", TvPlayerKind.LIVE_TV),
        "com.televizo." to TvPlayerInfo("Televizo", TvPlayerKind.LIVE_TV),
        "tv.televizo." to TvPlayerInfo("Televizo", TvPlayerKind.LIVE_TV),
        "com.nst.iptvsmarters" to TvPlayerInfo("IPTV Smarters", TvPlayerKind.LIVE_TV),
        "com.canal." to TvPlayerInfo("CANAL+", TvPlayerKind.LIVE_TV),
        "pl.cyfrowypolsat." to TvPlayerInfo("Polsat Box Go", TvPlayerKind.LIVE_TV),
        "pl.wp.pilot" to TvPlayerInfo("Pilot WP", TvPlayerKind.LIVE_TV),
        "pl.tvp." to TvPlayerInfo("TVP", TvPlayerKind.LIVE_TV),
        "pl.tvn.player" to TvPlayerInfo("Player", TvPlayerKind.LIVE_TV),
        "tv.sweet." to TvPlayerInfo("SWEET.TV", TvPlayerKind.LIVE_TV),
        "com.liskovsoft.smarttubetv" to TvPlayerInfo("SmartTube", TvPlayerKind.VIDEO),
        "com.mxtech.videoplayer" to TvPlayerInfo("MX Player", TvPlayerKind.VIDEO),
        "com.google.android.youtube" to TvPlayerInfo("YouTube", TvPlayerKind.VIDEO),
        "com.spotify." to TvPlayerInfo("Spotify", TvPlayerKind.MUSIC),
    )

    /** Systemowe usługi mowy i launchery: gdy proszą o mikrofon w imieniu aplikacji, szukamy dalej aktywnego odtwarzacza. */
    private val VOICE_SERVICES = setOf(
        "com.google.android.katniss",
        "com.google.android.googlequicksearchbox",
        "com.google.android.tv.remote.service",
        "com.google.android.tts",
        "android",
    )

    private val LAUNCHER_MARKERS = listOf("tvlauncher", "launcherx", "leanbacklauncher", "projectivy")

    private val MEDIA_HOSTS: List<Pair<String, String>> = listOf(
        "music.youtube.com" to "YouTube Music",
        "youtube.com" to "YouTube",
        "youtu.be" to "YouTube",
        "open.spotify.com" to "Spotify",
        "play.spotify.com" to "Spotify",
        "spotify.link" to "Spotify",
        "spotify.com" to "Spotify",
        "twitch.tv" to "Twitch",
        "netflix.com" to "Netflix",
        "disneyplus.com" to "Disney+",
        "max.com" to "Max",
        "primevideo.com" to "Prime Video",
        "vimeo.com" to "Vimeo",
        "soundcloud.com" to "SoundCloud",
        "tidal.com" to "TIDAL",
        "deezer.com" to "Deezer",
        "plex.tv" to "Plex",
        "tv.apple.com" to "Apple TV",
        "dailymotion.com" to "Dailymotion",
        "canalplus.com" to "CANAL+",
        "player.pl" to "Player",
        "polsatboxgo.pl" to "Polsat Box Go",
        "pilot.wp.pl" to "Pilot WP",
        "vod.tvp.pl" to "TVP VOD",
        "skyshowtime.com" to "SkyShowtime",
        "viaplay.pl" to "Viaplay",
        "viaplay.com" to "Viaplay",
    )

    private val STREAM_EXTENSIONS = setOf("m3u8", "mpd", "mp4", "m4v", "mkv", "webm", "mp3", "flac", "aac", "ogg", "opus")
    private val URL_REGEX = Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE)

    fun recognize(packageName: String): TvPlayerInfo? {
        if (packageName.isBlank()) return null
        EXACT_PLAYERS[packageName]?.let { return it }
        return PREFIX_PLAYERS.firstOrNull { (prefix, _) -> packageName.startsWith(prefix) }?.second
    }

    /**
     * Wybiera czytelną nazwę aplikacji proszącej o głos (np. TiviMate zamiast technicznego `katniss`,
     * gdy TiviMate wywołuje systemowe rozpoznawanie mowy).
     */
    fun voiceSourceName(
        requestPackages: List<String>,
        activeApp: String,
        labels: Map<String, String> = emptyMap(),
    ): String? {
        fun readable(pkg: String): String? {
            if (pkg.isBlank()) return null
            recognize(pkg)?.let { return it.name }
            return labels[pkg]?.takeIf(String::isNotBlank)
        }
        for (pkg in requestPackages) {
            if (pkg !in VOICE_SERVICES) readable(pkg)?.let { return it }
        }
        if (activeApp.isNotBlank() && activeApp !in VOICE_SERVICES && !isLauncher(activeApp)) {
            readable(activeApp)?.let { return it }
        }
        for (pkg in requestPackages) {
            readable(pkg)?.let { return it }
        }
        return null
    }

    fun isLauncher(packageName: String): Boolean {
        val lower = packageName.lowercase(Locale.US)
        return LAUNCHER_MARKERS.any { it in lower }
    }

    /**
     * Wyciąga bezpieczny adres `http(s)` do znanego serwisu multimedialnego (YouTube, Spotify, Twitch, Netflix itd.)
     * albo bezpośredniego strumienia wideo/audio z treści udostępnionej przez telefon.
     * Zwykłe teksty i przypadkowe adresy stron zwracają `null`, by nadal trafiały do klawiatury.
     */
    fun extractMediaUrl(text: String): MediaLink? {
        for (match in URL_REGEX.findAll(text)) {
            val cleaned = match.value.trimEnd('.', ',', ';', ':', '!', '?', ')', ']', '"', '\'', '>')
            val uri = runCatching { URI(cleaned) }.getOrNull() ?: continue
            val scheme = uri.scheme?.lowercase(Locale.US) ?: continue
            if (scheme != "http" && scheme != "https") continue
            val host = uri.host?.lowercase(Locale.US)?.removePrefix("www.")?.removePrefix("m.") ?: continue
            val service = MEDIA_HOSTS.firstOrNull { (domain, _) -> host == domain || host.endsWith(".$domain") }?.second
            if (service != null) return MediaLink(cleaned, service)
            val ext = uri.path.orEmpty().substringAfterLast('.', "").lowercase(Locale.US)
            if (ext in STREAM_EXTENSIONS) return MediaLink(cleaned, null)
        }
        return null
    }
}
