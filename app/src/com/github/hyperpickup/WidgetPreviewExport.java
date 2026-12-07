package com.github.hyperpickup;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.util.Log;
import android.view.View;

import java.io.File;
import java.io.FileOutputStream;

/**
 * 生成与「桌面真实小组件」完全一致的预览图（负一屏组件库用）。
 *
 * <p><b>为什么需要</b>：负一屏只接受一个预览图 URL（Glide 加载，ImageView 用 FIT_XY），
 * 之前用的是设计稿导出的静态 PNG —— 文字缺字形（显示方块）、外观与真实布局不一致，
 * 且比例（4x2 = 2.184）与部分卡片（1.91）不符，FIT_XY 直接拉伸变形。
 *
 * <p><b>做法</b>：直接用小组件自己的布局 {@code R.layout.widget_pickup_v4} 走
 * {@link RemoteViews#apply} 渲染，和桌面上看到的是同一棵视图树、同一套字体与间距；
 * 尺寸按负一屏三种卡片比例给足（4x2 / 2x2 / 4x4），写进 App 缓存目录，
 * 由构建期拷进 {@code res/drawable-nodpi} 成为静态资源，运行时不需要任何文件权限。
 *
 * <p>只在缓存不存在时生成一次；导出后的文件由开发者取走并覆盖同名资源。
 */
final class WidgetPreviewExport {

    private static final String TAG = "PICKUPDEBUG";

    private WidgetPreviewExport() { }

    /** 幂等：缓存里已有就直接返回。 */
    static void ensureGenerated(Context ctx) {
        if (ctx == null) return;
        try {
            File marker = new File(ctx.getCacheDir(), "preview_v10.done");
            if (marker.exists()) return;
            // 尺寸按「负一屏卡片真实 dp」给，density 换算成像素：
            //   4x2 = 359x188dp（实测 359.73x188.77）· 2x2 = 188x188dp · 4x4 = 359x360dp
            // 不能直接写死像素（上一版 749x343px = 250x114dp，两行内容放不下，第二行被裁）。
            float d = ctx.getResources().getDisplayMetrics().density;
            render(ctx, "widget_preview_4x2", dp(359, d), dp(188, d), 3);
            render(ctx, "widget_preview_2x2", dp(188, d), dp(188, d), 3);
            render(ctx, "widget_preview_4x4", dp(359, d), dp(360, d), 4);
            try { marker.createNewFile(); } catch (Throwable ignored) { }
            Log.i(TAG, "preview export done -> " + ctx.getCacheDir());
        } catch (Throwable t) {
            Log.w(TAG, "preview export failed: " + t);
        }
    }

    private static void setText(View root, int id, String text) {
        View v = root.findViewById(id);
        if (v instanceof android.widget.TextView) ((android.widget.TextView) v).setText(text);
    }

    private static int dp(int value, float density) {
        return Math.max(1, Math.round(value * density));
    }

    private static File outFile(Context ctx, String name) {
        return new File(ctx.getCacheDir(), name + ".png");
    }

    /** 同时往外部私有目录写一份，方便开发期用 adb/root 取走（App 自己目录无需存储权限）。 */
    private static void mirrorToExternal(Context ctx, String name, File src) {
        try {
            File dir = ctx.getExternalFilesDir("preview");
            if (dir == null) return;
            if (!dir.exists() && !dir.mkdirs()) return;
            File dst = new File(dir, name + ".png");
            try (java.io.FileInputStream in = new java.io.FileInputStream(src);
                 java.io.FileOutputStream out2 = new java.io.FileOutputStream(dst)) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) out2.write(buf, 0, n);
            }
            Log.i(TAG, "preview mirrored -> " + dst);
        } catch (Throwable t) {
            Log.w(TAG, "preview mirror failed: " + t);
        }
    }

    /**
     * 用真实布局渲染 rows 行示例数据，输出 widthPx × heightPx 的 PNG。
     *
     * <p>不用 RemoteViews.apply：实测它给 GONE 行内的子控件设置文字会被跳过，
     * 多出来的行会留下一个孤立的「✓」。这里直接 inflate 成普通 View 树，
     * setVisibility(GONE) 对整行（含子项）可靠生效。
     */
    private static void render(Context ctx, String name, int widthPx, int heightPx, int rows)
            throws Throwable {
        View view = android.view.LayoutInflater.from(ctx)
                .inflate(R.layout.widget_pickup_v4, null, false);
        setText(view, R.id.widget_title, "待取");
        setText(view, R.id.widget_count, rows + " 个");
        view.findViewById(R.id.widget_empty).setVisibility(View.GONE);

        int[] rowIds = {R.id.widget_row_1, R.id.widget_row_2, R.id.widget_row_3, R.id.widget_row_4};
        int[] codeIds = {R.id.widget_code_1, R.id.widget_code_2, R.id.widget_code_3, R.id.widget_code_4};
        int[] placeIds = {R.id.widget_place_1, R.id.widget_place_2, R.id.widget_place_3, R.id.widget_place_4};
        String[] codes = {"2-2-2220", "3-3-3330", "4-4-4440", "5-5-5550"};
        String[] places = {"幸福路驿站", "菜鸟驿站", "丰巢快递柜", "兔喜驿站"};

        android.view.ViewGroup list = view.findViewById(R.id.widget_list);
        for (int i = 0; i < rowIds.length; i++) {
            if (i >= rows) {
                // setVisibility(GONE) 在本布局上仍会画出子项「✓」（实测 2x2 预览图），
                // 直接从列表里移除整行最可靠。
                View row = view.findViewById(rowIds[i]);
                if (list != null && row != null) list.removeView(row);
                else if (row != null) row.setVisibility(View.GONE);
                continue;
            }
            setText(view, codeIds[i], codes[i]);
            setText(view, placeIds[i], places[i]);
        }

        int wSpec = View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY);
        int hSpec = View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.EXACTLY);
        view.measure(wSpec, hSpec);
        view.layout(0, 0, widthPx, heightPx);

        Bitmap bmp = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        view.draw(canvas);

        File out = outFile(ctx, name);
        try (FileOutputStream fos = new FileOutputStream(out)) {
            bmp.compress(Bitmap.CompressFormat.PNG, 100, fos);
        } finally {
            bmp.recycle();
        }
        mirrorToExternal(ctx, name, out);
        Log.i(TAG, "preview " + name + " " + widthPx + "x" + heightPx + " -> " + out + " (" + out.length() + "B)");
    }
}