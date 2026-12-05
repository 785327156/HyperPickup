package io.github.okaidev.pickupcode;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

/** Independent liquid-glass style controls for desktop and negative-screen widgets. */
public final class WidgetAppearanceActivity extends Activity {
    private String scope = WidgetAppearancePrefs.DESKTOP;
    private UiKit.Palette palette;
    private LinearLayout root;
    private LinearLayout selector;
    private TextView preview;
    private int textColor;
    private int glassColor;

    @Override protected void onCreate(Bundle state) {
        UiKit.applyTheme(this);
        super.onCreate(state);
        palette = UiKit.palette(this);
        loadColors();
        build();
    }

    private void loadColors() {
        glassColor = WidgetAppearancePrefs.glassColor(this, scope);
        if (glassColor == 0) {
            String theme = WidgetAppearancePrefs.DESKTOP.equals(scope)
                    && "legacy".equals(WidgetAppearancePrefs.theme(this, scope))
                    ? WidgetPrefs.theme(this) : WidgetAppearancePrefs.theme(this, scope);
            boolean light = "light".equals(theme) || ("system".equals(theme)
                    && (getResources().getConfiguration().uiMode
                    & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                    != android.content.res.Configuration.UI_MODE_NIGHT_YES);
            glassColor = light ? 0xFFE5EBF2 : 0xFF202A38;
        }
        textColor = WidgetAppearancePrefs.textColor(this, scope);
        if (textColor == 0) {
            if (WidgetAppearancePrefs.DESKTOP.equals(scope)
                    && "legacy".equals(WidgetAppearancePrefs.theme(this, scope))) {
                textColor = "light".equals(WidgetPrefs.theme(this)) ? 0xFF1C1C1E : 0xFFFFFFFF;
            } else {
                // Preview must stay readable on the chosen glass: dark glass keeps white text,
                // light glass switches to dark ink, matching the widget's own row colours.
                textColor = luminance(glassColor) > 0.55f ? 0xFF1C1C1E : 0xFFFFFFFF;
            }
        }
    }

    private static float luminance(int color) {
        return (0.2126f * Color.red(color) + 0.7152f * Color.green(color) + 0.0722f * Color.blue(color)) / 255f;
    }

    private void build() {
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(16), dp(18), dp(24));
        root.setBackgroundColor(UiKit.pageBgColor(this));

        // v4.9.0：整页包进 ScrollView——预览被字号 / 内容撑大后，下方控件不再被
        // 推出屏幕或遮挡，改为页面可滚动查看（此前直接 setContentView(root)，
        // 小屏 / 大字号下底部的颜色与滑杆会被截断）。
        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setFillViewport(true);
        scroll.addView(root);
        setContentView(scroll);

        TextView title = UiKit.text(this, "外观", 22, palette.label);
        title.setTypeface(null, Typeface.BOLD);
        root.addView(title);
        root.addView(UiKit.text(this,
                "桌面与负一屏分别保存样式。液态玻璃是兼容性近似效果，不使用壁纸实时模糊。",
                13, palette.muteInk));

        selector = new LinearLayout(this);
        selector.setOrientation(LinearLayout.HORIZONTAL);
        root.addView(selector, lp(0, 12));
        addSelector();

        preview = UiKit.text(this, "待取\n99-9-1234\nXX小区快递驿站", 18, textColor);
        preview.setGravity(Gravity.CENTER);
        preview.setPadding(dp(18), dp(24), dp(18), dp(24));
        // 预览最小高度：字号小时不至于太扁，放大时随内容自然撑高（页面可滚动）
        preview.setMinimumHeight(dp(132));
        root.addView(preview, lp(0, 16));
        applyPreview();

        // 0.6.0：皮肤选择（磨砂 / 玻璃 / 液态）。透明度与高光在未手动设置时跟随皮肤默认值。
        root.addView(UiKit.text(this, "皮肤", 14, palette.label), lp(0, 10));
        String[] skinIds = {WidgetAppearancePrefs.SKIN_FROSTED,
                WidgetAppearancePrefs.SKIN_GLASS, WidgetAppearancePrefs.SKIN_LIQUID};
        String[] skinLabels = {"磨砂", "玻璃", "液态"};
        String curSkin = WidgetAppearancePrefs.skin(this, scope);
        LinearLayout skinRow = new LinearLayout(this);
        skinRow.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < skinIds.length; i++) {
            final String id = skinIds[i];
            boolean on = id.equals(curSkin);
            TextView chip = new TextView(this);
            chip.setText(skinLabels[i]);
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(dp(4), dp(10), dp(4), dp(10));
            chip.setTextColor(on ? UiKit.inkOn(palette.accent) : palette.accentInk);
            chip.setBackground(UiKit.bg(on ? palette.accent : palette.chipBg, this, 12));
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            clp.setMargins(i == 0 ? 0 : dp(8), 0, 0, 0);
            chip.setLayoutParams(clp);
            chip.setOnClickListener(v -> {
                WidgetAppearancePrefs.setSkin(this, scope, id);
                build();
                updateWidgets();
            });
            skinRow.addView(chip);
        }
        root.addView(skinRow, lp(0, 6));

