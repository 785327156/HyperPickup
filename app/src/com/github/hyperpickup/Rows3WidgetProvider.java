package com.github.hyperpickup;

/**
 * 负一屏固定 3 行小组件（0.18.0）。
 *
 * <p>负一屏把本 App 的高度锁死在 143dp（min==max），按 36dp 行高只够 2 行。
 * 这个 provider 声明固定 3 行，渲染时覆盖高度推算值，行高按可用高度均分。
 * 详见 {@link FixedRowsWidgetProvider}。
 *
 * <p>行高下限见 {@code WidgetPrefs.ROW_DP_MIN}：宁可少显示一行，
 * 也不把字压到看不清。
 */
public final class Rows3WidgetProvider extends FixedRowsWidgetProvider {
    @Override
    protected int fixedRows() {
        return 3;
    }
}
