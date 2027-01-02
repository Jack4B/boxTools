package io.github.jack4b.leelboxpilot.helper;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;

import java.io.OutputStream;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Nazwy i ikony aplikacji, których powłoka Androida nie podaje. */
final class Apps {
    private static final int ICON_SIZE = 144;
    final Context context;
    private final PackageManager packages;

    Apps() throws ReflectiveOperationException {
        Class<?> type = Class.forName("android.app.ActivityThread");
        Object thread = type.getMethod("systemMain").invoke(null);
        context = (Context) type.getMethod("getSystemContext").invoke(thread);
        packages = context.getPackageManager();
    }

    /** Wiersze: pakiet, tabulator, znaczniki (T = ma ikonę na TV, P = zwykły launcher), tabulator, nazwa. */
    String list() {
        Set<String> tv = launchable(Intent.CATEGORY_LEANBACK_LAUNCHER);
        Set<String> phone = launchable(Intent.CATEGORY_LAUNCHER);
        StringBuilder result = new StringBuilder();
        for (ApplicationInfo app : packages.getInstalledApplications(PackageManager.MATCH_DISABLED_COMPONENTS)) {
            String label = String.valueOf(app.loadLabel(packages)).replaceAll("\\s+", " ").trim();
            result.append(app.packageName).append('\t')
                    .append(tv.contains(app.packageName) ? "T" : "").append(phone.contains(app.packageName) ? "P" : "")
                    .append('\t').append(label).append('\n');
        }
        return result.toString();
    }

    private Set<String> launchable(String category) {
        List<ResolveInfo> found = packages.queryIntentActivities(
                new Intent(Intent.ACTION_MAIN).addCategory(category), PackageManager.MATCH_DISABLED_COMPONENTS);
        Set<String> result = new HashSet<>();
        for (ResolveInfo info : found) {
            result.add(info.activityInfo.packageName);
        }
        return result;
    }

    void icon(String packageName, OutputStream png) throws PackageManager.NameNotFoundException {
        Drawable icon = packages.getApplicationIcon(packageName);
        Bitmap bitmap = Bitmap.createBitmap(ICON_SIZE, ICON_SIZE, Bitmap.Config.ARGB_8888);
        icon.setBounds(0, 0, ICON_SIZE, ICON_SIZE);
        icon.draw(new Canvas(bitmap));
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, png);
        bitmap.recycle();
    }
}
