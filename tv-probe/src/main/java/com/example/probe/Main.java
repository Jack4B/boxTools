package com.example.probe;

import android.app.Activity;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Log;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputConnectionWrapper;
import android.widget.Button;
import android.widget.EditText;

public class Main extends Activity {
    private static final String TAG = "Probe";
    private MediaSession media;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (getIntent().getBooleanExtra("media", false)) {
            play();
        }
        if (getIntent().getBooleanExtra("button", false)) {
            showButton();
            return;
        }
        EditText field = new EditText(this) {
            // Tu widać klawisz, zanim dostanie go klawiatura ekranowa.
            @Override public boolean onKeyPreIme(int code, KeyEvent e) {
                log("PRE", e);
                Log.i(TAG, "RAW " + SystemClock.uptimeMillis() + " k" + code + " a" + e.getAction());
                return super.onKeyPreIme(code, e);
            }

            @Override protected void onSelectionChanged(int start, int end) {
                super.onSelectionChanged(start, end);
                Log.i(TAG, "SEL " + SystemClock.uptimeMillis() + " " + start + "-" + end);
            }

            // Zapisuje, czy treść i kursor zmienia klawiatura ekranowa.
            @Override public InputConnection onCreateInputConnection(EditorInfo info) {
                Log.i(TAG, "IC " + SystemClock.uptimeMillis());
                InputConnection target = super.onCreateInputConnection(info);
                return target == null ? null : new InputConnectionWrapper(target, false) {
                    @Override public boolean commitText(CharSequence text, int cursor) {
                        Log.i(TAG, "IME " + SystemClock.uptimeMillis() + " commit[" + text + "] " + cursor);
                        return super.commitText(text, cursor);
                    }

                    @Override public boolean setSelection(int start, int end) {
                        Log.i(TAG, "IME " + SystemClock.uptimeMillis() + " selection " + start + "-" + end);
                        return super.setSelection(start, end);
                    }

                    @Override public boolean setComposingRegion(int start, int end) {
                        Log.i(TAG, "IME " + SystemClock.uptimeMillis() + " region " + start + "-" + end);
                        return super.setComposingRegion(start, end);
                    }

                    @Override public boolean setComposingText(CharSequence text, int cursor) {
                        Log.i(TAG, "IME " + SystemClock.uptimeMillis() + " composing[" + text + "] " + cursor);
                        return super.setComposingText(text, cursor);
                    }

                    @Override public boolean finishComposingText() {
                        Log.i(TAG, "IME " + SystemClock.uptimeMillis() + " finish");
                        return super.finishComposingText();
                    }

                    @Override public boolean sendKeyEvent(KeyEvent event) {
                        Log.i(TAG, "IME " + SystemClock.uptimeMillis() + " key " + event.getKeyCode() + " a" + event.getAction());
                        return super.sendKeyEvent(event);
                    }
                };
            }
        };
        field.setShowSoftInputOnFocus(false);
        setContentView(field);
        field.requestFocus();
        field.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable s) { Log.i(TAG, "TEXT[" + s + "]"); }
        });
    }

    /** Odtwarzacz w dziesiątej minucie godzinnego programu, który ostatni raz podał pozycję pięć sekund temu. */
    private void play() {
        media = new MediaSession(this, TAG);
        media.setMetadata(new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, "Kanał 1")
                .putString(MediaMetadata.METADATA_KEY_ARTIST, "Wiadomości, wydanie główne")
                .putLong(MediaMetadata.METADATA_KEY_DURATION, 3_600_000)
                .build());
        media.setPlaybackState(new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY_PAUSE)
                .setState(PlaybackState.STATE_PLAYING, 600_000, 1f, SystemClock.elapsedRealtime() - 5_000)
                .build());
        media.setActive(true);
    }

    @Override
    protected void onDestroy() {
        if (media != null) {
            media.release();
        }
        super.onDestroy();
    }

    private void showButton() {
        Button button = new Button(this) {
            @Override public boolean onKeyPreIme(int code, KeyEvent e) {
                log("PRE", e);
                return super.onKeyPreIme(code, e);
            }
        };
        button.setText("Probe");
        button.setFocusable(true);
        setContentView(button);
        button.requestFocus();
        button.setOnClickListener(v -> Log.i(TAG, "CLICK"));
        button.setOnLongClickListener(v -> {
            Log.i(TAG, "LONGCLICK");
            return true;
        });
    }

    @Override
    public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        Log.i(TAG, "FOCUS " + focused);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        log("KEY", e);
        return super.dispatchKeyEvent(e);
    }

    private static void log(String kind, KeyEvent e) {
        Log.i(TAG, kind + " " + e.getKeyCode() + " a" + e.getAction() + " r" + e.getRepeatCount() + " long" + e.isLongPress());
    }

    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent e) {
        log("MOTION", e);
        return super.dispatchGenericMotionEvent(e);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent e) {
        log("TOUCH", e);
        return super.dispatchTouchEvent(e);
    }

    private static void log(String kind, MotionEvent e) {
        Log.i(TAG, kind + " " + e.getActionMasked() + " src" + Integer.toHexString(e.getSource()) + " x" + (int) e.getX() + " y" + (int) e.getY());
    }
}
