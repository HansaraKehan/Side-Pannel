package com.sidepanel.lite;

import android.app.ActivityOptions;
import android.content.Context;
import android.content.Intent;
import android.graphics.Rect;
import android.os.Bundle;
import android.util.DisplayMetrics;
import java.lang.reflect.Method;

/**
 * Launches apps either normally or as native MIUI 12.5 Enhanced (Android 11) floating windows.
 *
 * On MIUI 12.5 / HyperOS, calling startActivity from an AccessibilityService directly gets
 * downgraded to fullscreen. Launching via a transparent Activity context (FloatingProxyActivity)
 * and calling android.util.MiuiMultiWindowUtils.getActivityOptions(...) opens MIUI's native
 * scaled floating window without Root or Shizuku.
 */
public final class MiuiFreeformLauncher {

    private static final String CLASS_MIUI_UTILS = "android.util.MiuiMultiWindowUtils";
    private static final String CLASS_MIUI_FREEFORM_MGR = "miui.app.MiuiFreeFormManager";
    private static final int WINDOWING_MODE_FREEFORM = 5;

    public static void launchNormal(Context ctx, String packageName) {
        try {
            Intent launch = ctx.getPackageManager().getLaunchIntentForPackage(packageName);
            if (launch == null) return;
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            ctx.startActivity(launch);
        } catch (Throwable ignored) {
        }
    }

    public static void launchFloatingViaProxy(Context ctx, String packageName, boolean wasForeground) {
        try {
            Intent proxy = new Intent(ctx, FloatingProxyActivity.class);
            proxy.putExtra(FloatingProxyActivity.EXTRA_PKG, packageName);
            proxy.putExtra(FloatingProxyActivity.EXTRA_WAS_FOREGROUND, wasForeground);
            proxy.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
            ctx.startActivity(proxy);
        } catch (Throwable t) {
            launchNormal(ctx, packageName);
        }
    }

    /**
     * Must be called from an Activity context (FloatingProxyActivity).
     */
    public static boolean launchFloatingFromActivity(Context activityCtx, String packageName, boolean wasForeground) {
        Intent target = activityCtx.getPackageManager().getLaunchIntentForPackage(packageName);
        if (target == null) return false;

        if (wasForeground) {
            target.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        } else {
            target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        }

        // 1. Try native MIUI 12.5 / HyperOS ActivityOptions (scaled floating window)
        Bundle miuiOpts = buildMiuiFreeformBundle(activityCtx, packageName);
        if (miuiOpts != null && !miuiOpts.isEmpty()) {
            try {
                activityCtx.startActivity(target, miuiOpts);
                return true;
            } catch (Throwable ignored) {
            }
        }

        // 2. Fallback: AOSP Android 11 Freeform Windowing Mode (requires "Enable freeform windows" in Developer Options)
        try {
            Bundle aospOpts = buildAospFreeformBundle(activityCtx);
            target.addFlags(Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT | Intent.FLAG_ACTIVITY_MULTIPLE_TASK);
            activityCtx.startActivity(target, aospOpts);
            return true;
        } catch (Throwable ignored) {
        }

        // 3. Last resort: open normally
        launchNormal(activityCtx, packageName);
        return false;
    }

    public static boolean isMiuiFreeformApiAvailable() {
        return hasClass(CLASS_MIUI_UTILS) || hasClass(CLASS_MIUI_FREEFORM_MGR);
    }

    private static boolean hasClass(String name) {
        try {
            Class.forName(name);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private static Bundle buildMiuiFreeformBundle(Context ctx, String pkg) {
        // Probe order covers MIUI 12.5 Enhanced (Android 11) through HyperOS
        String[] classes = new String[] { CLASS_MIUI_UTILS, CLASS_MIUI_FREEFORM_MGR };
        for (String clsName : classes) {
            Bundle b = invoke4Arg(clsName, ctx, pkg);
            if (b != null && !b.isEmpty()) return b;

            b = invoke3Arg(clsName, ctx, pkg);
            if (b != null && !b.isEmpty()) return b;

            b = invoke2Arg(clsName, ctx, pkg);
            if (b != null && !b.isEmpty()) return b;
        }
        return null;
    }

    private static Bundle invoke4Arg(String clsName, Context ctx, String pkg) {
        try {
            Class<?> cls = Class.forName(clsName);
            for (Method m : cls.getDeclaredMethods()) {
                if (!"getActivityOptions".equals(m.getName())) continue;
                Class<?>[] p = m.getParameterTypes();
                if (p.length == 4
                        && p[0].isAssignableFrom(Context.class)
                        && p[1] == String.class
                        && p[2] == boolean.class
                        && p[3] == boolean.class) {
                    m.setAccessible(true);
                    Object res = m.invoke(null, ctx, pkg, Boolean.TRUE, Boolean.FALSE);
                    Bundle b = extractBundle(res);
                    if (b != null && !b.isEmpty()) return b;
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static Bundle invoke3Arg(String clsName, Context ctx, String pkg) {
        try {
            Class<?> cls = Class.forName(clsName);
            for (Method m : cls.getDeclaredMethods()) {
                if (!"getActivityOptions".equals(m.getName())) continue;
                Class<?>[] p = m.getParameterTypes();
                if (p.length == 3
                        && p[0].isAssignableFrom(Context.class)
                        && p[1] == String.class
                        && p[2] == boolean.class) {
                    m.setAccessible(true);
                    Object res = m.invoke(null, ctx, pkg, Boolean.TRUE);
                    Bundle b = extractBundle(res);
                    if (b != null && !b.isEmpty()) return b;
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static Bundle invoke2Arg(String clsName, Context ctx, String pkg) {
        try {
            Class<?> cls = Class.forName(clsName);
            for (Method m : cls.getDeclaredMethods()) {
                if (!"getActivityOptions".equals(m.getName())) continue;
                Class<?>[] p = m.getParameterTypes();
                if (p.length == 2
                        && p[0].isAssignableFrom(Context.class)
                        && p[1] == String.class) {
                    m.setAccessible(true);
                    Object res = m.invoke(null, ctx, pkg);
                    Bundle b = extractBundle(res);
                    if (b != null && !b.isEmpty()) return b;
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static Bundle extractBundle(Object res) {
        if (res instanceof ActivityOptions) {
            return ((ActivityOptions) res).toBundle();
        }
        if (res instanceof Bundle) {
            return (Bundle) res;
        }
        return null;
    }

    private static Bundle buildAospFreeformBundle(Context ctx) {
        DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
        int w = (int) (dm.widthPixels * 0.78f);
        int h = (int) (dm.heightPixels * 0.56f);
        int left = (dm.widthPixels - w) / 2;
        int top = (dm.heightPixels - h) / 2;
        Rect bounds = new Rect(left, top, left + w, top + h);

        ActivityOptions opts = ActivityOptions.makeBasic();
        opts.setLaunchBounds(bounds);
        try {
            Method m = ActivityOptions.class.getMethod("setLaunchWindowingMode", int.class);
            m.invoke(opts, WINDOWING_MODE_FREEFORM);
        } catch (Throwable ignored) {
        }
        Bundle b = opts.toBundle();
        if (b == null) b = new Bundle();
        b.putInt("android.activity.windowingMode", WINDOWING_MODE_FREEFORM);
        return b;
    }
}
