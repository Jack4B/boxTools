package io.github.jack4b.leelboxpilot.helper;

import android.os.SystemClock;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.MotionEvent;

import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/** Wstrzykuje klawisze i dotyk przez InputManager. */
final class Input {
    static final int ASYNC = 0;
    static final int WAIT_FOR_FINISH = 2;

    private static final int DOWN = 0;
    private static final int UP = 1;
    private static final int CLICK = 2;
    private static final long REPEAT_DELAY_MS = 450;
    private static final long REPEAT_INTERVAL_MS = 60;

    private final Object manager;
    private final Method inject;
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor();
    private final Map<Integer, Held> held = new HashMap<>();
    private long touchDownTime;

    private static final class Held {
        final long downTime;
        final int meta;
        ScheduledFuture<?> repeater;
        int count;

        Held(long downTime, int meta) {
            this.downTime = downTime;
            this.meta = meta;
        }
    }

    Input() {
        try {
            Class<?> type;
            try {
                type = Class.forName("android.hardware.input.InputManagerGlobal");
            } catch (ClassNotFoundException e) {
                type = Class.forName("android.hardware.input.InputManager");
            }
            manager = type.getMethod("getInstance").invoke(null);
            inject = type.getMethod("injectInputEvent", InputEvent.class, int.class);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Brak dostępu do wejścia systemu", e);
        }
    }

    boolean inject(InputEvent event, int mode) {
        try {
            return (Boolean) inject.invoke(manager, event, mode);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e.getCause() != null ? e.getCause() : e);
        }
    }

    synchronized void key(int action, int code, int meta) {
        switch (action) {
            case DOWN:
                if (!held.containsKey(code)) {
                    Held key = new Held(SystemClock.uptimeMillis(), meta);
                    held.put(code, key);
                    send(KeyEvent.ACTION_DOWN, code, key, 0);
                    key.repeater = timer.scheduleWithFixedDelay(
                            () -> repeat(code, key), REPEAT_DELAY_MS, REPEAT_INTERVAL_MS, TimeUnit.MILLISECONDS);
                }
                break;
            case UP:
                release(code, held.remove(code));
                break;
            case CLICK:
                Held click = new Held(SystemClock.uptimeMillis(), meta);
                send(KeyEvent.ACTION_DOWN, code, click, 0);
                send(KeyEvent.ACTION_UP, code, click, 0);
                break;
            default:
                throw new IllegalArgumentException("Nieznana akcja klawisza");
        }
    }

    private synchronized void repeat(int code, Held key) {
        if (held.get(code) == key) {
            key.count++;
            send(KeyEvent.ACTION_DOWN, code, key, key.count == 1 ? KeyEvent.FLAG_LONG_PRESS : 0);
        }
    }

    private void release(int code, Held key) {
        if (key != null) {
            key.repeater.cancel(false);
            key.count = 0;
            send(KeyEvent.ACTION_UP, code, key, 0);
        }
    }

    /** Bez tego zerwane połączenie zostawiłoby na TV wciśnięty klawisz. */
    synchronized void releaseAll() {
        for (Map.Entry<Integer, Held> entry : held.entrySet()) {
            release(entry.getKey(), entry.getValue());
        }
        held.clear();
        timer.shutdownNow();
    }

    private void send(int action, int code, Held key, int flags) {
        inject(new KeyEvent(key.downTime, SystemClock.uptimeMillis(), action, code, key.count, key.meta,
                KeyCharacterMap.VIRTUAL_KEYBOARD, 0, flags | KeyEvent.FLAG_FROM_SYSTEM,
                InputDevice.SOURCE_KEYBOARD | InputDevice.SOURCE_DPAD), ASYNC);
    }

    /** Współrzędne w pikselach ekranu TV. */
    void touch(int action, float x, float y) {
        long now = SystemClock.uptimeMillis();
        if (action == MotionEvent.ACTION_DOWN) {
            touchDownTime = now;
        }
        MotionEvent event = MotionEvent.obtain(touchDownTime, now, action, x, y,
                action == MotionEvent.ACTION_UP ? 0f : 1f, 1f, 0, 1f, 1f, 0, 0);
        event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        inject(event, ASYNC);
        event.recycle();
    }
}
