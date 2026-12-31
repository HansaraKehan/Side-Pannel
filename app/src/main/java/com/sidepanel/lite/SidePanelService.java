package com.sidepanel.lite;

import android.accessibilityservice.AccessibilityService;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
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
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;

/**
 * Lightweight AccessibilityService overlay.
 * Uses TYPE_ACCESSIBILITY_OVERLAY so Android does NOT show the persistent
 * "Displaying over other apps" system notification and no Foreground Service is needed.
 */
public final class SidePanelService extends AccessibilityService {

    private static volatile boolean sRunning = false;
    public static boolean isRunning() { return sRunning; }

    private WindowManager wm;
    private Handler mainHandler;
    private View handleView;
    private View panelRoot;
    private boolean panelOpen = false;

    private final LinkedList<String> recentPackages = new LinkedList<>();
    private String currentForegroundPkg = "";
    private String defaultLauncherPkg = "";

    private final BroadcastReceiver reloadReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (Prefs.ACTION_RELOAD.equals(intent.getAction())) {
                rebuildHandle();
                if (panelOpen) {
                    closePanel();
                }
            }
        }
    };

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        sRunning = true;
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        mainHandler = new Handler(Looper.getMainLooper());
        defaultLauncherPkg = resolveDefaultLauncher();

        IntentFilter filter = new IntentFilter(Prefs.ACTION_RELOAD);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(reloadReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(reloadReceiver, filter);
        }

        rebuildHandle();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null || event.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return;
        CharSequence pkgCs = event.getPackageName();
        if (pkgCs == null) return;
        String pkg = pkgCs.toString();
        if (pkg.isEmpty() || pkg.equals(getPackageName()) || "com.android.systemui".equals(pkg)) return;

        currentForegroundPkg = pkg;

        if (pkg.equals(defaultLauncherPkg)) return;
        if (!AppInfoCache.isLaunchable(this, pkg)) return;

        recentPackages.remove(pkg);
        recentPackages.addFirst(pkg);
        while (recentPackages.size() > 16) {
            recentPackages.removeLast();
        }
    }

    @Override
    public void onInterrupt() {
        // Nothing to interrupt
    }

    @Override
    public void onDestroy() {
        sRunning = false;
        try { unregisterReceiver(reloadReceiver); } catch (Throwable ignored) {}
        closePanel();
        removeHandle();
        super.onDestroy();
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

    // -----------------------------------------------------------------------
    // Edge Handle Bar
    // -----------------------------------------------------------------------

    private void removeHandle() {
        if (handleView != null && wm != null) {
            try { wm.removeView(handleView); } catch (Throwable ignored) {}
            handleView = null;
        }
    }

    private void rebuildHandle() {
        removeHandle();
        if (wm == null) return;

        final boolean isLeft = Prefs.getEdge(this) == Prefs.EDGE_LEFT;
        final int barWidthPx = dp(Prefs.getBarWidthDp(this));
        final int barHeightPx = dp(Prefs.getBarHeightDp(this));
        final int touchWidthPx = Math.max(barWidthPx + dp(6), dp(18));
        final int barColor = Prefs.getBarColor(this);
        final int triggerMode = Prefs.getTriggerMode(this);

        DisplayMetrics dm = getResources().getDisplayMetrics();
        int screenH = dm.heightPixels;
        int yPos = Math.round((screenH - barHeightPx) * (Prefs.getBarPosPct(this) / 100f));

        FrameLayout container = new FrameLayout(this);
        View pill = new View(this);
        GradientDrawable pillBg = new GradientDrawable();
        pillBg.setColor(barColor);
        float r = Math.min(barWidthPx / 2f, dp(10));
        if (isLeft) {
            pillBg.setCornerRadii(new float[] { 0, 0, r, r, r, r, 0, 0 });
        } else {
            pillBg.setCornerRadii(new float[] { r, r, 0, 0, 0, 0, r, r });
        }
        pill.setBackground(pillBg);

        FrameLayout.LayoutParams pillLp = new FrameLayout.LayoutParams(barWidthPx, barHeightPx);
        pillLp.gravity = (isLeft ? Gravity.LEFT : Gravity.RIGHT) | Gravity.CENTER_VERTICAL;
        container.addView(pill, pillLp);

        final int swipeThreshold = dp(24);
        final int tapSlop = ViewConfiguration.get(this).getScaledTouchSlop();

        container.setOnTouchListener(new View.OnTouchListener() {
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
                touchWidthPx,
                barHeightPx + dp(12),
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        lp.gravity = (isLeft ? Gravity.LEFT : Gravity.RIGHT) | Gravity.TOP;
        lp.x = 0;
        lp.y = Math.max(0, yPos - dp(6));

        try {
            wm.addView(container, lp);
            handleView = container;
        } catch (Throwable ignored) {
        }
    }

    // -----------------------------------------------------------------------
    // 2-Column Side Panel Overlay (with Press-Hold-Move Reordering)
    // -----------------------------------------------------------------------

    private void openPanel() {
        if (panelOpen || wm == null) return;
        panelOpen = true;

        final boolean isLeft = Prefs.getEdge(this) == Prefs.EDGE_LEFT;
        final int panelWidthPx = dp(Prefs.getPanelWidthDp(this));
        final DisplayMetrics dm = getResources().getDisplayMetrics();
        final int maxPanelHeightPx = Math.round(dm.heightPixels * (Prefs.getPanelMaxHeightPct(this) / 100f));
        final int panelColor = Prefs.getPanelColor(this);
        final int iconSizePx = dp(Prefs.getIconSizeDp(this));
        final boolean showLabels = Prefs.isShowLabels(this);
        final int accent = Prefs.getAccentColor(this);

        // Full-screen transparent scrim that catches outside taps & Back key
        FrameLayout scrim = new FrameLayout(this) {
            @Override
            public boolean dispatchKeyEvent(KeyEvent event) {
                if (event.getKeyCode() == KeyEvent.KEYCODE_BACK && event.getAction() == KeyEvent.ACTION_UP) {
                    closePanel();
                    return true;
                }
                return super.dispatchKeyEvent(event);
            }
        };
        scrim.setFocusableInTouchMode(true);
        scrim.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                closePanel();
            }
        });

        // Panel card
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setColor(panelColor);
        cardBg.setCornerRadius(dp(18));
        cardBg.setStroke(dp(1), 0x33FFFFFF);
        card.setBackground(cardBg);
        int cardPad = dp(10);
        card.setPadding(cardPad, cardPad, cardPad, cardPad);
        card.setClickable(true); // Consume clicks inside panel

        final ScrollView scrollView = new ScrollView(this);
        scrollView.setVerticalScrollBarEnabled(false);
        scrollView.setOverScrollMode(View.OVER_SCROLL_NEVER);

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        scrollView.addView(content, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        int innerWidth = panelWidthPx - cardPad * 2;
        final List<PinnedApp> pinnedApps = Prefs.getPinnedApps(this);

        // 1. Recent Apps section (2 columns, fixed count, optional)
        if (Prefs.isRecentEnabled(this)) {
            int maxRecent = Prefs.getRecentCount(this);
            List<String> shownRecents = new ArrayList<>();
            for (String pkg : recentPackages) {
                if (shownRecents.size() >= maxRecent) break;
                shownRecents.add(pkg);
            }
            if (!shownRecents.isEmpty()) {
                TextView recHeader = makeSectionHeader("RECENT");
                content.addView(recHeader);

                TwoColumnGridView recGrid = new TwoColumnGridView(this, innerWidth, iconSizePx, showLabels, false);
                for (final String pkg : shownRecents) {
                    final boolean openFloat = Prefs.isRecentUseFloatRule(this) && Prefs.isPackageSetFloating(this, pkg);
                    View tile = createAppTile(pkg, iconSizePx, showLabels, openFloat, accent);
                    tile.setOnClickListener(new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            launchApp(pkg, openFloat);
                        }
                    });
                    recGrid.addView(tile);
                }
                content.addView(recGrid);

                if (!pinnedApps.isEmpty()) {
                    View divider = new View(this);
                    divider.setBackgroundColor(0x28FFFFFF);
                    LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT, dp(1));
                    dLp.topMargin = dp(8);
                    dLp.bottomMargin = dp(8);
                    content.addView(divider, dLp);
                }
            }
        }

        // 2. Pinned / User-Set Apps section (2 columns, press-hold-move reorderable)
        if (!pinnedApps.isEmpty()) {
            final TwoColumnGridView pinnedGrid = new TwoColumnGridView(this, innerWidth, iconSizePx, showLabels, true);
            pinnedGrid.bindPinnedDrag(scrollView, pinnedApps, new Runnable() {
                @Override
                public void run() {
                    Prefs.savePinnedAppsQuiet(SidePanelService.this, pinnedApps);
                }
            }, new TwoColumnGridView.OnItemTapListener() {
                @Override
                public void onTap(int index) {
                    if (index >= 0 && index < pinnedApps.size()) {
                        PinnedApp app = pinnedApps.get(index);
                        launchApp(app.packageName, app.openFloating);
                    }
                }
            });

            for (PinnedApp app : pinnedApps) {
                View tile = createAppTile(app.packageName, iconSizePx, showLabels, app.openFloating, accent);
                pinnedGrid.addView(tile);
            }
            content.addView(pinnedGrid);
        } else if (!Prefs.isRecentEnabled(this) || recentPackages.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("No apps yet.\nTap ⚙ below to add.");
            empty.setTextColor(0xFFB4B4BC);
            empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(dp(4), dp(14), dp(4), dp(14));
            content.addView(empty);
        }

        // Bounded scroll height
        LinearLayout.LayoutParams svLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        svLp.weight = 1f;
        card.addView(scrollView, svLp);

        // Compact footer row: Add/Edit Apps & Settings
        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams fLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        fLp.topMargin = dp(8);
        card.addView(footer, fLp);

        TextView btnApps = makeFooterBtn("+ Apps");
        btnApps.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                closePanel();
                Intent i = new Intent(SidePanelService.this, AppPickerActivity.class);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
            }
        });

        TextView btnSettings = makeFooterBtn("⚙");
        btnSettings.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                closePanel();
                Intent i = new Intent(SidePanelService.this, MainActivity.class);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
            }
        });

        LinearLayout.LayoutParams b1Lp = new LinearLayout.LayoutParams(0, dp(30), 1.4f);
        b1Lp.rightMargin = dp(6);
        footer.addView(btnApps, b1Lp);
        footer.addView(btnSettings, new LinearLayout.LayoutParams(0, dp(30), 1f));

        // Measure card so it never exceeds maxPanelHeightPx
        int wSpec = View.MeasureSpec.makeMeasureSpec(panelWidthPx, View.MeasureSpec.EXACTLY);
        int hSpec = View.MeasureSpec.makeMeasureSpec(maxPanelHeightPx, View.MeasureSpec.AT_MOST);
        card.measure(wSpec, hSpec);
        int cardH = Math.min(card.getMeasuredHeight(), maxPanelHeightPx);

        int barCenterY = Math.round(dm.heightPixels * (Prefs.getBarPosPct(this) / 100f));
        int topMargin = Math.max(dp(28), Math.min(barCenterY - cardH / 2, dm.heightPixels - cardH - dp(28)));

        FrameLayout.LayoutParams cardLp = new FrameLayout.LayoutParams(panelWidthPx, cardH);
        cardLp.gravity = (isLeft ? Gravity.LEFT : Gravity.RIGHT) | Gravity.TOP;
        cardLp.topMargin = topMargin;
        if (isLeft) cardLp.leftMargin = dp(10);
        else cardLp.rightMargin = dp(10);

        scrim.addView(card, cardLp);

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);

        try {
            wm.addView(scrim, lp);
            panelRoot = scrim;
            scrim.requestFocus();
        } catch (Throwable t) {
            panelOpen = false;
        }
    }

    private void closePanel() {
        if (panelRoot != null && wm != null) {
            try { wm.removeView(panelRoot); } catch (Throwable ignored) {}
            panelRoot = null;
        }
        panelOpen = false;
    }

    private void launchApp(final String pkg, final boolean openFloating) {
        closePanel();
        if (!openFloating) {
            MiuiFreeformLauncher.launchNormal(this, pkg);
            return;
        }

        final boolean isAlreadyTop = pkg.equals(currentForegroundPkg);
        if (isAlreadyTop) {
            // MIUI ignores freeform requests for the currently active fullscreen task;
            // briefly go Home and re-summon the task in a floating window.
            performGlobalAction(GLOBAL_ACTION_HOME);
            mainHandler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    MiuiFreeformLauncher.launchFloatingViaProxy(SidePanelService.this, pkg, true);
                }
            }, 160);
        } else {
            MiuiFreeformLauncher.launchFloatingViaProxy(this, pkg, false);
        }
    }

    private TextView makeSectionHeader(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(0x99FFFFFF);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
        tv.setLetterSpacing(0.12f);
        tv.setGravity(Gravity.CENTER_HORIZONTAL);
        tv.setPadding(0, 0, 0, dp(4));
        return tv;
    }

    private TextView makeFooterBtn(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(0xFFE4E4E7);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tv.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0x22FFFFFF);
        bg.setCornerRadius(dp(8));
        tv.setBackground(bg);
        return tv;
    }

    private View createAppTile(String pkg, int iconSizePx, boolean showLabels, boolean openFloating, int accentColor) {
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
            // Subtle floating-window badge dot in bottom-right corner
            View badge = new View(this);
            GradientDrawable bBg = new GradientDrawable();
            bBg.setColor(accentColor);
            bBg.setCornerRadius(dp(3));
            bBg.setStroke(dp(1), 0xDD141414);
            badge.setBackground(bBg);
            int bSize = dp(10);
            FrameLayout.LayoutParams bLp = new FrameLayout.LayoutParams(bSize, bSize);
            bLp.gravity = Gravity.RIGHT | Gravity.BOTTOM;
            iconWrap.addView(badge, bLp);
        }

        tile.addView(iconWrap, new LinearLayout.LayoutParams(iconSizePx, iconSizePx));

        if (showLabels) {
            TextView tv = new TextView(this);
            tv.setText(AppInfoCache.getLabel(this, pkg));
            tv.setTextColor(0xFFE4E4E7);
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
    // Custom 2-Column GridView with Long-Press Drag-and-Drop Reordering
    // -----------------------------------------------------------------------

    private final class TwoColumnGridView extends ViewGroup {
        interface OnItemTapListener {
            void onTap(int index);
        }

        private final int totalWidth;
        private final int cellWidth;
        private final int cellHeight;
        private final int gap;
        private final boolean draggable;

        private ScrollView parentScroll;
        private List<PinnedApp> backingList;
        private Runnable onOrderChanged;
        private OnItemTapListener tapListener;

        private int activeIndex = -1;
        private View activeView = null;
        private boolean isDragging = false;
        private float downRawX, downRawY;
        private float dragOriginRawX, dragOriginRawY;
        private final int touchSlop;

        private final Runnable longPressRunnable = new Runnable() {
            @Override
            public void run() {
                if (activeIndex < 0 || activeIndex >= getChildCount()) return;
                isDragging = true;
                activeView = getChildAt(activeIndex);
                if (parentScroll != null) parentScroll.requestDisallowInterceptTouchEvent(true);
                activeView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                activeView.setZ(dp(12));
                activeView.setScaleX(1.12f);
                activeView.setScaleY(1.12f);
                activeView.setAlpha(0.9f);
                GradientDrawable hl = new GradientDrawable();
                hl.setColor(0x33FFFFFF);
                hl.setCornerRadius(dp(10));
                activeView.setBackground(hl);
                dragOriginRawX = downRawX;
                dragOriginRawY = downRawY;
            }
        };

        TwoColumnGridView(Context ctx, int widthPx, int iconSizePx, boolean showLabels, boolean draggable) {
            super(ctx);
            this.totalWidth = widthPx;
            this.gap = dp(4);
            this.cellWidth = Math.max(dp(40), (widthPx - gap) / 2);
            this.cellHeight = iconSizePx + dp(12) + (showLabels ? dp(17) : 0);
            this.draggable = draggable;
            this.touchSlop = ViewConfiguration.get(ctx).getScaledTouchSlop();
            setClipChildren(false);
            setClipToPadding(false);
        }

        void bindPinnedDrag(ScrollView scroll, List<PinnedApp> list, Runnable onChanged, OnItemTapListener onTap) {
            this.parentScroll = scroll;
            this.backingList = list;
            this.onOrderChanged = onChanged;
            this.tapListener = onTap;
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
                    isDragging = false;
                    downRawX = e.getRawX();
                    downRawY = e.getRawY();
                    mainHandler.postDelayed(longPressRunnable, 320);
                    return true;

                case MotionEvent.ACTION_MOVE:
                    if (!isDragging) {
                        if (Math.abs(e.getRawX() - downRawX) > touchSlop || Math.abs(e.getRawY() - downRawY) > touchSlop) {
                            mainHandler.removeCallbacks(longPressRunnable);
                            activeIndex = -1;
                            return false;
                        }
                        return true;
                    }
                    if (activeView != null) {
                        activeView.setTranslationX(e.getRawX() - dragOriginRawX);
                        activeView.setTranslationY(e.getRawY() - dragOriginRawY);

                        int target = indexAt(e.getX(), e.getY());
                        if (target >= 0 && target != activeIndex && target < getChildCount()) {
                            swapPositions(activeIndex, target);
                        }
                    }
                    return true;

                case MotionEvent.ACTION_UP:
                    mainHandler.removeCallbacks(longPressRunnable);
                    if (isDragging) {
                        finishDrag();
                    } else if (activeIndex >= 0 && tapListener != null) {
                        tapListener.onTap(activeIndex);
                    }
                    activeIndex = -1;
                    return true;

                case MotionEvent.ACTION_CANCEL:
                    mainHandler.removeCallbacks(longPressRunnable);
                    if (isDragging) finishDrag();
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

            // Keep dragged view anchored under the finger after slot move
            dragOriginRawX += (newCol - oldCol) * (cellWidth + gap);
            dragOriginRawY += (newRow - oldRow) * (cellHeight + gap);
            activeIndex = to;
            activeView = movedView;
            activeView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            requestLayout();
        }

        private void finishDrag() {
            isDragging = false;
            if (parentScroll != null) parentScroll.requestDisallowInterceptTouchEvent(false);
            if (activeView != null) {
                activeView.setScaleX(1f);
                activeView.setScaleY(1f);
                activeView.setAlpha(1f);
                activeView.setTranslationX(0f);
                activeView.setTranslationY(0f);
                activeView.setZ(0f);
                activeView.setBackground(null);
                activeView = null;
            }
            if (onOrderChanged != null) onOrderChanged.run();
        }
    }
}