        int font = WidgetAppearancePrefs.fontSp(this, scope);
        addSlider("字号（sp）", 12, 24, font < 0 ? 17 : font, v -> {
            WidgetAppearancePrefs.setFontSp(this, scope, v);
            preview.setTextSize(v);
            updateWidgets();
        });
        addPresets();
        addColors("文字颜色", new int[]{0xFFFFFFFF, 0xFF202124, 0xFFFFD166, 0xFF8ED1FC, 0xFFC6A8FF}, true);
        addColors("玻璃底色", new int[]{0xFF202A38, 0xFF34495E, 0xFF45345C, 0xFF234B45, 0xFF263238}, false);
        addCustomColorRow("自定义文字 HEX", true);
        addCustomColorRow("自定义玻璃 HEX", false);
        int alpha = WidgetAppearancePrefs.glassAlpha(this, scope);
        int skinAlpha = WidgetAppearancePrefs.defaultAlphaForSkin(WidgetAppearancePrefs.skin(this, scope));
        addSlider("背景透明度（%）", 20, 90, alpha < 0 ? skinAlpha : alpha, v -> {
            WidgetAppearancePrefs.setGlassAlpha(this, scope, v); updateWidgets();
        });
        addSlider("高光强度（%）", 0, 100, WidgetAppearancePrefs.highlight(this, scope), v -> {
            WidgetAppearancePrefs.setHighlight(this, scope, v); updateWidgets();
        });
        addSlider("圆角半径（dp）", 12, 32, WidgetAppearancePrefs.radius(this, scope), v -> {
            WidgetAppearancePrefs.setRadius(this, scope, v); updateWidgets();
        });

