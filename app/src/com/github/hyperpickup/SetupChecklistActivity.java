package com.github.hyperpickup;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/**
 * 权限清单（0.14.0）
 *
 * <h3>为什么单独做一页</h3>
 * 原来「开始配置」是个一次性弹窗：点一项就跳走，回来弹窗已关，用户看不到
 * 「还差哪几项、哪几项已经好了」。清单页可以反复打开、随时对照。
 *
 * <h3>数据从哪来</h3>
 * 复用 {@link Diagnostics#healthCheck(Context)} —— 它已经返回
 * {@code List<Check>}（title / ok / detail），是唯一事实源。
 * 这里只负责把它渲染成「✅ / ❌ + 可点进去修」的清单。
 *
 * <h3>为什么每项都要能点</h3>
 * 用户的原话是「可以点对应的项进去陪着我」——只标 ✗ 没有意义，
 * 必须给出这一项具体该去哪里、做什么。所以每行都绑定一个修复动作。
 */
public class SetupChecklistActivity extends Activity {

    /** 清单项：体检结果 + 修复动作。 */
    private static final class Item {
        final String title;
        final boolean ok;
        final String detail;
        final Runnable fix;

        Item(String title, boolean ok, String detail, Runnable fix) {
            this.title = title;
            this.ok = ok;
            this.detail = detail;
            this.fix = fix;
        }
    }

    private UiKit.Palette P;
    private LinearLayout listBox;
    private TextView summaryView;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        UiKit.applyTheme(this);
        super.onCreate(savedInstanceState);
        P = UiKit.palette(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(UiKit.pageBgColor(this));

        root.addView(buildHeader());

        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        sv.setClipToPadding(false);
        sv.setPadding(dp(18), dp(6), dp(18), dp(28));
        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        sv.addView(listBox);
        root.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
        refresh();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 从系统设置 / LSPosed 回来后自动重查，用户不用手动刷新
        if (listBox != null) refresh();
    }

    // ================================================================
    //  头部
    // ================================================================

    private View buildHeader() {
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(18), dp(10), dp(18), dp(12));
        header.setBackgroundColor(UiKit.pageBgColor(this));

        TextView back = UiKit.text(this, "‹", 30f, P.navInk);
        back.setGravity(Gravity.CENTER);
        back.setPadding(dp(6), 0, dp(14), 0);
        back.setOnClickListener(v -> finish());
        header.addView(back);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView title = UiKit.text(this, "配置清单", 18f, P.navInk);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        col.addView(title);
        summaryView = UiKit.text(this, "", 12.5f, P.muteInk);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.setMargins(0, dp(3), 0, 0);
        col.addView(summaryView, slp);
        header.addView(col, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView refresh = UiKit.chipButton(this, P, "重新检查", "ghost");
        refresh.setOnClickListener(v -> {
            Toast.makeText(this, "正在重新检查…", Toast.LENGTH_SHORT).show();
            refresh();
        });
        header.addView(refresh);
        return header;
    }

    // ================================================================
    //  清单
    // ================================================================

    private void refresh() {
        new Thread(() -> {
            final List<Item> items = collect();
            runOnUiThread(() -> render(items));
        }, "setup-checklist").start();
    }

    /**
     * 采集清单。体检在主线程会抛（Room/su 都不能在主线程），所以放子线程。
     */
    private List<Item> collect() {
        List<Item> out = new ArrayList<>();
        List<Diagnostics.Check> checks;
        try {
            checks = Diagnostics.healthCheck(this);
        } catch (Throwable t) {
            checks = new ArrayList<>();
            out.add(new Item("体检执行失败", false, String.valueOf(t), null));
            return out;
        }
        for (Diagnostics.Check c : checks) {
            out.add(new Item(c.title, c.ok, c.detail, fixActionFor(c.title)));
        }
        out.add(desktopShortcutItem());
        return out;
    }

    /** 配置清单里「桌面快捷方式权限」这一项用的持久化标记键。 */
    private static final String PREF_SHORTCUT_CONFIRMED = "desktop_shortcut_confirmed";

    private android.content.SharedPreferences shortcutPrefs() {
        return getSharedPreferences("setup_checklist", MODE_PRIVATE);
    }

