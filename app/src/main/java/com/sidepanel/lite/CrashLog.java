package com.sidepanel.lite;

import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.os.Build;
import android.util.Log;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.Date;
import java.util.List;

/** Records why the app last stopped, so it can be read on the phone without a computer. */
final class CrashLog {
    private static final String FILE = "last_crash.txt";
    private static boolean installed = false;

    static synchronized void install(Context context) {
        if (installed) return;
        installed = true;
        final Context app = context.getApplicationContext();
        final Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            @Override
            public void uncaughtException(Thread t, Throwable e) {
                try (FileOutputStream out = app.openFileOutput(FILE, Context.MODE_PRIVATE)) {
                    out.write((new Date() + "\n" + Log.getStackTraceString(e)).getBytes("UTF-8"));
                } catch (Throwable ignored) {
                }
                if (previous != null) previous.uncaughtException(t, e);
            }
        });
    }

    static String report(Context c) {
        StringBuilder sb = new StringBuilder();
        sb.append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
                .append(", Android ").append(Build.VERSION.RELEASE).append('\n');
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
                List<ApplicationExitInfo> exits = am.getHistoricalProcessExitReasons(c.getPackageName(), 0, 5);
                for (ApplicationExitInfo x : exits) {
                    sb.append('\n').append(new Date(x.getTimestamp()))
                            .append("\n").append(x.getProcessName())
                            .append(" reason=").append(x.getReason())
                            .append(" ").append(x.getDescription()).append('\n');
                }
            } catch (Throwable ignored) {
            }
        }
        File f = new File(c.getFilesDir(), FILE);
        if (f.exists()) {
            try (FileInputStream in = new FileInputStream(f)) {
                byte[] buf = new byte[4000];
                int n = in.read(buf);
                if (n > 0) sb.append("\nLast crash:\n").append(new String(buf, 0, n, "UTF-8"));
            } catch (Throwable ignored) {
            }
        }
        return sb.toString();
    }
}
