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
    private static final long MIN_SETTLE_MS = 150;
    private static final long MAX_SETTLE_MS = 400;

    private final Input input;
    private final Clipboard clipboard;
    private final KeyCharacterMap keys = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD);

    private boolean lastWasPaste;
    private long lastEnd;
    /** Czas obsługi klawisza, który maleje stopniowo: jedno szybkie zdarzenie nie znaczy, że TV przestał zwalniać. */
    private long recentDuration;

    TextTyper(Input input, Clipboard clipboard) {
        this.input = input;
        this.clipboard = clipboard;
    }

    /** Kasuje {@code deletions} znaków przed kursorem i wpisuje {@code text}. */
    void type(int deletions, String text) throws Exception {
        if (deletions > 0) {
            settle(false);
        }
        for (int i = 0; i < Math.min(deletions, MAX_DELETIONS); i++) {
            press(KeyEvent.KEYCODE_DEL);
        }
        if (text.isEmpty()) {
            return;
        }
        KeyEvent[] events = text.length() <= PASTE_THRESHOLD ? keys.getEvents(text.toCharArray()) : null;
        settle(events == null);
        if (events == null) {
            paste(text);
            return;
        }
        for (KeyEvent event : events) {
            KeyEvent copy = KeyEvent.changeTimeRepeat(event, SystemClock.uptimeMillis(), 0);
            copy.setSource(InputDevice.SOURCE_KEYBOARD);
            deliver(copy);
        }
    }

    /**
     * Klawiatura ekranowa przejmuje klawisze liter i wpisuje je dopiero po chwili, już po zakończeniu zdarzenia,
     * a wklejenie trafia do pola od razu. Bez przerwy przy zmianie sposobu wpisywania „ż” wyprzedza „a”,
     * a klawiatura gubi pozycję kursora. Na wolniejszej przystawce przerwa jest dłuższa.
     */
    private void settle(boolean paste) throws InterruptedException {
        if (paste != lastWasPaste) {
            long pause = Math.max(MIN_SETTLE_MS, Math.min(MAX_SETTLE_MS, recentDuration * 8));
            long left = lastEnd + pause - SystemClock.uptimeMillis();
            if (left > 0) {
                Thread.sleep(left);
            }
            lastWasPaste = paste;
        }
    }

    private boolean deliver(KeyEvent event) {
        long start = SystemClock.uptimeMillis();
        boolean delivered = input.inject(event, Input.WAIT_FOR_FINISH);
        lastEnd = SystemClock.uptimeMillis();
        recentDuration = Math.max(lastEnd - start, recentDuration * 3 / 4);
        return delivered;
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
        boolean delivered = deliver(key(code, now, KeyEvent.ACTION_DOWN));
        deliver(key(code, now, KeyEvent.ACTION_UP));
        return delivered;
    }

    private static KeyEvent key(int code, long downTime, int action) {
        return new KeyEvent(downTime, SystemClock.uptimeMillis(), action, code, 0, 0,
                KeyCharacterMap.VIRTUAL_KEYBOARD, 0, KeyEvent.FLAG_FROM_SYSTEM, InputDevice.SOURCE_KEYBOARD);
    }
}
