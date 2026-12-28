package io.github.jack4b.leelboxpilot.helper;

import android.content.ClipData;
import android.os.IBinder;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

/** Schowek systemu. Lista parametrów usługi zmieniała się między wersjami, stąd dopasowanie po typach. */
final class Clipboard {
    private static final String PACKAGE = "com.android.shell";
    private Object service;

    private Object service() throws ReflectiveOperationException {
        if (service == null) {
            Object binder = Class.forName("android.os.ServiceManager")
                    .getMethod("getService", String.class).invoke(null, "clipboard");
            service = Class.forName("android.content.IClipboard$Stub")
                    .getMethod("asInterface", IBinder.class).invoke(null, binder);
        }
        return service;
    }

    ClipData raw() throws ReflectiveOperationException {
        return (ClipData) call("getPrimaryClip", null);
    }

    String get() throws ReflectiveOperationException {
        ClipData clip = raw();
        if (clip == null || clip.getItemCount() == 0) {
            return "";
        }
        CharSequence text = clip.getItemAt(0).getText();
        return text == null ? "" : text.toString();
    }

    void set(String text) throws ReflectiveOperationException {
        call("setPrimaryClip", ClipData.newPlainText("", text));
    }

    void restore(Object previous) throws ReflectiveOperationException {
        if (previous != null) {
            call("setPrimaryClip", (ClipData) previous);
        } else {
            call("clearPrimaryClip", null);
        }
    }

    private Object call(String name, ClipData clip) throws ReflectiveOperationException {
        Object target = service();
        for (Method method : target.getClass().getMethods()) {
            if (!method.getName().equals(name)) {
                continue;
            }
            Class<?>[] types = method.getParameterTypes();
            Object[] arguments = new Object[types.length];
            boolean packageSet = false;
            for (int i = 0; i < types.length; i++) {
                if (types[i] == ClipData.class) {
                    arguments[i] = clip;
                } else if (types[i] == String.class) {
                    // Pierwszy tekst to pakiet, następny to opcjonalny znacznik atrybucji.
                    arguments[i] = packageSet ? null : PACKAGE;
                    packageSet = true;
                } else if (types[i] == int.class) {
                    arguments[i] = 0;
                }
            }
            try {
                return method.invoke(target, arguments);
            } catch (InvocationTargetException e) {
                throw new IllegalStateException(e.getCause());
            }
        }
        throw new NoSuchMethodException(name);
    }
}
