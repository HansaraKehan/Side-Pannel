package com.sidepanel.lite;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class Prefs {
    public static final String ACTION_RELOAD = "com.sidepanel.lite.ACTION_RELOAD";
    private static final String PREFS_NAME = "sidepanel_lite_prefs";

    public static final int TRIGGER_SWIPE = 0;
    public static final int TRIGGER_TAP = 1;
    public static final int TRIGGER_BOTH = 2;

    public static final int EDGE_RIGHT = 0;
    public static final int EDGE_LEFT = 1;

    private static final String KEY_EDGE = "edge";
    private static final String KEY_TRIGGER = "trigger_mode";
    private static final String KEY_BAR_WIDTH_DP = "bar_width_dp";
    private static final String KEY_BAR_HEIGHT_DP = "bar_height_dp";
    private static final String KEY_BAR_POS_PCT = "bar_pos_pct";
    private static final String KEY_BAR_COLOR = "bar_color";

    private static final String KEY_PANEL_WIDTH_DP = "panel_width_dp";
    private static final String KEY_PANEL_MAX_HEIGHT_PCT = "panel_max_height_pct";
    private static final String KEY_PANEL_COLOR = "panel_color";
    private static final String KEY_ICON_SIZE_DP = "icon_size_dp";
    private static final String KEY_SHOW_LABELS = "show_labels";

    private static final String KEY_RECENT_ENABLED = "recent_enabled";
    private static final String KEY_RECENT_COUNT = "recent_count";
    private static final String KEY_RECENT_USE_FLOAT_RULE = "recent_use_float_rule";
    private static final String KEY_MORE_APPS_ENABLED = "more_apps_enabled";
    private static final String KEY_PINNED_APPS = "pinned_apps";
    private static final String KEY_HIDDEN_RECENT_APPS = "hidden_recent_apps";
    private static final String KEY_NO_PANEL_APPS = "no_panel_apps";
    private static final String KEY_ACCENT_COLOR = "accent_color";

    // The panel runs in its own process: re-read changes from disk, and write
    // with commit() so they are saved before the reload broadcast arrives.
    @SuppressWarnings("deprecation")
    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences(PREFS_NAME, Context.MODE_MULTI_PROCESS);
    }

    public static void notifyReload(Context c) {
        try {
            Intent i = new Intent(ACTION_RELOAD);
            i.setPackage(c.getPackageName());
            c.sendBroadcast(i);
        } catch (Throwable ignored) {
        }
    }

    private static int opaque(int color) {
        return 0xFF000000 | (color & 0x00FFFFFF);
    }

    public static int getEdge(Context c) { return sp(c).getInt(KEY_EDGE, EDGE_RIGHT); }
    public static void setEdge(Context c, int v) { sp(c).edit().putInt(KEY_EDGE, v).commit(); notifyReload(c); }

    public static int getTriggerMode(Context c) { return sp(c).getInt(KEY_TRIGGER, TRIGGER_BOTH); }
    public static void setTriggerMode(Context c, int v) { sp(c).edit().putInt(KEY_TRIGGER, v).commit(); notifyReload(c); }

    public static int getBarWidthDp(Context c) { return sp(c).getInt(KEY_BAR_WIDTH_DP, 8); }
    public static void setBarWidthDp(Context c, int v) { sp(c).edit().putInt(KEY_BAR_WIDTH_DP, clamp(v, 4, 28)).commit(); notifyReload(c); }

    public static int getBarHeightDp(Context c) { return sp(c).getInt(KEY_BAR_HEIGHT_DP, 110); }
    public static void setBarHeightDp(Context c, int v) { sp(c).edit().putInt(KEY_BAR_HEIGHT_DP, clamp(v, 40, 320)).commit(); notifyReload(c); }

    public static int getBarPosPct(Context c) { return sp(c).getInt(KEY_BAR_POS_PCT, 50); }
    public static void setBarPosPct(Context c, int v) { sp(c).edit().putInt(KEY_BAR_POS_PCT, clamp(v, 5, 95)).commit(); notifyReload(c); }

    public static int getBarColor(Context c) { return opaque(sp(c).getInt(KEY_BAR_COLOR, 0xFF0D9488)); }
    public static void setBarColor(Context c, int v) { sp(c).edit().putInt(KEY_BAR_COLOR, opaque(v)).commit(); notifyReload(c); }

    public static int getPanelWidthDp(Context c) { return sp(c).getInt(KEY_PANEL_WIDTH_DP, 156); }
    public static void setPanelWidthDp(Context c, int v) { sp(c).edit().putInt(KEY_PANEL_WIDTH_DP, clamp(v, 112, 260)).commit(); notifyReload(c); }

    public static int getPanelMaxHeightPct(Context c) { return sp(c).getInt(KEY_PANEL_MAX_HEIGHT_PCT, 68); }
    public static void setPanelMaxHeightPct(Context c, int v) { sp(c).edit().putInt(KEY_PANEL_MAX_HEIGHT_PCT, clamp(v, 30, 92)).commit(); notifyReload(c); }

    public static int getPanelColor(Context c) { return opaque(sp(c).getInt(KEY_PANEL_COLOR, 0xFF1C1C1C)); }
    public static void setPanelColor(Context c, int v) { sp(c).edit().putInt(KEY_PANEL_COLOR, opaque(v)).commit(); notifyReload(c); }

    public static int getIconSizeDp(Context c) { return sp(c).getInt(KEY_ICON_SIZE_DP, 44); }
    public static void setIconSizeDp(Context c, int v) { sp(c).edit().putInt(KEY_ICON_SIZE_DP, clamp(v, 28, 68)).commit(); notifyReload(c); }

    public static boolean isShowLabels(Context c) { return sp(c).getBoolean(KEY_SHOW_LABELS, false); }
    public static void setShowLabels(Context c, boolean v) { sp(c).edit().putBoolean(KEY_SHOW_LABELS, v).commit(); notifyReload(c); }

    public static boolean isRecentEnabled(Context c) { return sp(c).getBoolean(KEY_RECENT_ENABLED, true); }
    public static void setRecentEnabled(Context c, boolean v) { sp(c).edit().putBoolean(KEY_RECENT_ENABLED, v).commit(); notifyReload(c); }

    public static int getRecentCount(Context c) { return sp(c).getInt(KEY_RECENT_COUNT, 4); }
    public static void setRecentCount(Context c, int v) { sp(c).edit().putInt(KEY_RECENT_COUNT, clamp(v, 2, 10)).commit(); notifyReload(c); }

    public static boolean isRecentUseFloatRule(Context c) { return sp(c).getBoolean(KEY_RECENT_USE_FLOAT_RULE, true); }
    public static void setRecentUseFloatRule(Context c, boolean v) { sp(c).edit().putBoolean(KEY_RECENT_USE_FLOAT_RULE, v).commit(); notifyReload(c); }

    public static boolean isMoreAppsEnabled(Context c) { return sp(c).getBoolean(KEY_MORE_APPS_ENABLED, true); }
    public static void setMoreAppsEnabled(Context c, boolean v) { sp(c).edit().putBoolean(KEY_MORE_APPS_ENABLED, v).commit(); notifyReload(c); }

    public static int getAccentColor(Context c) { return opaque(sp(c).getInt(KEY_ACCENT_COLOR, 0xFF0D9488)); }
    public static void setAccentColor(Context c, int v) { sp(c).edit().putInt(KEY_ACCENT_COLOR, opaque(v)).commit(); notifyReload(c); }

    public static List<PinnedApp> getPinnedApps(Context c) {
        List<PinnedApp> list = new ArrayList<>();
        String raw = sp(c).getString(KEY_PINNED_APPS, "");
        if (raw == null || raw.isEmpty()) return list;
        String[] entries = raw.split("\\n");
        for (String line : entries) {
            if (line.isEmpty()) continue;
            int sep = line.lastIndexOf('|');
            if (sep > 0) {
                String pkg = line.substring(0, sep);
                boolean flt = "1".equals(line.substring(sep + 1));
                list.add(new PinnedApp(pkg, flt));
            } else {
                list.add(new PinnedApp(line, false));
            }
        }
        return list;
    }

    public static void savePinnedApps(Context c, List<PinnedApp> list) {
        savePinnedAppsQuiet(c, list);
        notifyReload(c);
    }

    public static void savePinnedAppsQuiet(Context c, List<PinnedApp> list) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size(); i++) {
            PinnedApp a = list.get(i);
            if (i > 0) sb.append('\n');
            sb.append(a.packageName).append('|').append(a.openFloating ? '1' : '0');
        }
        sp(c).edit().putString(KEY_PINNED_APPS, sb.toString()).commit();
    }

    public static boolean isPackageSetFloating(Context c, String pkg) {
        for (PinnedApp a : getPinnedApps(c)) {
            if (a.packageName.equals(pkg)) return a.openFloating;
        }
        return false;
    }

    public static Set<String> getHiddenRecentApps(Context c) {
        Set<String> set = new HashSet<>();
        String raw = sp(c).getString(KEY_HIDDEN_RECENT_APPS, "");
        if (raw == null || raw.isEmpty()) return set;
        for (String line : raw.split("\\n")) {
            if (!line.isEmpty()) set.add(line);
        }
        return set;
    }

    public static void saveHiddenRecentApps(Context c, Set<String> set) {
        StringBuilder sb = new StringBuilder();
        boolean first = true;
        for (String pkg : set) {
            if (!first) sb.append('\n');
            sb.append(pkg);
            first = false;
        }
        sp(c).edit().putString(KEY_HIDDEN_RECENT_APPS, sb.toString()).commit();
        notifyReload(c);
    }

    /** Apps in which the side bar is not shown. */
    public static Set<String> getNoPanelApps(Context c) {
        Set<String> set = new HashSet<>();
        for (String line : sp(c).getString(KEY_NO_PANEL_APPS, "").split("\\n")) {
            if (!line.isEmpty()) set.add(line);
        }
        return set;
    }

    public static void saveNoPanelApps(Context c, Set<String> set) {
        sp(c).edit().putString(KEY_NO_PANEL_APPS, android.text.TextUtils.join("\n", set)).commit();
        notifyReload(c);
    }

    private static int clamp(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }
}
