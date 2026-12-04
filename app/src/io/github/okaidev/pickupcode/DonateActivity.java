package io.github.okaidev.pickupcode;

import android.app.Activity;
import android.content.ContentValues;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * 打赏页（v2.5.0 新增）：
 *  - 展示 assets 内置的收款码合成图（支付宝在上、微信在下，构建期拼接为一张 PNG）
 *  - 页面下方大按钮「保存图片到本地」：API 29+ 写入 Download/（MediaStore，无需存储权限），
 *    旧版本走公共目录直接写（失败时给出说明）
 *  - 打赏纯自愿，不影响任何功能
 */
public class DonateActivity extends Activity {

    // ==================== 打赏内容在这里改（v4.8.0 集中到一处） ====================

    /** 页面标题 */
    private static final String DONATE_TITLE = "请喝一杯";
    /** 说明文案（\n 换行） */
    private static final String DONATE_DESC =
            "如果这个模块帮你省去了到处找取件码的麻烦，可以考虑请作者喝杯奶茶～\n"
                    + "支付宝 / 微信扫码皆可，金额随意，心意最重要。\n"
                    + "打赏纯属自愿，不影响任何功能。";
    /** 微信收款码：assets 内文件名（把你的收款码图换成这个文件名即可生效） */
    private static final String QR_WECHAT_ASSET = "donate_wechat.png";
    /** 支付宝收款码：assets 内文件名 */
    private static final String QR_ALIPAY_ASSET = "donate_alipay.jpg";
    private static final String QR_WECHAT_LABEL = "微信";
    private static final String QR_ALIPAY_LABEL = "支付宝";
    /** 资产缺失时的占位文案 */
    private static final String QR_PLACEHOLDER =
            "收款码待配置\n把你的收款码图放进 app/assets/\n"
                    + QR_WECHAT_ASSET + "\n" + QR_ALIPAY_ASSET;
    /** 保存到 Download 的文件名 */
    private static final String SAVE_NAME_WECHAT = "HyperPickup_微信收款码.png";
    private static final String SAVE_NAME_ALIPAY = "HyperPickup_支付宝收款码.png";

