package com.github.hyperpickup;

import android.appwidget.AppWidgetManager;
import android.content.Context;
import android.os.Bundle;

/**
 * 桌面小组件 · 4 格高规格（0.18.0）。
 *
 * <h3>为什么需要多个</h3>
 * HyperOS 桌面不读 {@code minResize/maxResize}，只按自己的格子给固定尺寸
 * （实测：xml 写 minHeight=110dp，桌面实际给 188dp，且 min==max 区间退化）。
 * 所以「让用户能选大一点」只能靠注册多个 provider，
 * 每个用不同的 {@code minHeight} 去要不同数量的格子。
 *
 * <h3>行数怎么定</h3>
 * 不写死行数 —— 仍由 {@code rowsForHeight()} 按实际拿到的 dp 算，
 * 行高固定 48dp（与布局一致，见 {@code WidgetPrefs.ROW_DP}）。
 * 这样无论桌面给多少，都只显示完整行，不会裁内容。
 *
 * <p>预计：桌面每格约 94dp，4 格 ≈ 376dp
 * → 约 6 行。
 */
public final class DesktopRows4WidgetProvider extends PickupWidgetProvider {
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
