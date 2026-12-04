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
    // ==================== 0.6.0 皮肤（磨砂 / 玻璃 / 液态） ====================
    public static final String SKIN_FROSTED = "frosted";
    public static final String SKIN_GLASS = "glass";
    public static final String SKIN_LIQUID = "liquid";

    /** 皮肤：磨砂（默认，近似原玻璃）、玻璃（更透更亮）、液态（高光流动渐变）。 */
    public static String skin(Context c, String scope) {
        String v = prefs(c, scope).getString(key("skin"), SKIN_GLASS);
        if (SKIN_FROSTED.equals(v) || SKIN_LIQUID.equals(v) || SKIN_GLASS.equals(v)) return v;
        return SKIN_GLASS;
    }

    public static void setSkin(Context c, String scope, String value) {
        if (!SKIN_FROSTED.equals(value) && !SKIN_LIQUID.equals(value)) value = SKIN_GLASS;
        prefs(c, scope).edit().putString(key("skin"), value).apply();
    }

    /** 皮肤对透明度的影响：磨砂更实、玻璃居中、液态最透，用于未手动设置透明度时的默认值。 */
    public static int defaultAlphaForSkin(String skin) {
        if (SKIN_FROSTED.equals(skin)) return 80;
        if (SKIN_LIQUID.equals(skin)) return 55;
        return 68;
    }

    /** 皮肤对高光的影响（0-100）。 */
    public static int defaultHighlightForSkin(String skin) {
        if (SKIN_FROSTED.equals(skin)) return 18;
        if (SKIN_LIQUID.equals(skin)) return 72;
        return 45;
    }

    /** 透明度是否未手动设置（跟随皮肤默认值）。 */
    public static boolean alphaAuto(Context c, String scope) {
        return prefs(c, scope).getInt(key("glass_alpha"), -1) < 0;
    }

    /** 高光是否未手动设置（跟随皮肤默认值）。 */
    public static boolean highlightAuto(Context c, String scope) {
        return !prefs(c, scope).contains(key("highlight"));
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