    /**
     * 桌面快捷方式权限项。
     *
     * <p>MIUI 的「桌面快捷方式」是私有权限（MIUIOP 10017），第三方没有任何公开接口
     * 能读到它真实的开/关状态（不在 AppOps 公开表、不是标准 runtime 权限）。
     * 所以这里的状态用的是「用户是否已确认去过权限页」这一持久化标记，
     * 而不是权限的真实开关——这点在 detail 里如实说明，避免误导。
     *
     * <p>影响：该权限关着时，点「添加到桌面」会静默无响应（真机实测）。
     */
    private Item desktopShortcutItem() {
        boolean confirmed = shortcutPrefs().getBoolean(PREF_SHORTCUT_CONFIRMED, false);
        String detail = confirmed
                ? "已确认去过权限页。该权限真实开关 MIUI 不提供给第三方读取，"
                  + "若添加桌面组件仍无响应，请再核对该开关是否真的打开。"
                : "影响桌面组件的添加——未开启时，点「添加到桌面」会静默无响应。"
                  + "点击直达权限页（其他权限 → 桌面快捷方式）确认打开。";
        return new Item("桌面快捷方式权限", confirmed, detail, this::openDesktopShortcut);
    }

    /** 跳「桌面快捷方式」权限页；跳成功即记为已确认（下次进来显示 ✓）。 */
    private void openDesktopShortcut() {
        if (WidgetPin.openDesktopShortcutPermissionPage(this)) {
            shortcutPrefs().edit().putBoolean(PREF_SHORTCUT_CONFIRMED, true).apply();
            // onResume 会自动重查并刷新列表，这里不用手动 render
        }
    }

    /**
     * 每一项对应「点进去怎么修」。
     *
     * <p>按体检项标题分派，标题是 {@link Diagnostics#healthCheck} 里的固定字符串。
     */
    private Runnable fixActionFor(String title) {
        if (title == null) return null;
        if (title.startsWith("root")) {
            return this::openRootManager;
        }
        if (title.startsWith("LSPosed 注入") || title.startsWith("LSPosed 作用域")
                || title.startsWith("配置通道")) {
            return this::openLsposed;
        }
        if (title.startsWith("通知权限")) {
            return this::openNotificationSettings;
        }
        if (title.startsWith("sqlite3")) {
            return this::deploySqlite3;
        }
        if (title.startsWith("待办库")) {
            return this::openNotesApp;
        }
        return null;
    }

    private void render(List<Item> items) {
        if (isFinishing() || isDestroyed()) return;
        listBox.removeAllViews();

        int okCount = 0;
        for (Item it : items) if (it.ok) okCount++;

        if (summaryView != null) {
            summaryView.setText(okCount == items.size()
                    ? "全部 " + items.size() + " 项已就绪"
                    : okCount + " / " + items.size() + " 项已就绪，点带 ✗ 的项去配置");
        }

        // 已就绪的放上面，待配置的放下面——用户最关心「还差什么」
        List<Item> okList = new ArrayList<>();
        List<Item> badList = new ArrayList<>();
        for (Item it : items) {
            if (it.ok) okList.add(it); else badList.add(it);
        }

        if (!badList.isEmpty()) {
            listBox.addView(UiKit.groupLabel(this, P, "还需要配置"));
            LinearLayout card = UiKit.card(this, P);
            boolean first = true;
            for (Item it : badList) {
                if (!first) card.addView(UiKit.divider(this, P));
                first = false;
                card.addView(buildRow(it));
            }
            listBox.addView(card, UiKit.cardLp(this, 0f));
        }

        if (!okList.isEmpty()) {
            listBox.addView(UiKit.groupLabel(this, P, "已就绪"));
            LinearLayout card = UiKit.card(this, P);
            boolean first = true;
            for (Item it : okList) {
                if (!first) card.addView(UiKit.divider(this, P));
                first = false;
                card.addView(buildRow(it));
            }
            listBox.addView(card, UiKit.cardLp(this, badList.isEmpty() ? 0f : 14f));
        }

        TextView foot = UiKit.text(this,
                "标记说明：✓ 已配置好；✗ 还需要处理，点这一行直接去对应的地方。\n"
                        + "从系统设置或 LSPosed 返回后，本页会自动重新检查。",
                12f, P.muteInk);
        foot.setLineSpacing(dp(3), 1.1f);
        foot.setPadding(dp(4), dp(14), dp(4), 0);
        listBox.addView(foot);
    }

