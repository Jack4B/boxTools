package com.example.probe;

import android.app.Activity;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Log;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.widget.EditText;

public class Main extends Activity {
    private static final String TAG = "Probe";

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        EditText field = new EditText(this);
        field.setShowSoftInputOnFocus(false);
        setContentView(field);
        field.requestFocus();
        field.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable s) { Log.i(TAG, "TEXT[" + s + "]"); }
        });
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if (e.getKeyCode() == KeyEvent.KEYCODE_DPAD_CENTER || e.getKeyCode() == KeyEvent.KEYCODE_DPAD_DOWN) {
            Log.i(TAG, "KEY " + e.getKeyCode() + " a" + e.getAction() + " r" + e.getRepeatCount() + " long" + e.isLongPress());
        }
        return super.dispatchKeyEvent(e);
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
