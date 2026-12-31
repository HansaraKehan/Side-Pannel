package com.sidepanel.lite;

import android.accessibilityservice.AccessibilityService;
import android.content.BroadcastReceiver;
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
import java.util.LinkedList;
import java.util.List;

/**
 * Ultra-lightweight AccessibilityService overlay with ZERO transparency effects.
 * - Uses TYPE_ACCESSIBILITY_OVERLAY: no "Displaying over other apps" notification.
 * - Uses PixelFormat.OPAQUE on handle, 2-column panel, and floating App Drawer.
 * - Uses FLAG_WATCH_OUTSIDE_TOUCH instead of a full-screen transparent scrim.
 * - Zero elevation shadows, zero alpha animations, zero rounded-corner alpha masks.
 * - Defensive lifecycle teardown so closing apps or services never crashes.
 */
public final class SidePanelService extends AccessibilityService {

    private static volatile boolean sRunning = false;
    public static boolean isRunning() { return sRunning; }

    private WindowManager wm;
    private Handler mainHandler;
    private View handleView;
    private View panelRoot;
    private View drawerRoot;
    private boolean panelOpen = false;
    private boolean drawerOpen = false;
    private boolean receiverRegistered = false;

    private final LinkedList<String> recentPackages = new LinkedList<>();
    private String currentForegroundPkg = "";
    private String defaultLauncherPkg = "";

