package com.github.hyperpickup;

import android.appwidget.AppWidgetManager;
import android.content.Context;
import android.os.Bundle;

/**
 * 负一屏「固定行数」小组件基类（0.18.0）。
 *
 * <h3>为什么需要这个</h3>
 * 实测：负一屏（com.miui.personalassistant）给本 App 的高度固定是 143dp，
 * 并且把 {@code appWidgetMinHeight} 与 {@code appWidgetMaxHeight} 都锁成同一个值
 * ——区间退化成一个点。也就是说：
 * <pre>
 * WIDGET opts: appWidgetMaxHeight=143  appWidgetMinHeight=143
 * </pre>
 * 而按行高 36dp + 头尾 46dp 计算，143dp 只够 2 行：
 * <pre>
 * rows = (143 - 20 - 26) / 36 = 2
 * </pre>
 * 用户在 xml 里写多大都没用，负一屏不理会。
 *
 * <h3>怎么绕开</h3>
 * 负一屏自家的组件就是「按尺寸分档注册多个 provider」：
 * {@code SmallStockWidgetProvider} / {@code MediumStockWidgetProvider} /
 * {@code LargeStockWidgetProvider}，登记尺寸分别是 110x110 / 300x110 / 300x250 dp。
 * 说明它确实按 provider 声明的尺寸分配格子。
 *
 * <p>所以这里同样按「目标行数」注册多个 provider，每个声明自己要几行。
 * 渲染时若该 provider 声明了固定行数，就<b>覆盖</b>按高度算出来的行数，
 * 这样即使负一屏给的格子高度不变，也能显示到目标行数
 * （代价是行高会被压缩，字号随之缩小，见 {@link #fixedRows()}）。
 *
 * <h3>继承关系</h3>
 * 仍然继承 {@link PickupWidgetProvider}，复用全部渲染逻辑；
 * 只额外提供一个「我要几行」的声明。刷新时按 ComponentName 分组，
 * 所以每个子类都要在 {@code doRefresh} 里被单独遍历（见基类改动）。
 */
public abstract class FixedRowsWidgetProvider extends PickupWidgetProvider {

    /**
     * 本 provider 固定显示几行；0 表示不固定（退回按高度自适应）。
     *
     * <p>子类覆写它。声明了固定行数后：
     * <ul>
     *   <li>行数不再由 {@code rowsForHeight} 决定，而是这个值</li>
     *   <li>行高改为 {@code (可用高度) / 行数}，压到最小仍要保证可读</li>
     * </ul>
     */
    protected abstract int fixedRows();

    @Override
    public void onUpdate(Context context, AppWidgetManager manager, int[] ids) {
        PickupWidgetProvider.refreshNegativeAsync(context);
    }

    @Override
    public void onAppWidgetOptionsChanged(Context context, AppWidgetManager manager,
                                          int appWidgetId, Bundle options) {
        PickupWidgetProvider.refreshNegativeAsync(context);
    }
}
