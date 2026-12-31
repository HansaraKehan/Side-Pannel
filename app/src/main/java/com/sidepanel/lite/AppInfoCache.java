package com.sidepanel.lite;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class AppInfoCache {

    public static final class AppEntry {
        public final String packageName;
        public final String label;
        public AppEntry(String packageName, String label) {
            this.packageName = packageName;
            this.label = label;
        }
    }

    private static final Map<String, Bitmap> ICON_CACHE = new HashMap<>();
    private static final Map<String, String> LABEL_CACHE = new HashMap<>();

    public static synchronized void clearCache() {
        ICON_CACHE.clear();
        LABEL_CACHE.clear();
    }

    public static synchronized Bitmap getIcon(Context ctx, String pkg, int sizePx) {
        String key = pkg + "_" + sizePx;
        Bitmap cached = ICON_CACHE.get(key);
        if (cached != null && !cached.isRecycled()) return cached;

        try {
            Drawable d = ctx.getPackageManager().getApplicationIcon(pkg);
            Bitmap bmp = drawableToBitmap(d, sizePx);
            if (ICON_CACHE.size() > 140) {
                ICON_CACHE.clear();
            }
            ICON_CACHE.put(key, bmp);
            return bmp;
        } catch (Throwable t) {
            return null;
        }
    }

    public static synchronized String getLabel(Context ctx, String pkg) {
        String cached = LABEL_CACHE.get(pkg);
        if (cached != null) return cached;
        try {
            PackageManager pm = ctx.getPackageManager();
            CharSequence cs = pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0));
            String label = cs != null ? cs.toString() : pkg;
            LABEL_CACHE.put(pkg, label);
            return label;
        } catch (Throwable t) {
            return pkg;
        }
    }

    public static List<AppEntry> loadLaunchableApps(Context ctx) {
        List<AppEntry> result = new ArrayList<>();
        try {
            PackageManager pm = ctx.getPackageManager();
            Intent main = new Intent(Intent.ACTION_MAIN, null);
            main.addCategory(Intent.CATEGORY_LAUNCHER);
            List<ResolveInfo> infos = pm.queryIntentActivities(main, 0);
            Map<String, AppEntry> seen = new HashMap<>();
            String selfPkg = ctx.getPackageName();

            for (ResolveInfo ri : infos) {
                if (ri.activityInfo == null) continue;
                String pkg = ri.activityInfo.packageName;
                if (pkg == null || pkg.equals(selfPkg) || seen.containsKey(pkg)) continue;
                CharSequence cs = ri.loadLabel(pm);
                String label = cs != null ? cs.toString() : pkg;
                synchronized (AppInfoCache.class) {
                    LABEL_CACHE.put(pkg, label);
                }
                seen.put(pkg, new AppEntry(pkg, label));
            }

            result.addAll(seen.values());
            Collections.sort(result, new Comparator<AppEntry>() {
                @Override
                public int compare(AppEntry a, AppEntry b) {
                    return a.label.compareToIgnoreCase(b.label);
                }
            });
        } catch (Throwable ignored) {
        }
        return result;
    }

    public static boolean isLaunchable(Context ctx, String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        try {
            return ctx.getPackageManager().getLaunchIntentForPackage(pkg) != null;
        } catch (Throwable t) {
            return false;
        }
    }

    private static Bitmap drawableToBitmap(Drawable d, int sizePx) {
        int s = Math.max(24, sizePx);
        if (d instanceof BitmapDrawable) {
            Bitmap b = ((BitmapDrawable) d).getBitmap();
            if (b != null && !b.isRecycled()) {
                if (b.getWidth() == s && b.getHeight() == s) return b;
                return Bitmap.createScaledBitmap(b, s, s, true);
            }
        }
        Bitmap out = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(out);
        d.setBounds(0, 0, s, s);
        d.draw(canvas);
        return out;
    }
}
