package io.github.jack4b.leelboxpilot.helper;

import android.content.Context;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.SystemClock;

import java.util.List;

/** Co teraz gra na TV. Polecenie dumpsys nie podaje czasu trwania, a pozycję podaje z chwili jej ostatniej zmiany. */
final class Media {
    private static final int MAX_TEXT = 300;
    private final MediaSessionManager sessions;

    Media(Context context) {
        connect("android.media.MediaFrameworkPlatformInitializer");
        connect("android.media.MediaFrameworkInitializer");
        sessions = (MediaSessionManager) context.getSystemService(Context.MEDIA_SESSION_SERVICE);
    }

    /**
     * Od Androida 12 usługi mediów działają dopiero po tym przygotowaniu. Zwykłej aplikacji robi je system przy starcie,
     * a program uruchomiony przez app_process musi zrobić to sam.
     */
    private static void connect(String initializer) {
        try {
            Class<?> services = Class.forName("android.media.MediaServiceManager");
            Class.forName(initializer).getMethod("setMediaServiceManager", services)
                    .invoke(null, services.getDeclaredConstructor().newInstance());
        } catch (ReflectiveOperationException e) {
            // Starszy Android tego nie ma i nie potrzebuje. Inny powód pokaże samo odczytanie sesji.
        }
    }

    /**
     * Wiersze od najważniejszej sesji: pakiet, stan (numer z PlaybackState), pozycja w tej chwili, prędkość,
     * czas trwania, tytuł i podtytuł, rozdzielone tabulatorem. Czasy w milisekundach, -1 oznacza brak.
     */
    String list() {
        StringBuilder result = new StringBuilder();
        List<MediaController> active = sessions.getActiveSessions(null);
        for (MediaController session : active) {
            PlaybackState state = session.getPlaybackState();
            MediaMetadata data = session.getMetadata();
            result.append(session.getPackageName())
                    .append('\t').append(state == null ? PlaybackState.STATE_NONE : state.getState())
                    .append('\t').append(position(state))
                    .append('\t').append(state == null ? 0f : state.getPlaybackSpeed())
                    .append('\t').append(data == null || !data.containsKey(MediaMetadata.METADATA_KEY_DURATION)
                            ? -1 : data.getLong(MediaMetadata.METADATA_KEY_DURATION))
                    .append('\t').append(first(data, MediaMetadata.METADATA_KEY_DISPLAY_TITLE, MediaMetadata.METADATA_KEY_TITLE))
                    .append('\t').append(first(data, MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, MediaMetadata.METADATA_KEY_ARTIST,
                            MediaMetadata.METADATA_KEY_ALBUM_ARTIST, MediaMetadata.METADATA_KEY_ALBUM))
                    .append('\n');
        }
        return result.toString();
    }

    private static long position(PlaybackState state) {
        if (state == null || state.getPosition() < 0) {
            return -1;
        }
        long position = state.getPosition();
        if (state.getState() == PlaybackState.STATE_PLAYING && state.getLastPositionUpdateTime() > 0) {
            position += (long) ((SystemClock.elapsedRealtime() - state.getLastPositionUpdateTime()) * state.getPlaybackSpeed());
        }
        return Math.max(0, position);
    }

    private static String first(MediaMetadata data, String... keys) {
        if (data != null) {
            for (String key : keys) {
                CharSequence value = data.getText(key);
                if (value != null && value.toString().trim().length() > 0) {
                    String text = value.toString().replaceAll("\\s+", " ").trim();
                    return text.substring(0, Math.min(text.length(), MAX_TEXT));
                }
            }
        }
        return "";
    }
}
