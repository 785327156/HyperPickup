package io.github.okaidev.pickupcode;

import android.content.Context;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;

import static org.junit.Assert.assertEquals;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
@ConscryptMode(ConscryptMode.Mode.OFF)
public class WidgetAppearanceIsolationTest {
    @Test public void negativeAndDesktopProfilesDoNotOverwriteEachOther() {
        Context c = RuntimeEnvironment.getApplication();
        WidgetAppearancePrefs.reset(c, WidgetAppearancePrefs.DESKTOP);
        WidgetAppearancePrefs.reset(c, WidgetAppearancePrefs.NEGATIVE);
        try {
            WidgetAppearancePrefs.setFontSp(c, WidgetAppearancePrefs.DESKTOP, 14);
            WidgetAppearancePrefs.setFontSp(c, WidgetAppearancePrefs.NEGATIVE, 23);
            WidgetAppearancePrefs.setTextColor(c, WidgetAppearancePrefs.DESKTOP, 0xFFFFAA33);
            WidgetAppearancePrefs.setTextColor(c, WidgetAppearancePrefs.NEGATIVE, 0xFF55CCEE);
            WidgetAppearancePrefs.setGlassAlpha(c, WidgetAppearancePrefs.DESKTOP, 32);
            WidgetAppearancePrefs.setGlassAlpha(c, WidgetAppearancePrefs.NEGATIVE, 83);
            assertEquals(14, WidgetAppearancePrefs.fontSp(c, WidgetAppearancePrefs.DESKTOP));
            assertEquals(23, WidgetAppearancePrefs.fontSp(c, WidgetAppearancePrefs.NEGATIVE));
            assertEquals(0xFFFFAA33, WidgetAppearancePrefs.textColor(c, WidgetAppearancePrefs.DESKTOP));
            assertEquals(0xFF55CCEE, WidgetAppearancePrefs.textColor(c, WidgetAppearancePrefs.NEGATIVE));
            assertEquals(32, WidgetAppearancePrefs.glassAlpha(c, WidgetAppearancePrefs.DESKTOP));
            assertEquals(83, WidgetAppearancePrefs.glassAlpha(c, WidgetAppearancePrefs.NEGATIVE));
        } finally {
            WidgetAppearancePrefs.reset(c, WidgetAppearancePrefs.DESKTOP);
            WidgetAppearancePrefs.reset(c, WidgetAppearancePrefs.NEGATIVE);
        }
    }
}
