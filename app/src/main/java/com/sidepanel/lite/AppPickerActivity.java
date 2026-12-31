package com.sidepanel.lite;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class AppPickerActivity extends Activity {

    private static final int TAB_ALL = 0;
    private static final int TAB_PINNED = 1;
    private static final int TAB_HIDDEN_RECENTS = 2;
    private static final int TAB_NO_PANEL = 3;

    private final List<PinnedApp> pinnedApps = new ArrayList<>();
    private final Set<String> hiddenRecents = new HashSet<>();
    private final Set<String> noPanelApps = new HashSet<>();
    private final List<AppInfoCache.AppEntry> allApps = new ArrayList<>();
    private final List<AppInfoCache.AppEntry> filteredApps = new ArrayList<>();
    private final Map<String, PinnedApp> pinnedMap = new HashMap<>();

    private AppAdapter adapter;
    private int accentColor;
    private String currentQuery = "";
    private int currentTab = TAB_ALL;
    private TextView[] tabBtns;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        accentColor = Prefs.getAccentColor(this);
        pinnedApps.addAll(Prefs.getPinnedApps(this));
        hiddenRecents.addAll(Prefs.getHiddenRecentApps(this));
        noPanelApps.addAll(Prefs.getNoPanelApps(this));
        rebuildPinnedMap();

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF141414);
        setContentView(root);

        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setBackgroundColor(0xFF1A1A1A);
        topBar.setPadding(dp(12), dp(14), dp(12), dp(14));
        root.addView(topBar);

        TextView back = new TextView(this);
        back.setText("←");
        back.setTextColor(0xFFF4F4F5);
        back.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        back.setPadding(dp(6), dp(2), dp(14), dp(2));
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        topBar.addView(back);

        TextView title = new TextView(this);
        title.setText("Apps, Float & Recent Filter");
        title.setTextColor(0xFFF4F4F5);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f);
        topBar.addView(title, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        // 4 Tabs: All | Pinned | Hide Recents | No Panel
        LinearLayout tabRow = new LinearLayout(this);
        tabRow.setOrientation(LinearLayout.HORIZONTAL);
        tabRow.setPadding(dp(14), dp(10), dp(14), dp(4));
        root.addView(tabRow);

        String[] tabNames = new String[] { "All Apps", "Pinned", "Hide Recents", "No Panel" };
        tabBtns = new TextView[4];
        for (int i = 0; i < 4; i++) {
            final int idx = i;
            TextView b = new TextView(this);
            b.setText(tabNames[i]);
            b.setGravity(Gravity.CENTER);
            b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            b.setPadding(dp(6), dp(8), dp(6), dp(8));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            if (i < 3) lp.rightMargin = dp(6);
            tabRow.addView(b, lp);
            tabBtns[i] = b;
            b.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    currentTab = idx;
                    styleTabs();
                    applyFilter();
                }
            });
        }
        styleTabs();

        TextView hint = new TextView(this);
        hint.setText("Tap an app to pin/unpin. In 'Hide from Recents', tap apps to hide them from Recent Apps (keyboards & sharing menus are auto-hidden). In 'No Panel', tap apps (e.g. video players) where the side bar should not show.");
        hint.setTextColor(0xFFA1A1AA);
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        hint.setPadding(dp(16), dp(6), dp(16), dp(6));
        root.addView(hint);

        EditText search = new EditText(this);
        search.setHint("Search apps...");
        search.setHintTextColor(0xFF71717A);
        search.setTextColor(0xFFF4F4F5);
        search.setSingleLine(true);
        search.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        search.setBackground(boxBg(0xFF1F1F1F, 0xFF333333));
        search.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        sLp.setMargins(dp(14), dp(4), dp(14), dp(10));
        root.addView(search, sLp);

        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override
            public void afterTextChanged(Editable s) {
                currentQuery = s.toString().trim().toLowerCase();
                applyFilter();
            }
        });

        ListView listView = new ListView(this);
        listView.setDividerHeight(dp(1));
        listView.setDivider(new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[] { 0xFF222222, 0xFF222222 }));
        adapter = new AppAdapter();
        listView.setAdapter(adapter);
        root.addView(listView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        List<AppInfoCache.AppEntry> cached = AppInfoCache.getCachedLaunchableApps();
        if (cached != null) {
            allApps.addAll(cached);
            applyFilter();
        } else {
            new Thread(new Runnable() {
                @Override
                public void run() {
                    final List<AppInfoCache.AppEntry> loaded = AppInfoCache.loadLaunchableApps(AppPickerActivity.this);
                    new Handler(Looper.getMainLooper()).post(new Runnable() {
                        @Override
                        public void run() {
                            if (isFinishing() || isDestroyed()) return;
                            allApps.clear();
                            allApps.addAll(loaded);
                            applyFilter();
                        }
                    });
                }
            }).start();
        }
    }

    private void styleTabs() {
        for (int i = 0; i < tabBtns.length; i++) {
            boolean sel = (i == currentTab);
            tabBtns[i].setTextColor(sel ? 0xFFFFFFFF : 0xFFA1A1AA);
            tabBtns[i].setBackground(boxBg(sel ? accentColor : 0xFF262626, sel ? accentColor : 0xFF3F3F46));
        }
    }

    private void rebuildPinnedMap() {
        pinnedMap.clear();
        for (PinnedApp a : pinnedApps) pinnedMap.put(a.packageName, a);
    }

    private void applyFilter() {
        filteredApps.clear();
        if (currentTab == TAB_PINNED) {
            for (PinnedApp pa : pinnedApps) {
                String label = AppInfoCache.getLabel(this, pa.packageName);
                if (matchesQuery(label, pa.packageName)) {
                    filteredApps.add(new AppInfoCache.AppEntry(pa.packageName, label));
                }
            }
        } else if (currentTab == TAB_HIDDEN_RECENTS) {
            // Show currently hidden apps first, then all others
            for (AppInfoCache.AppEntry e : allApps) {
                if (hiddenRecents.contains(e.packageName) && matchesQuery(e.label, e.packageName)) {
                    filteredApps.add(e);
                }
            }
            for (AppInfoCache.AppEntry e : allApps) {
                if (!hiddenRecents.contains(e.packageName) && matchesQuery(e.label, e.packageName)) {
                    filteredApps.add(e);
                }
            }
        } else if (currentTab == TAB_NO_PANEL) {
            // Selected apps first, then all others
            for (AppInfoCache.AppEntry e : allApps) {
                if (noPanelApps.contains(e.packageName) && matchesQuery(e.label, e.packageName)) {
                    filteredApps.add(e);
                }
            }
            for (AppInfoCache.AppEntry e : allApps) {
                if (!noPanelApps.contains(e.packageName) && matchesQuery(e.label, e.packageName)) {
                    filteredApps.add(e);
                }
            }
        } else {
            for (PinnedApp pa : pinnedApps) {
                String label = AppInfoCache.getLabel(this, pa.packageName);
                if (matchesQuery(label, pa.packageName)) {
                    filteredApps.add(new AppInfoCache.AppEntry(pa.packageName, label));
                }
            }
            for (AppInfoCache.AppEntry e : allApps) {
                if (pinnedMap.containsKey(e.packageName)) continue;
                if (matchesQuery(e.label, e.packageName)) {
                    filteredApps.add(e);
                }
            }
        }
        adapter.notifyDataSetChanged();
    }

    private boolean matchesQuery(String label, String pkg) {
        return currentQuery.isEmpty()
                || label.toLowerCase().contains(currentQuery)
                || pkg.toLowerCase().contains(currentQuery);
    }

    private void savePinnedAndRefresh() {
        rebuildPinnedMap();
        Prefs.savePinnedApps(this, pinnedApps);
        applyFilter();
    }

    private final class AppAdapter extends BaseAdapter {
        @Override public int getCount() { return filteredApps.size(); }
        @Override public Object getItem(int pos) { return filteredApps.get(pos); }
        @Override public long getItemId(int pos) { return pos; }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            final AppInfoCache.AppEntry entry = filteredApps.get(position);
            final PinnedApp pinned = pinnedMap.get(entry.packageName);
            final boolean isHidden = hiddenRecents.contains(entry.packageName);
            final boolean isAutoHidden = AppInfoCache.isAutoExcludedRecent(AppPickerActivity.this, entry.packageName);

            LinearLayout row = new LinearLayout(AppPickerActivity.this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(14), dp(10), dp(14), dp(10));

            final boolean noPanel = noPanelApps.contains(entry.packageName);
            if (currentTab == TAB_NO_PANEL) {
                row.setBackgroundColor(noPanel ? 0xFF1F1C1C : 0xFF141414);
            } else if (currentTab == TAB_HIDDEN_RECENTS) {
                row.setBackgroundColor((isHidden || isAutoHidden) ? 0xFF1F1C1C : 0xFF141414);
            } else {
                row.setBackgroundColor(pinned != null ? 0xFF1C1F1F : 0xFF141414);
            }

            ImageView icon = new ImageView(AppPickerActivity.this);
            Bitmap bmp = AppInfoCache.getIcon(AppPickerActivity.this, entry.packageName, dp(36));
            if (bmp != null) icon.setImageBitmap(bmp);
            LinearLayout.LayoutParams iLp = new LinearLayout.LayoutParams(dp(36), dp(36));
            iLp.rightMargin = dp(12);
            row.addView(icon, iLp);

            LinearLayout textCol = new LinearLayout(AppPickerActivity.this);
            textCol.setOrientation(LinearLayout.VERTICAL);
            TextView name = new TextView(AppPickerActivity.this);
            name.setText(entry.label);
            name.setTextColor(0xFFF4F4F5);
            name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            textCol.addView(name);

            TextView sub = new TextView(AppPickerActivity.this);
            if (currentTab == TAB_NO_PANEL) {
                sub.setText(noPanel ? "Side bar hidden in this app" : "Side bar shown");
                sub.setTextColor(noPanel ? accentColor : 0xFF71717A);
            } else if (currentTab == TAB_HIDDEN_RECENTS) {
                if (isAutoHidden) {
                    sub.setText("Auto-hidden (keyboard / share menu)");
                    sub.setTextColor(0xFFA1A1AA);
                } else if (isHidden) {
                    sub.setText("Hidden from Recent Apps");
                    sub.setTextColor(accentColor);
                } else {
                    sub.setText("Shown in Recent Apps");
                    sub.setTextColor(0xFF71717A);
                }
            } else {
                sub.setText(pinned != null ? (pinned.openFloating ? "Pinned · Floating window" : "Pinned · Normal") : "Not pinned");
                sub.setTextColor(pinned != null ? accentColor : 0xFF71717A);
            }
            sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            textCol.addView(sub);

            row.addView(textCol, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            if (currentTab == TAB_NO_PANEL) {
                TextView chip = new TextView(AppPickerActivity.this);
                chip.setText(noPanel ? "Hidden ✓" : "Shown");
                chip.setTextColor(noPanel ? 0xFFFFFFFF : 0xFFA1A1AA);
                chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
                chip.setPadding(dp(10), dp(6), dp(10), dp(6));
                chip.setBackground(boxBg(noPanel ? accentColor : 0xFF262626,
                        noPanel ? accentColor : 0xFF3F3F46));
                row.addView(chip);

                row.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        if (!noPanelApps.remove(entry.packageName)) noPanelApps.add(entry.packageName);
                        Prefs.saveNoPanelApps(AppPickerActivity.this, noPanelApps);
                        applyFilter();
                    }
                });
            } else if (currentTab == TAB_HIDDEN_RECENTS) {
                TextView hideChip = new TextView(AppPickerActivity.this);
                hideChip.setText(isAutoHidden ? "Auto" : (isHidden ? "Hidden ✓" : "Visible"));
                hideChip.setTextColor((isHidden || isAutoHidden) ? 0xFFFFFFFF : 0xFFA1A1AA);
                hideChip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
                hideChip.setPadding(dp(10), dp(6), dp(10), dp(6));
                hideChip.setBackground(boxBg(isHidden ? accentColor : 0xFF262626,
                        isHidden ? accentColor : 0xFF3F3F46));
                row.addView(hideChip);

                row.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        if (isAutoHidden) return;
                        if (hiddenRecents.contains(entry.packageName)) {
                            hiddenRecents.remove(entry.packageName);
                        } else {
                            hiddenRecents.add(entry.packageName);
                        }
                        Prefs.saveHiddenRecentApps(AppPickerActivity.this, hiddenRecents);
                        applyFilter();
                    }
                });
            } else {
                if (pinned != null) {
                    final int idx = pinnedApps.indexOf(pinned);
                    TextView up = makeMiniBtn("↑", idx > 0);
                    up.setOnClickListener(new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            if (idx > 0) {
                                PinnedApp p = pinnedApps.remove(idx);
                                pinnedApps.add(idx - 1, p);
                                savePinnedAndRefresh();
                            }
                        }
                    });
                    LinearLayout.LayoutParams uLp = new LinearLayout.LayoutParams(dp(30), dp(30));
                    uLp.rightMargin = dp(4);
                    row.addView(up, uLp);

                    TextView down = makeMiniBtn("↓", idx < pinnedApps.size() - 1);
                    down.setOnClickListener(new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            if (idx < pinnedApps.size() - 1) {
                                PinnedApp p = pinnedApps.remove(idx);
                                pinnedApps.add(idx + 1, p);
                                savePinnedAndRefresh();
                            }
                        }
                    });
                    LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(dp(30), dp(30));
                    dLp.rightMargin = dp(8);
                    row.addView(down, dLp);

                    TextView floatChip = new TextView(AppPickerActivity.this);
                    floatChip.setText(pinned.openFloating ? "Float ✓" : "Normal");
                    floatChip.setTextColor(pinned.openFloating ? 0xFFFFFFFF : 0xFFA1A1AA);
                    floatChip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
                    floatChip.setPadding(dp(10), dp(6), dp(10), dp(6));
                    floatChip.setBackground(boxBg(pinned.openFloating ? accentColor : 0xFF262626,
                            pinned.openFloating ? accentColor : 0xFF3F3F46));
                    floatChip.setOnClickListener(new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            pinned.openFloating = !pinned.openFloating;
                            savePinnedAndRefresh();
                        }
                    });
                    row.addView(floatChip);
                }

                row.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        if (pinned != null) {
                            pinnedApps.remove(pinned);
                        } else {
                            pinnedApps.add(new PinnedApp(entry.packageName, false));
                        }
                        savePinnedAndRefresh();
                    }
                });
            }

            return row;
        }
    }

    private TextView makeMiniBtn(String txt, boolean enabled) {
        TextView tv = new TextView(this);
        tv.setText(txt);
        tv.setTextColor(enabled ? 0xFFE4E4E7 : 0xFF52525B);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        tv.setGravity(Gravity.CENTER);
        tv.setBackground(boxBg(0xFF262626, 0xFF3F3F46));
        return tv;
    }

    private GradientDrawable boxBg(int fill, int stroke) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setStroke(dp(1), stroke);
        return d;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
