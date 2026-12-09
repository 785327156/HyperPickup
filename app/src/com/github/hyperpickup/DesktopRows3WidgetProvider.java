package com.github.hyperpickup;

import android.appwidget.AppWidgetManager;
import android.content.Context;
import android.os.Bundle;

/**
 * 桌面小组件 · 3 格高规格（0.18.0）。
 *
 * <p>HyperOS 桌面不读 {@code minResize/maxResize}，只按 provider 的
 * {@code minHeight} 给固定格子。所以「让用户能选大一点」只能多注册 provider，
 * 每个用不同 minHeight 去要不同数量的格子。
 *
 * <p>行数不写死：由 {@code rowsForHeight()} 按实得 dp 算，行高固定 48dp
 * （见 {@code WidgetPrefs.ROW_DP}），字号永不压缩。
 */
public final class DesktopRows3WidgetProvider extends PickupWidgetProvider {
    @Override
    public void onUpdate(Context context, AppWidgetManager manager, int[] ids) {
        PickupWidgetProvider.refresh(context, false);
    }

    @Override
    public void onAppWidgetOptionsChanged(Context context, AppWidgetManager manager,
                                          int appWidgetId, Bundle options) {
        PickupWidgetProvider.refresh(context, false);
    }
}
