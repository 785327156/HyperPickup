package io.github.okaidev.pickupcode;

import android.content.Context;
import android.content.SharedPreferences;

/** Independent appearance profiles for the desktop and HyperOS negative-screen widgets. */
public final class WidgetAppearancePrefs {
    public static final String DESKTOP = "desktop";
    public static final String NEGATIVE = "negative";
    private static final String PREFIX = "appearance_";
    private WidgetAppearancePrefs() { }

    private static SharedPreferences prefs(Context c, String scope) {
        return c.getApplicationContext().getSharedPreferences(
                "pickup_widget_" + (NEGATIVE.equals(scope) ? NEGATIVE : DESKTOP), Context.MODE_PRIVATE);
    }
    private static String key(String name) { return PREFIX + name; }

    public static int fontSp(Context c, String scope) {
        int v = prefs(c, scope).getInt(key("font_sp"), -1);
        return v < 0 ? -1 : Math.max(12, Math.min(24, v));
    }
    public static void setFontSp(Context c, String scope, int value) {
        prefs(c, scope).edit().putInt(key("font_sp"), Math.max(12, Math.min(24, value))).apply();
    }
    public static int textColor(Context c, String scope) {
        return prefs(c, scope).getInt(key("text_color"), 0);
    }
    public static void setTextColor(Context c, String scope, int color) {
        prefs(c, scope).edit().putInt(key("text_color"), 0xFF000000 | color).apply();
    }
    public static void clearTextColor(Context c, String scope) {
        prefs(c, scope).edit().remove(key("text_color")).apply();
    }
    public static void clearGlassAlpha(Context c, String scope) {
        prefs(c, scope).edit().remove(key("glass_alpha")).apply();
    }
    public static String theme(Context c, String scope) {
        return prefs(c, scope).getString(key("theme"), DESKTOP.equals(scope) ? "legacy" : "system");
    }
    public static void setTheme(Context c, String scope, String value) {
        if (!"system".equals(value) && !"light".equals(value) && !"dark".equals(value)
                && !(DESKTOP.equals(scope) && "legacy".equals(value))) value = "system";
        prefs(c, scope).edit().putString(key("theme"), value).apply();
    }
    public static String palette(Context c, String scope) {
        String value = prefs(c, scope).getString(key("palette"), DESKTOP.equals(scope) ? "legacy" : "single");
        return "rainbow".equals(value) || "sunset".equals(value) || "aurora".equals(value)
                || "sakura".equals(value) || (DESKTOP.equals(scope) && "legacy".equals(value)) ? value : "single";
    }
    public static void setPalette(Context c, String scope, String value) {
        if (!"rainbow".equals(value) && !"sunset".equals(value) && !"aurora".equals(value)
                && !"sakura".equals(value)) value = "single";
        prefs(c, scope).edit().putString(key("palette"), value).apply();
    }
    public static int glassColor(Context c, String scope) {
        return prefs(c, scope).getInt(key("glass_color"), defaultGlassColor(c, scope));
    }

    private static int defaultGlassColor(Context c, String scope) {
        String theme = theme(c, scope);
        boolean light;
        if ("light".equals(theme)) light = true;
        else if ("dark".equals(theme)) light = false;
        else if (DESKTOP.equals(scope) && "legacy".equals(theme)) {
            String old = WidgetPrefs.theme(c);
            light = "light".equals(old) || ("system".equals(old)
                    && (c.getResources().getConfiguration().uiMode
                    & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                    != android.content.res.Configuration.UI_MODE_NIGHT_YES);
        } else {
            light = (c.getResources().getConfiguration().uiMode
                    & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                    != android.content.res.Configuration.UI_MODE_NIGHT_YES;
        }
        return light ? 0xFFE5EBF2 : 0xFF202A38;
    }
    public static void setGlassColor(Context c, String scope, int color) {
        prefs(c, scope).edit().putInt(key("glass_color"), 0xFF000000 | color).apply();
    }
    public static int glassAlpha(Context c, String scope) {
        int v = prefs(c, scope).getInt(key("glass_alpha"), -1);
        return v < 0 ? -1 : Math.max(20, Math.min(90, v));
    }
    public static void setGlassAlpha(Context c, String scope, int value) {
        prefs(c, scope).edit().putInt(key("glass_alpha"), Math.max(20, Math.min(90, value))).apply();
    }
    public static int highlight(Context c, String scope) {
        return Math.max(0, Math.min(100, prefs(c, scope).getInt(key("highlight"), 40)));
    }
    public static void setHighlight(Context c, String scope, int value) {
        prefs(c, scope).edit().putInt(key("highlight"), Math.max(0, Math.min(100, value))).apply();
    }
    public static int radius(Context c, String scope) {
        return Math.max(12, Math.min(32, prefs(c, scope).getInt(key("radius"), 24)));
    }
    public static void setRadius(Context c, String scope, int value) {
        prefs(c, scope).edit().putInt(key("radius"), Math.max(12, Math.min(32, value))).apply();
    }
    public static void reset(Context c, String scope) {
        prefs(c, scope).edit().clear().apply();
        if (DESKTOP.equals(scope)) WidgetPrefs.resetLegacyAppearance(c);
    }
}
