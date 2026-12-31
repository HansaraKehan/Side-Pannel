package com.sidepanel.lite;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

public final class MainActivity extends Activity {

    private TextView statusBadge;
    private TextView pinnedSummary;
    private View panelColorSwatch;
    private View barColorSwatch;
    private View accentColorSwatch;
    private int accentColor;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        CrashLog.install(this);
        buildUi();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshDynamicStates();
    }

    private void buildUi() {
        accentColor = Prefs.getAccentColor(this);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(0xFF141414);
        setContentView(scroll);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        root.setPadding(pad, dp(18), pad, dp(28));
        scroll.addView(root);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        root.addView(header);

        LinearLayout titleBox = new LinearLayout(this);
        titleBox.setOrientation(LinearLayout.VERTICAL);
        TextView title = new TextView(this);
        title.setText("SidePanel Lite");
        title.setTextColor(0xFFF4F4F5);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        titleBox.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText("Opaque 2-column panel · Minimal GPU load");
        subtitle.setTextColor(0xFFA1A1AA);
        subtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        titleBox.addView(subtitle);
        header.addView(titleBox, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        statusBadge = new TextView(this);
        statusBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        statusBadge.setPadding(dp(10), dp(5), dp(10), dp(5));
        header.addView(statusBadge);

        // 1. Service Card
        LinearLayout svcCard = addCard(root, "SERVICE (NO OVERLAY NOTIFICATION)");
        TextView svcInfo = makeBody("Uses solid opaque Accessibility Overlays (PixelFormat.OPAQUE) with no full-screen scrim and no persistent \"Displaying over other apps\" notification.");
        svcCard.addView(svcInfo);

        TextView openAccBtn = makeButton("Enable SidePanel Service", accentColor);
        openAccBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                } catch (Throwable t) {
                    Toast.makeText(MainActivity.this, "Open Settings → Accessibility → SidePanel Lite", Toast.LENGTH_LONG).show();
                }
            }
        });
        svcCard.addView(openAccBtn, marginTop(dp(10)));

        TextView reportBtn = makeButton("Show crash report", 0xFF2A2A2A);
        reportBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                final String report = CrashLog.report(MainActivity.this);
                new android.app.AlertDialog.Builder(MainActivity.this)
                        .setTitle("Crash report")
                        .setMessage(report)
                        .setPositiveButton("Copy", new android.content.DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(android.content.DialogInterface d, int which) {
                                android.content.ClipboardManager cm =
                                        (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                                cm.setPrimaryClip(android.content.ClipData.newPlainText("report", report));
                            }
                        })
                        .setNegativeButton("Close", null)
                        .show();
            }
        });
        svcCard.addView(reportBtn, marginTop(dp(8)));

        // 2. Apps & Floating Windows Card
        LinearLayout appsCard = addCard(root, "APPS & FLOATING WINDOWS");
        pinnedSummary = makeBody("");
        appsCard.addView(pinnedSummary);

        TextView manageAppsBtn = makeButton("Pinned, Recents & No-Panel Apps", accentColor);
        manageAppsBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, AppPickerActivity.class));
            }
        });
        appsCard.addView(manageAppsBtn, marginTop(dp(10)));

        addSwitchRow(appsCard, "Show Recent Apps", Prefs.isRecentEnabled(this), new OnBoolChange() {
            @Override public void onChange(boolean v) { Prefs.setRecentEnabled(MainActivity.this, v); }
        });

        addSliderRow(appsCard, "Recent Apps Count", 2, 10, Prefs.getRecentCount(this), " apps", new OnIntChange() {
            @Override public void onChange(int v) { Prefs.setRecentCount(MainActivity.this, v); }
        });

        addSwitchRow(appsCard, "Float Recent Apps if Set to Float", Prefs.isRecentUseFloatRule(this), new OnBoolChange() {
            @Override public void onChange(boolean v) { Prefs.setRecentUseFloatRule(MainActivity.this, v); }
        });

        addSwitchRow(appsCard, "More Apps Drawer Button", Prefs.isMoreAppsEnabled(this), new OnBoolChange() {
            @Override
            public void onChange(boolean v) {
                Prefs.setMoreAppsEnabled(MainActivity.this, v);
                if (!v) AppInfoCache.clearCache();
            }
        });

        // 3. Side Bar Card
        LinearLayout barCard = addCard(root, "SIDE BAR TRIGGER & POSITION");
        addSegmentedRow(barCard, "Open Panel On",
                new String[] { "Swipe", "Tap", "Both" },
                Prefs.getTriggerMode(this),
                new OnIntChange() {
                    @Override public void onChange(int idx) { Prefs.setTriggerMode(MainActivity.this, idx); }
                });

        addSegmentedRow(barCard, "Screen Edge",
                new String[] { "Right", "Left" },
                Prefs.getEdge(this),
                new OnIntChange() {
                    @Override public void onChange(int idx) { Prefs.setEdge(MainActivity.this, idx); }
                });

        addSliderRow(barCard, "Bar Vertical Position", 5, 95, Prefs.getBarPosPct(this), "%", new OnIntChange() {
            @Override public void onChange(int v) { Prefs.setBarPosPct(MainActivity.this, v); }
        });

        addSliderRow(barCard, "Bar Width (Thickness)", 4, 28, Prefs.getBarWidthDp(this), " dp", new OnIntChange() {
            @Override public void onChange(int v) { Prefs.setBarWidthDp(MainActivity.this, v); }
        });

        addSliderRow(barCard, "Bar Height (Length)", 40, 320, Prefs.getBarHeightDp(this), " dp", new OnIntChange() {
            @Override public void onChange(int v) { Prefs.setBarHeightDp(MainActivity.this, v); }
        });

        // 4. Panel & Icon Size Card
        LinearLayout panelCard = addCard(root, "2-COLUMN PANEL & ICONS");
        addSliderRow(panelCard, "Panel Width", 112, 260, Prefs.getPanelWidthDp(this), " dp", new OnIntChange() {
            @Override public void onChange(int v) { Prefs.setPanelWidthDp(MainActivity.this, v); }
        });

        addSliderRow(panelCard, "Panel Max Height", 30, 92, Prefs.getPanelMaxHeightPct(this), "%", new OnIntChange() {
            @Override public void onChange(int v) { Prefs.setPanelMaxHeightPct(MainActivity.this, v); }
        });

        addSliderRow(panelCard, "App Icon Size", 28, 68, Prefs.getIconSizeDp(this), " dp", new OnIntChange() {
            @Override public void onChange(int v) { Prefs.setIconSizeDp(MainActivity.this, v); }
        });

        addSwitchRow(panelCard, "Show App Labels", Prefs.isShowLabels(this), new OnBoolChange() {
            @Override public void onChange(boolean v) { Prefs.setShowLabels(MainActivity.this, v); }
        });

        // 5. Solid Colors Card
        LinearLayout colorCard = addCard(root, "COLORS (100% OPAQUE)");
        panelColorSwatch = addColorRow(colorCard, "Panel Color", Prefs.getPanelColor(this), new ColorPickerDialog.OnColorPicked() {
            @Override
            public void onPicked(int rgb) {
                Prefs.setPanelColor(MainActivity.this, rgb);
                setSwatchBg(panelColorSwatch, rgb);
            }
        });

        barColorSwatch = addColorRow(colorCard, "Side Bar Color", Prefs.getBarColor(this), new ColorPickerDialog.OnColorPicked() {
            @Override
            public void onPicked(int rgb) {
                Prefs.setBarColor(MainActivity.this, rgb);
                setSwatchBg(barColorSwatch, rgb);
            }
        });

        accentColorSwatch = addColorRow(colorCard, "App Accent Color", Prefs.getAccentColor(this), new ColorPickerDialog.OnColorPicked() {
            @Override
            public void onPicked(int rgb) {
                Prefs.setAccentColor(MainActivity.this, rgb);
                buildUi();
                refreshDynamicStates();
            }
        });

        // 6. MIUI 12.5 Enhanced (Android 11) Helpers
        LinearLayout miuiCard = addCard(root, "MIUI 12.5 ENHANCED (ANDROID 11)");
        boolean miuiApi = MiuiFreeformLauncher.isMiuiFreeformApiAvailable();
        TextView miuiStatus = makeBody(miuiApi
                ? "MIUI Freeform API detected. Hold any app in the panel or More Apps drawer (or mark it 'Float') to launch as a MIUI floating window.\n\nImportant for MIUI: enable Autostart and set Battery Saver to 'No restrictions' so MIUI keeps the Accessibility Service running."
                : "Standard Android mode detected (MIUI API not present). Floating apps will use Android Freeform mode.");
        miuiCard.addView(miuiStatus);

        LinearLayout miuiBtns = new LinearLayout(this);
        miuiBtns.setOrientation(LinearLayout.HORIZONTAL);
        miuiCard.addView(miuiBtns, marginTop(dp(10)));

        TextView autoStartBtn = makeButton("MIUI Autostart", 0xFF2A2A2A);
        autoStartBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openMiuiAutostart();
            }
        });
        LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        aLp.rightMargin = dp(8);
        miuiBtns.addView(autoStartBtn, aLp);

        TextView appInfoBtn = makeButton("Battery / App Info", 0xFF2A2A2A);
        appInfoBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + getPackageName()));
                startActivity(i);
            }
        });
        miuiBtns.addView(appInfoBtn, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
    }

    private void refreshDynamicStates() {
        boolean active = SidePanelService.isRunning(this);
        statusBadge.setText(active ? "ACTIVE" : "OFF");
        statusBadge.setTextColor(active ? 0xFFFFFFFF : 0xFFA1A1AA);
        statusBadge.setBackgroundColor(active ? accentColor : 0xFF2A2A2A);

        java.util.List<PinnedApp> pinned = Prefs.getPinnedApps(this);
        int floatCount = 0;
        for (PinnedApp a : pinned) if (a.openFloating) floatCount++;
        int hiddenCount = Prefs.getHiddenRecentApps(this).size();
        pinnedSummary.setText(pinned.size() + " pinned (" + floatCount + " default float), " + hiddenCount + " manually hidden from recents. Hold any app in the panel to float, or hold & drag pinned apps to reorder.");
    }

    private void openMiuiAutostart() {
        try {
            Intent i = new Intent();
            i.setComponent(new ComponentName("com.miui.securitycenter",
                    "com.miui.permcenter.autostart.AutoStartManagementActivity"));
            startActivity(i);
        } catch (Throwable t) {
            Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName()));
            startActivity(i);
        }
    }

    private interface OnIntChange { void onChange(int v); }
    private interface OnBoolChange { void onChange(boolean v); }

    private LinearLayout addCard(LinearLayout parent, String sectionTitle) {
        TextView h = new TextView(this);
        h.setText(sectionTitle);
        h.setTextColor(accentColor);
        h.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        h.setLetterSpacing(0.08f);
        LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        hLp.topMargin = dp(18);
        hLp.bottomMargin = dp(6);
        parent.addView(h, hLp);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFF1E1E1E);
        bg.setStroke(dp(1), 0xFF2B2B2B);
        card.setBackground(bg);
        int p = dp(14);
        card.setPadding(p, p, p, p);
        parent.addView(card, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        return card;
    }

    private TextView makeBody(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(0xFFB4B4BC);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tv.setLineSpacing(dp(2), 1f);
        return tv;
    }

    private TextView makeButton(String text, int bgColor) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(0xFFFFFFFF);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(12), dp(11), dp(12), dp(11));
        tv.setBackgroundColor(bgColor);
        return tv;
    }

    private void addSwitchRow(LinearLayout parent, String label, boolean initial, final OnBoolChange cb) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        parent.addView(row, marginTop(dp(10)));

        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextColor(0xFFE4E4E7);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        row.addView(tv, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        Switch sw = new Switch(this);
        sw.setChecked(initial);
        sw.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(android.widget.CompoundButton buttonView, boolean isChecked) {
                cb.onChange(isChecked);
            }
        });
        row.addView(sw);
    }

    private void addSliderRow(LinearLayout parent, final String label, final int min, int max, int initial, final String suffix, final OnIntChange cb) {
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        parent.addView(top, marginTop(dp(10)));

        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextColor(0xFFE4E4E7);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        top.addView(tv, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        final TextView valTv = new TextView(this);
        valTv.setText(initial + suffix);
        valTv.setTextColor(accentColor);
        valTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        top.addView(valTv);

        SeekBar sb = new SeekBar(this);
        sb.setMax(max - min);
        sb.setProgress(Math.max(0, initial - min));
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int v = min + progress;
                valTv.setText(v + suffix);
                if (fromUser) cb.onChange(v);
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        parent.addView(sb);
    }

    private void addSegmentedRow(LinearLayout parent, String label, String[] options, int selectedIdx, final OnIntChange cb) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextColor(0xFFE4E4E7);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        parent.addView(tv, marginTop(dp(6)));

        LinearLayout seg = new LinearLayout(this);
        seg.setOrientation(LinearLayout.HORIZONTAL);
        parent.addView(seg, marginTop(dp(6)));

        final TextView[] btns = new TextView[options.length];
        for (int i = 0; i < options.length; i++) {
            final int idx = i;
            TextView b = new TextView(this);
            b.setText(options[i]);
            b.setGravity(Gravity.CENTER);
            b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            b.setPadding(dp(8), dp(8), dp(8), dp(8));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            if (i < options.length - 1) lp.rightMargin = dp(6);
            seg.addView(b, lp);
            btns[i] = b;

            b.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    styleSegment(btns, idx);
                    cb.onChange(idx);
                }
            });
        }
        styleSegment(btns, selectedIdx);
    }

    private void styleSegment(TextView[] btns, int selectedIdx) {
        for (int i = 0; i < btns.length; i++) {
            boolean sel = (i == selectedIdx);
            btns[i].setTextColor(sel ? 0xFFFFFFFF : 0xFFA1A1AA);
            GradientDrawable d = new GradientDrawable();
            d.setColor(sel ? accentColor : 0xFF262626);
            d.setStroke(dp(1), sel ? accentColor : 0xFF3A3A3A);
            btns[i].setBackground(d);
        }
    }

    private View addColorRow(LinearLayout parent, final String label, final int currentColor, final ColorPickerDialog.OnColorPicked cb) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        parent.addView(row, marginTop(dp(10)));

        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextColor(0xFFE4E4E7);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        row.addView(tv, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        final View swatch = new View(this);
        setSwatchBg(swatch, currentColor);
        row.addView(swatch, new LinearLayout.LayoutParams(dp(44), dp(26)));

        row.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                int live = label.contains("Panel") ? Prefs.getPanelColor(MainActivity.this)
                        : (label.contains("Bar") ? Prefs.getBarColor(MainActivity.this)
                        : Prefs.getAccentColor(MainActivity.this));
                ColorPickerDialog.show(MainActivity.this, label, live, cb);
            }
        });
        return swatch;
    }

    private void setSwatchBg(View v, int color) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setStroke(dp(1), 0xFF525252);
        v.setBackground(d);
    }

    private LinearLayout.LayoutParams marginTop(int px) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = px;
        return lp;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
