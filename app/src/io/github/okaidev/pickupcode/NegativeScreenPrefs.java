package io.github.okaidev.pickupcode;

import android.content.Context;

/** Style facade for the independent HyperOS negative-screen AppWidget component. */
final class NegativeScreenPrefs {
    private NegativeScreenPrefs() { }
    static String theme(Context c) { return WidgetAppearancePrefs.theme(c, WidgetAppearancePrefs.NEGATIVE); }
    static int alphaPct(Context c) {
        int v = WidgetAppearancePrefs.glassAlpha(c, WidgetAppearancePrefs.NEGATIVE);
        return v < 0 ? 76 : v;
    }
    static String palette(Context c) { return WidgetAppearancePrefs.palette(c, WidgetAppearancePrefs.NEGATIVE); }
    static int customColor(Context c) { return WidgetAppearancePrefs.textColor(c, WidgetAppearancePrefs.NEGATIVE); }
    static int explicitTextColor(Context c) { return WidgetAppearancePrefs.textColor(c, WidgetAppearancePrefs.NEGATIVE); }
    static float fontScale(Context c) {
        int sp = WidgetAppearancePrefs.fontSp(c, WidgetAppearancePrefs.NEGATIVE);
        return sp < 0 ? 1f : sp / 17f;
    }
    static int glassColor(Context c) {
        int v = WidgetAppearancePrefs.glassColor(c, WidgetAppearancePrefs.NEGATIVE);
        return v == 0 ? 0xFF202A38 : v;
    }
    static int radius(Context c) { return WidgetAppearancePrefs.radius(c, WidgetAppearancePrefs.NEGATIVE); }
    static String skin(Context c) { return WidgetAppearancePrefs.skin(c, WidgetAppearancePrefs.NEGATIVE); }
    static boolean alphaAuto(Context c) { return WidgetAppearancePrefs.alphaAuto(c, WidgetAppearancePrefs.NEGATIVE); }
    static boolean highlightAuto(Context c) { return WidgetAppearancePrefs.highlightAuto(c, WidgetAppearancePrefs.NEGATIVE); }
    static int highlight(Context c) { return WidgetAppearancePrefs.highlight(c, WidgetAppearancePrefs.NEGATIVE); }
}
