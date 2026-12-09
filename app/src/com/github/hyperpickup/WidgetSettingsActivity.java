package com.github.hyperpickup;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/**
 * 小组件的内容设置页：显示什么（取件码 / 地点）、最多几条，外加「外观」入口。
 *
 * <p>0.6.3 起样式只有一处入口——配色、背景色、透明度、字号都收进
 * {@link WidgetAppearanceActivity}。本页只留内容项，避免两页写同一份参数互相覆盖。
 * 文件里残留的配色 / 色阶 / 字号控件方法暂未删除，控件为 null 时相关刷新方法会自行跳过。
 *
 * 改动即时生效（写 WidgetPrefs 后立刻刷小组件），不需要「保存」按钮。
 */
public class WidgetSettingsActivity extends Activity {

    private UiKit.Palette P;
    private LinearLayout rowsSeg;
    /** 0.18.0：「显示行数」分段容器（自动 / 2 / 3 / 4 / 5 / 6 / 8 行）。 */
    private LinearLayout rowCountSeg;
    /** 0.18.0：行数选择下方的说明文字（按当前格子大小提示实际能放几行）。 */
    private android.widget.TextView rowCountHint;
    /** v4.0.2：预览改成动态行列表（支持「含已完成」模式下多画一行完成的） */
    private LinearLayout previewRows;
    /** 预览的外框：主题/透明度变化时要换背景 */
    private TextView previewTitle;

    private TextView previewCount;
    private UiKit.Switch placeSwitch;
    private UiKit.Switch codeSwitch;
    /** 下级的整行容器——上级关掉时要整行变淡 */
    private LinearLayout placeRow;
    /** 根布局 / 底部预览区：抓完背景只换这一块，不重建整页 */
    private LinearLayout rootView;
    private View previewDock;
    /** 屏幕像素尺寸（预览框换算要用） */
    private int screenW, screenH;
    /** 组件在桌面上的位置（v4.1.0）：预览卡片按它的宽高比渲染 */
    private WidgetPlacement placement;
    /** 预览内容相对真实组件的缩放系数 */
    private float previewScale = 1f;
    /**
     * 预览里「行」的缩放（v4.2.1）。
     *
     * <p>预览固定画三条示例（2 在途 + 1 完成），但组件高度只够两行时，
     * 三条会顶出卡片底边（真机上第三条被裁掉一半）。所以按「可用高度 ÷ 3 行」
     * 反推一个行高比例，行高和字号一起缩，三条稳稳塞进去。
     */
    private float previewRowScale = 1f;
    /** 「重新对齐」进行中：连点会连开抓取页，用标志位挡住 */
    private boolean realigning = false;
    /** 桌面上到底有没有组件。示例预览要覆盖在途 + 完成，和真实组件分开算。 */
    private boolean previewOnDesktop = false;
    /** 本次进页面是否已经做过「位置有没有被拖动」的静默检查 */
    private boolean resumeChecked = false;
    /** 从「无障碍中枢」回来、服务已开启 → 自动补一次重新校准 */
    private boolean recalibrateOnResume = false;
    private static final int REQ_BACKDROP = 1001;