        Button reset = new Button(this);
        reset.setText("恢复当前组件默认样式");
        reset.setOnClickListener(v -> {
            WidgetAppearancePrefs.reset(this, scope);
            loadColors();
            build();
            updateWidgets();
        });
        root.addView(reset, lp(0, 18));
    }

    private void addSelector() {
        selector.removeAllViews();
        addChoice(selector, "桌面组件", WidgetAppearancePrefs.DESKTOP.equals(scope),
                () -> switchScope(WidgetAppearancePrefs.DESKTOP));
        addChoice(selector, "负一屏", WidgetAppearancePrefs.NEGATIVE.equals(scope),
                () -> switchScope(WidgetAppearancePrefs.NEGATIVE));
    }

    private void switchScope(String next) {
        scope = next;
        loadColors();
        build();
    }

    // ==================== 玻璃预设（v4.9.0） ====================

    /** 预设：{名称, 玻璃底色, 文字色, 透明度%, 高光%, 圆角dp}——写入当前 scope，可再微调。 */
    private static final Object[][] GLASS_PRESETS = {
            {"冰川", 0xFFD6E6F5, 0xFF10243C, 55, 55, 22},
            {"云雾", 0xFFEDF1F5, 0xFF26303E, 45, 60, 18},
            {"琥珀", 0xFFF6E3C5, 0xFF3A2A10, 60, 45, 20},
            {"薄暮", 0xFF2A2340, 0xFFE8E2FF, 78, 40, 26},
            {"曜石", 0xFF14161C, 0xFFF2F5FA, 82, 30, 24},
            {"松石", 0xFFDFF0E7, 0xFF143D33, 50, 50, 20},
    };

    /** 一排玻璃质感预设圆片：点按即写入当前 scope 的全套参数（字号保留用户当前值）。 */
    private void addPresets() {
        root.addView(UiKit.text(this, "玻璃预设", 14, palette.label), lp(0, 5));
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        for (Object[] preset : GLASS_PRESETS) {
            String name = (String) preset[0];
            int glass = (Integer) preset[1];
            int ink = (Integer) preset[2];
            int alpha = (Integer) preset[3];
            int hi = (Integer) preset[4];
            int radius = (Integer) preset[5];

            TextView chip = new TextView(this);
            chip.setText(name);
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            chip.setTextColor(ink);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(dp(2), dp(10), dp(2), dp(10));

            // 预览同款玻璃质感：按预设参数现画一块小玻璃
            int top = blend(glass, Color.WHITE, hi);
            GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{top, glass});
            g.setCornerRadius(dp(Math.max(10, radius - 6)));
            g.setStroke(dp(1), 0x66FFFFFF);
            g.setAlpha(alpha * 255 / 100);
            chip.setBackground(g);
            chip.setOnClickListener(v -> applyPreset(glass, ink, alpha, hi, radius));
            row.addView(chip, new LinearLayout.LayoutParams(0, dp(46), 1f));
        }
        root.addView(row);
        root.addView(UiKit.text(this,
                "点预设一键套用当前组件（字号保留）；套用后仍可微调",
                11, palette.muteInk), lp(0, 0));
    }

    private void applyPreset(int glass, int ink, int alpha, int hi, int radius) {
        WidgetAppearancePrefs.setGlassColor(this, scope, glass);
        WidgetAppearancePrefs.setTextColor(this, scope, ink);
        WidgetAppearancePrefs.setGlassAlpha(this, scope, alpha);
        WidgetAppearancePrefs.setHighlight(this, scope, hi);
        WidgetAppearancePrefs.setRadius(this, scope, radius);
        loadColors();
        build();
        updateWidgets();
    }

    private void addColors(String heading, int[] colors, boolean text) {
        root.addView(UiKit.text(this, heading, 14, palette.label), lp(0, 5));
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        for (int color : colors) {
            TextView chip = UiKit.text(this, "●", 25, color);
            chip.setGravity(Gravity.CENTER);
            chip.setOnClickListener(v -> {
                if (text) {
                    textColor = color;
                    WidgetAppearancePrefs.setTextColor(this, scope, color);
                } else {
                    glassColor = color;
                    WidgetAppearancePrefs.setGlassColor(this, scope, color);
                }
                updateWidgets();
            });
            row.addView(chip, new LinearLayout.LayoutParams(0, dp(42), 1f));
        }
        TextView custom = UiKit.text(this, "输入 HEX 自定义颜色", 13, palette.accentInk);
        custom.setGravity(Gravity.CENTER);
        custom.setPadding(0, dp(8), 0, dp(8));
        custom.setOnClickListener(v -> promptColor(text));
        root.addView(row);
        root.addView(custom);
    }

    private void promptColor(boolean text) {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setHint("#RRGGBB 或 #AARRGGBB");
        input.setText(String.format("#%08X", text ? textColor : glassColor));
        new AlertDialog.Builder(this)
                .setTitle(text ? "自定义文字颜色" : "自定义玻璃底色")
                .setView(input)
                .setPositiveButton("应用", (dialog, which) -> {
                    try {
                        int color = Color.parseColor(input.getText().toString().trim());
                        if (text) {
                            textColor = color | 0xFF000000;
                            WidgetAppearancePrefs.setTextColor(this, scope, textColor);
                        } else {
                            glassColor = color | 0xFF000000;
                            WidgetAppearancePrefs.setGlassColor(this, scope, glassColor);
                        }
                        updateWidgets();
                    } catch (Throwable badColor) {
                        android.widget.Toast.makeText(this, "颜色格式无效", android.widget.Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void addCustomColorRow(String label, boolean text) {
        TextView link = UiKit.text(this, label, 13, palette.accentInk);
        link.setPadding(0, dp(5), 0, dp(5));
        link.setOnClickListener(v -> {
            EditText input = new EditText(this);
            input.setSingleLine(true);
            input.setHint("#RRGGBB 或 #AARRGGBB");
            int existing = text ? textColor : glassColor;
            input.setText(String.format("#%08X", existing));
            new AlertDialog.Builder(this).setTitle(label).setView(input)
                    .setPositiveButton("应用", (d, w) -> {
                        try {
                            int color = Color.parseColor(input.getText().toString().trim()) | 0xFF000000;
                            if (text) { textColor = color; WidgetAppearancePrefs.setTextColor(this, scope, color); }
                            else { glassColor = color; WidgetAppearancePrefs.setGlassColor(this, scope, color); }
                            updateWidgets();
                        } catch (Throwable bad) {
                            android.widget.Toast.makeText(this, "颜色格式无效", android.widget.Toast.LENGTH_SHORT).show();
                        }
                    }).setNegativeButton("取消", null).show();
        });
        root.addView(link, lp(0, 0));
    }

    private interface ValueChanged { void change(int value); }
    private void addSlider(String label, int min, int max, int initial, ValueChanged changed) {
        root.addView(UiKit.text(this, label, 14, palette.label), lp(0, 4));
        LinearLayout line = new LinearLayout(this);
        line.setGravity(Gravity.CENTER_VERTICAL);
        SeekBar seek = new SeekBar(this);
        seek.setMax(max - min);
        seek.setProgress(Math.max(0, Math.min(max - min, initial - min)));
        line.addView(seek, new LinearLayout.LayoutParams(0, dp(42), 1f));
        TextView value = UiKit.text(this, String.valueOf(initial), 13, palette.muteInk);
        line.addView(value, new LinearLayout.LayoutParams(dp(48), dp(42)));
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                int v = min + progress;
                value.setText(String.valueOf(v));
                changed.change(v);
            }
            @Override public void onStartTrackingTouch(SeekBar bar) { }
            @Override public void onStopTrackingTouch(SeekBar bar) { }
        });
        root.addView(line);
    }

    private void addChoice(LinearLayout parent, String label, boolean selected, Runnable click) {
        TextView v = UiKit.text(this, label, 14, selected ? palette.accentInk : palette.label);
        v.setGravity(Gravity.CENTER);
        v.setPadding(dp(12), dp(10), dp(12), dp(10));
        v.setBackground(UiKit.bg(selected ? palette.accentTint : palette.card, this, 12));
        v.setOnClickListener(view -> click.run());
        parent.addView(v, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
    }

    private void applyPreview() {
        if (preview == null) return;
        preview.setTextColor(textColor);
        int font = WidgetAppearancePrefs.fontSp(this, scope);
        preview.setTextSize(font < 0 ? 17 : font);
        int alpha = WidgetAppearancePrefs.glassAlpha(this, scope);
        if (alpha < 0) alpha = 76;
        int h = WidgetAppearancePrefs.highlight(this, scope);
        int top = blend(glassColor, Color.WHITE, h);
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{top, glassColor});
        bg.setCornerRadius(dp(WidgetAppearancePrefs.radius(this, scope)));
        bg.setStroke(dp(1), 0x66FFFFFF);
        bg.setAlpha(alpha * 255 / 100);
        preview.setBackground(bg);
    }

    private int blend(int base, int highlight, int amount) {
        float f = amount / 500f;
        return Color.rgb((int)(Color.red(base) * (1-f) + Color.red(highlight) * f),
                (int)(Color.green(base) * (1-f) + Color.green(highlight) * f),
                (int)(Color.blue(base) * (1-f) + Color.blue(highlight) * f));
    }

    private void updateWidgets() {
        applyPreview();
        if (WidgetAppearancePrefs.NEGATIVE.equals(scope)) PickupWidgetProvider.refreshNegativeAsync(this);
        else PickupWidgetProvider.refreshDesktopAsync(this);
    }

    private LinearLayout.LayoutParams lp(int width, int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(width == 0
                ? ViewGroup.LayoutParams.MATCH_PARENT : width, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(top);
        return p;
    }
    private int dp(int v) { return (int)(v * getResources().getDisplayMetrics().density + 0.5f); }
}