    /** 一行：✓/✗ + 标题 + 详情，整行可点。 */
    private View buildRow(final Item it) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), dp(13), dp(14), dp(13));

        TextView mark = UiKit.text(this, it.ok ? "✓" : "✗", 17f,
                it.ok ? UiKit.OK : UiKit.DANGER);
        mark.setTypeface(null, Typeface.BOLD);
        mark.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(dp(26),
                ViewGroup.LayoutParams.WRAP_CONTENT);
        mlp.setMargins(0, 0, dp(10), 0);
        row.addView(mark, mlp);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);

        TextView title = UiKit.text(this, it.title, 14.5f, P.navInk);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        col.addView(title);

        if (it.detail != null && !it.detail.isEmpty()) {
            TextView detail = UiKit.text(this, it.detail, 11.5f, P.muteInk);
            detail.setLineSpacing(dp(2), 1.05f);
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            dlp.setMargins(0, dp(4), 0, 0);
            col.addView(detail, dlp);
        }
        row.addView(col, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (it.fix != null) {
            TextView go = UiKit.chipButton(this, P, it.ok ? "查看" : "去配置", "ghost");
            LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            glp.setMargins(dp(10), 0, 0, 0);
            go.setLayoutParams(glp);
            // chipButton 内部 setClickable(true)，会自己消费点击、不冒泡到 row，
            // 所以监听必须挂在按钮上（0.9.9 踩过同样的坑）。
            go.setOnClickListener(v -> it.fix.run());
            row.addView(go);
            row.setOnClickListener(v -> it.fix.run());
        }
        return row;
    }

    // ================================================================
    //  修复动作
    // ================================================================

    private void openRootManager() {
        String[] packages = {
                "me.weishu.kernelsu", "com.rifsxd.ksunext",
                "io.github.rifsxd.ksunext", "com.topjohnwu.magisk"
        };
        for (String pkg : packages) {
            try {
                Intent i = getPackageManager().getLaunchIntentForPackage(pkg);
                if (i != null) {
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(i);
                    return;
                }
            } catch (Throwable ignored) { }
        }
        Toast.makeText(this,
                "未找到 Root 管理器。请打开设备上的 KernelSU / Magisk 应用，"
                        + "在「超级用户」里允许 HyperPickup。",
                Toast.LENGTH_LONG).show();
    }

    private void openLsposed() {
        if (LsposedEntry.openModule(this)) {
            Toast.makeText(this,
                    "在 LSPosed 里点「模块」→ HyperPickup → 打开「启用模块」，"
                            + "并勾选作用域。回来后本页会自动重新检查。",
                    Toast.LENGTH_LONG).show();
        } else {
            Toast.makeText(this, "没找到 LSPosed 管理器入口。\n"
                    + LsposedEntry.manualHint(), Toast.LENGTH_LONG).show();
        }
    }

    private void openNotificationSettings() {
        try {
            Intent i = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
            i.putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
            startActivity(i);
        } catch (Throwable t) {
            try {
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + getPackageName())));
            } catch (Throwable t2) {
                Toast.makeText(this, "无法打开系统应用设置", Toast.LENGTH_LONG).show();
            }
        }
    }

    private void deploySqlite3() {
        Toast.makeText(this, "正在部署 sqlite3…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            String msg;
            try {
                // deploySqlite3 返回的是人话结果字符串，直接展示
                msg = Repair.deploySqlite3(this);
                if (msg == null || msg.trim().isEmpty()) msg = "部署已完成";
            } catch (Throwable t) {
                msg = "部署失败：" + t.getMessage();
            }
            final String m = msg;
            runOnUiThread(() -> {
                Toast.makeText(this, m, Toast.LENGTH_LONG).show();
                refresh();
            });
        }, "setup-sqlite").start();
    }

    private void openNotesApp() {
        Toast.makeText(this,
                "待办库是懒创建的：先在「小米笔记 / 日历」里手动建一条待办，"
                        + "再回来重新检查。",
                Toast.LENGTH_LONG).show();
    }

    // ================================================================

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