    // ==================== 以上为可编辑内容 ====================

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        // v4.0：先定主题再 setContentView，否则会先按浅色建界面
        UiKit.applyTheme(this);
        super.onCreate(savedInstanceState);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(24), dp(28), dp(24), dp(8));
        root.setBackgroundColor(UiKit.palette(this).bg);

        TextView title = new TextView(this);
        title.setText(DONATE_TITLE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        title.setTextColor(UiKit.INK);
        title.setTypeface(null, Typeface.BOLD);
        root.addView(title);

        TextView desc = new TextView(this);
        desc.setText(DONATE_DESC);
        desc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        desc.setTextColor(UiKit.INK2);
        desc.setLineSpacing(dp(3), 1.0f);
        desc.setPadding(0, dp(10), 0, dp(12));
        root.addView(desc);

        // 二维码区：左右并排（微信 | 支付宝），一眼看清两个收款方式
        // 相比原先上下堆叠的大图，并排后无需滚动即可扫到
        LinearLayout qrRow = new LinearLayout(this);
        qrRow.setOrientation(LinearLayout.HORIZONTAL);
        qrRow.setPadding(0, dp(4), 0, 0);
        qrRow.addView(qrCard(QR_WECHAT_LABEL, QR_WECHAT_ASSET), qCardLp());
        qrRow.addView(qrCard(QR_ALIPAY_LABEL, QR_ALIPAY_ASSET), qCardLp());
        root.addView(qrRow);

        TextView hint = new TextView(this);
        hint.setText("长按二维码保存到相册（Pictures/HyperPickup）\n或点下方按钮保存到 Download 目录");
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        hint.setTextColor(UiKit.INK3);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(0, dp(10), 0, 0);
        root.addView(hint);

        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.addView(root);

        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(UiKit.palette(this).bg);
        page.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1.0f));

        // 页面下方的大按钮：保存到本地
        TextView save = new TextView(this);
        save.setText("保存收款码到本地（Download 目录）");
        save.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        save.setTextColor(UiKit.inkOn(UiKit.palette(this).accent));
        save.setBackgroundColor(UiKit.palette(this).accent);
        save.setPadding(dp(16), dp(14), dp(16), dp(14));
        save.setGravity(Gravity.CENTER);
        save.setOnClickListener(v -> saveQrToDownload());
        LinearLayout.LayoutParams saveLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        saveLp.setMargins(dp(16), dp(8), dp(16), dp(16));
        save.setLayoutParams(saveLp);
        page.addView(save);

        setContentView(page);
    }

    /** 单个收款码卡片：标签 + 等比二维码（左右各占一半宽度） */
    private LinearLayout qrCard(String label, String asset) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setPadding(dp(6), dp(12), dp(6), dp(12));
        card.setBackground(UiKit.glassBg(this, UiKit.palette(this), 20));

        TextView tag = new TextView(this);
        tag.setText(label);
        tag.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        tag.setTextColor(UiKit.INK);
        tag.setTypeface(null, android.graphics.Typeface.BOLD);
        tag.setPadding(0, 0, 0, dp(8));
        card.addView(tag);

        int w = Math.max(dp(120), (getResources().getDisplayMetrics().widthPixels - dp(96)) / 2);
        android.widget.FrameLayout box = new android.widget.FrameLayout(this);
        box.setLayoutParams(new LinearLayout.LayoutParams(w, w));

        ImageView img = new ImageView(this);
        img.setScaleType(ImageView.ScaleType.FIT_CENTER);
        img.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT));
        Bitmap bmp = null;
        try {
            InputStream is = getAssets().open(asset);
            bmp = BitmapFactory.decodeStream(is);
            is.close();
        } catch (Throwable missing) {
            bmp = null; // v4.8.0：资产缺失 → 占位卡（上游作者收款码已移至 assets/donate_upstream/ 存档）
        }
        final Bitmap qrBmp = bmp;
        if (qrBmp != null) {
            img.setImageBitmap(qrBmp);
            // v4.9.0：长按二维码 → 保存到系统相册（Pictures/HyperPickup）
            img.setOnLongClickListener(v -> {
                boolean ok = saveQrToGallery(qrBmp, label);
                Toast.makeText(this, ok
                        ? "已保存到相册 · Pictures/HyperPickup"
                        : "保存到相册失败，可用下方按钮保存到 Download",
                        Toast.LENGTH_LONG).show();
                return true;
            });
        } else {
            img.setBackgroundColor(UiKit.palette(this).cardSoft);
            TextView ph = new TextView(this);
            ph.setText(QR_PLACEHOLDER);
            ph.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            ph.setTextColor(UiKit.INK3);
            ph.setGravity(Gravity.CENTER);
            ph.setLineSpacing(dp(2), 1.0f);
            box.addView(ph, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.MATCH_PARENT));
        }
        box.addView(img);
        card.addView(box);
        return card;
    }

    /** 两个卡片等宽、各留间距 */
    private LinearLayout.LayoutParams qCardLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f);
        lp.setMargins(dp(4), 0, dp(4), 0);
        return lp;
    }

    /** 圆角背景（用于卡片容器） */
    private android.graphics.drawable.Drawable roundRect(String color) {
        android.graphics.drawable.GradientDrawable gd =
                new android.graphics.drawable.GradientDrawable();
        gd.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
        gd.setColor(Color.parseColor(color));
        gd.setCornerRadius(dp(14));
        return gd;
    }

    private TextView errorLabel(String msg) {
        TextView err = new TextView(this);
        err.setText("" + msg);
        err.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        err.setTextColor(UiKit.DANGER);
        err.setPadding(0, dp(8), 0, dp(8));
        return err;
    }

    /**
     * 长按二维码 → 保存到系统相册（v4.9.0）。
     *
     * <p>API 29+：MediaStore.Images 写入 Pictures/HyperPickup/（分区存储，无需权限）；
     * API < 29：未声明 WRITE_EXTERNAL_STORAGE，回退写入 Download/HyperPickup/
     * （与下方「保存到 Download」按钮同一目录）。
     */
    private boolean saveQrToGallery(Bitmap bmp, String label) {
        try {
            String name = "HyperPickup_" + label + "_收款码_"
                    + new java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.CHINA)
                            .format(new java.util.Date()) + ".png";
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                cv.put(MediaStore.MediaColumns.MIME_TYPE, "image/png");
                cv.put(MediaStore.MediaColumns.RELATIVE_PATH,
                        Environment.DIRECTORY_PICTURES + "/HyperPickup");
                Uri uri = getContentResolver().insert(
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv);
                if (uri == null) return false;
                OutputStream os = getContentResolver().openOutputStream(uri);
                bmp.compress(Bitmap.CompressFormat.PNG, 100, os);
                os.close();
                return true;
            }
            File dir = new File(Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_DOWNLOADS), "HyperPickup");
            if (!dir.exists()) dir.mkdirs();
            File f = new File(dir, name);
            FileOutputStream fos = new FileOutputStream(f);
            bmp.compress(Bitmap.CompressFormat.PNG, 100, fos);
            fos.close();
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 保存两张收款码到 Download（API 29+ 走 MediaStore，无需存储权限） */
    private void saveQrToDownload() {
        int ok = saveOne(QR_WECHAT_ASSET, SAVE_NAME_WECHAT);
        int ok2 = saveOne(QR_ALIPAY_ASSET, SAVE_NAME_ALIPAY);
        if (ok > 0 && ok2 > 0) {
            toast("已保存到 Download 目录\n（打赏随意，心意最重要）");
        } else if (ok + ok2 > 0) {
            toast("已保存 1 张到 Download 目录");
        } else {
            toast("保存失败，请检查存储权限");
        }
    }

    /** 保存单张资源图到 Download，返回 1 成功 / 0 失败 */
    private int saveOne(String asset, String name) {
        try {
            InputStream is;
            try { is = getAssets().open(asset); }
            catch (Throwable missing) { return 0; } // v4.8.0：资产缺失 → 不写（占位状态）
            Bitmap bmp = BitmapFactory.decodeStream(is);
            is.close();
            if (bmp == null) return 0;
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                ContentValues cv = new ContentValues();
                cv.put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, name);
                cv.put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "image/png");
                cv.put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH,
                        Environment.DIRECTORY_DOWNLOADS);
                Uri uri = getContentResolver().insert(
                        MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                if (uri == null) return 0;
                OutputStream os = getContentResolver().openOutputStream(uri);
                bmp.compress(Bitmap.CompressFormat.PNG, 100, os);
                os.close();
            } else {
                File dir = Environment.getExternalStoragePublicDirectory(
                        Environment.DIRECTORY_DOWNLOADS);
                if (!dir.exists()) dir.mkdirs();
                File f = new File(dir, name);
                FileOutputStream fos = new FileOutputStream(f);
                bmp.compress(Bitmap.CompressFormat.PNG, 100, fos);
                fos.close();
            }
            return 1;
        } catch (Throwable t) {
            return 0;
        }
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }

    /** v4.0.0：接受 int 颜色（用于跟随配色的强调色等） */
    private android.graphics.drawable.Drawable roundRect(int color) {
        android.graphics.drawable.GradientDrawable gd = new android.graphics.drawable.GradientDrawable();
        gd.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
        gd.setColor(color);
        gd.setCornerRadius(dp(14));
        return gd;
    }

    private int dp(int v) {

        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                getResources().getDisplayMetrics());
    }
}
