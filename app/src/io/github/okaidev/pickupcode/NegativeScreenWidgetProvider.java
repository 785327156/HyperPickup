package io.github.okaidev.pickupcode;

import android.appwidget.AppWidgetManager;
import android.content.Context;
import android.os.Bundle;

/** Separate AppWidget component used only by HyperOS Personal Assistant. */
public final class NegativeScreenWidgetProvider extends PickupWidgetProvider {
    @Override
    public void onUpdate(Context context, AppWidgetManager manager, int[] ids) {
        refreshNegativeAsync(context);
    }


    @Override
    public void onAppWidgetOptionsChanged(Context context, AppWidgetManager manager,
                                          int appWidgetId, Bundle options) {
        refreshNegativeAsync(context);
    }
}
