package com.sidepanel.lite;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

public final class ColorPickerDialog {

    public interface OnColorPicked {
        void onPicked(int argb);
    }

    private static final int[] PRESETS = new int[] {
        0xE61C1C1C, 0xCC0D9488, 0xE6141414, 0xCC262626,
        0xE6F4F4F5, 0xCC14B8A6, 0xCC22C55E, 0xCCF59E0B,
        0xCCEF4444, 0xCCA855F7, 0xCCEC4899, 0xCC737373
    };

    public static void show(Context ctx, String title, int initialColor, final boolean allowAlpha, final OnColorPicked callback) {
        final int[] colorState = new int[] { allowAlpha ? initialColor : (0xFF000000 | (initialColor & 0x00FFFFFF)) };
        final boolean[] updatingHex = new boolean[] { false };

        ScrollView scroll = new ScrollView(ctx);
        scroll.setBackgroundColor(0xFF1A1A1A);

        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(ctx, 18);
        root.setPadding(pad, pad, pad, pad);
        scroll.addView(root);

        // Preview bar + hex input
        LinearLayout topRow = new LinearLayout(ctx);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        root.addView(topRow);

        final View preview = new View(ctx);
        LinearLayout.LayoutParams prevLp = new LinearLayout.LayoutParams(dp(ctx, 52), dp(ctx, 40));
        prevLp.rightMargin = dp(ctx, 12);
        preview.setLayoutParams(prevLp);
        topRow.addView(preview);

        final EditText hexInput = new EditText(ctx);
        hexInput.setTextColor(0xFFF4F4F5);
        hexInput.setHintTextColor(0xFF737373);
        hexInput.setHint(allowAlpha ? "#AARRGGBB" : "#RRGGBB");
        hexInput.setSingleLine(true);
        hexInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        GradientDrawable hexBg = new GradientDrawable();
        hexBg.setColor(0xFF262626);
        hexBg.setCornerRadius(dp(ctx, 8));
        hexBg.setStroke(dp(ctx, 1), 0xFF3A3A3A);
        hexInput.setBackground(hexBg);
        hexInput.setPadding(dp(ctx, 10), dp(ctx, 8), dp(ctx, 10), dp(ctx, 8));
        LinearLayout.LayoutParams hexLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        hexInput.setLayoutParams(hexLp);
        topRow.addView(hexInput);

        // Swatches (2 rows of 6)
        LinearLayout swContainer = new LinearLayout(ctx);
        swContainer.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams swcLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        swcLp.topMargin = dp(ctx, 14);
        swContainer.setLayoutParams(swcLp);
        root.addView(swContainer);

        final SeekBar[] bars = new SeekBar[4];
        final TextView[] labels = new TextView[4];

        final Runnable refreshUi = new Runnable() {
            @Override
            public void run() {
                int c = colorState[0];
                GradientDrawable d = new GradientDrawable();
                d.setColor(c);
                d.setCornerRadius(dp(ctx, 8));
                d.setStroke(dp(ctx, 1), 0xFF525252);
                preview.setBackground(d);

                if (!updatingHex[0]) {
                    updatingHex[0] = true;
                    String h = allowAlpha
                            ? String.format("#%08X", c)
                            : String.format("#%06X", (0x00FFFFFF & c));
                    hexInput.setText(h);
                    hexInput.setSelection(h.length());
                    updatingHex[0] = false;
                }
                int a = Color.alpha(c);
                int r = Color.red(c);
                int g = Color.green(c);
                int b = Color.blue(c);
                if (bars[0] != null) { bars[0].setProgress(a); labels[0].setText("Opacity: " + Math.round(a * 100f / 255f) + "%"); }
                bars[1].setProgress(r); labels[1].setText("Red: " + r);
                bars[2].setProgress(g); labels[2].setText("Green: " + g);
                bars[3].setProgress(b); labels[3].setText("Blue: " + b);
            }
        };

        for (int row = 0; row < 2; row++) {
            LinearLayout swRow = new LinearLayout(ctx);
            swRow.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            rLp.bottomMargin = dp(ctx, 8);
            swRow.setLayoutParams(rLp);
            swContainer.addView(swRow);

            for (int col = 0; col < 6; col++) {
                final int preset = allowAlpha ? PRESETS[row * 6 + col] : (0xFF000000 | (PRESETS[row * 6 + col] & 0x00FFFFFF));
                View swatch = new View(ctx);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(ctx, 30), 1f);
                lp.rightMargin = (col < 5) ? dp(ctx, 6) : 0;
                swatch.setLayoutParams(lp);
                GradientDrawable gd = new GradientDrawable();
                gd.setColor(preset);
                gd.setCornerRadius(dp(ctx, 6));
                gd.setStroke(dp(ctx, 1), 0xFF525252);
                swatch.setBackground(gd);
                swatch.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        colorState[0] = preset;
                        refreshUi.run();
                    }
                });
                swRow.addView(swatch);
            }
        }

        // Sliders
        for (int idx = allowAlpha ? 0 : 1; idx < 4; idx++) {
            final int channel = idx;
            TextView tv = new TextView(ctx);
            tv.setTextColor(0xFFD4D4D8);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            tLp.topMargin = dp(ctx, 8);
            tv.setLayoutParams(tLp);
            root.addView(tv);
            labels[idx] = tv;

            SeekBar sb = new SeekBar(ctx);
            sb.setMax(255);
            root.addView(sb);
            bars[idx] = sb;

            sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                    if (!fromUser) return;
                    int a = allowAlpha ? (channel == 0 ? progress : Color.alpha(colorState[0])) : 255;
                    int r = channel == 1 ? progress : Color.red(colorState[0]);
                    int g = channel == 2 ? progress : Color.green(colorState[0]);
                    int b = channel == 3 ? progress : Color.blue(colorState[0]);
                    colorState[0] = Color.argb(a, r, g, b);
                    refreshUi.run();
                }
                @Override public void onStartTrackingTouch(SeekBar seekBar) {}
                @Override public void onStopTrackingTouch(SeekBar seekBar) {}
            });
        }

        hexInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override
            public void afterTextChanged(Editable s) {
                if (updatingHex[0]) return;
                String txt = s.toString().trim();
                if (!txt.startsWith("#")) txt = "#" + txt;
                if (txt.length() == 7 || (allowAlpha && txt.length() == 9)) {
                    try {
                        int parsed = Color.parseColor(txt);
                        if (!allowAlpha) parsed = 0xFF000000 | (parsed & 0x00FFFFFF);
                        colorState[0] = parsed;
                        updatingHex[0] = true;
                        refreshUi.run();
                        updatingHex[0] = false;
                    } catch (Throwable ignored) {
                    }
                }
            }
        });

        refreshUi.run();

        AlertDialog dialog = new AlertDialog.Builder(ctx, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(title)
                .setView(scroll)
                .setPositiveButton("Apply", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        callback.onPicked(colorState[0]);
                    }
                })
                .setNegativeButton("Cancel", null)
                .create();
        dialog.show();
    }

    private static int dp(Context ctx, int dp) {
        return Math.round(dp * ctx.getResources().getDisplayMetrics().density);
    }
}
