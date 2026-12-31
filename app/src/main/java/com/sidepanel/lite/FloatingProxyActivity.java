package com.sidepanel.lite;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

public final class FloatingProxyActivity extends Activity {
    public static final String EXTRA_PKG = "pkg";
    public static final String EXTRA_WAS_FOREGROUND = "was_fg";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        overridePendingTransition(0, 0);

        final String pkg = getIntent() != null ? getIntent().getStringExtra(EXTRA_PKG) : null;
        final boolean wasFg = getIntent() != null && getIntent().getBooleanExtra(EXTRA_WAS_FOREGROUND, false);

        if (pkg != null && !pkg.isEmpty()) {
            MiuiFreeformLauncher.launchFloatingFromActivity(this, pkg, wasFg);
        }

        new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
            @Override
            public void run() {
                finish();
                overridePendingTransition(0, 0);
            }
        }, 50);
    }
}
