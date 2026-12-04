package io.github.okaidev.pickupcode;

import android.content.Context;

/** Style facade for desktop widgets; retains legacy theme/palette settings where unchanged. */
final class DesktopWidgetPrefs {
    private DesktopWidgetPrefs() { }
    static String theme(Context c) {
        String value = WidgetAppearancePrefs.theme(c, WidgetAppearancePrefs.DESKTOP);
        return "legacy".equals(value) ? WidgetPrefs.theme(c) : value;
    }
    static int alphaPct(Context c) {
        int v = WidgetAppearancePrefs.glassAlpha(c, WidgetAppearancePrefs.DESKTOP);
        return v < 0 ? WidgetPrefs.alphaPct(c) : v;
    }
    static String palette(Context c) {
        String value = WidgetAppearancePrefs.palette(c, WidgetAppearancePrefs.DESKTOP);
        return "legacy".equals(value) ? WidgetPrefs.palette(c) : value;
    }
    static int customColor(Context c) {
        int v = WidgetAppearancePrefs.textColor(c, WidgetAppearancePrefs.DESKTOP);
        return v == 0 ? WidgetPrefs.customColor(c) : v;
    }
    static int explicitTextColor(Context c) {
        int value = WidgetAppearancePrefs.textColor(c, WidgetAppearancePrefs.DESKTOP);
        if (value != 0) return value;
        return "legacy".equals(WidgetAppearancePrefs.palette(c, WidgetAppearancePrefs.DESKTOP))
                ? 0 : WidgetPrefs.customColor(c);
    }
    static float fontScale(Context c) {
        int sp = WidgetAppearancePrefs.fontSp(c, WidgetAppearancePrefs.DESKTOP);
        return sp < 0 ? WidgetPrefs.fontScale(c) : sp / 17f;
    }
    static int glassColor(Context c) {
        int v = WidgetAppearancePrefs.glassColor(c, WidgetAppearancePrefs.DESKTOP);
        if (v != 0) return v;
        String theme = theme(c);
        boolean light = "light".equals(theme) || ("system".equals(theme)
                && (c.getResources().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                != android.content.res.Configuration.UI_MODE_NIGHT_YES);
        return light ? 0xFFE5EBF2 : 0xFF202A38;
    }
    static int radius(Context c) { return WidgetAppearancePrefs.radius(c, WidgetAppearancePrefs.DESKTOP); }
    static String skin(Context c) { return WidgetAppearancePrefs.skin(c, WidgetAppearancePrefs.DESKTOP); }
    static boolean alphaAuto(Context c) { return WidgetAppearancePrefs.alphaAuto(c, WidgetAppearancePrefs.DESKTOP); }
    static boolean highlightAuto(Context c) { return WidgetAppearancePrefs.highlightAuto(c, WidgetAppearancePrefs.DESKTOP); }
    static int highlight(Context c) { return WidgetAppearancePrefs.highlight(c, WidgetAppearancePrefs.DESKTOP); }
}
