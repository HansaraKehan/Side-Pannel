package com.sidepanel.lite;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.util.LruCache;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodManager;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Lightweight, memory-bounded app list & icon cache.
 * - Keeps icon cache capped at ~1.5 MB via LruCache (auto-evicts oldest icons).
 * - Caches sorted launchable AppEntry list (tiny string list) so More Apps drawer opens instantly.
 * - Automatically detects installed keyboards (IMEs) and sharing/chooser menu apps (e.g. ThumbShare).
 */
public final class AppInfoCache {

    public static final class AppEntry {
        public final String packageName;
        public final String label;
        public AppEntry(String packageName, String label) {
            this.packageName = packageName;
            this.label = label;
        }
    }

    // Max 1.5 MB for all cached icons combined
    private static final int MAX_ICON_CACHE_KB = 1536;
    private static final LruCache<String, Bitmap> ICON_CACHE = new LruCache<String, Bitmap>(MAX_ICON_CACHE_KB) {
        @Override
        protected int sizeOf(String key, Bitmap value) {
            return Math.max(1, value.getByteCount() / 1024);
        }
    };

    private static final Map<String, String> LABEL_CACHE = new HashMap<>();
    private static List<AppEntry> CACHED_APP_LIST = null;
    private static Set<String> AUTO_EXCLUDED_RECENTS = null;

    public static synchronized void clearCache() {
        ICON_CACHE.evictAll();
        LABEL_CACHE.clear();
        CACHED_APP_LIST = null;
        AUTO_EXCLUDED_RECENTS = null;
    }

    public static synchronized void invalidateAppList() {
        CACHED_APP_LIST = null;
        AUTO_EXCLUDED_RECENTS = null;
    }

    public static synchronized Bitmap getCachedIconOnly(String pkg, int sizePx) {
        Bitmap b = ICON_CACHE.get(pkg + "_" + sizePx);
        return (b != null && !b.isRecycled()) ? b : null;
    }

    public static Bitmap getIcon(Context ctx, String pkg, int sizePx) {
        String key = pkg + "_" + sizePx;
        synchronized (AppInfoCache.class) {
            Bitmap cached = ICON_CACHE.get(key);
            if (cached != null && !cached.isRecycled()) return cached;
        }
        try {
            Drawable d = ctx.getPackageManager().getApplicationIcon(pkg);
            Bitmap bmp = drawableToBitmap(d, sizePx);
            synchronized (AppInfoCache.class) {
                ICON_CACHE.put(key, bmp);
            }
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

    public static synchronized List<AppEntry> getCachedLaunchableApps() {
        return CACHED_APP_LIST != null ? new ArrayList<>(CACHED_APP_LIST) : null;
    }

    public static List<AppEntry> loadLaunchableApps(Context ctx) {
        synchronized (AppInfoCache.class) {
            if (CACHED_APP_LIST != null) {
                return new ArrayList<>(CACHED_APP_LIST);
            }
        }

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

            synchronized (AppInfoCache.class) {
                CACHED_APP_LIST = new ArrayList<>(result);
            }
        } catch (Throwable ignored) {
        }
        return result;
    }

    /**
     * Returns packages that should never clutter Recent Apps:
     * - All installed keyboards (IMEs, including GStyle Board, Gboard, etc.)
     * - All sharing/chooser menu apps (including ThumbShare & system intent resolvers)
     */
    public static synchronized Set<String> getAutoExcludedRecentPackages(Context ctx) {
        if (AUTO_EXCLUDED_RECENTS != null) return AUTO_EXCLUDED_RECENTS;
        Set<String> excluded = new HashSet<>();
        excluded.add(ctx.getPackageName());
        excluded.add("com.android.systemui");
        excluded.add("com.android.intentresolver");
        excluded.add("android");
        excluded.add("com.gstyle.board");

        // 1. All installed IME / keyboard packages
        try {
            InputMethodManager imm = (InputMethodManager) ctx.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) {
                for (InputMethodInfo info : imm.getInputMethodList()) {
                    if (info != null && info.getPackageName() != null) {
                        excluded.add(info.getPackageName());
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            Intent imeIntent = new Intent("android.view.InputMethod");
            List<ResolveInfo> imes = ctx.getPackageManager().queryIntentServices(imeIntent, 0);
            for (ResolveInfo ri : imes) {
                if (ri.serviceInfo != null && ri.serviceInfo.packageName != null) {
                    excluded.add(ri.serviceInfo.packageName);
                }
            }
        } catch (Throwable ignored) {
        }

        // 2. All ACTION_CHOOSER / sharing menu handlers (e.g., ThumbShare, system share sheets)
        try {
            Intent chooser = new Intent(Intent.ACTION_CHOOSER);
            List<ResolveInfo> choosers = ctx.getPackageManager().queryIntentActivities(chooser, 0);
            for (ResolveInfo ri : choosers) {
                if (ri.activityInfo != null && ri.activityInfo.packageName != null) {
                    excluded.add(ri.activityInfo.packageName);
                }
            }
        } catch (Throwable ignored) {
        }

        AUTO_EXCLUDED_RECENTS = excluded;
        return excluded;
    }

    public static boolean isAutoExcludedRecent(Context ctx, String pkg) {
        if (pkg == null || pkg.isEmpty()) return true;
        if (getAutoExcludedRecentPackages(ctx).contains(pkg)) return true;
        String low = pkg.toLowerCase();
        return low.contains("thumbshare") || low.contains("inputmethod") || low.contains("keyboard");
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
