package io.github.jack4b.leelboxpilot.helper;

import android.os.SystemClock;
import android.view.InputDevice;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;

/**
 * Wpisuje dowolny tekst Unicode w aktywne pole.
 *
 * <p>Znaki z mapy klawiszy idą jako zwykłe naciśnięcia, bo to działa wszędzie. Reszta (polskie litery,
 * emoji) i dłuższe teksty idą przez schowek i klawisz „wklej”. Poprzedni schowek wraca na miejsce.
 */
final class TextTyper {
    private static final int PASTE_THRESHOLD = 24;
    private static final int MAX_DELETIONS = 5000;

    private final Input input;
    private final Clipboard clipboard;
    private final KeyCharacterMap keys = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD);

    TextTyper(Input input, Clipboard clipboard) {
        this.input = input;
        this.clipboard = clipboard;
    }

    /** Kasuje {@code deletions} znaków przed kursorem i wpisuje {@code text}. */
    void type(int deletions, String text) throws Exception {
        for (int i = 0; i < Math.min(deletions, MAX_DELETIONS); i++) {
            press(KeyEvent.KEYCODE_DEL);
        }
        if (text.isEmpty()) {
            return;
        }
        KeyEvent[] events = text.length() <= PASTE_THRESHOLD ? keys.getEvents(text.toCharArray()) : null;
        if (events == null) {
            paste(text);
            return;
        }
        for (KeyEvent event : events) {
            KeyEvent copy = KeyEvent.changeTimeRepeat(event, SystemClock.uptimeMillis(), 0);
            copy.setSource(InputDevice.SOURCE_KEYBOARD);
            input.inject(copy, Input.WAIT_FOR_FINISH);
        }
    }

    private void paste(String text) throws Exception {
        Object previous = clipboard.raw();
        clipboard.set(text);
        // Czekanie na obsłużenie zdarzenia gwarantuje, że pole odczytało schowek przed przywróceniem.
        boolean delivered = press(KeyEvent.KEYCODE_PASTE);
        clipboard.restore(previous);
        if (!delivered) {
            throw new IllegalStateException("Pole tekstowe nie przyjęło wklejenia");
        }
    }

    private boolean press(int code) {
        long now = SystemClock.uptimeMillis();
        boolean delivered = input.inject(key(code, now, KeyEvent.ACTION_DOWN), Input.WAIT_FOR_FINISH);
        input.inject(key(code, now, KeyEvent.ACTION_UP), Input.WAIT_FOR_FINISH);
        return delivered;
    }

    private static KeyEvent key(int code, long downTime, int action) {
        return new KeyEvent(downTime, SystemClock.uptimeMillis(), action, code, 0, 0,
                KeyCharacterMap.VIRTUAL_KEYBOARD, 0, KeyEvent.FLAG_FROM_SYSTEM, InputDevice.SOURCE_KEYBOARD);
    }
}