    private final BroadcastReceiver reloadReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent != null && Prefs.ACTION_RELOAD.equals(intent.getAction())) {
                rebuildHandle();
                if (panelOpen) closePanel();
                if (drawerOpen) closeAppDrawer();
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

        rebuildHandle();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        try {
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
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onInterrupt() {
        // Nothing to interrupt
    }

    @Override
    public boolean onUnbind(Intent intent) {
        teardownAll();
        return super.onUnbind(intent);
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
        if (receiverRegistered) {
            try { unregisterReceiver(reloadReceiver); } catch (Throwable ignored) {}
            receiverRegistered = false;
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
        if (v != null && wm != null) {
            try {
                if (v.isAttachedToWindow()) {
                    wm.removeViewImmediate(v);
                }
            } catch (Throwable ignored) {
                try { wm.removeView(v); } catch (Throwable ignored2) {}
            }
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
        if (wm == null || !sRunning) return;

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

        // 1. Recent Apps section
        if (Prefs.isRecentEnabled(this)) {
            int maxRecent = Prefs.getRecentCount(this);
            List<String> shownRecents = new ArrayList<>();
            for (String pkg : recentPackages) {
                if (shownRecents.size() >= maxRecent) break;
                shownRecents.add(pkg);
            }
            if (!shownRecents.isEmpty()) {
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

        // 2. Pinned Apps section (press-hold-move reorderable)
        if (!pinnedApps.isEmpty()) {
            final TwoColumnGridView pinnedGrid = new TwoColumnGridView(this, innerWidth, iconSizePx, showLabels, true, surfaceAlt, accent);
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
                View tile = createAppTile(app.packageName, iconSizePx, showLabels, app.openFloating, accent, textPrimary, panelColor);
                pinnedGrid.addView(tile);
            }
            content.addView(pinnedGrid);
        } else if (!Prefs.isRecentEnabled(this) || recentPackages.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("No pinned apps.\nTap + Pin or More Apps.");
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

        // Bottom: optional "More Apps" button (opens floating App Drawer; can be disabled to save resources)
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

        // Compact secondary footer row: + Pin & Settings
        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams fLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        fLp.topMargin = dp(6);
        card.addView(footer, fLp);

        TextView btnPin = makeFooterBtn("+ Pin", surfaceAlt, textPrimary);
        btnPin.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                closePanel();
                try {
                    Intent i = new Intent(SidePanelService.this, AppPickerActivity.class);
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(i);
                } catch (Throwable ignored) {}
            }
        });

        TextView btnSettings = makeFooterBtn("⚙", surfaceAlt, textPrimary);
        btnSettings.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                closePanel();
                try {
                    Intent i = new Intent(SidePanelService.this, MainActivity.class);
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(i);
                } catch (Throwable ignored) {}
            }
        });

        LinearLayout.LayoutParams b1Lp = new LinearLayout.LayoutParams(0, dp(28), 1.4f);
        b1Lp.rightMargin = dp(6);
        footer.addView(btnPin, b1Lp);
        footer.addView(btnSettings, new LinearLayout.LayoutParams(0, dp(28), 1f));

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
    // Floating-Window-Style Opaque App Drawer ("More Apps")
    // Tap = Normal window  |  Press & Hold = MIUI Floating window
    // -----------------------------------------------------------------------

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
        final int drawerIconPx = dp(42);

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

        // Header bar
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

        // Action hint
        TextView hint = new TextView(this);
        hint.setText("Tap: Normal window  ·  Hold: Floating window");
        hint.setTextColor(accent);
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        hLp.topMargin = dp(4);
        hLp.bottomMargin = dp(8);
        root.addView(hint, hLp);

        // Search box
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

        // 4-column GridView of all installed launchable apps
        final List<AppInfoCache.AppEntry> allEntries = new ArrayList<>();
        final List<AppInfoCache.AppEntry> shownEntries = new ArrayList<>();

        final BaseAdapter drawerAdapter = new BaseAdapter() {
            @Override public int getCount() { return shownEntries.size(); }
            @Override public Object getItem(int pos) { return shownEntries.get(pos); }
            @Override public long getItemId(int pos) { return pos; }

            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                final AppInfoCache.AppEntry entry = shownEntries.get(position);
                LinearLayout cell = new LinearLayout(SidePanelService.this);
                cell.setOrientation(LinearLayout.VERTICAL);
                cell.setGravity(Gravity.CENTER_HORIZONTAL);
                cell.setPadding(dp(4), dp(6), dp(4), dp(6));

                ImageView iv = new ImageView(SidePanelService.this);
                Bitmap bmp = AppInfoCache.getIcon(SidePanelService.this, entry.packageName, drawerIconPx);
                if (bmp != null) iv.setImageBitmap(bmp);
                cell.addView(iv, new LinearLayout.LayoutParams(drawerIconPx, drawerIconPx));

                TextView lbl = new TextView(SidePanelService.this);
                lbl.setText(entry.label);
                lbl.setTextColor(textPrimary);
                lbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
                lbl.setMaxLines(1);
                lbl.setEllipsize(TextUtils.TruncateAt.END);
                lbl.setGravity(Gravity.CENTER_HORIZONTAL);
                LinearLayout.LayoutParams lLp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                lLp.topMargin = dp(4);
                cell.addView(lbl, lLp);

                // Tap -> Normal window
                cell.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        closeAppDrawer();
                        launchApp(entry.packageName, false);
                    }
                });

                // Press & hold -> Floating window
                cell.setOnLongClickListener(new View.OnLongClickListener() {
                    @Override
                    public boolean onLongClick(View v) {
                        v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                        closeAppDrawer();
                        launchApp(entry.packageName, true);
                        return true;
                    }
                });

                return cell;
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

        // Load launchable apps off the UI thread
        new Thread(new Runnable() {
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
        }).start();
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
    // Custom 2-Column GridView with Zero-Alpha / Zero-Shadow Drag Reordering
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
        private final int dragBgColor;
        private final int dragStrokeColor;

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
                if (!isAttachedToWindow() || activeIndex < 0 || activeIndex >= getChildCount()) return;
                isDragging = true;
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

        void bindPinnedDrag(ScrollView scroll, List<PinnedApp> list, Runnable onChanged, OnItemTapListener onTap) {
            this.parentScroll = scroll;
            this.backingList = list;
            this.onOrderChanged = onChanged;
            this.tapListener = onTap;
        }

        @Override
        protected void onDetachedFromWindow() {
            if (mainHandler != null) mainHandler.removeCallbacks(longPressRunnable);
            isDragging = false;
            activeIndex = -1;
            activeView = null;
            super.onDetachedFromWindow();
        }

        @Override
        protected int getChildDrawingOrder(int childCount, int drawingPosition) {
            if (!isDragging || activeIndex < 0 || activeIndex >= childCount) {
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
                    isDragging = false;
                    downRawX = e.getRawX();
                    downRawY = e.getRawY();
                    if (mainHandler != null) mainHandler.postDelayed(longPressRunnable, 320);
                    return true;

                case MotionEvent.ACTION_MOVE:
                    if (!isDragging) {
                        if (Math.abs(e.getRawX() - downRawX) > touchSlop || Math.abs(e.getRawY() - downRawY) > touchSlop) {
                            if (mainHandler != null) mainHandler.removeCallbacks(longPressRunnable);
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
                    if (mainHandler != null) mainHandler.removeCallbacks(longPressRunnable);
                    if (isDragging) {
                        finishDrag();
                    } else if (activeIndex >= 0 && tapListener != null) {
                        tapListener.onTap(activeIndex);
                    }
                    activeIndex = -1;
                    return true;

                case MotionEvent.ACTION_CANCEL:
                    if (mainHandler != null) mainHandler.removeCallbacks(longPressRunnable);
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
                activeView.setTranslationX(0f);
                activeView.setTranslationY(0f);
                activeView.setBackground(null);
                activeView = null;
            }
            invalidate();
            if (onOrderChanged != null) onOrderChanged.run();
        }
    }
}
