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
import java.util.List;
import java.util.Map;

public final class AppPickerActivity extends Activity {

    private final List<PinnedApp> pinnedApps = new ArrayList<>();
    private final List<AppInfoCache.AppEntry> allApps = new ArrayList<>();
    private final List<AppInfoCache.AppEntry> filteredApps = new ArrayList<>();
    private final Map<String, PinnedApp> pinnedMap = new HashMap<>();

    private AppAdapter adapter;
    private int accentColor;
    private String currentQuery = "";
    private boolean showPinnedOnly = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        accentColor = Prefs.getAccentColor(this);
        pinnedApps.addAll(Prefs.getPinnedApps(this));
        rebuildPinnedMap();

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF141414);
        setContentView(root);

        // Top bar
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
        title.setText("Pinned Apps & Floating Mode");
        title.setTextColor(0xFFF4F4F5);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        topBar.addView(title, tLp);

        final TextView filterBtn = new TextView(this);
        filterBtn.setText("Pinned");
        filterBtn.setTextColor(0xFFE4E4E7);
        filterBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        filterBtn.setPadding(dp(10), dp(6), dp(10), dp(6));
        filterBtn.setBackground(pillBg(0xFF2A2A2A, 0xFF3F3F46));
        filterBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showPinnedOnly = !showPinnedOnly;
                filterBtn.setBackground(pillBg(showPinnedOnly ? accentColor : 0xFF2A2A2A,
                        showPinnedOnly ? accentColor : 0xFF3F3F46));
                applyFilter();
            }
        });
        topBar.addView(filterBtn);

        // Helper hint
        TextView hint = new TextView(this);
        hint.setText("Tap an app to pin/unpin. Toggle 'Float' to open as a MIUI floating window. Hold & drag icons directly inside the side panel (or use ↑↓ here) to reorder.");
        hint.setTextColor(0xFFA1A1AA);
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        hint.setPadding(dp(16), dp(10), dp(16), dp(6));
        root.addView(hint);

        // Search input
        EditText search = new EditText(this);
        search.setHint("Search apps...");
        search.setHintTextColor(0xFF71717A);
        search.setTextColor(0xFFF4F4F5);
        search.setSingleLine(true);
        search.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        search.setBackground(pillBg(0xFF1F1F1F, 0xFF333333));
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

        // Load installed apps off UI thread
        new Thread(new Runnable() {
            @Override
            public void run() {
                final List<AppInfoCache.AppEntry> loaded = AppInfoCache.loadLaunchableApps(AppPickerActivity.this);
                new Handler(Looper.getMainLooper()).post(new Runnable() {
                    @Override
                    public void run() {
                        allApps.clear();
                        allApps.addAll(loaded);
                        applyFilter();
                    }
                });
            }
        }).start();
    }

    private void rebuildPinnedMap() {
        pinnedMap.clear();
        for (PinnedApp a : pinnedApps) pinnedMap.put(a.packageName, a);
    }

    private void applyFilter() {
        filteredApps.clear();
        if (showPinnedOnly) {
            for (PinnedApp pa : pinnedApps) {
                String label = AppInfoCache.getLabel(this, pa.packageName);
                if (currentQuery.isEmpty() || label.toLowerCase().contains(currentQuery)
                        || pa.packageName.toLowerCase().contains(currentQuery)) {
                    filteredApps.add(new AppInfoCache.AppEntry(pa.packageName, label));
                }
            }
        } else {
            // Show pinned apps first in their exact custom order, then unpinned apps alphabetically
            for (PinnedApp pa : pinnedApps) {
                String label = AppInfoCache.getLabel(this, pa.packageName);
                if (currentQuery.isEmpty() || label.toLowerCase().contains(currentQuery)
                        || pa.packageName.toLowerCase().contains(currentQuery)) {
                    filteredApps.add(new AppInfoCache.AppEntry(pa.packageName, label));
                }
            }
            for (AppInfoCache.AppEntry e : allApps) {
                if (pinnedMap.containsKey(e.packageName)) continue;
                if (currentQuery.isEmpty() || e.label.toLowerCase().contains(currentQuery)
                        || e.packageName.toLowerCase().contains(currentQuery)) {
                    filteredApps.add(e);
                }
            }
        }
        adapter.notifyDataSetChanged();
    }

    private void saveAndRefresh() {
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

            LinearLayout row = new LinearLayout(AppPickerActivity.this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(14), dp(10), dp(14), dp(10));
            row.setBackgroundColor(pinned != null ? 0xFF1C1F1F : 0xFF141414);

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
            sub.setText(pinned != null ? (pinned.openFloating ? "Pinned · Floating window" : "Pinned · Normal") : "Not pinned");
            sub.setTextColor(pinned != null ? accentColor : 0xFF71717A);
            sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            textCol.addView(sub);

            row.addView(textCol, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            if (pinned != null) {
                // Reorder up / down buttons
                final int idx = pinnedApps.indexOf(pinned);
                TextView up = makeMiniBtn("↑");
                up.setAlpha(idx > 0 ? 1f : 0.3f);
                up.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        if (idx > 0) {
                            PinnedApp p = pinnedApps.remove(idx);
                            pinnedApps.add(idx - 1, p);
                            saveAndRefresh();
                        }
                    }
                });
                LinearLayout.LayoutParams uLp = new LinearLayout.LayoutParams(dp(30), dp(30));
                uLp.rightMargin = dp(4);
                row.addView(up, uLp);

                TextView down = makeMiniBtn("↓");
                down.setAlpha(idx < pinnedApps.size() - 1 ? 1f : 0.3f);
                down.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        if (idx < pinnedApps.size() - 1) {
                            PinnedApp p = pinnedApps.remove(idx);
                            pinnedApps.add(idx + 1, p);
                            saveAndRefresh();
                        }
                    }
                });
                LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(dp(30), dp(30));
                dLp.rightMargin = dp(8);
                row.addView(down, dLp);

                // Floating window toggle chip
                TextView floatChip = new TextView(AppPickerActivity.this);
                floatChip.setText(pinned.openFloating ? "Float ✓" : "Normal");
                floatChip.setTextColor(pinned.openFloating ? 0xFFFFFFFF : 0xFFA1A1AA);
                floatChip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
                floatChip.setPadding(dp(10), dp(6), dp(10), dp(6));
                floatChip.setBackground(pillBg(pinned.openFloating ? accentColor : 0xFF262626,
                        pinned.openFloating ? accentColor : 0xFF3F3F46));
                floatChip.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        pinned.openFloating = !pinned.openFloating;
                        saveAndRefresh();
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
                    saveAndRefresh();
                }
            });

            return row;
        }
    }

    private TextView makeMiniBtn(String txt) {
        TextView tv = new TextView(this);
        tv.setText(txt);
        tv.setTextColor(0xFFE4E4E7);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        tv.setGravity(Gravity.CENTER);
        tv.setBackground(pillBg(0xFF262626, 0xFF3F3F46));
        return tv;
    }

    private GradientDrawable pillBg(int fill, int stroke) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(8));
        d.setStroke(dp(1), stroke);
        return d;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