    /**
     * ScrollView 的固定 ID（v4.2.1）。
     *
     * <p>代码里 new 出来的视图默认没有 ID，而 View 的状态保存（包括滚动位置）
     * 只认「有 ID 的视图」—— 没有 ID 就什么都不存，重建后页面回到最顶上。
     * 这一页虽然已经不再用 {@code recreate()} 刷界面了，但旋转、切换系统深色、
     * 改系统字号这些配置变更仍会重建 Activity，给个固定 ID 就能把滚动位置带回来。
     */
    private static final int SCROLL_ID = 0x0A0A0001;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        // v4.0：先定主题再 setContentView，否则会先按浅色建界面
        // v4.1.0：这一页要透出真实壁纸，用 wallpaper 变体
        // v4.1.0：这一页恢复成**不透明**页面 —— 背景由「抓下来的那块壁纸」提供，
        // 不再靠窗口透明。这样布局完全自由：预览放哪、放多大都行。
        UiKit.applyTheme(this);
        super.onCreate(savedInstanceState);
        P = UiKit.palette(this);
        getWindow().setStatusBarColor(P.bg);
        try {
            getWindow().getDecorView().setSystemUiVisibility(
                    UiKit.isDark(this) ? 0 : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        } catch (Throwable ignored) { }

        {
            int ww, hh;
            try {
                if (android.os.Build.VERSION.SDK_INT >= 30) {
                    android.graphics.Rect b = getWindowManager()
                            .getMaximumWindowMetrics().getBounds();
                    ww = b.width();
                    hh = b.height();
                } else {
                    android.util.DisplayMetrics dm = new android.util.DisplayMetrics();
                    getWindowManager().getDefaultDisplay().getRealMetrics(dm);
                    ww = dm.widthPixels;
                    hh = dm.heightPixels;
                }
            } catch (Throwable t) {
                ww = getResources().getDisplayMetrics().widthPixels;
                hh = getResources().getDisplayMetrics().heightPixels;
            }
            screenW = ww;
            screenH = hh;
        }

        // 没有组件时不要用缓存：那是上一个组件的坐标/尺寸，套到「示例预览」上
        // 会得到一条形状奇怪的框（真机上出现过占满整屏的预览）。
        final boolean onDesktop = WidgetPlacement.hasWidget(this);
        previewOnDesktop = onDesktop;
        WidgetPlacement pl = onDesktop ? WidgetPlacement.cached(this) : null;
        if (pl == null) pl = WidgetPlacement.fallback(this);
        placement = pl;

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(UiKit.pageBgColor(this));
        root.addView(buildHeader());
        rootView = root;

        ScrollView sv = new ScrollView(this);
        // 有 ID 才会保存/恢复滚动位置（见 SCROLL_ID 的说明）
        sv.setId(SCROLL_ID);
        sv.setFillViewport(true);
        sv.setPadding(dp(18), dp(4), dp(18), dp(6));
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        sv.addView(box, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        // v4.1.0：实时预览固定在底部，不参与滚动 —— 调上面任何一项都能立刻看到，
        // 不会因为滚动把预览滚出屏幕。
        previewDock = buildPreviewDock(pl, onDesktop, screenW, screenH);
        root.addView(previewDock);

        // v4.2.1：从长按图标的「添加小部件」快捷方式进来时，直接把添加请求发出去，
        // 用户少点一次。这时也不自动抓背景 —— 两套界面（抓图页 + 系统添加页）会打架。
        boolean autoPin = savedInstanceState == null && getIntent() != null
                && getIntent().getBooleanExtra(WidgetPin.EXTRA_AUTO_PIN, false);
        if (autoPin) {
            root.postDelayed(() -> WidgetPin.quickPin(this), 600);
        } else if (onDesktop && !WidgetBackdrop.exists(this)) {
            // v4.1.0：第一次进这个页面、还没有背景图时，自动抓一次。
            // 不让用户先面对一块灰底发愣，也不用教他再点一次按钮。
            root.postDelayed(this::captureBackdrop, 350);
        }
        // v4.2.1：长按快捷方式判定「没权限」时，由透明中转页把用户送到这里来弹引导。
        // 不在透明页弹 —— 那种窗口上的 Dialog 会点不动也不消失（真机实测）。
        if (savedInstanceState == null && getIntent() != null
                && getIntent().getBooleanExtra(WidgetAddActivity.EXTRA_SHOW_GUIDE, false)) {
            root.postDelayed(() -> WidgetPin.showGuideFor(this), 260);
        }
        box.addView(buildSettingsCard(), UiKit.cardLp(this, 10));
        LinearLayout.LayoutParams appearanceLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        appearanceLp.setMargins(dp(16), dp(10), dp(16), 0);
        LinearLayout appearanceLink = UiKit.row(this, P, R.drawable.ic_palette,
                "外观", "皮肤、颜色、字号、透明度、高光与圆角都在这里",
                UiKit.chevron(this, P));
        appearanceLink.setOnClickListener(v -> startActivity(
                new Intent(this, WidgetAppearanceActivity.class)));
        box.addView(appearanceLink, appearanceLp);
        // 0.6.3：原「重置组件样式」与外观页的「恢复当前组件默认样式」是同一个动作
        // （都调 WidgetAppearancePrefs.reset），这里删掉，只留外观页那一处。

        // v4.2.1：添加入口 + 一句场景说明（用户原话：把中间那些废话全删掉）。
        //
        // 真机结论（K90 Pro Max / HyperOS 4.0）：Android 桌面在 App 更新后
        // 【不会重建】已有小组件的视图树——只在首次添加时 inflate 一次 initialLayout，
        // 之后的 updateAppWidget 只是往那棵旧树上套数据。布局或逻辑一变，
        // 桌面上那个组件就停在旧版本（连按钮行为也是旧的）。
        // 系统没有让 App 主动重建的 API，只能移除后重新添加。
        TextView readd = UiKit.text(this, "部署到桌面", 13.5f, P.accentInk);
        readd.setGravity(Gravity.CENTER);
        readd.setTypeface(null, Typeface.BOLD);
        readd.setPadding(0, dp(12), 0, dp(12));
        readd.setBackground(UiKit.bg(P.chipBg, this, 12));
        readd.setOnClickListener(v -> WidgetPin.quickPin(this));
        LinearLayout.LayoutParams rlp2 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp2.setMargins(0, dp(10), 0, 0);
        box.addView(readd, rlp2);

        TextView note = UiKit.text(this,
                "桌面还没有组件：点上面的「部署到桌面」。\n"
                        + "桌面上已经有了：更新 App 不会重建旧组件的界面和功能，"
                        + "显示错乱或按钮失灵时，先长按组件「移除」，再点「部署到桌面」加一个新的。",
                12f, P.muteInk);
        note.setLineSpacing(dp(3), 1f);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nlp.setMargins(dp(4), dp(12), dp(4), 0);
        box.addView(note, nlp);

        // 负一屏入口：检测到小米智能助手即展示（v4.6.0 起跨版本通用适配，
        // 不再要求 HyperOS 4 / 实测基线版本）；本模块 Hook 会将本地
        // NegativeScreenWidgetProvider 注入负一屏组件库。未装智能助手时不展示。
        if (WidgetPin.paVersionName(this) != null) {
            TextView negativeScreen = UiKit.text(this,
                    "部署到负一屏", 13.5f, P.accentInk);
            negativeScreen.setGravity(Gravity.CENTER);
            negativeScreen.setTypeface(null, Typeface.BOLD);
            negativeScreen.setPadding(0, dp(12), 0, dp(12));
            negativeScreen.setBackground(UiKit.bg(P.chipBg, this, 12));
            negativeScreen.setOnClickListener(v -> WidgetPin.openNegativeScreenPicker(this));
            LinearLayout.LayoutParams paLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            paLp.setMargins(0, dp(10), 0, 0);
            box.addView(negativeScreen, paLp);

            TextView paNote = UiKit.text(this,
                    "打开负一屏组件库 → 选「HyperPickup」→ 添加。\n"
                            + "实测基线 " + WidgetPin.PA_TESTED_VERSION_NAME
                            + " · 当前 " + (WidgetPin.paVersionName(this) == null
                            ? "未安装" : WidgetPin.paVersionName(this)
                            + (WidgetPin.paVersionTested(this) ? "（已实测）" : "（未实测 · 通用适配）")),
                    12f, P.muteInk);
            paNote.setLineSpacing(dp(3), 1f);
            LinearLayout.LayoutParams paNoteLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            paNoteLp.setMargins(dp(4), dp(8), dp(4), 0);
            box.addView(paNote, paNoteLp);

            // v4.7.0：一键适配日志导出——其它版本智能助手失效时，
            // 用户点这里就能把 PickupNegative / PICKUPDEBUG 日志 + 智能助手版本信息
            // 打成 txt 分享出去，开发者凭日志补 Hook 候选即可。
            TextView logPack = UiKit.text(this,
                    "适配日志导出", 13.5f, P.accentInk);
            logPack.setGravity(Gravity.CENTER);
            logPack.setTypeface(null, Typeface.BOLD);
            logPack.setPadding(0, dp(12), 0, dp(12));
            logPack.setBackground(UiKit.bg(P.chipBg, this, 12));
            logPack.setOnClickListener(v -> NegativeScreenLogPack.collectAndShare(this));
            LinearLayout.LayoutParams lpLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lpLp.setMargins(0, dp(10), 0, 0);
            box.addView(logPack, lpLp);

            TextView logPackNote = UiKit.text(this,
                    "其它版本适配不上时点这里：一键打包适配日志发到 Issue。",
                    12f, P.muteInk);
            logPackNote.setLineSpacing(dp(3), 1f);
            LinearLayout.LayoutParams lpnLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lpnLp.setMargins(dp(4), dp(8), dp(4), 0);
            box.addView(logPackNote, lpnLp);
        }

        // v4.2.1：自检入口（用户要求加回）。
        // 页面本身已经精简成「跑一遍 → 复制结果 → 发群」，
        // 这里只放一个不打扰的次级按钮。
        TextView diag = UiKit.text(this, "组件体检", 13.5f, P.accentInk);
        diag.setGravity(Gravity.CENTER);
        diag.setTypeface(null, Typeface.BOLD);
        diag.setPadding(0, dp(12), 0, dp(12));
        diag.setBackground(UiKit.bg(P.chipBg, this, 12));
        diag.setOnClickListener(v -> startActivity(
                new android.content.Intent(this, WidgetDiagActivity.class)));
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dlp.setMargins(0, dp(10), 0, 0);
        box.addView(diag, dlp);

        setContentView(root);
        rebuildSegments();
        refreshPreview();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // v4.2.1：用户刚从「权限管理 → 桌面快捷方式」回来 —— 直接重试一次添加，
        // 不用他自己再点一遍按钮。只有「是引导弹窗把他送过去的」才会置这个标记。
        if (WidgetPin.consumePermissionRetry()) {
            rootView.postDelayed(() -> WidgetPin.quickPin(this), 400);
        }
        // 刚从「无障碍中枢」回来、服务已经开了：自动补一次重新校准，
        // 用户不用再自己找「重新校准」按钮。
        if (recalibrateOnResume && a11yEnabled()) {
            recalibrateOnResume = false;
            // 服务刚开，但这一刻桌面被本页盖着，它还读不到；
            // 这里不自动抓背景（那会按估算位置裁一张错的图），只把下一步说清楚。
            Toast.makeText(this,
                    "已开启。回桌面看一眼再回来，预览就会按实际位置对齐",
                    Toast.LENGTH_LONG).show();
        }
        // v4.1.0：用户在桌面上把组件拖走 / 拉大拉小之后，缓存里的格子就过期了。
        // 这里静默比一次：只有 root 通道已经建好（之前授权过）才做，
        // 不会因为进这个页面就弹 Magisk 授权；位置真变了才重抓背景。
        if (!previewOnDesktop || realigning || resumeChecked) return;
        resumeChecked = true;
        if (!RootShell.isReady()) return;

        new Thread(() -> {
            final WidgetPlacement now;
            try {
                now = WidgetPlacement.remeasure(this);
            } catch (Throwable t) {
                return;
            }
            if (now == null) return;
            WidgetPlacement old = placement;
            boolean moved = old == null
                    || Math.abs(old.top - now.top) > 0.002f
                    || Math.abs(old.bottom - now.bottom) > 0.002f
                    || Math.abs(old.left - now.left) > 0.002f
                    || Math.abs(old.right - now.right) > 0.002f;
            if (!moved) return;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                captureBackdrop();
            });
        }, "placement-resume").start();
    }

    private View buildHeader() {
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(14), dp(14), dp(20), dp(10));
        // v4.1.0：这一页整窗透明（透壁纸），标题栏不加底色就会被壁纸糊住。
        header.setBackgroundColor(P.bg);

        TextView back = UiKit.text(this, "‹", 30f, P.navInk);
        back.setGravity(Gravity.CENTER);
        back.setPadding(dp(10), 0, dp(10), dp(4));
        back.setOnClickListener(v -> finish());
        header.addView(back);

        TextView title = UiKit.text(this, "小组件", 21f, P.navInk);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        header.addView(title, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return header;
    }

    /**
     * 「重新校准」（v4.1.0，原名「重新对齐」）。
     *
     * <p>把「重测位置」和「重抓背景」合成动作。这两件事对用户是同一件事——
     * 都是「让预览和桌面一致」，拆成两个按钮只会让人犹豫点哪个。
     * 所以原来那张「预览位置」卡片整个去掉了，入口就留在预览区右上角。
     *
     * <p>位置读不到也照样抓背景：至少壁纸那块能对上，不至于白点一下。
     */
    private void realign() {
        if (realigning) return;
        realigning = true;
        // 这里以前会弹「正在重新校准…」的 Toast：它正好停在屏幕下方，
        // 450ms 后的截图会把它一起拍进背景图，预览底部就多出一条灰条。
        // 抓取页本身会闪一下，够当反馈了，不再用 Toast。

        new Thread(() -> {
            WidgetPlacement p = null;
            try {
                p = WidgetPlacement.remeasure(this);
            } catch (Throwable t) {
                android.util.Log.w("PICKUPDEBUG", "realign 读位置失败: " + t);
            }
            final WidgetPlacement got = p;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    realigning = false;
                    return;
                }
                if (got == null) {
                    Toast.makeText(this,
                            "没读到桌面位置（需要 root 或无障碍权限），先按原有位置更新背景",
                            Toast.LENGTH_LONG).show();
                    captureBackdrop();
                    return;
                }
                // 把这次算出的矩形直接带给抓取页，避免它再读一次缓存读到别的值
                WidgetBackdrop.setPending(got);

                boolean exact = got.fromLauncher || got.fromCalib;
                if (!exact && a11yEnabled()) {
                    // 服务开着，但这一刻桌面不在前台、还没读到 → 回桌面停一下就好
                    Toast.makeText(this,
                            "位置还是估算的：回桌面停一秒再进来，就能对上",
                            Toast.LENGTH_LONG).show();
                    captureBackdrop();
                    return;
                }
                if (!exact) {
                    // 没有标定、服务也关着：这才是真的需要用户开权限的场景。
                    // 不直接抓背景 —— 先让他决定，免得抓完再弹窗、页面又被重建。
                    realigning = false;
                    showA11yDialog(() -> {
                        realigning = true;
                        captureBackdrop();
                    });
                    return;
                }
                // 走到这里交给抓取页；回来后整页 recreate，realigning 自然复位
                captureBackdrop();
            });
        }, "realign").start();
    }

    /**
     * 按上级开关的状态刷新下级的可用性。
     *
     * <p>用「变淡 + 不可点」而不是「隐藏」：隐藏会让用户以为没这个功能；
     * 变淡保留位置和当前值，一眼能看出「它还在，只是现在不生效」。
     */
    private void refreshSubordinateRows() {
        boolean on = WidgetPrefs.showCode(this);
        if (placeRow != null) {
            placeRow.setAlpha(on ? 1f : 0.4f);
        }
        if (placeSwitch != null) {
            placeSwitch.setEnabled(on);
        }
    }

    /**
     * 中枢卡片（v4.2）：所有「组件长什么样」的选项合并成一张。
     *
     * <p>0.6.3：只剩「显示」与「显示内容」两段；样式项全部交给外观页。
     */
    private View buildSettingsCard() {
        LinearLayout card = UiKit.card(this, P);
        card.setPadding(dp(16), dp(12), dp(16), dp(14));

        // 0.6.3：配色 / 组件背景色 / 透明度 / 字号统一收到「外观」页（WidgetAppearanceActivity），
        // 本页只负责「显示什么、显示几条」。两页各写一份参数的旧结构会互相覆盖
        // （改字号顺带固化透明度、选配色清掉文字色），这里不再提供第二处入口。
        // ---- 显示 ----
        codeSwitch = new UiKit.Switch(this, P, WidgetPrefs.showCode(this));
        codeSwitch.setOnToggle(on -> {
            WidgetPrefs.setShowCode(this, on);
            refreshSubordinateRows();
            applyToWidget();
            refreshPreview();
        });
        card.addView(UiKit.row(this, P, R.drawable.ic_qr, "显示取件码",
                "关掉后只显示件数", codeSwitch));

        card.addView(UiKit.divider(this, P));
        placeSwitch = new UiKit.Switch(this, P, WidgetPrefs.showPlace(this));
        placeSwitch.setOnToggle(on -> {
            if (!WidgetPrefs.showCode(this)) return;
            WidgetPrefs.setShowPlace(this, on);
            applyToWidget();
            refreshPreview();
        });
        placeRow = UiKit.row(this, P, R.drawable.ic_pin, "显示取件地点",
                "关掉后只显示大号取件码", placeSwitch);
        card.addView(placeRow);
        refreshSubordinateRows();

        // ---- 显示内容 ----
        card.addView(UiKit.divider(this, P));
        card.addView(sectionHead("显示内容", "选待取或含已取件 · 条数由组件高度决定"));
        rowsSeg = new LinearLayout(this);
        rowsSeg.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.setMargins(0, 0, 0, dp(4));
        card.addView(rowsSeg, rlp);

        // ---- 0.18.0：显示行数 ----
        //
        // 为什么需要这个：HyperOS 桌面与负一屏都不按 minHeight 分格子，
        // 只给固定尺寸（负一屏 143dp / 桌面 188dp，min==max 区间退化）。
        // 「多注册 provider 让用户选大组件」已验证无效——系统把多个 provider
        // 映射到同一尺寸，外观完全一样。
        //
        // 所以只能反过来：外框不变，内部多塞几行（压行高）。
        // 外框大小改不了，Android 没有让 App 改组件占位的 API。
        card.addView(UiKit.divider(this, P));
        card.addView(sectionHead("显示行数", "组件外框由桌面决定，这里只改内部行数"));
        rowCountSeg = new LinearLayout(this);
        rowCountSeg.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rclp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rclp.setMargins(0, 0, 0, dp(4));
        card.addView(rowCountSeg, rclp);

        rowCountHint = UiKit.text(this, "", 11.5f, UiKit.INK3);
        rowCountHint.setLineSpacing(dp(2), 1.1f);
        card.addView(rowCountHint);

        return card;
    }

    /** 分段小标题：左标题、右当前值（都为正文色，靠字号区分层级） */
    private View sectionHead(String title, String value) {
        LinearLayout h = new LinearLayout(this);
        h.setOrientation(LinearLayout.HORIZONTAL);
        h.setGravity(Gravity.CENTER_VERTICAL);
        h.setPadding(0, dp(10), 0, dp(8));
        h.addView(UiKit.text(this, title, 14f, P.navInk),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (value != null) {
            h.addView(UiKit.text(this, value, 12f, P.muteInk));
        }
        return h;
    }

    /**
     * 底部固定预览（v4.1.0）。
     *
     * <p>背景完全透明：窗口后面是系统画的真实壁纸，所以这里看到的就是
     * 桌面上那张壁纸的原始渲染 —— 不截图、不读图、不要任何权限。
     *
     * <p>它挂在根布局底部而不是滚动区里：调上面的控件时它始终露着，
     * 不用来回滚。
     */
    /**
     * 底部固定的「实时预览」区（v4.1.0）。
     *
     * <p>不参与滚动：调上面的字号、配色、显示项时它始终露着，改一下就能看到结果。
     *
     * <p><b>桌面上有没有组件，这里都画预览。</b>没有组件时用一块中性渐变当背景，
     * 用户照样能先把样式调好，等他添加了组件，同一套中枢直接生效——不让「还没添加」
     * 变成「什么都不能试」。
     *
     * <p>右上角只有一个动作：有组件是「重新对齐」（重测位置 + 重抓背景），
     * 没组件是「添加到桌面」。位置信息不再单独占一行。
     */
    /**
     * 预览用的行颜色。
     *
     * <p>和 {@code PickupWidgetProvider.rowColor} 同一套规则，区别只在于数据源。
     * 0.6.3 起样式统一在外观页调，这里不再有「临时挑色」的中间态，直接读已保存值。
     */
    private int previewRowColor(int index, int alpha) {
        int[] pal = PickupWidgetProvider.rampOf(WidgetPrefs.palette(this), WidgetPrefs.customColor(this));
        int rgb;
        if (pal == null) {
            rgb = PickupWidgetProvider.isLightTheme(this) ? 0x1C1C1E : 0xFFFFFF;
        } else {
            rgb = pal[((index % pal.length) + pal.length) % pal.length];
        }
        return (alpha << 24) | (rgb & 0xFFFFFF);
    }

    private View buildPreviewDock(WidgetPlacement pl, boolean onDesktop,
                                  int screenW, int screenH) {

        LinearLayout dock = new LinearLayout(this);
        dock.setOrientation(LinearLayout.VERTICAL);
        dock.setBackgroundColor(P.bg);
        dock.setPadding(dp(18), dp(8), dp(18), dp(20));

        View line = new View(this);
        line.setBackgroundColor(0x1A888888);
        dock.addView(line, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(0.8f))));

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp.setMargins(0, dp(10), 0, dp(8));
        dock.addView(head, hlp);

        // 告诉用户当前预览是「桌面给的精确矩形」还是「按格子估算」——
        // 加了桌面作用域就能变前者，用户自己看得见，不用猜。
        boolean exact = pl != null && (pl.fromLauncher || pl.fromCalib);
        String src = exact ? "精确对齐" : "按格子估算";
        TextView title = UiKit.text(this, "小组件实时预览 · " + src, 13f, P.muteInk);
        if (!exact && onDesktop) {
            // 估算态给一个明确的出口：点这行能看到「为什么不准、怎么变准」
            title.setText("小组件实时预览 · 按格子估算（点此修正）");
            title.setOnClickListener(v -> showA11yDialog());
        }
        head.addView(title, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView action = UiKit.text(this, onDesktop ? "重新校准" : "添加到桌面",
                12.5f, P.accentInk);
        action.setPadding(dp(14), dp(10), dp(2), dp(10));
        if (onDesktop) {
            action.setOnClickListener(v -> realign());
        } else {
            // v4.2.1：先真的发一次「放到桌面」请求（HyperOS 常常静默吞掉，
            // 所以 WidgetPin 会带回调 + 超时，失败再给手动步骤）
            action.setOnClickListener(v -> WidgetPin.quickPin(this));
        }
        head.addView(action);

        // 没组件时不读旧图：那可能是上一个组件留下的，容易误导。
        android.graphics.Bitmap bg = onDesktop ? WidgetBackdrop.load(this) : null;

        // 预览要展示的是「整块格子」——桌面上拖尺寸时那个蓝框，
        // 不是卡片本身。只展示卡片会把四角圆边和周围留白切掉，
        // 看着像一张贴纸，而不是它在桌面上的样子。
        float[] frame = pl != null ? pl.previewRatios(this) : null;
        float frameW;
        float frameH;
        if (frame != null) {
            frameW = Math.max(1f, (frame[2] - frame[0]) * screenW);
            frameH = Math.max(1f, (frame[3] - frame[1]) * screenH);
        } else if (pl != null) {
            frameW = Math.max(1f, (pl.right - pl.left) * screenW);
            frameH = Math.max(1f, (pl.bottom - pl.top) * screenH);
        } else {
            frameW = screenW;
            frameH = screenH * 0.30f;
        }
        float ratio = frameH / frameW;
        // 背景图就是按格子框裁的，以它为准（比例和画面天然对齐）
        if (bg != null && bg.getWidth() > 0) {
            ratio = bg.getHeight() / (float) bg.getWidth();
        }

        int availW = screenW - dp(18) * 2;
        // 0.40 时预览框底部会顶到系统手势导航栏下面，被遮出一条灰边。
        // 0.32 让出导航栏和「重新校准」那一行的空间，底部不再贴边。
        int maxH = (int) (screenH * 0.32f);
        int boxW = availW;
        int boxH = (int) (boxW * ratio);
        if (boxH > maxH) {
            boxH = maxH;
            boxW = (int) (boxH / Math.max(0.01f, ratio));
        }

        android.widget.FrameLayout stage = new android.widget.FrameLayout(this);
        if (bg != null) {
            stage.setBackground(new android.graphics.drawable.BitmapDrawable(getResources(), bg));
        } else {
            stage.setBackgroundResource(R.drawable.widget_preview_placeholder);
        }
        // 框本身不裁圆角：它是桌面上的格子边界，直角才对。
        // 曲边由里面的卡片负责——那才是组件真正的样子。
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(boxW, boxH);
        slp.gravity = Gravity.CENTER_HORIZONTAL;
        dock.addView(stage, slp);

        // 卡片在框内按「四边等距」内缩：框本身就是卡片 ± 一圈壁纸生成的，
        // 所以上下左右留白一致，也不会把卡片底边裁掉（之前是画到框外被切）。
        float[] inset = pl != null ? pl.previewInset(this) : new float[]{0, 0, 0, 0};
        int cardL = Math.round(inset[0] * boxW);
        int cardT = Math.round(inset[1] * boxH);
        int cardR = Math.round(inset[2] * boxW);
        int cardB = Math.round(inset[3] * boxH);
        int cardW = Math.max(dp(60), boxW - cardL - cardR);
        int cardH = Math.max(dp(40), boxH - cardT - cardB);

        // 内容按「真实卡片宽度 → 预览卡片宽度」等比缩。
        // 用卡片自身宽度，不用框宽：框里含四周留白，拿它当基准会整体偏小。
        float realCardW = pl != null
                ? Math.max(1f, (pl.right - pl.left) * screenW)
                : Math.max(1f, frameW);
        float k = cardW / realCardW;
        k = Math.max(0.2f, Math.min(1.4f, k));

        // 圆角跟真实卡片一致（drawable 里是 20dp）
        final float corner = Math.max(4f, dp(20) * k);
        android.widget.FrameLayout card = new android.widget.FrameLayout(this);
        card.setBackgroundResource(PickupWidgetProvider.backgroundRes(this));
        card.setClipToOutline(true);
        card.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override
            public void getOutline(android.view.View v, android.graphics.Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), corner);
            }
        });
        android.widget.FrameLayout.LayoutParams clp =
                new android.widget.FrameLayout.LayoutParams(cardW, cardH);
        clp.leftMargin = cardL;
        clp.topMargin = cardT;
        stage.addView(card, clp);

        int padPx = (int) (dp(10) * k);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(padPx, padPx, padPx, padPx);
        card.addView(content, new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        previewScale = k;
        // 三条示例要能塞进卡片：按「可用高度 ÷ 3 行」反推行高比例
        int rowAvail = cardH - padPx * 2 - (int) (dp(34) * k);   // 减去内边距和标题行
        float kRows = rowAvail > 0
                ? rowAvail / (3f * dp(WidgetPrefs.ROW_DP)) : k;
        previewRowScale = Math.max(k * 0.6f, Math.min(k, kRows));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        previewTitle = UiKit.text(this, "包裹记录", 18f * k, 0xFFFFFFFF);
        previewTitle.setTypeface(null, Typeface.BOLD);
        row.addView(previewTitle, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        previewCount = UiKit.text(this, "", 12f * k, 0xB3FFFFFF);
        row.addView(previewCount);
        content.addView(row);

        previewRows = new LinearLayout(this);
        previewRows.setOrientation(LinearLayout.VERTICAL);
        content.addView(previewRows, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 一行说明，只在「画面不是真桌面」时出现。
        // 放在卡片**外面**：示例有 3 行，压在里面会把第三行挡住（真机上出现过）。
        String hintText = null;
        if (!onDesktop) {
            hintText = "示例预览 · 添加到桌面后会自动换成你的桌面";
        } else if (bg == null) {
            hintText = "点右上角「重新校准」，换成你的桌面背景";
        }
        if (hintText != null) {
            TextView hint = UiKit.text(this, hintText, 11.5f, P.muteInk);
            hint.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams hlp2 = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            hlp2.setMargins(0, dp(8), 0, 0);
            dock.addView(hint, hlp2);
        }
        applyDockInsets(dock);
        return dock;
    }

    /**
     * 底部让出系统手势条 / 导航栏。
     *
     * <p>本页是 edge-to-edge 的（内容画到系统栏下面），不处理 insets 的话
     * 预览框会一路画到导航条底下，真机上就是「预览最下面还有一条灰带」——
     * 那其实是系统手势条压在上面。这里按 insets 加内边距，取不到时退一个固定值。
     *
     * <p>v4.2.1：改成**建视图时同步算好**。以前整段放在 {@code post()} 里 ——
     * 第一帧用 20dp、第二帧才换成 nav+10dp，dock 高度一变，上面的预览就往上跳一下，
     * 这就是点按钮时看到的「抖」。
     */
    private void applyDockInsets(View dock) {
        int nav = navBarHeightPx();
        int bottom = Math.max(dp(20), nav > 0 ? nav + dp(10) : dp(30));
        if (dock.getPaddingBottom() != bottom) {
            dock.setPadding(dock.getPaddingLeft(), dock.getPaddingTop(),
                    dock.getPaddingRight(), bottom);
        }
    }

    /** 手势条 / 导航栏高度（px）；拿不到返回 0 */
    private int navBarHeightPx() {
        int nav = 0;
        try {
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                android.view.WindowInsets in = getWindowManager()
                        .getCurrentWindowMetrics().getWindowInsets();
                if (in != null) {
                    nav = in.getInsets(android.view.WindowInsets.Type.navigationBars()).bottom;
                }
            }
        } catch (Throwable ignored) { }
        if (nav == 0) {
            try {
                int id = getResources().getIdentifier("navigation_bar_height", "dimen", "android");
                if (id > 0) nav = getResources().getDimensionPixelSize(id);
            } catch (Throwable ignored) { }
        }
        return nav;
    }

    /**
     * 什么时候真的需要「桌面位置读取」。
     *
     * <p>标定（格子尺寸、网格原点、卡片留白）是一次性算出来存本地的，
     * 之后只要有格子就能换算像素 —— 所以关掉服务，挪动/缩放依然算得准。
     * 真正需要它的只有三种时候：
     * ① 还没建立过标定（新装、清过数据）；
     * ② 换了主题/字体/桌面网格，旧标定失效；
     * ③ 没有 root、读不到桌面库。
     * 所以提示只在「现在是估算」时出现，精确态不打扰。
     */
    private void showA11yDialog() {
        showA11yDialog(null);
    }

    /**
     * @param onUseEstimate 点「先用估算」后要做的事（重新校准流程里是继续抓背景）；
     *                      为 null 表示只是解释一下
     */
    private void showA11yDialog(Runnable onUseEstimate) {
        if (isFinishing() || isDestroyed()) return;

        if (a11yEnabled()) {
            // 已经开了、只是服务还没读到桌面：这时候再引导去开权限只会让人困惑
            UiKit.dialog(this, P, R.drawable.ic_pin, "已经开启，还差一步",
                    "「HyperPickup - 桌面位置读取」是开着的，但刚才桌面被这个页面盖住，"
                            + "服务读不到它。\n\n"
                            + "回桌面看一眼再回来（或点右上角「重新校准」前先回一次桌面），"
                            + "预览就会按实际位置对齐。",
                    (View) null,
                    UiKit.primary("知道了", () -> { }));
            return;
        }

        UiKit.dialog(this, P, R.drawable.ic_pin, "让预览和桌面完全对齐",
                "现在的位置是按桌面网格估算的，可能偏几十像素。\n\n"
                        + "「HyperPickup - 桌面位置读取」是系统的无障碍服务，只读桌面窗口里"
                        + "我们自己这个组件的位置和尺寸，不读其它应用的内容，也不替你执行任何操作。\n\n"
                        + "开启后按桌面实际位置对齐；不开启也能用 —— 已经存下的网格参数仍然有效，"
                        + "但换主题、改桌面网格之后会失准。",
                (View) null,
                UiKit.ghost("先用估算", () -> {
                    if (onUseEstimate != null) onUseEstimate.run();
                }),
                UiKit.primary("去开启", () -> {
                    recalibrateOnResume = true;
                    openA11ySettings();
                }));
    }

    private void openA11ySettings() {
        try {
            startActivity(new android.content.Intent(
                    android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS));
        } catch (Throwable t) {
            Toast.makeText(this, "打不开系统设置，请到「设置 → 无障碍」里手动开启",
                    Toast.LENGTH_LONG).show();
        }
    }

    /** 开一次透明页抓背景，回来刷新界面 */
    /**
     * 本 App 的无障碍服务现在是不是开着。
     *
     * <p>覆盖安装会把它从「已启用」里踢出去（系统认为服务变了），
     * 用户不知道，只会觉得「又不准了」。这里读一次做提示，不申请任何权限。
     */
    private boolean a11yEnabled() {
        try {
            android.view.accessibility.AccessibilityManager am =
                    (android.view.accessibility.AccessibilityManager)
                            getSystemService(ACCESSIBILITY_SERVICE);
            if (am == null) return false;
            for (android.accessibilityservice.AccessibilityServiceInfo info
                    : am.getEnabledAccessibilityServiceList(
                            android.accessibilityservice.AccessibilityServiceInfo.FEEDBACK_ALL_MASK)) {
                android.content.pm.ResolveInfo ri = info.getResolveInfo();
                if (ri != null && ri.serviceInfo != null
                        && getPackageName().equals(ri.serviceInfo.packageName)) return true;
            }
        } catch (Throwable ignored) { }
        return false;
    }

    private void captureBackdrop() {
        try {
            android.util.Log.d("PICKUPDEBUG", "captureBackdrop: 启动抓取页");
            startActivityForResult(
                    new android.content.Intent(this, BackdropCaptureActivity.class), REQ_BACKDROP);
        } catch (Throwable t) {
            Toast.makeText(this, "打不开抓取页：" + t, Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, android.content.Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_BACKDROP) {
            // v4.2.1：以前靠整页 recreate 把这个标志位「自然复位」，
            // 现在不重建页面了，得手动清 —— 否则「重新校准」点过一次就再用不了，
            // onResume 里的位置检查也会被它一直挡住。
            realigning = false;
            if (resultCode == RESULT_OK) rebuildPreviewDock();
            else Toast.makeText(this,
                    "没抓到背景（可能需要 root 授权），可以再试一次", Toast.LENGTH_LONG).show();
        }
    }

    /**
     * 只重画底部预览区（v4.2.1）。
     *
     * <p>抓完背景回来要换图、可能还要换宽高比，以前是整页 {@code recreate()}：
     * 中枢卡片会重新构建、滚动位置也回到顶上。其实上面那块完全没变，
     * 换掉 dock 一块就够。
     */
    private void rebuildPreviewDock() {
        if (rootView == null || previewDock == null) return;
        int index = rootView.indexOfChild(previewDock);
        if (index < 0) return;

        boolean onDesktop = WidgetPlacement.hasWidget(this);
        previewOnDesktop = onDesktop;
        WidgetPlacement pl = onDesktop ? WidgetPlacement.cached(this) : null;
        if (pl == null) pl = WidgetPlacement.fallback(this);
        placement = pl;

        rootView.removeViewAt(index);
        previewDock = buildPreviewDock(pl, onDesktop, screenW, screenH);
        rootView.addView(previewDock, index);
        refreshPreview();
    }

    /** 预览里加一行（picked = true 表示完成那一行：划掉 + 变灰 + 无 ✓） */
    private void addPreviewRow(int index, boolean picked) {
        addPreviewRow(index, picked, picked ? "09-8-7654" : "12-3-4567",
                picked ? "中通快递 · 已取件" : "菜鸟驿站 · 1 号柜");
    }

    /** 预览里加一行（可指定码与地点） */
    private void addPreviewRow(int index, boolean picked, String codeText, String placeText) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        // 行高与真实布局的下限一致（真实布局按权重均分，实际会略大于 40dp）。
        // v4.1.0：再乘预览缩放系数——预览比真实组件小时，行高和字号要同步缩，
        // 否则会出现「字小了、行没小」的错位。
        float k = previewRowScale;
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                Math.max(dp(18), (int) (dp(WidgetPrefs.ROW_DP) * k)));
        previewRows.addView(row, rlp);

        boolean showCode = WidgetPrefs.showCode(this);
        boolean showPlace = showCode && WidgetPrefs.showPlace(this);

        // 完成的用与组件同一套「双横线」实现，避免预览和实际长得不一样
        CharSequence codeLabel = picked
                ? PickupWidgetProvider.strikeText(codeText) : codeText;
        TextView code = UiKit.text(this, "", 17f * k,
                previewRowColor(index, picked ? 0x99 : 0xFF));
        code.setText(codeLabel);   // 保留 Html 的删除线 span
        code.setTypeface(Typeface.create("monospace", Typeface.BOLD));
        if (!showCode) code.setText("");
        row.addView(code);

        // 以前这里写死白色：浅色主题下地点直接看不见（真机上发现）
        // v4.2.1：完成的地点也要划掉——真实组件里就是「码 + 地址」整段划掉
        // （PickupWidgetProvider 那边早就这么做了），预览只划了码，两边对不上。
        TextView place = UiKit.text(this, "", 11f * k,
                previewRowColor(index, picked ? 0x80 : 0xB3));
        place.setText(picked
                ? PickupWidgetProvider.strikeText(placeText) : placeText);
        place.setMaxLines(1);
        LinearLayout.LayoutParams plp2 = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        plp2.setMargins((int) (dp(10) * k), 0, (int) (dp(8) * k), 0);
        row.addView(place, plp2);

        TextView check = UiKit.text(this, "✓", 16f * k, 0xFFFFFFFF);
        check.setGravity(Gravity.CENTER);
        check.setBackgroundResource(R.drawable.widget_done_bg);
        if (picked) {
            // 完成的不再显示 ✓（小组件里也是这样）
            check.setVisibility(View.INVISIBLE);
        }
        int box = Math.max(dp(16), (int) (dp(28) * k));
        row.addView(check, new LinearLayout.LayoutParams(box, box));

        // 「显示取件地点」关掉时：地点列【保留占位】只清空文字——
        // 与真实小组件一致（PickupWidgetProvider.build 里也是 setViewVisibility(VISIBLE)
        // + setTextViewText("")）。若这里改成 GONE，右侧的 ✓ 会贴到取件码旁边。
        if (!showPlace) {
            place.setText("");
        }
    }

    /** 只重建「显示内容」这一段的选中态；字号、背景色已由外观页接管。 */
    private void rebuildSegments() {
        if (rowsSeg != null) {
            rowsSeg.removeAllViews();
            // v4.0.2：「显示内容」——行动清单（默认）/ 含已完成（含完成）
            int current = WidgetPrefs.showMode(this);
            addSeg(rowsSeg, "只看待取", current == WidgetPrefs.SHOW_PENDING, () -> {
                WidgetPrefs.setShowMode(this, WidgetPrefs.SHOW_PENDING);
                rebuildSegments();
                refreshPreview();
                applyToWidget();
            });
            addSeg(rowsSeg, "含已取件", current == WidgetPrefs.SHOW_ALL, () -> {
                WidgetPrefs.setShowMode(this, WidgetPrefs.SHOW_ALL);
                rebuildSegments();
                refreshPreview();
                applyToWidget();
            });
        }

        // 0.18.0：显示行数分段（0=自动，其余为固定行数）
        if (rowCountSeg != null) {
            rowCountSeg.removeAllViews();
            int cur = WidgetPrefs.rowsMode(this);
            for (final int opt : WidgetPrefs.ROW_OPTIONS) {
                String label = opt <= 0 ? "自动" : String.valueOf(opt);
                addSeg(rowCountSeg, label, cur == opt, () -> {
                    WidgetPrefs.setRowsMode(this, opt);
                    rebuildSegments();
                    refreshPreview();
                    applyToWidget();
                });
            }
        }
        if (rowCountHint != null) {
            int cur = WidgetPrefs.rowsMode(this);
            if (cur <= 0) {
                rowCountHint.setText("自动：按组件实际高度显示，能放几行放几行，每行都完整。");
            } else {
                rowCountHint.setText("固定 " + cur + " 行：行高会压缩以塞进当前外框，字会变小。"
                        + "外框大小由桌面决定，本设置改不了它；"
                        + "若外框实在太矮，实际显示可能少于 " + cur + " 行。");
            }
        }
    }

    private void addSeg(LinearLayout parent, String label, boolean selected, Runnable onClick) {
        TextView tv = UiKit.text(this, label, 13.5f, selected ? P.onAccent : P.accentInk);
        tv.setGravity(Gravity.CENTER);
        tv.setTypeface(null, selected ? Typeface.BOLD : Typeface.NORMAL);
        tv.setPadding(0, dp(10), 0, dp(10));
        GradientDrawable bg = UiKit.bg(selected ? P.accent : P.chipBg, this, 12);
        tv.setBackground(bg);
        tv.setOnClickListener(v -> onClick.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(dp(3), 0, dp(3), 0);
        parent.addView(tv, lp);
    }

    private void refreshPreview() {
        if (previewRows == null) return;
        float scale = WidgetPrefs.fontScale(this);
        // 没有组件时按「含已完成」画：示例要把在途、完成、划掉三种状态都覆盖到，
        // 否则用户看不到「完成」长什么样就没法调它的样式。
        boolean showAll = WidgetPrefs.showAll(this) || !previewOnDesktop;
        boolean showCode = WidgetPrefs.showCode(this);

        // v4.1.0：背景是「抓下来的实景图」，不再由这里画底色，
        // 否则会把图片盖掉。文字色仍然按深浅主题走。
        previewTitle.setTextColor(previewRowColor(0, 0xFF));
        previewCount.setTextColor(previewRowColor(0, 0xB3));
        previewTitle.setText(showAll ? "包裹记录" : "待取");

        previewRows.removeAllViews();
        // v4.0.2 第四轮：隐私模式（关掉「显示取件码」）与真实组件保持一致——
        // 不逐条显示，码/地点/✓ 全部取消，改在展示区直白给出汇总。
        if (!showCode) {
            previewCount.setText("");
            TextView sum = UiKit.text(this,
                    showAll ? "2 件待取 · 1 件已取件" : "2 件待取",
                    16f * previewScale, previewRowColor(0, 0xFF));
            sum.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    Math.max(dp(30), (int) (dp(56) * previewScale)));
            previewRows.addView(sum, slp);
            return;
        }
        // 固定三条示例：两件在途 + 一件完成（用户 2026-11-19 明确要求）。
        // 预览的作用是让人看清三种状态长什么样，不是 1:1 复刻当前组件高度——
        // 到底能放几行，说明文字里已经讲了「把组件拉大就能看到更多」。
        // 所以这里不再按 spanY 砍行数（砍过之后「完成」被挤掉，看着像数据丢了）。
        int shown = 0;
        addPreviewRow(shown++, false, "12-3-4567", "菜鸟驿站 · 1 号柜");
        addPreviewRow(shown++, false, "58-2-9041", "顺丰速运 · 望江路驿站");
        if (showAll) {
            // 含已完成模式：完成的也画出来（划掉 + 变灰 + 无 ✓）
            addPreviewRow(shown++, true, "09-8-7654", "中通快递 · 已取件");
        }
        previewCount.setText(showAll ? "2 待取 · 1 已取件" : "2 件待取");
        // 字号缩放（预览里的行是新建的，所以要在这里统一设）
        for (int i = 0; i < previewRows.getChildCount(); i++) {
            View row = previewRows.getChildAt(i);
            if (!(row instanceof LinearLayout)) continue;
            LinearLayout r = (LinearLayout) row;
            TextView c = (TextView) r.getChildAt(0);
            TextView p = (TextView) r.getChildAt(1);
            c.setTextSize(17f * scale * previewRowScale);
            p.setTextSize(11f * scale * previewRowScale);
        }
    }

    private void applyToWidget() {
        PickupWidgetProvider.refreshDesktopAsync(this);
        PickupWidgetProvider.refreshNegativeAsync(this);
    }

    private int dp(float v) {
        return UiKit.dp(this, v);
    }
}
