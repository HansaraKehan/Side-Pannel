package com.sidepanel.lite;

import android.accessibilityservice.AccessibilityService;
import android.app.ActivityManager;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Ultra-lightweight AccessibilityService overlay with ZERO transparency effects.
 * - Uses TYPE_ACCESSIBILITY_OVERLAY: no "Displaying over other apps" notification.
 * - Uses PixelFormat.OPAQUE on handle, 2-column panel, and floating App Drawer.
 * - Excludes pinned apps, keyboards (IMEs), sharing menus (e.g. ThumbShare), and user-hidden apps from Recents.
 * - Panel: Tap opens according to app setting; Press & Hold (without moving) opens in MIUI floating window;
 *          Press, Hold & Move reorders pinned apps live.
 * - Fast cached App Drawer with ViewHolder recycling & bounded LruCache (~1.5 MB max).
 */
public final class SidePanelService extends AccessibilityService {

    private static volatile boolean sRunning = false;

    /** Called from the settings screen, which runs in a different process from this service. */
    public static boolean isRunning(Context c) {
        ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
        List<ActivityManager.RunningAppProcessInfo> procs = am.getRunningAppProcesses();
        String enabled = Settings.Secure.getString(c.getContentResolver(),
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (procs == null || enabled == null) return false;
        ComponentName me = new ComponentName(c, SidePanelService.class);
        boolean isEnabled = false;
        for (String entry : enabled.split(":")) {
            if (me.equals(ComponentName.unflattenFromString(entry))) isEnabled = true;
        }
        if (!isEnabled) return false;
        for (ActivityManager.RunningAppProcessInfo p : procs) {
            if ((c.getPackageName() + ":panel").equals(p.processName)) return true;
        }
        return false;
    }

    private WindowManager wm;
    private Handler mainHandler;
    private ExecutorService iconExecutor;
    private View handleView;
    private View panelRoot;
    private View drawerRoot;
    private boolean panelOpen = false;
    private boolean drawerOpen = false;
    private boolean receiverRegistered = false;
    private boolean pkgReceiverRegistered = false;

    private final LinkedList<String> recentPackages = new LinkedList<>();
    private String currentForegroundPkg = "";
    private String screenPkg = ""; // app on screen, used to decide whether to show the bar
    private String defaultLauncherPkg = "";

    private final BroadcastReceiver reloadReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent != null && Prefs.ACTION_RELOAD.equals(intent.getAction())) {
                if (!Prefs.isMoreAppsEnabled(context)) AppInfoCache.clearCache();
                rebuildHandle();
                if (panelOpen) closePanel();
                if (drawerOpen) closeAppDrawer();
            }
        }
    };

    private final BroadcastReceiver packageReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            AppInfoCache.invalidateAppList();
        }
    };

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        CrashLog.install(this);
        sRunning = true;
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        mainHandler = new Handler(Looper.getMainLooper());
        if (iconExecutor == null || iconExecutor.isShutdown()) {
            iconExecutor = Executors.newSingleThreadExecutor();
        }
        defaultLauncherPkg = resolveDefaultLauncher();

        if (!receiverRegistered) {
            try {
                IntentFilter filter = new IntentFilter(Prefs.ACTION_RELOAD);
                if (Build.VERSION.SDK_INT >= 33) {
                    registerReceiver(reloadReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
                } else {
                    registerReceiver(reloadReceiver, filter);
                }
                receiverRegistered = true;
            } catch (Throwable ignored) {
            }
        }

        if (!pkgReceiverRegistered) {
            try {
                IntentFilter pf = new IntentFilter();
                pf.addAction(Intent.ACTION_PACKAGE_ADDED);
                pf.addAction(Intent.ACTION_PACKAGE_REMOVED);
                pf.addAction(Intent.ACTION_PACKAGE_REPLACED);
                pf.addDataScheme("package");
                if (Build.VERSION.SDK_INT >= 33) {
                    registerReceiver(packageReceiver, pf, Context.RECEIVER_EXPORTED);
                } else {
                    registerReceiver(packageReceiver, pf);
                }
                pkgReceiverRegistered = true;
            } catch (Throwable ignored) {
            }
        }

        rebuildHandle();

        // Warm only the lightweight string app list if More Apps drawer is enabled (no bitmaps loaded)
        if (Prefs.isMoreAppsEnabled(this)) {
            iconExecutor.execute(new Runnable() {
                @Override
                public void run() {
                    AppInfoCache.loadLaunchableApps(SidePanelService.this);
                }
            });
        }
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        try {
            if (event == null || event.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return;
            CharSequence pkgCs = event.getPackageName();
            if (pkgCs == null) return;
            String pkg = pkgCs.toString();
            if (pkg.isEmpty() || "com.android.systemui".equals(pkg)) return;

            // Our own overlay windows also send events; only our activities count.
            boolean own = pkg.equals(getPackageName());
            if (own && !String.valueOf(event.getClassName()).startsWith(getPackageName())) return;
            updateBarForApp(pkg, own);
            if (own) return;

            currentForegroundPkg = pkg;

            if (pkg.equals(defaultLauncherPkg)) return;
            if (AppInfoCache.isAutoExcludedRecent(this, pkg)) return;
            if (!AppInfoCache.isLaunchable(this, pkg)) return;

            recentPackages.remove(pkg);
            recentPackages.addFirst(pkg);
            while (recentPackages.size() > 24) {
                recentPackages.removeLast();
            }
        } catch (Throwable ignored) {
        }
    }

    private void updateBarForApp(String pkg, boolean own) {
        boolean blocked = Prefs.getNoPanelApps(this).contains(pkg);
        // Keyboards, popups and share sheets must not bring the bar back over a blocked app.
        if (!blocked && !own && !pkg.equals(defaultLauncherPkg)
                && (AppInfoCache.isAutoExcludedRecent(this, pkg) || !AppInfoCache.isLaunchable(this, pkg))) {
            return;
        }
        screenPkg = pkg;
        if (blocked) {
            closeAppDrawer();
            closePanel();
            removeHandle();
        } else if (handleView == null) {
            rebuildHandle();
        }
    }

    @Override
    public void onInterrupt() {
        // Nothing to interrupt
    }

    @Override
    public void onDestroy() {
        teardownAll();
        super.onDestroy();
    }

    private void teardownAll() {
        sRunning = false;
        if (mainHandler != null) {
            mainHandler.removeCallbacksAndMessages(null);
        }
        if (iconExecutor != null) {
            try { iconExecutor.shutdownNow(); } catch (Throwable ignored) {}
            iconExecutor = null;
        }
        if (receiverRegistered) {
            try { unregisterReceiver(reloadReceiver); } catch (Throwable ignored) {}
            receiverRegistered = false;
        }
        if (pkgReceiverRegistered) {
            try { unregisterReceiver(packageReceiver); } catch (Throwable ignored) {}
            pkgReceiverRegistered = false;
        }
        closeAppDrawer();
        closePanel();
        removeHandle();
    }

    private String resolveDefaultLauncher() {
        try {
            Intent i = new Intent(Intent.ACTION_MAIN);
            i.addCategory(Intent.CATEGORY_HOME);
            ResolveInfo ri = getPackageManager().resolveActivity(i, 0);
            if (ri != null && ri.activityInfo != null) return ri.activityInfo.packageName;
        } catch (Throwable ignored) {}
        return "";
    }

    private void safeRemoveView(View v) {
        if (v == null || wm == null) return;
        // Don't check isAttachedToWindow(): it is still false just after addView(), so fast
        // slider changes left old bars on screen that could never be removed.
        try {
            wm.removeViewImmediate(v);
        } catch (Throwable ignored) {
        }
    }

    // -----------------------------------------------------------------------
    // Solid Opaque Edge Handle Bar (PixelFormat.OPAQUE — zero GPU alpha blend)
    // -----------------------------------------------------------------------

    private void removeHandle() {
        safeRemoveView(handleView);
        handleView = null;
    }

    private void rebuildHandle() {
        removeHandle();
        if (wm == null || !sRunning || Prefs.getNoPanelApps(this).contains(screenPkg)) return;

        final boolean isLeft = Prefs.getEdge(this) == Prefs.EDGE_LEFT;
        final int barWidthPx = dp(Prefs.getBarWidthDp(this));
        final int barHeightPx = dp(Prefs.getBarHeightDp(this));
        final int barColor = Prefs.getBarColor(this);
        final int triggerMode = Prefs.getTriggerMode(this);

        DisplayMetrics dm = getResources().getDisplayMetrics();
        int screenH = dm.heightPixels;
        int yPos = Math.round((screenH - barHeightPx) * (Prefs.getBarPosPct(this) / 100f));

        View bar = new View(this);
        bar.setBackgroundColor(barColor);

        final int swipeThreshold = dp(24);
        final int tapSlop = ViewConfiguration.get(this).getScaledTouchSlop();

        bar.setOnTouchListener(new View.OnTouchListener() {
            float downX, downY;
            boolean triggered;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = e.getRawX();
                        downY = e.getRawY();
                        triggered = false;
                        return true;

                    case MotionEvent.ACTION_MOVE:
                        if (triggered) return true;
                        if (triggerMode == Prefs.TRIGGER_SWIPE || triggerMode == Prefs.TRIGGER_BOTH) {
                            float dx = e.getRawX() - downX;
                            boolean inward = isLeft ? (dx >= swipeThreshold) : (dx <= -swipeThreshold);
                            if (inward) {
                                triggered = true;
                                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                                openPanel();
                            }
                        }
                        return true;

                    case MotionEvent.ACTION_UP:
                        if (!triggered && (triggerMode == Prefs.TRIGGER_TAP || triggerMode == Prefs.TRIGGER_BOTH)) {
                            float dx = Math.abs(e.getRawX() - downX);
                            float dy = Math.abs(e.getRawY() - downY);
                            if (dx <= tapSlop && dy <= tapSlop) {
                                v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                                openPanel();
                            }
                        }
                        return true;
                }
                return false;
            }
        });

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                barWidthPx,
                barHeightPx,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.OPAQUE);
        lp.gravity = (isLeft ? Gravity.LEFT : Gravity.RIGHT) | Gravity.TOP;
        lp.x = 0;
        lp.y = Math.max(0, yPos);

        try {
            wm.addView(bar, lp);
            handleView = bar;
        } catch (Throwable ignored) {
        }
    }

    // -----------------------------------------------------------------------
    // Solid Opaque 2-Column Side Panel (PixelFormat.OPAQUE)
    // -----------------------------------------------------------------------

    private void openPanel() {
        if (panelOpen || wm == null || !sRunning) return;
        closeAppDrawer();
        panelOpen = true;

        final boolean isLeft = Prefs.getEdge(this) == Prefs.EDGE_LEFT;
        final int panelWidthPx = dp(Prefs.getPanelWidthDp(this));
        final DisplayMetrics dm = getResources().getDisplayMetrics();
        final int maxPanelHeightPx = Math.round(dm.heightPixels * (Prefs.getPanelMaxHeightPct(this) / 100f));
        final int panelColor = Prefs.getPanelColor(this);
        final int iconSizePx = dp(Prefs.getIconSizeDp(this));
        final boolean showLabels = Prefs.isShowLabels(this);
        final int accent = Prefs.getAccentColor(this);

        final boolean darkPanel = isDark(panelColor);
        final int textPrimary = darkPanel ? 0xFFF4F4F5 : 0xFF18181B;
        final int textSecondary = darkPanel ? 0xFFA1A1AA : 0xFF52525B;
        final int borderColor = darkPanel ? 0xFF333333 : 0xFFD4D4D8;
        final int surfaceAlt = darkPanel ? 0xFF2B2B2E : 0xFFE4E4E7;

        LinearLayout card = new LinearLayout(this) {
            @Override
            public boolean dispatchTouchEvent(MotionEvent ev) {
                if (ev.getAction() == MotionEvent.ACTION_OUTSIDE) {
                    closePanel();
                    return true;
                }
                return super.dispatchTouchEvent(ev);
            }

            @Override
            public boolean dispatchKeyEvent(KeyEvent event) {
                if (event.getKeyCode() == KeyEvent.KEYCODE_BACK && event.getAction() == KeyEvent.ACTION_UP) {
                    closePanel();
                    return true;
                }
                return super.dispatchKeyEvent(event);
            }
        };
        card.setOrientation(LinearLayout.VERTICAL);
        card.setFocusableInTouchMode(true);
        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setColor(panelColor);
        cardBg.setStroke(dp(1), borderColor);
        card.setBackground(cardBg);
        int cardPad = dp(10);
        card.setPadding(cardPad, cardPad, cardPad, cardPad);

        final ScrollView scrollView = new ScrollView(this);
        scrollView.setVerticalScrollBarEnabled(false);
        scrollView.setOverScrollMode(View.OVER_SCROLL_NEVER);

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        scrollView.addView(content, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        int innerWidth = panelWidthPx - cardPad * 2;
        final List<PinnedApp> pinnedApps = Prefs.getPinnedApps(this);
        final Set<String> pinnedSet = new HashSet<>();
        for (PinnedApp a : pinnedApps) pinnedSet.add(a.packageName);
        final Set<String> hiddenRecents = Prefs.getHiddenRecentApps(this);

        // 1. Recent Apps section (excludes pinned apps, keyboards, sharing menus, and user-hidden apps)
        boolean anyRecentShown = false;
        if (Prefs.isRecentEnabled(this)) {
            int maxRecent = Prefs.getRecentCount(this);
            List<String> shownRecents = new ArrayList<>();
            for (String pkg : recentPackages) {
                if (shownRecents.size() >= maxRecent) break;
                if (pinnedSet.contains(pkg)) continue;
                if (hiddenRecents.contains(pkg)) continue;
                if (AppInfoCache.isAutoExcludedRecent(this, pkg)) continue;
                shownRecents.add(pkg);
            }
            if (!shownRecents.isEmpty()) {
                anyRecentShown = true;
                TextView recHeader = makeSectionHeader("RECENT", textSecondary);
                content.addView(recHeader);

                TwoColumnGridView recGrid = new TwoColumnGridView(this, innerWidth, iconSizePx, showLabels, false, surfaceAlt, accent);
                for (final String pkg : shownRecents) {
                    final boolean openFloat = Prefs.isRecentUseFloatRule(this) && Prefs.isPackageSetFloating(this, pkg);
                    View tile = createAppTile(pkg, iconSizePx, showLabels, openFloat, accent, textPrimary, panelColor);
                    tile.setOnClickListener(new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            launchApp(pkg, openFloat);
                        }
                    });
                    // Press & hold recent app in panel -> launch in MIUI floating window
                    tile.setOnLongClickListener(new View.OnLongClickListener() {
                        @Override
                        public boolean onLongClick(View v) {
                            v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                            launchApp(pkg, true);
                            return true;
                        }
                    });
                    recGrid.addView(tile);
                }
                content.addView(recGrid);

                if (!pinnedApps.isEmpty()) {
                    View divider = new View(this);
                    divider.setBackgroundColor(borderColor);
                    LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT, dp(1));
                    dLp.topMargin = dp(8);
                    dLp.bottomMargin = dp(8);
                    content.addView(divider, dLp);
                }
            }
        }

        // 2. Pinned Apps section
        // Tap -> open per setting | Press & Hold (no drag) -> open Floating Window | Press, Hold & Move -> reorder
        if (!pinnedApps.isEmpty()) {
            final TwoColumnGridView pinnedGrid = new TwoColumnGridView(this, innerWidth, iconSizePx, showLabels, true, surfaceAlt, accent);
            pinnedGrid.bindPinnedDrag(
                    scrollView,
                    pinnedApps,
                    new Runnable() {
                        @Override
                        public void run() {
                            Prefs.savePinnedAppsQuiet(SidePanelService.this, pinnedApps);
                        }
                    },
                    new TwoColumnGridView.OnItemTapListener() {
                        @Override
                        public void onTap(int index) {
                            if (index >= 0 && index < pinnedApps.size()) {
                                PinnedApp app = pinnedApps.get(index);
                                launchApp(app.packageName, app.openFloating);
                            }
                        }
                    },
                    new TwoColumnGridView.OnItemLongHoldListener() {
                        @Override
                        public void onLongHold(int index) {
                            if (index >= 0 && index < pinnedApps.size()) {
                                PinnedApp app = pinnedApps.get(index);
                                launchApp(app.packageName, true);
                            }
                        }
                    });

            for (PinnedApp app : pinnedApps) {
                View tile = createAppTile(app.packageName, iconSizePx, showLabels, app.openFloating, accent, textPrimary, panelColor);
                pinnedGrid.addView(tile);
            }
            content.addView(pinnedGrid);
        } else if (!anyRecentShown) {
            TextView empty = new TextView(this);
            empty.setText("Add apps in\nSidePanel Lite");
            empty.setTextColor(textSecondary);
            empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(dp(4), dp(12), dp(4), dp(12));
            content.addView(empty);
        }

        LinearLayout.LayoutParams svLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        svLp.weight = 1f;
        card.addView(scrollView, svLp);

        // Only the optional "More Apps" button at the bottom (Pin & Settings hidden from panel)
        if (Prefs.isMoreAppsEnabled(this)) {
            TextView btnMore = makeFooterBtn("More Apps", accent, 0xFFFFFFFF);
            btnMore.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    closePanel();
                    openAppDrawer();
                }
            });
            LinearLayout.LayoutParams moreLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(32));
            moreLp.topMargin = dp(8);
            card.addView(btnMore, moreLp);
        }

        // Measure card height
        int wSpec = View.MeasureSpec.makeMeasureSpec(panelWidthPx, View.MeasureSpec.EXACTLY);
        int hSpec = View.MeasureSpec.makeMeasureSpec(maxPanelHeightPx, View.MeasureSpec.AT_MOST);
        card.measure(wSpec, hSpec);
        int cardH = Math.min(card.getMeasuredHeight(), maxPanelHeightPx);

        int barCenterY = Math.round(dm.heightPixels * (Prefs.getBarPosPct(this) / 100f));
        int topMargin = Math.max(dp(24), Math.min(barCenterY - cardH / 2, dm.heightPixels - cardH - dp(24)));

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                panelWidthPx,
                cardH,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.OPAQUE);
        lp.gravity = (isLeft ? Gravity.LEFT : Gravity.RIGHT) | Gravity.TOP;
        lp.x = dp(6);
        lp.y = topMargin;

        try {
            wm.addView(card, lp);
            panelRoot = card;
            card.requestFocus();
        } catch (Throwable t) {
            panelOpen = false;
        }
    }

    private void closePanel() {
        safeRemoveView(panelRoot);
        panelRoot = null;
        panelOpen = false;
    }

    // -----------------------------------------------------------------------
    // Fast Cached Opaque Floating App Drawer ("More Apps")
    // Tap = Normal window  |  Press & Hold = MIUI Floating window
    // -----------------------------------------------------------------------

    private static final class DrawerCellHolder {
        ImageView icon;
        TextView label;
        String pkg;
    }

    private void openAppDrawer() {
        if (drawerOpen || wm == null || !sRunning || !Prefs.isMoreAppsEnabled(this)) return;
        drawerOpen = true;

        final DisplayMetrics dm = getResources().getDisplayMetrics();
        final int drawerW = Math.round(dm.widthPixels * 0.84f);
        final int drawerH = Math.round(dm.heightPixels * 0.66f);
        final int panelColor = Prefs.getPanelColor(this);
        final int accent = Prefs.getAccentColor(this);
        final boolean darkPanel = isDark(panelColor);
        final int textPrimary = darkPanel ? 0xFFF4F4F5 : 0xFF18181B;
        final int textSecondary = darkPanel ? 0xFFA1A1AA : 0xFF52525B;
        final int borderColor = darkPanel ? 0xFF333333 : 0xFFD4D4D8;
        final int surfaceAlt = darkPanel ? 0xFF262629 : 0xFFE4E4E7;
        final int drawerIconPx = dp(40);

        final LinearLayout root = new LinearLayout(this) {
            @Override
            public boolean dispatchTouchEvent(MotionEvent ev) {
                if (ev.getAction() == MotionEvent.ACTION_OUTSIDE) {
                    closeAppDrawer();
                    return true;
                }
                return super.dispatchTouchEvent(ev);
            }

            @Override
            public boolean dispatchKeyEvent(KeyEvent event) {
                if (event.getKeyCode() == KeyEvent.KEYCODE_BACK && event.getAction() == KeyEvent.ACTION_UP) {
                    closeAppDrawer();
                    return true;
                }
                return super.dispatchKeyEvent(event);
            }
        };
        root.setOrientation(LinearLayout.VERTICAL);
        root.setFocusableInTouchMode(true);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(panelColor);
        bg.setStroke(dp(1), borderColor);
        root.setBackground(bg);
        int pad = dp(12);
        root.setPadding(pad, pad, pad, pad);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        root.addView(header);

        TextView title = new TextView(this);
        title.setText("All Apps");
        title.setTextColor(textPrimary);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        header.addView(title, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView closeBtn = new TextView(this);
        closeBtn.setText("✕");
        closeBtn.setTextColor(textPrimary);
        closeBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        closeBtn.setGravity(Gravity.CENTER);
        closeBtn.setBackgroundColor(surfaceAlt);
        closeBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { closeAppDrawer(); }
        });
        header.addView(closeBtn, new LinearLayout.LayoutParams(dp(30), dp(30)));

        TextView hint = new TextView(this);
        hint.setText("Tap: Normal  ·  Hold: Floating window");
        hint.setTextColor(accent);
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        hLp.topMargin = dp(4);
        hLp.bottomMargin = dp(8);
        root.addView(hint, hLp);

        EditText search = new EditText(this);
        search.setHint("Search apps...");
        search.setHintTextColor(textSecondary);
        search.setTextColor(textPrimary);
        search.setSingleLine(true);
        search.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        GradientDrawable sBg = new GradientDrawable();
        sBg.setColor(surfaceAlt);
        sBg.setStroke(dp(1), borderColor);
        search.setBackground(sBg);
        search.setPadding(dp(10), dp(8), dp(10), dp(8));
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        sLp.bottomMargin = dp(10);
        root.addView(search, sLp);

        // Use instant cached app list if available
        final List<AppInfoCache.AppEntry> allEntries = new ArrayList<>();
        final List<AppInfoCache.AppEntry> shownEntries = new ArrayList<>();
        List<AppInfoCache.AppEntry> cached = AppInfoCache.getCachedLaunchableApps();
        if (cached != null) {
            allEntries.addAll(cached);
            shownEntries.addAll(cached);
        }

        final BaseAdapter drawerAdapter = new BaseAdapter() {
            @Override public int getCount() { return shownEntries.size(); }
            @Override public Object getItem(int pos) { return shownEntries.get(pos); }
            @Override public long getItemId(int pos) { return pos; }

            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                final AppInfoCache.AppEntry entry = shownEntries.get(position);
                final DrawerCellHolder holder;
                if (convertView == null) {
                    LinearLayout cell = new LinearLayout(SidePanelService.this);
                    cell.setOrientation(LinearLayout.VERTICAL);
                    cell.setGravity(Gravity.CENTER_HORIZONTAL);
                    cell.setPadding(dp(4), dp(6), dp(4), dp(6));

                    ImageView iv = new ImageView(SidePanelService.this);
                    cell.addView(iv, new LinearLayout.LayoutParams(drawerIconPx, drawerIconPx));

                    TextView lbl = new TextView(SidePanelService.this);
                    lbl.setTextColor(textPrimary);
                    lbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
                    lbl.setMaxLines(1);
                    lbl.setEllipsize(TextUtils.TruncateAt.END);
                    lbl.setGravity(Gravity.CENTER_HORIZONTAL);
                    LinearLayout.LayoutParams lLp = new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                    lLp.topMargin = dp(4);
                    cell.addView(lbl, lLp);

                    holder = new DrawerCellHolder();
                    holder.icon = iv;
                    holder.label = lbl;
                    cell.setTag(holder);
                    convertView = cell;
                } else {
                    holder = (DrawerCellHolder) convertView.getTag();
                }

                holder.pkg = entry.packageName;
                holder.label.setText(entry.label);

                // Frame-1 cached icon hit; async load on cache miss to keep scrolling silky & low-RAM
                Bitmap cachedBmp = AppInfoCache.getCachedIconOnly(entry.packageName, drawerIconPx);
                if (cachedBmp != null) {
                    holder.icon.setBackgroundColor(0);
                    holder.icon.setImageBitmap(cachedBmp);
                } else {
                    holder.icon.setImageBitmap(null);
                    holder.icon.setBackgroundColor(surfaceAlt);
                    final String targetPkg = entry.packageName;
                    if (iconExecutor != null && !iconExecutor.isShutdown()) {
                        iconExecutor.execute(new Runnable() {
                            @Override
                            public void run() {
                                final Bitmap loaded = AppInfoCache.getIcon(SidePanelService.this, targetPkg, drawerIconPx);
                                if (loaded != null && mainHandler != null) {
                                    mainHandler.post(new Runnable() {
                                        @Override
                                        public void run() {
                                            if (drawerOpen && targetPkg.equals(holder.pkg)) {
                                                holder.icon.setBackgroundColor(0);
                                                holder.icon.setImageBitmap(loaded);
                                            }
                                        }
                                    });
                                }
                            }
                        });
                    }
                }

                convertView.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        closeAppDrawer();
                        launchApp(entry.packageName, false);
                    }
                });

                convertView.setOnLongClickListener(new View.OnLongClickListener() {
                    @Override
                    public boolean onLongClick(View v) {
                        v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                        closeAppDrawer();
                        launchApp(entry.packageName, true);
                        return true;
                    }
                });

                return convertView;
            }
        };

        GridView grid = new GridView(this);
        grid.setNumColumns(4);
        grid.setVerticalSpacing(dp(6));
        grid.setHorizontalSpacing(dp(4));
        grid.setVerticalScrollBarEnabled(false);
        grid.setOverScrollMode(View.OVER_SCROLL_NEVER);
        grid.setAdapter(drawerAdapter);
        root.addView(grid, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override
            public void afterTextChanged(Editable s) {
                String q = s.toString().trim().toLowerCase();
                shownEntries.clear();
                for (AppInfoCache.AppEntry e : allEntries) {
                    if (q.isEmpty() || e.label.toLowerCase().contains(q)
                            || e.packageName.toLowerCase().contains(q)) {
                        shownEntries.add(e);
                    }
                }
                drawerAdapter.notifyDataSetChanged();
            }
        });

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                drawerW,
                drawerH,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.OPAQUE);
        lp.gravity = Gravity.CENTER;
        lp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN;

        try {
            wm.addView(root, lp);
            drawerRoot = root;
            root.requestFocus();
        } catch (Throwable t) {
            drawerOpen = false;
            return;
        }

        // Only query PackageManager if cache was cold
        if (cached == null && iconExecutor != null && !iconExecutor.isShutdown()) {
            iconExecutor.execute(new Runnable() {
                @Override
                public void run() {
                    final List<AppInfoCache.AppEntry> loaded = AppInfoCache.loadLaunchableApps(SidePanelService.this);
                    if (mainHandler != null) {
                        mainHandler.post(new Runnable() {
                            @Override
                            public void run() {
                                if (!drawerOpen || drawerRoot != root) return;
                                allEntries.clear();
                                allEntries.addAll(loaded);
                                shownEntries.clear();
                                shownEntries.addAll(loaded);
                                drawerAdapter.notifyDataSetChanged();
                            }
                        });
                    }
                }
            });
        }
    }

    private void closeAppDrawer() {
        safeRemoveView(drawerRoot);
        drawerRoot = null;
        drawerOpen = false;
    }

    private void launchApp(final String pkg, final boolean openFloating) {
        closePanel();
        closeAppDrawer();
        if (!openFloating) {
            MiuiFreeformLauncher.launchNormal(this, pkg);
            return;
        }

        final boolean isAlreadyTop = pkg.equals(currentForegroundPkg);
        if (isAlreadyTop) {
            try {
                performGlobalAction(GLOBAL_ACTION_HOME);
            } catch (Throwable ignored) {}
            if (mainHandler != null) {
                mainHandler.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        MiuiFreeformLauncher.launchFloatingViaProxy(SidePanelService.this, pkg, true);
                    }
                }, 160);
            }
        } else {
            MiuiFreeformLauncher.launchFloatingViaProxy(this, pkg, false);
        }
    }

    private boolean isDark(int color) {
        double lum = (0.299 * Color.red(color) + 0.587 * Color.green(color) + 0.114 * Color.blue(color)) / 255.0;
        return lum < 0.55;
    }

    private TextView makeSectionHeader(String text, int color) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(color);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
        tv.setLetterSpacing(0.12f);
        tv.setGravity(Gravity.CENTER_HORIZONTAL);
        tv.setPadding(0, 0, 0, dp(4));
        return tv;
    }

    private TextView makeFooterBtn(String text, int bgColor, int textColor) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(textColor);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tv.setGravity(Gravity.CENTER);
        tv.setBackgroundColor(bgColor);
        return tv;
    }

    private View createAppTile(String pkg, int iconSizePx, boolean showLabels, boolean openFloating,
                               int accentColor, int textColor, int panelColor) {
        LinearLayout tile = new LinearLayout(this);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setGravity(Gravity.CENTER_HORIZONTAL);
        tile.setPadding(dp(4), dp(5), dp(4), dp(5));

        FrameLayout iconWrap = new FrameLayout(this);
        ImageView iv = new ImageView(this);
        Bitmap bmp = AppInfoCache.getIcon(this, pkg, iconSizePx);
        if (bmp != null) iv.setImageBitmap(bmp);
        iconWrap.addView(iv, new FrameLayout.LayoutParams(iconSizePx, iconSizePx));

        if (openFloating) {
            View badge = new View(this);
            GradientDrawable bBg = new GradientDrawable();
            bBg.setColor(accentColor);
            bBg.setStroke(dp(1), panelColor);
            badge.setBackground(bBg);
            int bSize = dp(9);
            FrameLayout.LayoutParams bLp = new FrameLayout.LayoutParams(bSize, bSize);
            bLp.gravity = Gravity.RIGHT | Gravity.BOTTOM;
            iconWrap.addView(badge, bLp);
        }

        tile.addView(iconWrap, new LinearLayout.LayoutParams(iconSizePx, iconSizePx));

        if (showLabels) {
            TextView tv = new TextView(this);
            tv.setText(AppInfoCache.getLabel(this, pkg));
            tv.setTextColor(textColor);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
            tv.setMaxLines(1);
            tv.setEllipsize(TextUtils.TruncateAt.END);
            tv.setGravity(Gravity.CENTER_HORIZONTAL);
            LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            tLp.topMargin = dp(3);
            tile.addView(tv, tLp);
        }

        return tile;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    // -----------------------------------------------------------------------
    // Custom 2-Column GridView:
    // - Tap -> normal/configured launch
    // - Press & Hold (release without dragging) -> MIUI Floating Window launch
    // - Press, Hold & Move -> live drag-and-drop reorder (zero alpha/shadow)
    // -----------------------------------------------------------------------

    private final class TwoColumnGridView extends ViewGroup {
        interface OnItemTapListener { void onTap(int index); }
        interface OnItemLongHoldListener { void onLongHold(int index); }

        private final int totalWidth;
        private final int cellWidth;
        private final int cellHeight;
        private final int gap;
        private final boolean draggable;
        private final int dragBgColor;
        private final int dragStrokeColor;

        private ScrollView parentScroll;
        private List<PinnedApp> backingList;
        private Runnable onOrderChanged;
        private OnItemTapListener tapListener;
        private OnItemLongHoldListener longHoldListener;

        private int activeIndex = -1;
        private View activeView = null;
        private boolean longPressArmed = false;
        private boolean hasMovedToDrag = false;
        private float downRawX, downRawY;
        private float dragOriginRawX, dragOriginRawY;
        private final int touchSlop;

        private final Runnable longPressRunnable = new Runnable() {
            @Override
            public void run() {
                if (!isAttachedToWindow() || activeIndex < 0 || activeIndex >= getChildCount()) return;
                longPressArmed = true;
                hasMovedToDrag = false;
                activeView = getChildAt(activeIndex);
                if (parentScroll != null) parentScroll.requestDisallowInterceptTouchEvent(true);
                activeView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                GradientDrawable hl = new GradientDrawable();
                hl.setColor(dragBgColor);
                hl.setStroke(dp(2), dragStrokeColor);
                activeView.setBackground(hl);
                dragOriginRawX = downRawX;
                dragOriginRawY = downRawY;
                invalidate();
            }
        };

        TwoColumnGridView(Context ctx, int widthPx, int iconSizePx, boolean showLabels,
                          boolean draggable, int dragBgColor, int dragStrokeColor) {
            super(ctx);
            this.totalWidth = widthPx;
            this.gap = dp(4);
            this.cellWidth = Math.max(dp(40), (widthPx - gap) / 2);
            this.cellHeight = iconSizePx + dp(12) + (showLabels ? dp(17) : 0);
            this.draggable = draggable;
            this.dragBgColor = dragBgColor;
            this.dragStrokeColor = dragStrokeColor;
            this.touchSlop = ViewConfiguration.get(ctx).getScaledTouchSlop();
            setChildrenDrawingOrderEnabled(true);
        }

        void bindPinnedDrag(ScrollView scroll, List<PinnedApp> list, Runnable onChanged,
                            OnItemTapListener onTap, OnItemLongHoldListener onLongHold) {
            this.parentScroll = scroll;
            this.backingList = list;
            this.onOrderChanged = onChanged;
            this.tapListener = onTap;
            this.longHoldListener = onLongHold;
        }

        @Override
        protected void onDetachedFromWindow() {
            if (mainHandler != null) mainHandler.removeCallbacks(longPressRunnable);
            longPressArmed = false;
            hasMovedToDrag = false;
            activeIndex = -1;
            activeView = null;
            super.onDetachedFromWindow();
        }

        @Override
        protected int getChildDrawingOrder(int childCount, int drawingPosition) {
            if (!longPressArmed || activeIndex < 0 || activeIndex >= childCount) {
                return drawingPosition;
            }
            if (drawingPosition == childCount - 1) return activeIndex;
            if (drawingPosition >= activeIndex) return drawingPosition + 1;
            return drawingPosition;
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int count = getChildCount();
            int rows = (count + 1) / 2;
            int h = rows == 0 ? 0 : (rows * cellHeight + Math.max(0, rows - 1) * gap);
            int cwSpec = MeasureSpec.makeMeasureSpec(cellWidth, MeasureSpec.EXACTLY);
            int chSpec = MeasureSpec.makeMeasureSpec(cellHeight, MeasureSpec.EXACTLY);
            for (int i = 0; i < count; i++) {
                getChildAt(i).measure(cwSpec, chSpec);
            }
            setMeasuredDimension(totalWidth, h);
        }

        @Override
        protected void onLayout(boolean changed, int l, int t, int r, int b) {
            int count = getChildCount();
            for (int i = 0; i < count; i++) {
                View child = getChildAt(i);
                int col = i % 2;
                int row = i / 2;
                int left = col * (cellWidth + gap);
                int top = row * (cellHeight + gap);
                child.layout(left, top, left + cellWidth, top + cellHeight);
            }
        }

        private int indexAt(float x, float y) {
            int col = x >= (cellWidth + gap / 2f) ? 1 : 0;
            int row = Math.max(0, (int) (y / (cellHeight + gap)));
            int idx = row * 2 + col;
            if (idx < 0 || idx >= getChildCount()) return -1;
            return idx;
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (!draggable) return super.onTouchEvent(e);

            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    activeIndex = indexAt(e.getX(), e.getY());
                    if (activeIndex < 0) return false;
                    longPressArmed = false;
                    hasMovedToDrag = false;
                    downRawX = e.getRawX();
                    downRawY = e.getRawY();
                    if (mainHandler != null) mainHandler.postDelayed(longPressRunnable, 320);
                    return true;

                case MotionEvent.ACTION_MOVE:
                    if (!longPressArmed) {
                        if (Math.abs(e.getRawX() - downRawX) > touchSlop || Math.abs(e.getRawY() - downRawY) > touchSlop) {
                            if (mainHandler != null) mainHandler.removeCallbacks(longPressRunnable);
                            activeIndex = -1;
                            return false;
                        }
                        return true;
                    }
                    if (activeView != null) {
                        float dx = e.getRawX() - dragOriginRawX;
                        float dy = e.getRawY() - dragOriginRawY;
                        if (!hasMovedToDrag && (Math.abs(dx) > touchSlop || Math.abs(dy) > touchSlop)) {
                            hasMovedToDrag = true;
                        }
                        if (hasMovedToDrag) {
                            activeView.setTranslationX(dx);
                            activeView.setTranslationY(dy);
                            int target = indexAt(e.getX(), e.getY());
                            if (target >= 0 && target != activeIndex && target < getChildCount()) {
                                swapPositions(activeIndex, target);
                            }
                        }
                    }
                    return true;

                case MotionEvent.ACTION_UP:
                    if (mainHandler != null) mainHandler.removeCallbacks(longPressRunnable);
                    if (longPressArmed) {
                        int releasedIdx = activeIndex;
                        boolean wasDrag = hasMovedToDrag;
                        finishDrag(wasDrag);
                        // Held without moving -> open in MIUI Floating Window!
                        if (!wasDrag && releasedIdx >= 0 && longHoldListener != null) {
                            longHoldListener.onLongHold(releasedIdx);
                        }
                    } else if (activeIndex >= 0 && tapListener != null) {
                        tapListener.onTap(activeIndex);
                    }
                    activeIndex = -1;
                    return true;

                case MotionEvent.ACTION_CANCEL:
                    if (mainHandler != null) mainHandler.removeCallbacks(longPressRunnable);
                    if (longPressArmed) finishDrag(hasMovedToDrag);
                    activeIndex = -1;
                    return true;
            }
            return super.onTouchEvent(e);
        }

        private void swapPositions(int from, int to) {
            if (backingList == null || activeView == null) return;
            int oldCol = from % 2, oldRow = from / 2;
            int newCol = to % 2, newRow = to / 2;

            PinnedApp moved = backingList.remove(from);
            backingList.add(to, moved);

            View movedView = getChildAt(from);
            removeViewAt(from);
            addView(movedView, to);

            dragOriginRawX += (newCol - oldCol) * (cellWidth + gap);
            dragOriginRawY += (newRow - oldRow) * (cellHeight + gap);
            activeIndex = to;
            activeView = movedView;
            activeView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            requestLayout();
        }

        private void finishDrag(boolean saveOrder) {
            longPressArmed = false;
            hasMovedToDrag = false;
            if (parentScroll != null) parentScroll.requestDisallowInterceptTouchEvent(false);
            if (activeView != null) {
                activeView.setTranslationX(0f);
                activeView.setTranslationY(0f);
                activeView.setBackground(null);
                activeView = null;
            }
            invalidate();
            if (saveOrder && onOrderChanged != null) onOrderChanged.run();
        }
    }
}
