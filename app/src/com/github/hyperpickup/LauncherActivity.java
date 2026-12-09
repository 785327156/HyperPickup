package com.github.hyperpickup;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

/**
 * 主界面（v4.0.0 视觉重构，按 prototype/index.html 落地）
 *
 * 结构：固定头部（标题 + 版本副标题）+ 内容区 + 悬浮磨砂底栏（速览 / 短信 / 规则 / 设置）。
 *  - 速览：首屏待取件 → 状态卡（体检结论）→ 链路测试 → 更多选项（简介模式）
 *  - 短信：通知取件提取开关 + 内置来源 + 自定义来源（添加/移除）
 *  - 规则：用户自定义规则（子页面）、黑名单关键词
 *  - 设置：工具（规则库、写入目标、链路测试、AI 补漏识别、AI 本机学习、体检与诊断）
 *          / 偏好（视图模式、小组件、外观、通知、包裹状态、更新开关）
 *          / 关于（版本、源码仓库、漏抓记录、作者主页（GitHub + 酷安）、反馈、打赏、清理）
 *
 * 交互约定：所有编辑类操作都在页面内「就地展开」（不用 AlertDialog 承载 EditText——
 * 历史实测部分 ROM 上 dialog window 会吞掉触摸事件），选择类操作用系统单选弹窗。
 */
public class LauncherActivity extends Activity {

    private static final String PREFS = "dedup";
    private static final String KEY_SYS_DIRECT = "sys_direct_write";
    private static final String REPO_URL = "https://github.com/785327156/Xiaomi-HyperOs-pickup-code-grabber";
    private static final String ISSUES_URL = REPO_URL + "/issues";
    /** 派生版作者的 GitHub 主页（本仓库所在账号）。 */
    private static final String AUTHOR_URL = "https://github.com/oi";
    /** 0.8.9：反馈渠道加 QQ 群（群号即详情，点击复制）。 */
    private static final String QQ_GROUP = "1025304834";
    /** 作者酷安主页（0.5.2）。 */
    private static final String COOLAPK_URL = "https://www.coolapk.com/u/1083447";
    private static final String CHANGELOG_URL = REPO_URL + "/blob/main/CHANGELOG.md";
    /** 黑名单默认关键词（恢复默认时回填用；唯一来源在 TodoWriter） */
    private static final String BLACKLIST_DEFAULT = TodoWriter.DEFAULT_BLACKLIST;

    /** 0.6.3：自定义背景图走系统文件选择器 */
    private static final int REQ_PICK_WALLPAPER = 2001;
    /** 默认待办模板（唯一来源在 TodoWriter，避免两处各抄一份） */
    private static final String TPL_DEFAULT = TodoWriter.TPL_DEFAULT;
    /** 缺作用域时的统一提示文案（Toast 与开关态共用一份，避免两处说法不一致） */
    private static final String NOTI_SCOPE_TOAST =
            "开关虽已打开，但 LSPosed 作用域没勾「系统框架」，\n"
            + "这种状态下通知取件【不会生效】。\n"
            + "请到：LSPosed → 模块 → HyperPickup → 作用域勾选「系统框架」\n"
            + "（置顶、带推荐标记那一项；旧版叫「Android 系统」），再重启手机。";
    /** 作用域校验节流窗口：同一次打开里 onResume 可能连着触发多次，不必每次都 su+sqlite3 */
    private static final long NOTI_SCOPE_CHECK_INTERVAL = 60_000L;

    // ==================== 界面骨架 ====================
    private UiKit.Palette P;
    private int currentTab = 0;
        /** 0.11.1：设置页「写入目标」那一行的副标题，开关变化后就地刷新。 */
    private TextView backendToolSubView;

/** 0.11.0：「提取与规则」页内的分段，0=通知提取，1=规则。 */
    private int extractSeg = 0;
    /** 合并页两个分段的容器；切换只改可见性，绝不重建（否则字段引用会指向孤儿视图）。 */
    private View extractSeg0Host, extractSeg1Host;
    /** 0.16.0：分段条容器，切段时整体重建以刷新按钮配色。 */
    private LinearLayout extractSegHost;
    private final View[] tabViews = new View[4];
    private LinearLayout contentHost;
    private FrameLayout contentArea;
    private LinearLayout navHolder;
    private TextView headerTitle, headerSub;

    /** 0.8.6：libxposed service 通道，用来从框架侧补作用域（只在 App 进程用）。 */
    private ScopeRequester scopeRequester;
    /**
     * 0.8.6：「补全作用域」那一行的副标题，请求完成后就地刷新。
     *
     * <p>0.16.0：这一行已从设置页移除（动作与「配置清单 → LSPosed 作用域」重复），
     * 所以字段恒为 null，{@link #refreshScopeRow()} 变成 no-op。
     * 保留字段与 refreshScopeRow 是因为 {@code ScopeRequester} 的
     * onDone/onFailed/onUnavailable 三个回调都挂着它，且那些回调里还有
     * Toast 反馈 —— 只摘 UI 行、不动回调链，风险最小。
     */
    private TextView scopeRowSub;
    /** 0.8.6：框架侧 Binder 到达时刷新上面那一行（连接晚于界面构建）。 */
    private Runnable scopeConnectCb;

    // ==================== 速览 ====================
    private LinearLayout pickupCard;
    private LinearLayout pickupRows;
    private TextView pickupCount;
    /** 0.10.4：待取列表是否展开全部（默认折叠，只显示 10 条）。 */
    private boolean pickupExpanded = false;

    /**
     * 0.17.0：首页底部「快捷设置」折叠区的展开状态。
     *
     * <p>默认<b>收起</b>——首页第一眼应该只有待取列表，写入目标与包裹状态
     * 都是低频配置，摊在底部会把列表往下挤。状态记在 SP 里，
     * 用户展开过一次下次打开还是展开的（避免每次都要点一下）。
     */
    private static final String KEY_HOME_QUICK_OPEN = "home_quick_open";
    /** 折叠区内容容器；null = 当前页面没有这个区（如进阶模式的非首页 Tab）。 */
    private LinearLayout homeQuickBody;
    /** 折叠区右侧的「展开 / 收起」文字，随状态改文案。 */
    private TextView homeQuickToggle;
    /** 折叠区标题行副标题，同样随状态改（展开时不该还写「点击展开」）。 */
    private TextView homeQuickSub;
    /** 首页最多取多少条（比显示上限多留一截，用于判断是否还有更多）。 */
    private static final int PICKUP_QUERY_LIMIT = 100;
    /** 折叠时显示的条数。 */
    private static final int PICKUP_FOLD_AT = 10;
    private LinearLayout heroCard;
    private ImageView heroIcon;
    private TextView heroTitle, heroSub;
    private LinearLayout checklistCard;
    private LinearLayout checklistBox;
    private TextView deployBtn, troubleshootBtn;
    /** v4.0.2 第三轮：清单里的「点击体检」按钮（手动跑完整校验） */
    private TextView healthBtn;
    /** 清单底部的操作区（体检 / 部署 / 诊断向导） */
    private LinearLayout healthActionsBox;
    /** 4.1：全链路脉冲入口（从「规则 → 工具」移到速览） */
    private LinearLayout chainTestBtn;
    /** 4.2：自定义模板的占位符说明卡（选「自定义」时显示） */
    private LinearLayout tplVarHelp;

    /** 4.0 Stage 2.1：本地库变更监听（前台实时刷新行动清单卡） */
    private PickupRepository.ChangeListener pickupListener;

    /** 4.0：界面是否已经建好。首启模式选择时不建界面，生命周期回调要跳过视图操作。 */
    private boolean uiReady = false;

    /** 4.0：简洁模式——单页（首页记录 + 设置入口），不建另外三个 Tab。 */
    private boolean simpleMode = false;
    /** 首次模式选择后只弹一次配置引导；已存在的安装不会在升级后被打扰。 */
    private static final String KEY_FIRST_SETUP_GUIDE_PENDING = "first_setup_guide_pending_v1";
    /** 更新说明只在本次进程里试探一次 */
    private boolean whatsNewChecked;
    /** 底栏渐隐遮罩（简洁模式无底栏，需要一起隐藏）。 */
    private View navScrim;
    /**
     * 底栏渐隐遮罩的高度（dp）。
     *
     * <p>它同时是「内容底部要留多少空白」的基准：内容底部留白必须 ≥ 遮罩高度，
     * 否则最后一张卡片滚到底时仍然在遮罩下面（被底栏压住、也点不到）。
     */
    /**
     * 底部渐隐遮罩的高度（dp）。
     *
     * <p>它同时是「内容区底部要预留多少」的唯一标尺——
     * 预留小于遮罩高度，最后一张卡就会被底栏吞掉（4.0 踩过这个坑）。
     *
     * <p>v4.0.3：188 → 132。用户反馈「速览滑到底下面有一块空白区域」。
     * 原因不是内容留白，而是遮罩的下半段是纯色：188dp 里 55% 是实底，
     * 滚到底时那 100dp 看起来就是一块生硬的空白。
     * 现在把总高收短、实底比例降到 42%（132 × 0.42 ≈ 55dp，足够盖住底栏本体），
     * 上方留出更长的渐隐带——内容是「淡进」底栏的，而不是撞上一堵色墙。
     */
    /** 底栏渐隐遮罩的高度（dp）——只影响视觉，不影响滚动 */
    private static final int NAV_SCRIM_DP = 132;
    /**
     * 页面内容的底部留白（dp）。必须比遮罩更高：
     * 留白只是「能滚多远」，遮罩是「盖住多高」，两者相等时最后一行的下边缘
     * 正好抵在遮罩上沿，手指点下去会先被底栏接走。
     *
     * <p>v4.0.3 第二轮实测：留白沿用 132dp 时，速览的「全链路脉冲」
     * 滚到底只露出半行、点不到。加到 176dp 后完整露出。
     */
    private static final int NAV_CONTENT_BOTTOM_DP = 176;
    /** 简洁模式右上角的「进阶模式 ›」入口。 */
    private TextView modeSwitch;

    /** 4.0 Stage 2.1：体检结果缓存，避免每次 onResume 都 su（Magisk 会反复弹授权） */
    private static final long HEALTH_CACHE_TTL = 120_000L;
    private volatile List<Diagnostics.Check> lastHealthChecks;
    private volatile boolean lastHealthOk;
    private volatile boolean lastHealthDeploy;
    private volatile String lastHealthErr;
    private volatile long lastHealthAt;
    /**
     * v4.0.1：上一次体检是不是「完整体检」。
     *
     * <p>用来区分措辞——轻量体检只覆盖 2 项，不能说成「N 项全部通过」。
     */
    private volatile boolean lastHealthFull;

    /** v4.6：「落点配置」整行（用于切换后就地刷新） */
    private LinearLayout backendRowRef;
    /** v4.6：该行右侧值视图的容器（放「自动/手动 · 目标名」组合 View） */
    private LinearLayout backendValueHolder;
    private LinearLayout extraBox;

    // ==================== 规则 ====================
    private TextView urSubView, urBadgeView;
    private TextView blPreview;
    private LinearLayout blActionRow, blBtnRow;
    private EditText blEdit;

    // ==================== 中枢 ====================
    private UiKit.Switch notiSw, sdwSw, netSw, pickupNotifySw;
    /** 到件提醒行（开关切换后要刷新副标题） */
    private LinearLayout pickupNotifyRow;
    /** 「外观」行（主题/配色变化后要刷新副标题） */
    private LinearLayout appearanceRow;
    /** 「版本中心」行（自动检查开关变化后要刷新副标题） */
    private LinearLayout updateRow;
    /** 本地记录管理（保留期 / 导出导入 / 清理），与包裹档案页共用实现 */
    private final RecordManager recordManager = new RecordManager(this);
    private TextView notiScopeHintView;
    private LinearLayout sdwRow;
    private TextView tplValueView, tplPreviewText;
    /** v4.0.3：「写入格式」整张卡——「仅内部记录」（不写系统待办）时它没有意义，需要整张隐藏 */
    private LinearLayout tplCardRef;
    private LinearLayout tplPreview;          // 预览容器：标签 + 矢量图标 + 文本
    private ImageView tplPreviewIcon;
    private LinearLayout tplEditorBox, tplBtnRow;
    private EditText tplEdit;
    private TextView tplEditBtn;
    private final List<TextView> modeBtns = new ArrayList<>(3);
    private final int[] modeIds = { TodoWriter.MODE_MIN, TodoWriter.MODE_FULL, TodoWriter.MODE_CUSTOM };
    private int currentMode = TodoWriter.MODE_FULL;

    // ==================== 运行状态 ====================
    private Boolean notiScopeBlocked = null;
    private boolean notiSwitchOn = false;
    private long lastNotiScopeCheck = 0L;
    private boolean healthAllOk = false;
    /** v4.0.2 第三轮：本次体检是不是用户手动点的（决定体检后清单要不要保持展开） */
    private boolean healthManual = false;

    // ================================================================
    //  创建
    // ================================================================

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        // v4.0：先定主题再 setContentView，否则会先按浅色建界面
        UiKit.applyTheme(this);
        super.onCreate(savedInstanceState);
        P = UiKit.palette(this);

        // v4.2.1：长按图标 →「添加小部件」走的是静态快捷方式（res/xml/shortcuts.xml），
        // 它只能指向一个已导出的 Activity，所以先落到本页，再转交给小组件页。
        // 不 finish()：返回键回到主界面，比直接退出 App 自然。
        if (savedInstanceState == null && getIntent() != null
                && WidgetPin.ACTION_ADD_WIDGET.equals(getIntent().getAction())) {
            try {
                startActivity(new Intent(this, WidgetSettingsActivity.class)
                        .putExtra(WidgetPin.EXTRA_AUTO_PIN, true));
            } catch (Throwable ignored) { }
        }

        currentMode = getSharedPreferences(PREFS, MODE_PRIVATE).getInt("todo_mode", TodoWriter.MODE_FULL);
        if (savedInstanceState != null) {
            currentTab = savedInstanceState.getInt("tab", 0);
            extractSeg = savedInstanceState.getInt("extractSeg", 0);
        }

        PickupExtractor.init(this);
        // 0.16.1：清扫上一轮被强杀留下的临时 SQL（finally 没机会执行时只能靠这里兜底）
        HouseKeeping.sweepTempSql(this);
        UpdateCenter.maybeCheck(this);
        // 0.8.6：注册 libxposed service 监听，只是等框架侧递 Binder，不发请求、不弹框。
        try {
            scopeRequester = new ScopeRequester(this);
            scopeRequester.init();
            scopeConnectCb = this::refreshScopeRow;
            ScopeRequester.addConnectListener(scopeConnectCb);
        } catch (Throwable ignored) { }
        // 0.8.4：生成与实际小组件布局一致的预览图（负一屏用，幂等）。
        // 结果落在 cacheDir，由开发期拷进 res/drawable-nodpi 成为静态资源。
        new Thread(() -> {
            try { WidgetPreviewExport.ensureGenerated(getApplicationContext()); }
            catch (Throwable ignored) { }
        }, "pickup-preview-export").start();
        // v4.0.2 第八轮：部署位置迁到应用私有目录后，升级上来的用户需要补齐文件。
        // 纯文件拷贝、不开线程池也不碰 root —— 打开 App 绝不会因此弹授权框。
        new Thread(() -> {
            try { Repair.ensureInstalledSilently(this); } catch (Throwable ignored) { }
        }, "pickup-ensure-sqlite").start();
        // 0.9.2：轻量开关文件要 App 自己写，目录必须对它可写。
        // 不可写时后台补一次 0771（唯一需要 root 的场合），不阻塞启动。
        try { ProcessSync.ensureSyncDirWritable(this); } catch (Throwable ignored) { }
        ProcessSync.pushThrottled(this);
        // v4.0.3 第二轮：内部记录开着、Provider 却被停用，说明状态不一致
        // （可能来自旧版本的误操作），放回来。关着的时候不碰——那时它本就该是停用的。
        if (LocalRecord.isOn(this) && !WidgetPresence.isEnabled(this)) {
            LocalRecord.restoreWidget(this);
        }
        // v4.0.3：记录管理（保留期 / 导入导出 / 清理 / 导入历史）改到
        // 「包裹档案 → 管理」这一个入口，中枢页不再重复列出。
        // 数据变化后要刷新速览的行动清单卡片——RecordManager 之前没人回调，
        // notifyChanged() 是空转的，导入历史后速览数字不会更新。
        recordManager.setOnChanged(this::refreshPickupCard);
        if (android.os.Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 1001);
        }

        // 4.0 双模式：首次启动先让用户选「简洁 / 完整」。
        // 简洁模式不是另一个 Activity，而是同一套速览组件的单页形态——
        // 这样规则集、写入目标、写入格式、链路测试只有一份实现，不会两套逻辑漂移。
        String uiMode = UiMode.get(this);
        if (uiMode == null) {
            showModeChooser();
            return;
        }
        simpleMode = UiMode.SIMPLE.equals(uiMode);

        // 页面骨架：头部（固定）+ 内容区（可滚动，随 Tab 切换）+ 底栏
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(UiKit.pageBgColor(this));

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setPadding(dp(20), dp(14), dp(20), dp(6));
        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        headerTitle = UiKit.text(this, "HyperPickup", 26f, UiKit.INK);
        headerTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        titleRow.addView(headerTitle, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        // v4.0.1：移除右上角的「进阶模式 ›」入口。
        // 用户要求把它移到页面最下方——「离开简洁模式」是页尾动作，
        // 放在标题栏里既占位置，又容易让人以为是另一个功能。
        modeSwitch = UiKit.text(this, "设置 ›", 13f, P.accent);
        modeSwitch.setPadding(dp(12), dp(8), 0, dp(8));
        modeSwitch.setVisibility(View.GONE);
        modeSwitch.setOnClickListener(v -> openSettingsFromSimpleMode());
        titleRow.addView(modeSwitch, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        header.addView(titleRow);
        headerSub = UiKit.text(this, "", 13f, UiKit.INK3);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.setMargins(0, dp(5), 0, 0);
        header.addView(headerSub, subLp);
        // v4.7：头部是「项目版本信息」的入口。
        //
        // v4.0.3：只保留在【中枢】页。用户原话：「在速览、捕获、引擎这 3 个页面，
        // 点击顶部的头部，就不要弹出来这个内容了；中枢页依然保留。」
        // 理由很实在——那三页的标题写着功能名，点它弹版本号是纯粹的意外行为。
        View.OnClickListener verEntry = v -> {
            // v4.2.1：中枢页点名字 → 项目版本信息；速览点名字无反应（用户明确要求）。
            if (currentTab == 3) showVersionDialog();
        };
        headerTitle.setOnClickListener(verEntry);
        // v4.2.1 收口：版本轨迹**只在速览版本号位置**弹。
        // 之前 headerSub 是全页面共用的 TextView，绑定后捕获/引擎/中枢页点小字
        // 都会弹版本轨迹——那三页的小字是功能说明，点它弹版本日志是意外行为。
        // 现在按当前页签分派：速览→版本轨迹；中枢页→版本信息；其余页→无反应。
        headerSub.setOnClickListener(v -> {
            if (currentTab == 0) {
                showWhatsNew(false);
            } else if (currentTab == 3) {
                showVersionDialog();
            }
        });
        header.setOnClickListener(verEntry);
        page.addView(header);

        // v4.0.3：底栏改为【悬浮在内容之上】——用 FrameLayout 叠加，内容从底栏下方滚过。
        // 之前把底栏当作内容区下方的独立一行，导致内容被压短、底栏上方多出一条空白。
        contentArea = new FrameLayout(this);
        contentHost = new LinearLayout(this);
        contentHost.setOrientation(LinearLayout.VERTICAL);
        contentArea.addView(contentHost, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 底部渐隐遮罩：底栏所在的整段先铺满页面底色（完全不透），再往上柔和过渡到透明——
        // 既保证半透明底栏里不出现卡片文字残影，又保留"内容从底栏下方滚过"的悬浮观感
        navScrim = new View(this);
        GradientDrawable scrimBg = new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP,
                new int[]{ P.bg, P.bg, P.bg & 0x00FFFFFF });
        // 4.0 Stage 2.1：底栏覆盖区必须是【实底】。
        // 原实现只给 55% 底色，85% 半透明的底栏叠上去后，下面的卡片文字仍能透出来，
        // 真机截图里「全链路脉冲」与底栏文字撞在一起。现在改为：
        //   0 → 0.42 实底（盖住底栏本体，约 55dp）
        //   0.42 → 1 柔和淡出（保留「内容从底栏下滚过」的悬浮感）
        // v4.0.3：实底比例 0.55 → 0.42。遮罩总高已从 188 收到 132，
        // 再按原来的 0.55 算实底仍有 72dp，滚到底还是能看到一块生硬的空白。
        scrimBg.setColors(new int[]{ P.bg, P.bg, P.bg & 0x00FFFFFF },
                new float[]{ 0f, 0.42f, 1f });
        navScrim.setBackground(scrimBg);
        FrameLayout.LayoutParams scrimLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(NAV_SCRIM_DP));
        scrimLp.gravity = Gravity.BOTTOM;
        contentArea.addView(navScrim, scrimLp);

        navHolder = new LinearLayout(this);
        navHolder.setOrientation(LinearLayout.VERTICAL);
        FrameLayout.LayoutParams navLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        navLp.gravity = Gravity.BOTTOM;
        contentArea.addView(navHolder, navLp);   // 后加 = 在遮罩之上

        page.addView(contentArea, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(page);

        // 四个 Tab 只构建一次：切换时换子视图，控件引用始终有效（体检刷新等后台回调不会打到废弃视图上）。
        // 简洁模式只建速览（含规则集/写入目标/写入格式/链路测试/反馈），不建捕获与引擎。
        tabViews[0] = buildHomeContent(simpleMode);
        if (!simpleMode) {
            tabViews[1] = buildManualTab();
            tabViews[2] = buildExtractRulesTab();
            tabViews[3] = buildSettingsTab();
        } else {
            // 简介模式仍提供一个固定「设置」入口；点击后直达设置 Tab，
            // 设置里的视图模式开关可切回简介模式，避免入口随模式隐藏形成死路。
            modeSwitch.setVisibility(View.VISIBLE);
            navHolder.setVisibility(View.GONE);
            if (navScrim != null) navScrim.setVisibility(View.GONE);
        }

        // 进阶模式恢复上次停留的 Tab；简洁模式只有速览
        showTab(simpleMode ? 0 : currentTab);
        uiReady = true;
        refreshHealth();
        refreshUserRuleCard();
        renderNotiSwitchUi();

        // 仅在首次模式选择完成后弹一次；已有安装升级不会出现首次引导。
        android.content.SharedPreferences setupPrefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        if (setupPrefs.getBoolean(KEY_FIRST_SETUP_GUIDE_PENDING, false)) {
            setupPrefs.edit().remove(KEY_FIRST_SETUP_GUIDE_PENDING).apply();
            page.postDelayed(this::showSetupGuide, 500L);
        }
    }

    /**
     * 首次启动的模式选择。
     *
     * 不做成单独引导页：一次弹窗、两句话讲清差别即可，
     * 选错也能在「中枢 → 视图模式」里改回来，不制造额外门槛。
     */
    private void showModeChooser() {
        UiKit.applySystemBars(this);

        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        sv.setBackgroundColor(UiKit.pageBgColor(this));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_VERTICAL);
        root.setPadding(dp(24), dp(28), dp(24), dp(28));

        // 品牌区
        TextView brand = UiKit.text(this, "HyperPickup", 26f, P.navInk);
        brand.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        root.addView(brand);

        TextView tagline = UiKit.text(this, "把取件码放好，取件时一眼看到", 13f, P.label);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.setMargins(0, dp(6), 0, 0);
        root.addView(tagline, tlp);

        // 说明区
        TextView title = UiKit.text(this, "选择使用方式", 21f, P.navInk);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp.setMargins(0, dp(36), 0, 0);
        root.addView(title, hlp);

        TextView sub = UiKit.text(this, "两种模式数据共享，之后可在设置里随时切换", 12.5f, P.label);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.setMargins(0, dp(8), 0, 0);
        root.addView(sub, slp);

        // 左右两张模式卡（按钮分别在各自卡片底部，形成左一个右一个）
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setBaselineAligned(false);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.setMargins(0, dp(20), 0, 0);
        root.addView(row, rlp);

        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        cardLp.setMargins(0, 0, dp(6), 0);
        row.addView(buildModeCard(true), cardLp);

        LinearLayout.LayoutParams cardLp2 = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        cardLp2.setMargins(dp(6), 0, 0, 0);
        row.addView(buildModeCard(false), cardLp2);

        // 底部说明
        TextView foot = UiKit.text(this, "可随时在「设置 → 视图模式」切换", 11.5f, P.muteInk);
        foot.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        flp.setMargins(0, dp(22), 0, 0);
        root.addView(foot, flp);

        sv.addView(root, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(sv);

        // 入场动画：从下往上轻推 + 淡入
        root.setAlpha(0f);
        root.setTranslationY(dp(18));
        root.animate().alpha(1f).translationY(0f).setDuration(240).start();
    }

    /**
     * 模式选择卡：图标 + 标题 + 说明 + 底部按钮。
     * 简洁模式用主色实心按钮（推荐），进阶模式用浅色底按钮，保持同一套 UiKit 视觉。
     */
    private View buildModeCard(boolean simple) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(16), dp(16), dp(16));

        GradientDrawable cardBg = UiKit.bg(P.card, this, 20);
        cardBg.setStroke(dp(1), simple ? P.accent : P.line);
        card.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x14000000), cardBg, null));
        card.setElevation(UiKit.dp(this, 1.5f));

        // 图标：简洁=主色实心，进阶=浅色底
        LinearLayout iconWrap = new LinearLayout(this);
        iconWrap.setGravity(Gravity.CENTER);
        iconWrap.setBackground(UiKit.bg(simple ? P.accent : P.accentSoft, this, 13));
        ImageView icon = UiKit.icon(this,
                simple ? R.drawable.ic_home : R.drawable.ic_grid, 22,
                simple ? P.onAccent : P.accentInk);
        iconWrap.addView(icon);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(iconWrap, new LinearLayout.LayoutParams(dp(40), dp(40)));
        if (simple) {
            View gap = new View(this);
            head.addView(gap, new LinearLayout.LayoutParams(0, 1, 1f));
            TextView rec = UiKit.badge(this, "推荐", P.accentSoft, P.accentInk);
            head.addView(rec);
        }
        card.addView(head, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView title = UiKit.text(this,
                simple ? "一页全包" : "四个页面分区", 15.5f, P.navInk);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.setMargins(0, dp(12), 0, 0);
        card.addView(title, tlp);

        TextView desc = UiKit.text(this,
                simple ? "首页只看包裹记录；配置入口统一放在设置"
                        : "首页只看包裹记录；短信、规则和设置分区管理",
                11.5f, P.muteInk);
        desc.setLineSpacing(dp(2), 1f);
        desc.setMinLines(3);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dlp.setMargins(0, dp(6), 0, 0);
        card.addView(desc, dlp);

        TextView btn = UiKit.text(this,
                simple ? "用简洁模式" : "用进阶模式", 13.5f,
                simple ? P.onAccent : P.accentInk);
        btn.setGravity(Gravity.CENTER);
        btn.setTypeface(null, Typeface.BOLD);
        btn.setPadding(0, dp(11), 0, dp(11));
        GradientDrawable btnBg = UiKit.bg(simple ? P.accent : P.accentSoft, this, 13);
        int ripple = simple
                ? UiKit.alpha(P.onAccent, 0.22f)
                : 0x22000000;
        btn.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(ripple),
                btnBg, null));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.setMargins(0, dp(16), 0, 0);
        card.addView(btn, blp);

        View.OnClickListener pick = v -> chooseMode(simple ? UiMode.SIMPLE : UiMode.ADVANCED);
        card.setOnClickListener(pick);
        btn.setOnClickListener(pick);
        return card;
    }

    private void chooseMode(String mode) {
        UiMode.set(this, mode);
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putBoolean(KEY_FIRST_SETUP_GUIDE_PENDING, true).apply();
        recreate();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt("tab", currentTab);
        outState.putInt("extractSeg", extractSeg);
    }

    /** 窗口取得焦点时不自动弹更新说明；用户可点首页版本号手动查看版本轨迹。 */
    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        // 0.5.1：启动时静默，不因安装/升级弹出「本次更新」。
        // 更新说明保留为主动入口：点首页版本号仍可 showWhatsNew(false)。
        if (hasFocus && uiReady) whatsNewChecked = true;
    }

    /** 切换 Tab：换内容 + 重建底栏选中态 + 更新头部标题 */
    private void showTab(int index) {
        // 0.11.0：简洁模式只建 tabViews[0]，其余为 null。
        // 任何入口误调（如首页的录入入口）都会在下面 addView(null) 处崩，
        // 这里直接吞掉并保持当前页，比崩溃可接受得多。
        if (index < 0 || index >= tabViews.length || tabViews[index] == null) return;
        currentTab = index;
        contentHost.removeAllViews();
        contentHost.addView(tabViews[index], new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        // 4.1：Tab 名「应用」→「来源」（页面内容是"哪些 App 的通知会被读取"，
        // 叫「应用」容易与「写入目标 App」混淆）
        String[] titles = { "HyperPickup", "录入", "提取与规则", "设置" };
        headerTitle.setText(simpleMode ? "HyperPickup" : titles[index]);
        headerSub.setText(headerSubtitle(simpleMode ? 0 : index));

        if (simpleMode) return;
        navHolder.removeAllViews();
        LinearLayout bar = UiKit.tabbar(this, P, UiKit.navBlur(this), index, this::showTab);
        navHolder.addView(bar, UiKit.tabbarLp(this));

        // v4.0.1：进入「捕获」页时才查 LSPosed 作用域。
        // 这一步要走 su（读 LSPosed 配置库），会触发 Magisk 的
        // 「已授予超级用户权限」提示——放在这里，既不打扰每次打开 App 的人，
        // 又能保证进这一页的人看到准确的「通知能不能用」判断。
        if (index == 2) {
            checkNotiHookScopeAsync(false);
        }
    }

    /**
     * v4.3：每个 Tab 的头部副标题——只做这一页的信息归总，不再四个页面共用一句。
     *
     * 写法思路：速览给版本与定位（新用户第一次看到，需要知道这是什么）；
     * 其余三页给「这一页在干什么」的一句话总结。
     *
     * <p>v4.0.1：速览这一行改成两段不同样式——
     * 版本号用中灰半粗（「V4.0.0」），署名用更浅的灰与更小的字号（「design by 帅气的欧巴」）。
     * 之前是一整串同色同字号，署名和版本号混在一起看不出层次。
     */
    private CharSequence headerSubtitle(int index) {
        switch (index) {
            case 0:
                return versionSubtitle();
            case 1:
                return "短信没收到、线下拿到码时，在这里补一条";
            case 2:
                // 合并页：副标题跟着当前分段走，切段时由 buildExtractSegments() 刷新
                return extractSeg == 0
                        ? "从 App 通知里提取取件码 · 短信通道不受此限制"
                        : "自建规则 · 黑名单 · 漏识别补漏";
            case 3:
                return "外观 · 更新 · 关于";
            default:
                return "";
        }
    }

    /**
     * 速览副标题：「V4.4.0 · design by 帅气的欧巴」。
     *
     * <p>版本号与署名用不同字号与颜色：版本号是信息主体（半粗、中灰），
     * 署名是次要信息（小一号、浅灰），中间用「·」分隔。
     */
    private CharSequence versionSubtitle() {
        String ver = appVersionLabel();
        String credit = "design by 帅气的欧巴";
        String sep = "  ·  ";
        String all = ver + sep + credit;

        android.text.SpannableString ss = new android.text.SpannableString(all);
        // 版本号：半粗 + 主文字色
        ss.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD),
                0, ver.length(),
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        ss.setSpan(new android.text.style.ForegroundColorSpan(UiKit.INK2),
                0, ver.length(),
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        ss.setSpan(new android.text.style.RelativeSizeSpan(1.06f),
                0, ver.length(),
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        // 署名：小一号 + 浅灰
        int creditStart = ver.length() + sep.length();
        ss.setSpan(new android.text.style.ForegroundColorSpan(UiKit.INK3),
                creditStart, all.length(),
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        ss.setSpan(new android.text.style.RelativeSizeSpan(0.9f),
                creditStart, all.length(),
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return ss;
    }

    private void rebuildUi() {
        recreate();
    }

    private ScrollView scrollPage() { return scrollPage(true); }

    /**
     * @param fill 内容不足视口时是否撑满。速览传 false：
     *             fillViewport 会把内容撑到视口高度，连带吃掉 bottom padding 的滚动空间，
     *             导致最后一张「全链路脉冲」卡滚到底仍贴着底栏 scrim（看起来被挡住）。
     */
    private ScrollView scrollPage(boolean fill) {
        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        sv.setHorizontalScrollBarEnabled(false);
        sv.setFillViewport(fill);
        sv.setClipToPadding(false);
        // 底部留出底栏高度 + 呼吸空间，保证最后一张卡能完整滚到遮罩上方。
        // 留白要比遮罩更高一截（见 NAV_CONTENT_BOTTOM_DP 的说明）——
        // 之前两者都取 NAV_SCRIM_DP，最后一张卡片（速览的「全链路脉冲」）
        // 滚到底时仍然压在遮罩下面，看起来像被底栏吞掉一半，也点不到。
        // 内容越长（行动清单卡片 + 写入格式编辑器都展开）越容易撞上。
        sv.setPadding(dp(18), dp(4), dp(18), bottomSafePadding(NAV_CONTENT_BOTTOM_DP));
        return sv;
    }

    /**
     * 升级后的一次性提示（v4.0.3）。
     *
     * <p><b>为什么需要</b>：本模块的抓取逻辑跑在 {@code system_server} 里，
     * 由 LSPosed 在<b>进程启动时</b>注入。用户装完新版本不重启的话，
     * 系统进程里跑的还是旧代码——新功能不生效、修好的 bug 也还在，
     * 很容易被当成「更新没用」。这个提示只出现一次，说清楚就行。
     *
     * <p><b>怎么判断「是升级」</b>：只看偏好里的历史版本是不够的——
     * 从没有这个键的旧版本（≤4.0.2）升上来时，键是空的，会被误判成首次安装。
     * 所以再用 {@code lastUpdateTime - firstInstallTime} 兜一层：
     * 明显大于 0 就说明这台机器上装过更早的版本。
     *
     * <p>首次安装不提示（没有「升级」这回事）；点关闭后记住当前版本，不再出现。
     */
    /**
     * system_server 里的模块代码是不是「安装之后加载的」（v4.1.0）。
     *
     * <p>LSPosed 只在进程启动时注入，而 system_server 只在开机时启动一次——
     * 所以「本次开机时间晚于 APK 安装时间」就等于「系统进程里跑的是新代码」，
     * 不需要重启。反过来，装完还没重启过，就该提示一次。
     *
     * <p>这里不用写标记文件：system_server 是 system uid，
     * 没法往 App 的私有目录里写东西（试过，静默失败）。
     */
    // 作用域引导：每个版本只在第一次打开时查一次（查作用域要 su，
    // 不能每次启动都弹 Magisk 授权），勾齐或点过「稍后」就不再打扰。
    private static final String KEY_SCOPE_GUIDE_VER = "scope_guide_version";
    private static final String KEY_SCOPE_GUIDE_SNOOZE = "scope_guide_snooze_until";
    private boolean scopeGuideStarted = false;

    /**
     * 首启引导（v4.1.0）：LSPosed 的作用域里「Android 系统」排在列表最底部、
     * 不带「推荐应用」标记，新用户按推荐勾完 5 项就开始用，结果什么都抓不到。
     *
     * <p>这里只在缺项时提示一次，讲清楚「它在最底下、没有推荐标记」，
     * 并给一个直达 LSPosed 的按钮。不改任何系统配置，只做提醒和指路。
     */
    private void maybeGuideMissingScope() {
        if (scopeGuideStarted) return;
        scopeGuideStarted = true;
        final int cur = AppVersion.code(this);
        if (cur <= 0) return;
        final android.content.SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        if (sp.getInt(KEY_SCOPE_GUIDE_VER, 0) == cur) return;                 // 这个版本查过了
        if (System.currentTimeMillis() < sp.getLong(KEY_SCOPE_GUIDE_SNOOZE, 0L)) return;

        new Thread(() -> {
            Repair.LsposedStatus st;
            try {
                st = Repair.lsposedStatus(LauncherActivity.this);
            } catch (Throwable t) {
                return;   // 读不到就不打扰（多半是没 root / 没授权）
            }
            // 只有「库读到了、模块已启用、确实缺项」才提示；
            // 读不到配置库不等于没勾，按既有原则不据此断言。
            if (!st.dbReadable || !st.moduleEnabled || st.missingScope == null
                    || st.missingScope.trim().isEmpty()) {
                sp.edit().putInt(KEY_SCOPE_GUIDE_VER, cur).apply();
                return;
            }
            final String missing = st.missingScope;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                showScopeGuide(missing, cur, sp);
            });
        }, "scope-guide").start();
    }

    private void showScopeGuide(String missing, int cur, android.content.SharedPreferences sp) {
        // 包名 -> 用户能认出来的名字；顺序按 LSPosed 列表里的位置排
        StringBuilder sb = new StringBuilder();
        sb.append("这几项还没勾：\n");
        for (String p : missing.split("、")) {
            sb.append("· ").append(friendlyScopeName(p.trim())).append("\n");
        }
        // 注意：不能用 contains——"com.android.providers.telephony" 里也含 android，
        // 会把「只少了短信存储」误判成「少了框架」。
        boolean missingFramework = hasScopeToken(missing, "android") || hasScopeToken(missing, "system");
        if (missingFramework) {
            sb.append("\n")
                    .append("**系统框架**（英文 system）是让模块进入系统进程的那一项，")
                    .append("短信、通知都从那里经过；新版 LSPosed 把它置顶并标了「推荐应用」。\n")
                    .append("负一屏组件还要勾「智能助手」（com.miui.personalassistant，模块已把它列入推荐作用域）。\n")
                    .append("如果你的列表里还有一个「Android 系统」（英文 android），")
                    .append("它和「系统框架」指的是同一个进程，勾任何一个都行，不用两个都勾。\n");
        } else {
            sb.append("\n")
                    .append("这些项在作用域列表里都能搜到；漏勾时模块会显示已激活、但对应功能不生效。\n");
        }
        sb.append("\n勾齐后重启手机，回来点「我已勾好」重新检查。");

        UiKit.dialog(this, P, R.drawable.ic_shield, "还差几项才能用",
                sb.toString().replace("**", ""), null,
                UiKit.primary("打开 LSPosed", () -> {
                    openLsposedManager();
                    // 从管理器回来后允许再查一次：把「本版本已查过」清掉
                    sp.edit().putInt(KEY_SCOPE_GUIDE_VER, 0).apply();
                    scopeGuideStarted = false;
                }),
                UiKit.ghost("重新检查", () -> {
                    sp.edit().putInt(KEY_SCOPE_GUIDE_VER, 0).apply();
                    scopeGuideStarted = false;
                    maybeGuideMissingScope();
                }),
                UiKit.ghost("稍后再说", () -> sp.edit()
                        .putInt(KEY_SCOPE_GUIDE_VER, cur)
                        .putLong(KEY_SCOPE_GUIDE_SNOOZE, System.currentTimeMillis() + 24L * 3600_000L)
                        .apply()));
    }

    /** 缺项串（顿号分隔）里是否有某一项——按整项比对，不做子串匹配 */
    private static boolean hasScopeToken(String missing, String pkg) {
        if (missing == null) return false;
        for (String p : missing.split("、")) {
            if (pkg.equals(p.trim())) return true;
        }
        return false;
    }

    /** 包名转成人话；认不出的原样显示，总比不提示强 */
    private String friendlyScopeName(String pkg) {
        // 截图里能看到两条：置顶的「系统框架」(system) 与列表里的「Android 系统」(android)。
        // 它们指的是同一个进程（system_server），勾任意一条即可；
        // 新版 LSPosed 认 system，且会给它打「推荐应用」标记。
        if ("system".equals(pkg)) return "系统框架（置顶那一项，带推荐标记）";
        // 只在「框架项缺失」时才会显示到这一行——优先让用户勾带推荐标记的那个
        if ("android".equals(pkg)) return "系统框架（置顶、带推荐标记；旧版显示为「Android 系统」）";
        if ("com.android.phone".equals(pkg)) return "电话";
        if ("com.android.mms".equals(pkg)) return "短信";
        if ("com.android.providers.telephony".equals(pkg)) return "电话和短信存储";
        // v4.1.0：桌面进程 —— 用来读小组件在桌面上的真实像素位置
        if ("com.miui.home".equals(pkg)) return "系统桌面";
        if (pkg != null && (pkg.contains("launcher") || pkg.endsWith(".home"))) {
            return "系统桌面";
        }
        if (NotesBackend.PKG_XIAOMI.equals(pkg)) return "小米笔记";
        return pkg;
    }

    /** 尽量直接把用户送到 LSPosed 管理器；找不到就告诉他从哪进 */
    /**
     * 打开 LSPosed 中的 HyperPickup 配置页（0.8.5）。
     *
     * <p>反编译 org.lsposed.manager 2.2.2 确认：管理器没有对外提供「打开某个模块」的 deep link
     * （MainActivity 只声明 MAIN/LAUNCHER 与 APPLICATION_PREFERENCES，模块详情页是 Compose
     * 内部导航）。因此这里做三件事，保证用户以最短路径到达：
     * <ol>
     *   <li>带上 module_package_name extra 打开管理器（支持的分支会直接定位到本模块）；</li>
     *   <li>Toast 明确告诉用户点哪里，不再让人自己去翻；</li>
     *   <li>没装管理器时给出准确的手动路径。</li>
     * </ol>
     */
    /**
     * 0.13.1：「启用模块与配置作用域」按真实状态分流，绝大多数情况不需要进 LSPosed。
     *
     * <h3>为什么不能直接打开模块页</h3>
     * 反编译 LSPosed 2.2.2 确认：全包 0 处 {@code getIntent()}/{@code getStringExtra()}，
     * 只有 1 个 Activity（纯 Compose），Manifest 无任何 deep link。
     * 所以 {@code putExtra("module_package_name")} 是死代码，只会打开首页。
     *
     * <h3>为什么用日志判据</h3>
     * 另外两种判据实测都不可用：
     * <ul>
     *   <li>{@code ScopeRequester.isConnected()} —— 依赖 sService，而 sService 只有
     *       本 App 自己在作用域里才绑定；实测 scope 表里没有本 App，恒 false；</li>
     *   <li>{@code Repair.lsposedStatus()} —— 依赖 {@code files/rt/sqlite3}，
     *       本机该路径不存在（ROM 数据目录重定向），读库失败。</li>
     * </ul>
     * 所以改为 root grep LSPosed 的 modules 日志，看有没有本模块注入记录。
     */
    private void openLsposedManager() {
        String cmd = "grep -arq --include=modules_*.log com.github.hyperpickup "
                + "/data/adb/lspd/log /data/adb/lsposed/logs /data/adb/lsposed 2>/dev/null "
                + "&& echo HP_INJECTED";
        String[] r = Diagnostics.suExecPublic(cmd, 20);
        boolean injected = false;
        if (r != null && r.length > 0 && r[0] != null
                && r[0].contains("HP_INJECTED")) {
            injected = true;
        }

        if (injected) {
            Toast.makeText(this,
                    "模块已启用且已注入，无需进 LSPosed。\n"
                            + "若某个功能仍不生效，到「设置 → 排查 → Hook 目标」逐项核对。",
                    Toast.LENGTH_LONG).show();
            return;
        }

        if (LsposedEntry.openModule(this)) {
            Toast.makeText(this,
                    "请在 LSPosed 里点「模块」→ HyperPickup → 打开「启用模块」，"
                            + "勾选作用域后重启手机。",
                    Toast.LENGTH_LONG).show();
        } else {
            Toast.makeText(this, "没找到 LSPosed 管理器入口。\n"
                    + LsposedEntry.manualHint(), Toast.LENGTH_LONG).show();
        }
    }

    /** 首页只构建包裹记录卡；其余配置统一从「设置」进入。 */
    private View buildHomeContent(boolean simple) {
        ScrollView sv = scrollPage(false);   // 速览关掉 fillViewport，保证底部卡片能滚到 scrim 之上
        if (simple) {
            // 简洁模式没有底栏，底部不需要 148dp 的遮挡留白
            sv.setPadding(dp(18), dp(4), dp(18), bottomSafePadding(28));
        }
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        sv.addView(box);

        // 4.0：行动清单优先于体检/中枢，速览第一张卡就是本地取件库。
        // v4.0.3 第二轮：这张卡是「软件内部记录」的表现形式——
        // 用户把它关掉，整块（标题 / 条数 / 查看全部 / 每条记录）一起消失，
        // 下面的规则集、写入目标、链路测试照常显示，不留空壳。
        // 0.10.4：待取列表放最上面——用户打开首页第一件事是「看有哪些码要取」，
        // 录入是低频操作。0.10.1 曾把录入放顶部，实际用下来每次打开都要
        // 先滚过一大张录入表单才看到待取，本末倒置，按用户要求调回。
        if (LocalRecord.isOn(this)) {
            buildPickupCard(box);
        }
        // 0.11.0：录入表单独立成页（Tab 1）。首页只留一个入口，
        // 保证「打开就看有哪些码要取」不被一张长表单打断。
        //
        // 简洁模式不建 tabViews[1]（navHolder 都隐藏了），
        // 这里必须跳过——否则点了会 showTab(1) → tabViews[1] 为 null → NPE。
        // 简洁模式的补录入口在「设置 → 工具」那条路径上，不在这里。
        if (!simple) {
            buildManualEntryEntry(box);
        }

        // 0.17.0：底部「快捷设置」折叠区（写入目标 + 包裹状态）。
        // 这两项原在设置页（写入目标在「工具」、包裹状态在「偏好」），
        // 都属于「配一次就不动」的低频项，但又不至于要翻进设置才找得到。
        // 放首页底部 + 默认收起，兼顾「首页干净」与「一步可达」。
        buildHomeQuickPanel(box);

        // 首页只展示包裹记录；配置、状态检查和诊断入口统一放在「设置」。
        return sv;
    }

    /**
     * 0.17.0：首页底部「快捷设置」折叠区。
     *
     * <p>结构：一张卡 = 标题行（点整行切换展开/收起）+ 内容区（写入目标、包裹状态）。
     * 收起时内容区 {@code GONE}，标题行右侧显示「展开」；展开后显示「收起」。
     *
     * <p>状态存 {@link #KEY_HOME_QUICK_OPEN}，跨启动保持。
     * 只改 {@code setVisibility}，不重建页面——重建会丢滚动位置。
     */
    private void buildHomeQuickPanel(LinearLayout box) {
        box.addView(UiKit.groupLabel(this, P, "快捷设置"));

        LinearLayout card = UiKit.card(this, P);

        // ---- 标题行：整行可点，右侧是「展开 / 收起」文字 ----
        boolean open = getSharedPreferences(PREFS, MODE_PRIVATE)
                .getBoolean(KEY_HOME_QUICK_OPEN, false);

        homeQuickToggle = UiKit.text(this,
                open ? "收起" : "展开", 12.5f, P.accentInk);
        LinearLayout head = UiKit.row(this, P, R.drawable.ic_grid,
                "快捷设置", open ? "写入目标 · 包裹状态" : "点击展开", homeQuickToggle);
        homeQuickSub = subTextViewOf(head);
        head.setOnClickListener(v -> toggleHomeQuickPanel());
        card.addView(head);

        // ---- 内容区 ----
        homeQuickBody = new LinearLayout(this);
        homeQuickBody.setOrientation(LinearLayout.VERTICAL);
        homeQuickBody.setVisibility(open ? View.VISIBLE : View.GONE);

        // 写入目标：副标题由 backendToolSubView 持有，afterTargetChanged() 会就地刷新
        LinearLayout backendRow = toolRow(R.drawable.ic_target, "写入目标",
                backendToolSub(), v -> showBackendPicker());
        backendToolSubView = subTextViewOf(backendRow);
        homeQuickBody.addView(UiKit.divider(this, P));
        homeQuickBody.addView(backendRow);

        homeQuickBody.addView(UiKit.divider(this, P));
        homeQuickBody.addView(toolRow(R.drawable.ic_notebook, "包裹状态",
                pickupStatusSub(), v -> showPickupStatusDialog()));

        card.addView(homeQuickBody);
        box.addView(card, UiKit.cardLp(this, 0f));
    }

    /** 0.17.0：切换首页底部折叠区，并记住状态。 */
    private void toggleHomeQuickPanel() {
        if (homeQuickBody == null) return;
        boolean nowOpen = homeQuickBody.getVisibility() != View.VISIBLE;
        homeQuickBody.setVisibility(nowOpen ? View.VISIBLE : View.GONE);
        if (homeQuickToggle != null) homeQuickToggle.setText(nowOpen ? "收起" : "展开");
        if (homeQuickSub != null) {
            homeQuickSub.setText(nowOpen ? "写入目标 · 包裹状态" : "点击展开");
        }
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putBoolean(KEY_HOME_QUICK_OPEN, nowOpen).apply();
    }

    /** 简介模式固定入口：切到进阶模式并直接打开「设置」，设置中的模式开关可切回。 */
    private void openSettingsFromSimpleMode() {
        if (!simpleMode) return;
        currentTab = 3;
        UiMode.set(this, UiMode.ADVANCED);
        recreate();
    }

    /**
     * 模式切换确认弹窗（v4.0.1）。
     *
     * <p>之前进阶→简洁用的是系统 AlertDialog，简洁→进阶则直接切换、没有弹窗——
     * 两边行为不一致，而且系统弹窗的观感跟 App 内部的 UiKit 卡片差很多
     * （用户反馈「这个对话框展示的内容和下面的按钮，与软件内部的 UI 差别有点大」）。
     *
     * <p>现在两个方向共用这一个弹窗，都走 UiKit，视觉与 App 内部一致。
     */
    private void showModeSwitchDialog() {
        boolean toSimple = !simpleMode;
        String title = toSimple ? "切换到简洁模式" : "切换到进阶模式";
        String message = toSimple
                ? "首页只展示包裹记录；配置、权限、规则与诊断统一从「设置」进入。\n\n"
                        + "进阶模式保留首页、短信、规则和设置四个页面。"
                : "首页仍只展示包裹记录；进阶模式另提供短信、规则和设置三个分区。\n\n"
                        + "配置入口与权限跳转在「设置 → 工具 → 开始配置」。";
        String action = toSimple ? "切换到简洁模式" : "切换到进阶模式";

        UiKit.dialog(this, P, R.drawable.ic_grid, title, message, null,
                UiKit.primary(action, () -> {
                    UiMode.set(this, toSimple ? UiMode.SIMPLE : UiMode.ADVANCED);
                    recreate();
                }),
                UiKit.ghost("取消", null));
    }

    private LinearLayout.LayoutParams weighted(float w, float leftMarginDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, w);
        lp.setMargins(dp((int) leftMarginDp), 0, 0, 0);
        return lp;
    }

    // v4.0.2：原先的 toggleChecklist（点状态卡展开/收起清单）已移除——
    // 状态卡的点击现在用来跑完整体检，清单由体检结果自动决定显不显示。

    // ================================================================
    //  应用
    // ================================================================

    /**
     * 首页顶部的「手动录入取件码」区域（0.10.1）。
     *
     * <h3>为什么需要它</h3>
     * 原来包裹只能靠短信 / 通知自动进来。但有两种常见情况接不住：
     * <ul>
     *   <li>短信被拦截或删除，App 没收到；</li>
     *   <li>用户线下拿到码（驿站口头告知、纸质小票、别人代收）。</li>
     * </ul>
     * 这两种情况下用户只能干看着待办列表，没有任何补录入口。
     *
     * <h3>为什么带「录入时间」</h3>
     * 待办按时间排序、并按「3 天未取转超时」计算状态。
     * 补录昨天的码如果按当前时间记，就会少算一天，超时判断直接失真。
     * 所以这里让用户自己填时间，默认当前。
     *
     * @param parent 首页的外层容器
     */
    /**
     * 首页的「手动录入 ›」入口（0.11.0）。
     *
     * <h3>为什么从首页搬走</h3>
     * 录入表单放在首页时，待取列表要跟一大张输入框抢空间；
     * 而录入是低频动作、看待取是高频动作。拆成独立页之后，
     * 首页只剩列表，一次能多看几条；录入页也有整页空间放表单和说明。
     *
     * <h3>为什么首页还要留入口</h3>
     * 完全移除的话，用户遇到「短信没收到」时不知道去哪补录。
     * 这里留一行可点的入口，位置在待取列表正下方——正是他发现问题的那一刻。
     */
    private void buildManualEntryEntry(LinearLayout parent) {
        LinearLayout card = UiKit.card(this, P);
        LinearLayout row = UiKit.row(this, P, R.drawable.ic_qr,
                "手动录入取件码", "短信没收到 / 线下拿到码时，补一条", UiKit.chevron(this, P));
        row.setOnClickListener(v -> showTab(1));
        card.addView(row);
        parent.addView(card, UiKit.cardLp(this, 12));
    }

    /**
     * 录入页（0.11.0，Tab 1）。
     *
     * <p>内容主体复用 {@link #buildManualEntryCard(LinearLayout)}，不复制代码——
     * 那张卡片的逻辑（剪贴板识别、时间选择、落库）已经稳定，复制一份迟早会漂移。
     */
    private View buildManualTab() {
        ScrollView sv = scrollPage();
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        sv.addView(box);

        TextView note = UiKit.text(this,
                "这里补的码和自动识别出来的记录同等对待：一样进待取列表、一样能标记取件。",
                12.5f, UiKit.INK3);
        note.setLineSpacing(dp(3), 1.15f);
        note.setBackground(UiKit.bg(P.cardSoft, this, 14));
        note.setPadding(dp(15), dp(13), dp(15), dp(13));
        box.addView(note, UiKit.cardLp(this, 12));

        buildManualEntryCard(box);

        // C2：保存后给一条明确的下一步——单独成页之后，用户填完不会再自动看到列表，
        // 没有这个按钮就得自己回想「东西存哪去了」。
        box.addView(spacer(14));
        TextView goHome = UiKit.button(this, P, "去首页看待取", "ghost");
        goHome.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(46)));
        goHome.setOnClickListener(v -> showTab(0));
        box.addView(goHome);

        return sv;
    }

    /**
     * 「提取与规则」合并页（0.11.0，Tab 2）。
     *
     * <h3>为什么合并</h3>
     * 「短信」页和「规则」页各自都只有两三张卡片，单独占一个 Tab 太空；
     * 而且这两件事本来就是一件事的两面——通知/短信怎么进来、认不出来时怎么改规则。
     *
     * <h3>为什么用分段而不是长滚动</h3>
     * 长滚动会让「通知提取」的十几个 App 条目把规则区推到很远；
     * 分段切换让两边都能从顶部开始看，且两边的状态各自保留。
     *
     * <h3>关键约束：两个分段只构建一次</h3>
     * {@link #buildAppsTab()} 与 {@link #buildRulesTab()} 会把视图引用写进字段
     * （notiSw / notiScopeHintView / urSubView / blEdit / blPreview ...），
     * 这些字段在 onResume 里会被 renderNotiSwitchUi()、refreshNotiScopeHint()、
     * refreshUserRuleCard() 回调。所以切换分段**只能改可见性**，
     * 绝对不能重新调用这两个 build 方法，否则字段会指向已经不在视图树上的孤儿视图。
     */
    private View buildExtractRulesTab() {
        // 0.16.0：规则库徽标是实例字段列表（规则页 + 设置页各一份）。
        // 重建入口就在这里，先清空再重建，避免 recreate() 后旧视图引用堆积。
        ruleBadgeViews.clear();
        ScrollView sv = scrollPage();
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        sv.addView(box);

        // 0.16.0：分段条放进一个容器里，切段时整体重建。
        // 原实现只 setVisibility 两个内容宿主，分段按钮自己的配色是构建时
        // 一次性定死的 —— 选中块会从 A 挪到 B，但两个按钮的文字色永远停在
        // 首次构建时的状态，切回去看着像没生效。这里把分段条本身也纳入重建范围。
        extractSegHost = new LinearLayout(this);
        extractSegHost.setOrientation(LinearLayout.VERTICAL);
        extractSegHost.addView(buildExtractSegments());
        box.addView(extractSegHost, UiKit.cardLp(this, 12));

        extractSeg0Host = buildAppsTab();
        extractSeg1Host = buildRulesTab();
        box.addView(extractSeg0Host, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        box.addView(extractSeg1Host, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        applyExtractSeg();
        return sv;
    }

    /**
     * 分段按钮：与「视图模式」的两段开关同一套视觉（P.track 底 + 强调色选中块）。
     *
     * <p>0.16.0 配色调整：选中段文字用 {@code P.onAccent}（压在强调色上的反色，
     * 对比度由 Palette.onAccent 按底色自动反推，≥4.5），未选中段文字用
     * {@code P.accentInk}（强调色的文字版，比 INK2 更能表达「这是可点的、
     * 和另一边是一组」）。两段都用强调色系，切换时文字和色块一起动。
     */
    private View buildExtractSegments() {
        LinearLayout seg = new LinearLayout(this);
        seg.setOrientation(LinearLayout.HORIZONTAL);
        seg.setBackground(UiKit.bg(P.track, this, 13));
        seg.setPadding(dp(3), dp(3), dp(3), dp(3));
        String[] labels = { "通知提取", "规则" };
        for (int i = 0; i < 2; i++) {
            final int idx = i;
            boolean sel = extractSeg == i;
            TextView b = UiKit.text(this, labels[i], 12.5f, sel ? P.onAccent : P.accentInk);
            b.setGravity(Gravity.CENTER);
            b.setTypeface(null, sel ? Typeface.BOLD : Typeface.NORMAL);
            b.setPadding(dp(13), dp(7), dp(13), dp(7));
            b.setBackground(sel ? UiKit.bg(P.accent, this, 10) : UiKit.bg(0, this, 10));
            b.setOnClickListener(v -> {
                if (extractSeg == idx) return;
                extractSeg = idx;
                applyExtractSeg();
                // 0.16.0：重建分段条本身，让两个按钮的文字色跟着选中态互换
                if (extractSegHost != null) {
                    extractSegHost.removeAllViews();
                    extractSegHost.addView(buildExtractSegments());
                }
                // 副标题跟着分段走
                headerSub.setText(headerSubtitle(2));
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) lp.setMargins(dp(3), 0, 0, 0);
            seg.addView(b, lp);
        }
        return seg;
    }

    /** 应用当前分段：只切可见性，不碰视图结构。 */
    private void applyExtractSeg() {
        if (extractSeg0Host != null) {
            extractSeg0Host.setVisibility(extractSeg == 0 ? View.VISIBLE : View.GONE);
        }
        if (extractSeg1Host != null) {
            extractSeg1Host.setVisibility(extractSeg == 1 ? View.VISIBLE : View.GONE);
        }
    }

    private void buildManualEntryCard(LinearLayout parent) {
        LinearLayout card = UiKit.card(this, P);
        card.setPadding(dp(16), dp(14), dp(16), dp(14));

        TextView head = UiKit.text(this, "手动录入取件码", 15f, UiKit.INK);
        head.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        card.addView(head);

        // 卡片作用说明：写清「什么情况下该用它」，而不是复述标题
        TextView intro = UiKit.text(this,
                "短信没收到、或线下拿到取件码时，在这里补一条。\n"
                        + "已经复制了短信？点「从剪贴板识别」，自动填好取件码和驿站。",
                12f, UiKit.INK3);
        intro.setLineSpacing(dp(3), 1.1f);
        intro.setPadding(0, dp(6), 0, dp(12));
        card.addView(intro);

        // ---- 一键从剪贴板识别（0.10.2）----
        //
        // 为什么做这个：用户拿到取件码的场景多是「看到一条短信」，
        // 让他自己从一大段话里挑出 8-2-3456 再手动输，是最费劲的一步。
        // 复制短信 → 点一下 → 自动填好码和驿站，省掉全部手工。
        //
        // 刻意不自动读剪贴板：Android 10+ 后台读剪贴板会被系统提示
        // 「XX 读取了剪贴板」，用户会以为在偷窥。改成显式点按钮才读。
        TextView pasteBtn = UiKit.chipButton(this, P, "从剪贴板识别", "ghost");
        pasteBtn.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(42)));
        card.addView(pasteBtn);
        card.addView(spacer(12));

        // ---- 取件码 ----
        card.addView(UiKit.fieldLabel(this, "取件码"));
        final EditText codeEdit = UiKit.input(this, P, "例如 8-2-3456",
                InputType.TYPE_CLASS_TEXT);
        card.addView(codeEdit, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // ---- 地址 / 驿站 ----
        card.addView(spacer(10));
        card.addView(UiKit.fieldLabel(this, "地址 / 驿站（可不填）"));
        final EditText placeEdit = UiKit.input(this, P, "例如 幸福路菜鸟驿站",
                InputType.TYPE_CLASS_TEXT);
        card.addView(placeEdit, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // ---- 录入时间 ----
        card.addView(spacer(10));
        card.addView(UiKit.fieldLabel(this, "录入时间"));
        // 默认「现在」；点一下可改。用 long 数组承接，内部类里才能写回
        final long[] pickedAt = { System.currentTimeMillis() };
        final TextView timeBtn = UiKit.chipButton(this, P, fmtTime(pickedAt[0]), "ghost");
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.setMargins(0, 0, 0, 0);
        timeBtn.setLayoutParams(tlp);
        timeBtn.setOnClickListener(v -> showDateTimePicker(pickedAt[0], picked -> {
            pickedAt[0] = picked;
            timeBtn.setText(fmtTime(picked));
        }));
        card.addView(timeBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        pasteBtn.setOnClickListener(v -> {
            CharSequence clip = null;
            try {
                android.content.ClipboardManager cm =
                        (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                if (cm != null && cm.hasPrimaryClip() && cm.getPrimaryClip() != null
                        && cm.getPrimaryClip().getItemCount() > 0) {
                    clip = cm.getPrimaryClip().getItemAt(0).coerceToText(this);
                }
            } catch (Throwable ignored) { }

            String text = clip == null ? "" : clip.toString().trim();
            if (text.isEmpty()) {
                Toast.makeText(this, "剪贴板是空的，先复制那条短信", Toast.LENGTH_SHORT).show();
                return;
            }

            // 走与短信通道完全相同的引擎，保证「粘贴识别」和「自动识别」
            // 对同一段文本给出同样结果——两套逻辑迟早会漂移。
            java.util.List<String> codes;
            String place;
            try {
                codes = PickupExtractor.extract(null, text);
                place = PickupExtractor.extractPlace(null, text);
            } catch (Throwable t) {
                Toast.makeText(this, "识别失败：" + t, Toast.LENGTH_SHORT).show();
                return;
            }

            if (codes == null || codes.isEmpty()) {
                Toast.makeText(this, "这段文字里没找到取件码", Toast.LENGTH_SHORT).show();
                return;
            }

            // 多个码时填第一个，并告知有几个——用户可自行改
            codeEdit.setText(codes.get(0));
            if (place != null && !place.trim().isEmpty() && !"—".equals(place.trim())) {
                placeEdit.setText(place.trim());
            }
            String msg = codes.size() == 1
                    ? "已识别取件码 " + codes.get(0)
                    : "这段里有 " + codes.size() + " 个码，已填第一个：" + codes.get(0);
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
        });

        // ---- 保存按钮 ----
        card.addView(spacer(12));
        TextView save = UiKit.button(this, P, "保存到待取列表", "");
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(46));
        save.setLayoutParams(slp);
        save.setOnClickListener(v -> {
            String code = codeEdit.getText().toString().trim();
            String place = placeEdit.getText().toString().trim();
            if (code.isEmpty()) {
                Toast.makeText(this, "请先填取件码", Toast.LENGTH_SHORT).show();
                return;
            }
            PickupRepository.get(LauncherActivity.this).insertManual(code,
                    place.isEmpty() ? null : place, pickedAt[0],
                    (ok, msg) -> {
                        Toast.makeText(this, ok ? "已加入待取列表" : msg, Toast.LENGTH_SHORT).show();
                        if (ok) {
                            codeEdit.setText("");
                            placeEdit.setText("");
                            pickedAt[0] = System.currentTimeMillis();
                            timeBtn.setText(fmtTime(pickedAt[0]));
                            // 0.11.0：不调 rebuildUi()（= recreate()）。
                            // 录入独立成页后，recreate 会把用户弹回首页，
                            // 填完就跳走很突兀；表单已清空，留在本页可以继续补下一条。
                            // 去看结果交给下方的「去首页看待取」按钮。
                            hideKeyboard(codeEdit);
                        }
                    });
        });
        card.addView(save);

        // 按钮作用说明
        TextView foot = UiKit.text(this,
                "保存后可在首页待取列表里点「取件」标记完成；与自动识别的记录同等对待。",
                11.5f, UiKit.INK3);
        foot.setLineSpacing(dp(3), 1.1f);
        foot.setPadding(0, dp(8), 0, 0);
        card.addView(foot);

        parent.addView(card, UiKit.cardLp(this, 0f));
    }

    /** 收起输入法（保存成功后调用，让用户看清清空后的表单）。 */
    private void hideKeyboard(View v) {
        if (v == null) return;
        try {
            android.view.inputmethod.InputMethodManager imm =
                    (android.view.inputmethod.InputMethodManager)
                            getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) {
                imm.hideSoftInputFromWindow(v.getWindowToken(), 0);
            }
            v.clearFocus();
        } catch (Throwable ignored) { }
    }

    /** 竖直间距占位。 */
    private View spacer(int dpVal) {
        View v = new View(this);
        v.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(dpVal)));
        return v;
    }

    /**
     * 列表用的紧凑时间：今天 HH:mm / 昨天 HH:mm / M月d日。
     *
     * <p>与录入区的 {@link #fmtTime} 分开：那边要提示「点击修改」，这里只要时间本身。
     * 混用会让列表里每行都拖着「（点击修改）」四个字。
     */
    private String shortTime(long ms) {
        java.util.Calendar now = java.util.Calendar.getInstance();
        java.util.Calendar t = java.util.Calendar.getInstance();
        t.setTimeInMillis(ms);
        String hm = String.format(java.util.Locale.CHINA, "%02d:%02d",
                t.get(java.util.Calendar.HOUR_OF_DAY), t.get(java.util.Calendar.MINUTE));
        if (now.get(java.util.Calendar.YEAR) == t.get(java.util.Calendar.YEAR)
                && now.get(java.util.Calendar.DAY_OF_YEAR) == t.get(java.util.Calendar.DAY_OF_YEAR)) {
            return "今天 " + hm;
        }
        now.add(java.util.Calendar.DAY_OF_YEAR, -1);
        if (now.get(java.util.Calendar.YEAR) == t.get(java.util.Calendar.YEAR)
                && now.get(java.util.Calendar.DAY_OF_YEAR) == t.get(java.util.Calendar.DAY_OF_YEAR)) {
            return "昨天 " + hm;
        }
        if (now.get(java.util.Calendar.YEAR) == t.get(java.util.Calendar.YEAR)) {
            return String.format(java.util.Locale.CHINA, "%d月%d日",
                    t.get(java.util.Calendar.MONTH) + 1, t.get(java.util.Calendar.DAY_OF_MONTH));
        }
        return String.format(java.util.Locale.CHINA, "%d年%d月%d日",
                t.get(java.util.Calendar.YEAR),
                t.get(java.util.Calendar.MONTH) + 1,
                t.get(java.util.Calendar.DAY_OF_MONTH));
    }

    /** 时间显示格式：今天/昨天用相对说法，其它给完整日期。 */
    private String fmtTime(long ms) {
        java.util.Calendar now = java.util.Calendar.getInstance();
        java.util.Calendar t = java.util.Calendar.getInstance();
        t.setTimeInMillis(ms);
        String hm = String.format(java.util.Locale.CHINA, "%02d:%02d",
                t.get(java.util.Calendar.HOUR_OF_DAY), t.get(java.util.Calendar.MINUTE));
        if (now.get(java.util.Calendar.YEAR) == t.get(java.util.Calendar.YEAR)
                && now.get(java.util.Calendar.DAY_OF_YEAR) == t.get(java.util.Calendar.DAY_OF_YEAR)) {
            return "今天 " + hm + "（点击修改）";
        }
        now.add(java.util.Calendar.DAY_OF_YEAR, -1);
        if (now.get(java.util.Calendar.YEAR) == t.get(java.util.Calendar.YEAR)
                && now.get(java.util.Calendar.DAY_OF_YEAR) == t.get(java.util.Calendar.DAY_OF_YEAR)) {
            return "昨天 " + hm + "（点击修改）";
        }
        return String.format(java.util.Locale.CHINA, "%d月%d日 %s（点击修改）",
                t.get(java.util.Calendar.MONTH) + 1, t.get(java.util.Calendar.DAY_OF_MONTH), hm);
    }

    /** 日期 + 时间选择器。 */
    private void showDateTimePicker(long initial, final java.util.function.LongConsumer onPicked) {
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.setTimeInMillis(initial);
        new android.app.DatePickerDialog(this, (view, y, m, d) -> {
            final java.util.Calendar picked = java.util.Calendar.getInstance();
            picked.setTimeInMillis(initial);
            picked.set(y, m, d);
            new android.app.TimePickerDialog(this, (tv, hh, mm) -> {
                picked.set(java.util.Calendar.HOUR_OF_DAY, hh);
                picked.set(java.util.Calendar.MINUTE, mm);
                picked.set(java.util.Calendar.SECOND, 0);
                onPicked.accept(picked.getTimeInMillis());
            }, picked.get(java.util.Calendar.HOUR_OF_DAY),
                    picked.get(java.util.Calendar.MINUTE), true).show();
        }, c.get(java.util.Calendar.YEAR), c.get(java.util.Calendar.MONTH),
                c.get(java.util.Calendar.DAY_OF_MONTH)).show();
    }

    private void buildPickupCard(LinearLayout parent) {
        pickupCard = UiKit.card(this, P);
        pickupCard.setPadding(dp(16), dp(14), dp(16), dp(10));

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = UiKit.text(this, "待取", 17f, UiKit.INK);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        head.addView(title, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        pickupCount = UiKit.text(this, "0 个", 12f, UiKit.INK3);
        head.addView(pickupCount);

        TextView all = UiKit.text(this, "全部记录 ›", 12f, P.accent);
        all.setPadding(dp(12), dp(4), 0, dp(4));
        all.setOnClickListener(v -> openPickupList());
        head.addView(all);
        pickupCard.addView(head);

        pickupRows = new LinearLayout(this);
        pickupRows.setOrientation(LinearLayout.VERTICAL);
        pickupCard.addView(pickupRows);

        parent.addView(pickupCard, UiKit.cardLp(this, 0));
    }

    /** 0.6.0：本机学习状态副标题。 */
    private String aiLearningSub() {
        int n = AiLearningStore.count(this);
        if (n == 0) return "还没有确认样本 · 在首页或列表取件后自动积累";
        java.util.List<AiLearningStore.Candidate> cands = AiLearningStore.candidates(this);
        return n + " 条确认样本 · " + cands.size() + " 个驿站可生成规则草稿";
    }

    /**
     * 0.6.0：AI 本机学习面板。
     *
     * <p>只展示本机统计与可审核草稿；生成规则后仍进入 UserRules 编辑器，
     * 由现有危险正则扫描与强制样本自测把关。
     */
    private void showAiLearningDialog() {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        TextView explain = UiKit.text(this,
                "在首页或列表里标记取件成功后，会把该记录的取件码、驿站与来源短信记为本机学习样本。"
                        + "从通知或小组件按码取件不记录，测试记录也不记录。"
                        + "样本只存这台手机、不上传，90 天自动过期、最多 200 条。"
                        + "同一驿站至少 3 条不同确认后，才会生成可审核的规则草稿。",
                12f, UiKit.INK3);
        explain.setLineSpacing(dp(2), 1f);
        wrap.addView(explain);
        wrap.addView(UiKit.spacer(this, 10));

        java.util.List<AiLearningStore.Entry> entries = AiLearningStore.all(this);
        java.util.Map<String, Integer> byPlace = AiLearningStore.countByPlace(this);
        if (entries.isEmpty()) {
            wrap.addView(UiKit.text(this, "当前没有学习样本。", 12.5f, UiKit.INK2));
        } else {
            StringBuilder sb = new StringBuilder("本机样本 " + entries.size() + " 条：\n\n");
            for (java.util.Map.Entry<String, Integer> e : byPlace.entrySet()) {
                sb.append("· ").append(e.getKey()).append("：").append(e.getValue()).append(" 条");
                if (e.getValue() >= AiLearningStore.MIN_CONFIRMATIONS) sb.append("（已达门槛）");
                sb.append("\n");
            }
            TextView body = UiKit.text(this, sb.toString().trim(), 12.5f, UiKit.INK2);
            body.setLineSpacing(dp(3), 1.1f);
            wrap.addView(body);
        }

        java.util.List<AiLearningStore.Candidate> cands = AiLearningStore.candidates(this);
        wrap.addView(UiKit.spacer(this, 10));
        wrap.addView(UiKit.text(this,
                cands.isEmpty() ? "暂无可生成的规则草稿（需同驿站 3 条以上、码型一致、且不误命中其它驿站）"
                        : "可生成 " + cands.size() + " 条规则草稿，点击后进入编辑器确认并自测",
                12f, cands.isEmpty() ? UiKit.INK3 : P.accentInk));

        if (!cands.isEmpty()) {
            for (final AiLearningStore.Candidate cand : cands) {
                wrap.addView(UiKit.divider(this, P));
                LinearLayout row = UiKit.row(this, P, R.drawable.ic_rules,
                        cand.place + " · " + cand.support + " 条样本",
                        cand.rule.codeRegex, UiKit.chevron(this, P));
                row.setOnClickListener(v -> openLearnedDraft(cand));
                wrap.addView(row);
            }
        }

        UiKit.dialog(this, P, R.drawable.ic_notebook, "AI 本机学习", null, wrap, 55,
                UiKit.ghost("清除全部样本", () -> UiKit.dialog(this, P, R.drawable.ic_ban,
                        "清除学习样本",
                        "将删除本机全部 " + entries.size() + " 条学习样本。\n\n"
                                + "已启用或已保存的规则不受影响；此后新确认的取件会重新积累。",
                        null,
                        UiKit.primary("确认清除", () -> {
                            AiLearningStore.clear(this);
                            Toast.makeText(this, "学习样本已清除", Toast.LENGTH_SHORT).show();
                            rebuildUi();
                        }),
                        UiKit.ghost("取消", null))),
                UiKit.primary("关闭", null));
    }

    /** 学习草稿进入现有规则编辑器：默认停用、样本已填，仍需用户核对与自测。 */
    private void openLearnedDraft(AiLearningStore.Candidate cand) {
        if (cand == null || cand.rule == null) return;
        Intent i = new Intent(this, UserRulesActivity.class);
        i.putExtra(UserRulesActivity.EXTRA_AI_DRAFT, true);
        i.putExtra(UserRulesActivity.EXTRA_AI_CODE_REGEX, cand.rule.codeRegex);
        i.putExtra(UserRulesActivity.EXTRA_AI_CODE_GROUP, cand.rule.codeGroup);
        i.putExtra(UserRulesActivity.EXTRA_AI_PLACE, cand.rule.place);
        i.putExtra(UserRulesActivity.EXTRA_AI_PLACE_REGEX, "");
        i.putExtra(UserRulesActivity.EXTRA_AI_PLACE_GROUP, 1);
        i.putExtra(UserRulesActivity.EXTRA_LEARNED_NAME, cand.rule.name);
        try {
            org.json.JSONArray arr = new org.json.JSONArray();
            for (UserRules.TestCase tc : cand.rule.testCases) {
                org.json.JSONArray pair = new org.json.JSONArray();
                pair.put(tc.sms);
                pair.put(tc.expectCode);
                arr.put(pair);
            }
            i.putExtra(UserRulesActivity.EXTRA_LEARNED_CASES, arr.toString());
        } catch (Throwable ignored) { }
        startActivity(i);
    }

    /** AI 补漏入口状态；只读本地配置，不触发网络请求。 */
    private String aiRuleAssistantSub() {
        if (!AiRuleAssistant.isConfigured(this)) return "未配置 · 点此设置模型，分析漏抓并生成规则草稿";
        return AiRuleAssistant.isEnabled(this)
                ? "已启用 · 漏抓样本需逐条确认后分析"
                : "已配置 · 当前关闭，点此可启用";
    }

    /**
     * 0.11.1：写入目标弹窗顶部的一句话状态。
     *
     * <p>只回答一个问题：「取件码现在落到哪」。用户问过「能不能不关联系统待办」，
     * 说明两个开关并列摆着、但看不出最终结果。
     */
    private String backendStateLine() {
        java.util.List<String> targets = NotesBackend.todoTargets(this);
        boolean local = NotesBackend.localSelected(this);
        if (targets.isEmpty()) {
            return local
                    ? "当前：仅存本机（不写系统待办，不跨设备同步）"
                    : "当前：未选择落点，取件码无处保存";
        }
        StringBuilder sb = new StringBuilder("当前：");
        for (int i = 0; i < targets.size(); i++) {
            if (i > 0) sb.append(" + ");
            sb.append(shortName(targets.get(i)));
        }
        if (local) sb.append(" + 本机记录");
        return sb.toString();
    }

    /** 0.4.0：设置页「写入目标」入口副标题 */
    private String backendToolSub() {
        try {
            // 0.11.1：原来用 selection().size() 计数，但 selection 永远含「内部记录」这一位，
            // 于是只留本机时也显示「已选 2 个目标」，和实际落点不符。
            // 改成直接说清落点，与弹窗顶部那句状态用同一套措辞。
            return backendStateLine().replace("当前：", "");
        } catch (Throwable t) {
            return "选择待办写入目标";
        }
    }

    /** 0.3.0：包裹状态入口副标题（当前超时天数 + 排序方式） */
    private String pickupStatusSub() {
        int days = PickupRepository.missedTimeoutDays(this);
        return (days <= 0 ? "超时未取：关闭" : days + " 天未取转超时") + " · 默认按货架排序";
    }

    /** 0.3.0：设置超时天数；货架顺序编辑在包裹记录页长按驿站头。 */
    private void showPickupStatusDialog() {
        final EditText input = new EditText(this);
        input.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        input.setSingleLine(true);
        input.setText(String.valueOf(PickupRepository.missedTimeoutDays(this)));
        input.setTextSize(14f);
        input.setTextColor(UiKit.INK);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(24), dp(8), dp(24), 0);
        TextView tip = UiKit.text(this,
                "入库超过设定天数仍未取，自动转为「超时未取」；填 0 关闭自动标记。\n"
                        + "记录默认按驿站 → 货架 → 层 → 号排列；在记录页长按驿站名可自定义该站的货架顺序。",
                12f, UiKit.INK3);
        tip.setPadding(0, 0, 0, dp(10));
        box.addView(tip);
        box.addView(input);
        UiKit.dialog(this, P, R.drawable.ic_notebook, "包裹状态", null, box, 0,
                UiKit.primary("保存", () -> {
                    int days;
                    try { days = Integer.parseInt(input.getText().toString().trim()); }
                    catch (Throwable t) { days = PickupRepository.DEFAULT_MISSED_DAYS; }
                    PickupRepository.setMissedTimeoutDays(this, days);
                    Toast.makeText(this, days <= 0 ? "已关闭自动超时标记" : "已设为 " + days + " 天",
                            Toast.LENGTH_SHORT).show();
                    refreshPickupCard();
                }),
                UiKit.ghost("取消", null));
    }

    private void refreshPickupCard() {
        if (pickupRows == null) return;
        // 0.3.0：首页刷新也做惰性超时标记，状态与列表页一致
        try { PickupRepository.get(this).autoMarkMissedSync(); } catch (Throwable ignored) { }
        PickupRepository.get(this).pendingAsync(PICKUP_QUERY_LIMIT, list -> {
            if (isFinishing() || isDestroyed() || pickupRows == null) return;
            pickupRows.removeAllViews();
            int count = list == null ? 0 : list.size();
            pickupCount.setText(count >= PICKUP_QUERY_LIMIT ? PICKUP_QUERY_LIMIT + "+ 个" : count + " 个");
            if (count == 0) {
                TextView empty = UiKit.text(this, "暂无待取包裹 · 新码自动入列",
                        12.5f, UiKit.INK3);
                empty.setPadding(0, dp(10), 0, dp(6));
                pickupRows.addView(empty);
                return;
            }
            // 0.10.3：首页待取列表改用「货架序」——与「全部记录」页同一套规则。
            //
            // 排序优先级：同一驿站聚拢 → 同快递站 → 同货架 → 同层 → 号 → 时间。
            // 直接复用 ShelfOrder.fullComparator()，避免两处排序规则漂移。
            java.util.List<PickupRecord> sorted = new java.util.ArrayList<>(list);
            try {
                java.util.Collections.sort(sorted,
                        new ShelfOrder.Helper(this).fullComparator());
            } catch (Throwable ignored) {
                // 排序失败时退回原顺序，不能让首页崩掉
            }

            // 0.10.4：默认只显示前 10 条，其余折叠。
            // 原来首页只查 3 条、写死「3+」，用户看不到具体有几件、
            // 也不能在首页展开——想看全部只能跳到记录页。
            int show = (pickupExpanded || count <= PICKUP_FOLD_AT)
                    ? count : PICKUP_FOLD_AT;
            for (int i = 0; i < show; i++) {
                pickupRows.addView(buildPickupRow(sorted.get(i)));
            }

            if (count > PICKUP_FOLD_AT) {
                final int hidden = count - PICKUP_FOLD_AT;
                TextView toggle = UiKit.chipButton(this, P,
                        pickupExpanded ? "收起" : "展开其余 " + hidden + " 条", "ghost");
                LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(40));
                tl.setMargins(0, dp(4), 0, 0);
                toggle.setLayoutParams(tl);
                toggle.setOnClickListener(v -> {
                    pickupExpanded = !pickupExpanded;
                    refreshPickupCard();
                });
                pickupRows.addView(toggle);
            }
        });
    }

    private View buildPickupRow(PickupRecord record) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(10), 0, dp(4));

        TextView code = UiKit.text(this, record.code, 19f, UiKit.INK);
        code.setTypeface(Typeface.create("monospace", Typeface.BOLD));
        row.addView(code);

        TextView place = UiKit.text(this,
                record.place == null || record.place.trim().isEmpty() ? "—" : record.place,
                12f, UiKit.INK3);
        place.setMaxLines(1);
        place.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams placeLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        placeLp.setMargins(dp(10), 0, dp(8), 0);
        row.addView(place, placeLp);

        // 0.10.2：显示这条码是什么时候进来的。
        //
        // 为什么必须有：列表按时间排序、并按「N 天未取转超时」染色，
        // 但界面上一直看不到时间——用户无法判断「这条是今天还是上周的」，
        // 也就无法理解为什么某条被标成超时。
        // 自动识别的用 receivedAt（短信/通知到达时间），
        // 手动录入的 receivedAt 就是用户填的录入时间，语义一致。
        long ts = record.receivedAt > 0 ? record.receivedAt
                : (record.createdAt > 0 ? record.createdAt : 0L);
        if (ts > 0) {
            TextView time = UiKit.text(this, shortTime(ts), 11.5f, UiKit.INK3);
            time.setMaxLines(1);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tlp.setMargins(0, 0, dp(8), 0);
            row.addView(time, tlp);
        }

        // v4.0.1：按钮文案从「完成」改成「✓ 取件」。
        // 「完成」在这里是个动作按钮（点了就标记为完成），
        // 但字面意思更像状态标签——用户看截图会以为这条已经取过了。
        // 改成动词短语后，一眼能看出「点它会把它取掉」。
        // 0.10.1：从纯文字改成胶囊按钮，与设置页的「删除」同一套视觉语言。
        // 纯色文字在列表里与普通说明文字混在一起，用户不确定能不能点。
        TextView done = UiKit.chipButton(this, P, "✓ 取件", "ghost");
        done.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        done.setOnClickListener(v -> PickupActions.markDone(this, record, (localChanged, backendRc) -> {
            String msg;
            if (localChanged <= 0) {
                msg = "标记失败";
            } else if (backendRc == 0) {
                msg = "已取件";
            } else {
                msg = "已在本机标记，系统待办同步失败";
            }
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
            refreshPickupCard();
        }));
        row.addView(done);

        // v4.5.0：点整行不再复制取件码（用户要求去掉隐式复制）。
        // 速览这行只有「✓ 取件」一个动作，其余区域点了不做事，避免误触改剪贴板。
        // 需要复制时进「包裹档案」列表，用显式的「复制」按钮。
        return row;
    }

    private void openPickupList() {
        startActivity(new Intent(this, PickupListActivity.class));
    }

    private View buildAppsTab() {
        ScrollView sv = scrollPage();
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        sv.addView(box);

        // v4.7：末尾补「添加/移除后需重启手机」，并加粗（用户要求）
        // v4.0 收口：「需要重启」这件事原本在开头说一遍、末尾又说一遍，
        // 合并到末尾那条提示里说一次就够——同一件事说两遍只会让人以为是两件事。
        String introText =
                "下方 App 收到含取件码的通知时，会被自动读取并按你的写入目标保存。\n"
                        + "短信通道不受此限制：任何号码的取件短信都会识别。\n"
                        + "识别规则与短信通道共用一套规则集。";
        android.text.SpannableString introSp = new android.text.SpannableString(introText);
        // UiKit.text(...) 只接受 String，会把 Span 压成纯文本，必须自己 new TextView
        TextView intro = new TextView(this);
        intro.setText(introSp);
        intro.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        intro.setTextColor(UiKit.INK3);        intro.setLineSpacing(dp(3), 1.1f);
        intro.setBackground(UiKit.bg(P.cardSoft, this, 14));
        intro.setPadding(dp(14), dp(11), dp(14), dp(11));
        box.addView(intro, UiKit.cardLp(this, 12));

        LinearLayout notiCard = UiKit.card(this, P);
        notiSwitchOn = isNotiHookFlagOn();
        verifyNotiFlagIfRootReady();
        notiSw = new UiKit.Switch(this, P, notiSwitchOn);
        notiSw.setOnToggle(this::onNotiToggle);
        // v4.4：去掉「多平台」可点击（弹窗已移除），副标题改为说明这个开关的作用
        LinearLayout notiRow = UiKit.row(this, P, R.drawable.ic_bell, "通知取件提取",
                "开启：拦截下方 App 的通知并提取取件码\n"
                        + "关闭：不再从这些 App 的通知里提取", notiSw);
        notiCard.addView(notiRow);

        notiScopeHintView = UiKit.text(this,
                "LSPosed 作用域未勾选「系统框架」（旧版叫「Android 系统」），此时通知取件提取不会生效。",
                11.5f, UiKit.INK3);
        notiScopeHintView.setLineSpacing(dp(2), 1.0f);
        notiScopeHintView.setVisibility(View.GONE);
        notiCard.addView(notiScopeHintView);
        box.addView(notiCard, UiKit.cardLp(this, 0f));

        // 0.9.7：两个功能按钮提到列表**顶部**，不再夹在 App 列表中间。
        //
        // 原来的位置：一个是内置列表之后、一个是自定义列表之后，
        // 中间被十几行 App 条目隔开，用户想「加一个来源」得先滚过整张表；
        // 而且夹在列表里看着像「某一个 App 的附属操作」，不像全局动作。
        // 现在统一放在「已支持的 App」标题上方，列表本身保持连续、只放 App。
        LinearLayout toolsCard = UiKit.card(this, P);

        // 手动添加的来源：工具行（计数）与下方列表共用同一份，只算一次。
        //
        // 0.9.7 修复：自定义来源在历史上有**三条**存储路径，必须取并集，
        // 否则界面上会「看起来没加过」：
        //   1. NotiSources 新键 KEY_EXTRA（0.9.3 起的主通道）
        //   2. ProcessSync 旧键 noti_extra_pkgs（升级前写入的残留）
        //   3. 快照里的 notiPkgs（system_server 实际在用的白名单，含内置）
        // 之前只读其中一条，用户后加的（如支付宝）就看不到了——
        // 数据没问题、Hook 侧也在读，纯粹是设置页读漏了。
        final java.util.List<String> extras = new java.util.ArrayList<>();
        final java.util.List<String> builtinList =
                java.util.Arrays.asList(NotiHook.BUILTIN_PKGS);

        java.util.List<String> sources = new java.util.ArrayList<>();
        sources.add(NotiSources.getExtraLocal(this));
        sources.add(ProcessSync.getExtraNotiPkgs(this));
        // 0.9.7：「自定义 Hook 目标」同时也是通知来源
        // （notiPkgsOf 会把它们并进白名单，所以 system_server 一直在用），
        // 但本列表之前没读这一路，于是这类来源只在实际生效、界面看不见。
        // 支付宝就是这样：加在了 Hook 目标里，通知照读，来源列表却没显示。
        sources.add(android.text.TextUtils.join(",", HookTargets.custom(this)));
        sources.add(ProcessSync.notiPkgsOf(this));
        for (String csv : sources) {
            if (csv == null) continue;
            for (String p : csv.split("[\\n,，\\s]+")) {
                String t = p.trim();
                if (t.isEmpty()) continue;
                if (builtinList.contains(t)) continue;   // 内置项单列，不算手动
                if (!extras.contains(t)) extras.add(t);
            }
        }

        // 副标题直接说明「点它会得到什么」，而不是只报数量。
        // 之前只有「已手动添加 N 个」，用户不知道点进去能做什么。
        final LinearLayout addBox = UiKit.row(this, P, R.drawable.ic_plus, "添加自定义来源",
                extras.isEmpty()
                        ? "内置清单之外还能加：选一个 App，它的通知也会被读取"
                        : "已手动添加 " + extras.size() + " 个 · 点击继续添加或查看",
                UiKit.chevron(this, P));
        toolsCard.addView(addBox);
        // 0.9.9：去掉了「恢复全部内置来源」。
        // 它本来是为了兜住「误删了内置项不知怎么找回」，
        // 现在每条删掉的来源都会出现在下方「已移除」里、点一下就能恢复，
        // 一个全局重置按钮反而成了多余的大按钮（还可能一键清掉用户的手动配置）。
        box.addView(toolsCard, UiKit.cardLp(this, 0f));
        addBox.setOnClickListener(v -> showCustomSourceDialog());

        // 0.9.0：内置来源也能单独开关（用户截图的「不要内置」）。
        // 关掉只影响「要不要读它的通知」，不影响短信通道。
        // 列表的操作说明：把「开关」「删除」各自的作用讲清楚。
        // 原来这两列的语义全靠用户猜——开关关了到底是「不读它的通知」还是
        // 「整个 App 不支持」，删除是不是连短信通道一起关，界面上都没写。
        box.addView(UiKit.groupLabel(this, P, "已支持的 App"));
        TextView appHint = UiKit.text(this,
                "右侧开关：打开才会读取这个 App 的通知（关闭不影响短信通道）\n"
                        + "「删除」：从列表里移除，可在下方「已移除」里恢复",
                12f, UiKit.INK3);
        appHint.setLineSpacing(dp(3), 1.1f);
        appHint.setPadding(dp(6), 0, dp(6), dp(8));
        box.addView(appHint);
        LinearLayout appCard = UiKit.card(this, P);
        final java.util.List<String> removedBuiltin = NotiSources.removed(this);

        // 0.9.7：内置与手动添加的来源**合并成一个按名称排序的列表**。
        //
        // 原来分成两段：内置在前、手动在后，各带自己的分隔线与徽标。
        // 后果是同一个 App 出现在两个位置、新增的排在最后面，
        // 用户找起来要上下翻。现在统一按显示名排序，
        // 「内置 / 手动添加」只用右侧徽标区分，不再影响位置。
        // 汇总：内置（去掉已移除的）+ 手动添加（去重，避免同一包名出现两次）
        final java.util.List<String> allPkgs = new java.util.ArrayList<>();
        for (String pkg : AppIcons.PKGS) {
            if (removedBuiltin.contains(pkg)) continue;
            if (!allPkgs.contains(pkg)) allPkgs.add(pkg);
        }
        for (String pkg : extras) {
            if (!allPkgs.contains(pkg)) allPkgs.add(pkg);
        }

        // 按显示名排序。用 Collator 而不是 String.compareTo：
        // 后者按 UTF-16 码点比，中文顺序会显得随机（「阿」排在「张」后面）。
        final java.text.Collator coll = java.text.Collator.getInstance(java.util.Locale.CHINA);
        java.util.Collections.sort(allPkgs, (a, b) ->
                coll.compare(AppLabels.displayName(this, a), AppLabels.displayName(this, b)));

        int shown = 0;
        for (final String pkg : allPkgs) {
            final boolean isExtra = extras.contains(pkg);
            if (shown++ > 0) appCard.addView(UiKit.divider(this, P));

            String label = AppLabels.displayName(this, pkg);

            // 右侧配件：开关 + 「删除」文字按钮。
            //
            // 0.9.9：删除入口统一到这里。
            // 之前是「自定义项点红叉 / 内置项长按整行」两套手势，都不可发现——
            // 红叉太小、长按没有任何视觉提示，用户根本不知道能删。
            // 现在两种来源都是同一个带文字的按钮，位置固定在开关后面。
            LinearLayout acc = new LinearLayout(this);
            acc.setOrientation(LinearLayout.HORIZONTAL);
            acc.setGravity(Gravity.CENTER_VERTICAL);

            final UiKit.Switch sw = new UiKit.Switch(this, P, NotiSources.isEnabled(this, pkg));
            sw.setOnToggle(on -> {
                NotiSources.setEnabled(LauncherActivity.this, pkg, on);
                Toast.makeText(LauncherActivity.this, on
                        ? "已开启 " + AppLabels.displayName(LauncherActivity.this, pkg) + " 的通知提取"
                        : "已关闭 " + AppLabels.displayName(LauncherActivity.this, pkg) + " 的通知提取（短信通道不受影响）",
                        Toast.LENGTH_SHORT).show();
            });
            acc.addView(sw);

            // 删除：真正的按钮（浅红底 + 红字 + 圆角），不是纯文字。
            // 纯文字看起来像标签，用户点之前不确定能不能点；
            // 加了胶囊底色之后，「这是一个可点的控件」一目了然。
            TextView delBtn = UiKit.chipButton(this, P, "删除", "danger");
            LinearLayout.LayoutParams chLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            chLp.setMargins(dp(8), 0, 0, 0);
            delBtn.setLayoutParams(chLp);
            delBtn.setOnClickListener(v -> confirmRemoveSource(pkg, isExtra));
            acc.addView(delBtn);

            // 整行不再有点击/长按行为：点击行什么都删不掉，
            // 删除只认那个写着「删除」的按钮，避免误触。
            LinearLayout row = UiKit.row(this, P, 0, label, pkg, acc);

            ImageView iv = new ImageView(this);
            AppIcons.bind(iv, this, pkg);
            LinearLayout.LayoutParams ivLp = new LinearLayout.LayoutParams(dp(38), dp(38));
            ivLp.setMargins(0, 0, dp(13), 0);
            iv.setLayoutParams(ivLp);
            row.addView(iv, 0);

            appCard.addView(row);
        }
        box.addView(appCard);

        // 0.9.9：恢复「已移除（点一下恢复）」区域。
        //
        // 它在中途合并列表时被一起替换掉了——这是个严重遗漏：
        // 删掉的来源没有任何地方能找回来，用户只能卸载重装。
        // 既然所有删除都走同一个入口，恢复也必须有一个统一出口。
        final java.util.List<String> removedList = NotiSources.removed(this);
        if (!removedList.isEmpty()) {
            box.addView(UiKit.groupLabel(this, P, "已移除"));
            TextView rmHint = UiKit.text(this,
                    "这些来源已从列表删掉，不再读取它们的通知。点右侧「恢复」即可加回。",
                    12f, UiKit.INK3);
            rmHint.setLineSpacing(dp(3), 1.1f);
            rmHint.setPadding(dp(6), 0, dp(6), dp(8));
            box.addView(rmHint);
            LinearLayout rmCard = UiKit.card(this, P);
            boolean firstRm = true;
            for (final String pkg : removedList) {
                if (!firstRm) rmCard.addView(UiKit.divider(this, P));
                firstRm = false;
                final String rmLabel = AppLabels.displayName(this, pkg);
                // 0.11.0 修复：监听必须挂在按钮自身上。
                // UiKit.chipButton() 内部 setClickable(true)，会自己消费点击事件、
                // 不冒泡到外层 row——只给 row 设监听时，用户点「恢复」按钮完全没反应
                // （这是 0.9.9 引入的真实缺陷，回归时才被发现）。整行也保留监听，
                // 让「点文字」和「点按钮」都能恢复，两种习惯都照顾到。
                TextView restoreBtn = UiKit.chipButton(this, P, "恢复", "ghost");
                View.OnClickListener doRestore = v -> {
                    NotiSources.restore(this, pkg);
                    rebuildUi();
                    Toast.makeText(this, "已恢复 " + rmLabel, Toast.LENGTH_SHORT).show();
                };
                restoreBtn.setOnClickListener(doRestore);
                LinearLayout row = UiKit.row(this, P, 0, rmLabel, pkg, restoreBtn);
                row.setOnClickListener(doRestore);
                // 与列表里一样补图标，避免同一批数据两种排版
                ImageView riv = new ImageView(this);
                AppIcons.bind(riv, this, pkg);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(dp(38), dp(38));
                rlp.setMargins(0, 0, dp(13), 0);
                riv.setLayoutParams(rlp);
                row.addView(riv, 0);
                rmCard.addView(row);
            }
            box.addView(rmCard, UiKit.cardLp(this, 0f));
        }

        // v4.5：自定义来源改用弹窗承载（设置监听在顶部工具行处完成）。

        // v4.0 收口：把「需要重启」的两处说法合成一条提示（见上方注释）。
        TextView scopeNote = UiKit.text(this,
                "需在 LSPosed 作用域勾选「Android 系统」；来源增删约 30 秒生效，不用重启",
                12.5f, P.heroSubInk);
        scopeNote.setBackground(UiKit.bg(P.accentTint, this, 12));
        scopeNote.setPadding(dp(13), dp(11), dp(13), dp(11));
        scopeNote.setLineSpacing(dp(2), 1.1f);
        box.addView(scopeNote, UiKit.cardLp(this, 10));

        // 4.1：写入与适配已移到速览（原在「应用」页，与中枢页重复）
        return sv;
    }

    /**
     * v4.6：从列表里直接移除某个手动添加的来源（二次确认）。
     */
    /**
     * 统一的「删除来源」入口（0.9.9）。
     *
     * <p>以前删除有三条互不相同的路：
     * <ul>
     *   <li>自定义来源：点行 / 点红叉 → confirmRemoveExtra（只删旧键）</li>
     *   <li>内置来源：长按行 → 弹窗（删到「已移除」列表）</li>
     *   <li>恢复全部内置来源：顶部工具行</li>
     * </ul>
     * 三条路的数据落点、可恢复性、二次确认文案都不一样，用户很难预期，
     * 代码里也要维护三套。现在统一成：每行开关后面一个「删除」按钮，
     * 内置和自定义走同一个确认弹窗，内部再按类型分派到正确的存储。
     *
     * <p>可恢复性刻意保持一致：两者都能在「已移除」里点一下恢复。
     */
    private void confirmRemoveSource(final String pkg, final boolean isExtra) {
        final String label = AppLabels.displayName(this, pkg);
        UiKit.dialog(this, P, R.drawable.ic_ban, "删除「" + label + "」？",
                "删除后不再读取它的通知，短信通道不受影响。\n"
                        + "可以在下方「已移除」里点一下恢复。",
                null,
                UiKit.primary("删除", () -> {
                    if (isExtra) {
                        // 自定义来源：从「手动添加」列表里摘掉
                        java.util.List<String> keep = new java.util.ArrayList<>();
                        for (String p : ProcessSync.getExtraNotiPkgs(this).split("[\\n,，\\s]+")) {
                            String t = p.trim();
                            if (!t.isEmpty() && !t.equals(pkg)) keep.add(t);
                        }
                        StringBuilder sb = new StringBuilder();
                        for (String p : keep) {
                            if (sb.length() > 0) sb.append(',');
                            sb.append(p);
                        }
                        ProcessSync.setExtraNotiPkgs(this, sb.toString());
                        // 新键也一并清，否则 NotiSources 那边还留着
                        try {
                            java.util.List<String> keep2 = new java.util.ArrayList<>();
                            for (String p : NotiSources.getExtraLocal(this).split("[\\n,，\\s]+")) {
                                String t = p.trim();
                                if (!t.isEmpty() && !t.equals(pkg)) keep2.add(t);
                            }
                            StringBuilder sb2 = new StringBuilder();
                            for (String p : keep2) {
                                if (sb2.length() > 0) sb2.append(',');
                                sb2.append(p);
                            }
                            NotiSources.setExtraLocal(this, sb2.toString());
                        } catch (Throwable ignored) { }
                    } else {
                        // 内置来源：进「已移除」，可恢复
                        NotiSources.remove(this, pkg);
                    }
                    rebuildUi();
                    Toast.makeText(this, "已删除 " + label, Toast.LENGTH_SHORT).show();
                }),
                UiKit.ghost("取消", null)).show();
    }

    /**
     * v4.7：自定义通知来源——**纯添加界面**。
     *
     * 用户要求：既然是点「添加」进来的，弹窗里就不该能删除、也不该显示
     * 已添加的包名。所有移除操作都放回外面的列表页（红叉）。
     *
     * 流程：填包名（手输或从已安装选择）→ 点「添加」→ 关闭弹窗并刷新列表。
     * 添加是「追加」语义，不会覆盖已有的手动来源。
     */
    private void showCustomSourceDialog() {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);

        TextView hint = UiKit.text(this,
                "填入要监听的 App 包名，或点下方「已安装应用」直接挑。\n"
                        + "添加后约 30 秒生效，不用重启。",
                12.5f, UiKit.INK3);
        hint.setLineSpacing(dp(3), 1.1f);
        wrap.addView(hint);

        final EditText edit = new EditText(this);
        edit.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        edit.setTextColor(UiKit.INK2);
        edit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        edit.setBackground(UiKit.bg(P.cardSoft, this, 12, P.line, 1f));
        edit.setPadding(dp(12), dp(10), dp(12), dp(10));
        edit.setHint("每行一个 App 包名，例：\ncom.shanshui.flash");
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(88));
        elp.setMargins(0, dp(10), 0, 0);
        wrap.addView(edit, elp);

        TextView pick = smallButton("从已安装选择", "ghostLine");
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(42));
        plp.setMargins(0, dp(10), 0, 0);
        pick.setLayoutParams(plp);
        pick.setOnClickListener(v -> showInstalledAppPicker(edit));
        wrap.addView(pick);

        final android.app.Dialog[] dlg = new android.app.Dialog[1];
        dlg[0] = UiKit.dialog(this, P, R.drawable.ic_plus, "添加自定义来源",
                null, wrap, 0,
                UiKit.primary("添加", () -> {
                    PkgInput.Result r = PkgInput.parse(
                            edit.getText().toString(), this, true);
                    if (r.valid.isEmpty()) {
                        String problem = PkgInput.describe(r);
                        Toast.makeText(this,
                                problem != null ? problem : "请先填写至少一个包名",
                                Toast.LENGTH_LONG).show();
                        return;
                    }
                    // 追加到现有列表（去重），不覆盖
                    java.util.LinkedHashSet<String> merged = new java.util.LinkedHashSet<>();
                    for (String p : ProcessSync.getExtraNotiPkgs(this).split("[\\n,，\\s]+")) {
                        String t = p.trim();
                        if (!t.isEmpty()) merged.add(t);
                    }
                    int before = merged.size();
                    merged.addAll(r.valid);
                    StringBuilder sb = new StringBuilder();
                    for (String p : merged) {
                        if (sb.length() > 0) sb.append(',');
                        sb.append(p);
                    }
                    ProcessSync.setExtraNotiPkgs(this, sb.toString());
                    int added = merged.size() - before;
                    Toast.makeText(this,
                            added > 0
                                    ? "已添加 " + added + " 个来源 ✓\n约 30 秒生效，不用重启"
                                    : "这些来源已在列表中，无需重复添加",
                            Toast.LENGTH_SHORT).show();
                    if (dlg[0] != null) dlg[0].dismiss();
                    rebuildUi();
                }),
                UiKit.ghost("取消", null));
        dlg[0].show();
    }

    /**
     * v4.3：从已安装应用里选择通知来源。
     *
     * 原先只能手打包名，用户得自己去别处查包名再回来粘贴——门槛很高，还容易拼错。
     * 现在直接列出手机上已安装的、有桌面入口的应用（名称 + 包名），
     * 点选后自动把包名填进编辑框，用户点保存即可。
     *
     * 说明：
     * - 用 queryIntentActivities(LAUNCHER) 取「用户能看到的 App」，避免列出几百个系统组件
     * - 已在内置白名单里的 App 不再重复列出
     * - 列表按名称排序，支持搜索（App 多的时候靠滚动很难找）
     */
    private void showInstalledAppPicker(final EditText targetEdit) {
        final java.util.List<String[]> apps = new java.util.ArrayList<>();
        try {
            android.content.Intent main = new android.content.Intent(Intent.ACTION_MAIN);
            main.addCategory(Intent.CATEGORY_LAUNCHER);
            java.util.List<android.content.pm.ResolveInfo> ris =
                    getPackageManager().queryIntentActivities(main, 0);
            java.util.Set<String> seen = new java.util.HashSet<>();
            java.util.Set<String> builtin = new java.util.HashSet<>(
                    java.util.Arrays.asList(NotiHook.BUILTIN_PKGS));
            for (android.content.pm.ResolveInfo ri : ris) {
                String pkg = ri.activityInfo.packageName;
                if (pkg == null || pkg.equals(getPackageName())) continue;
                if (builtin.contains(pkg) || !seen.add(pkg)) continue;
                CharSequence label = ri.loadLabel(getPackageManager());
                String name = label == null ? pkg : label.toString().trim();
                if (name.isEmpty()) name = pkg;
                apps.add(new String[]{name, pkg});
            }
        } catch (Throwable t) {
            Toast.makeText(this, "读取已安装应用失败：" + t, Toast.LENGTH_LONG).show();
            return;
        }
        if (apps.isEmpty()) {
            Toast.makeText(this, "没有找到可添加的应用", Toast.LENGTH_SHORT).show();
            return;
        }
        // 按名称排序，方便找
        java.util.Collections.sort(apps, (a, b) -> a[0].compareToIgnoreCase(b[0]));

        // 搜索框 + 可滚动的应用列表
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);

        final EditText search = new EditText(this);
        search.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        search.setHint("搜索应用名或包名");
        search.setSingleLine(true);
        search.setBackground(UiKit.bg(P.cardSoft, this, 12, P.line, 1f));
        search.setPadding(dp(12), dp(9), dp(12), dp(9));
        wrap.addView(search);

        final LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        sv.addView(list);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(360));
        slp.setMargins(0, dp(8), 0, 0);
        wrap.addView(sv, slp);

        final android.app.Dialog[] dlg = new android.app.Dialog[1];

        final Runnable[] render = new Runnable[1];
        render[0] = () -> {
            list.removeAllViews();
            String q = search.getText().toString().trim().toLowerCase();
            int shown = 0;
            for (String[] app : apps) {
                if (!q.isEmpty()
                        && !app[0].toLowerCase().contains(q)
                        && !app[1].toLowerCase().contains(q)) continue;
                if (shown > 0) list.addView(UiKit.divider(this, P));
                LinearLayout row = UiKit.row(this, P, 0, app[0], app[1],
                        UiKit.icon(this, R.drawable.ic_plus, 17, P.accentInk));
                final String pkg = app[1];

                // v4.8：左侧补上应用图标，比纯文字列表好认得多
                try {
                    ImageView iv = new ImageView(this);
                    iv.setImageDrawable(getPackageManager().getApplicationIcon(pkg));
                    LinearLayout.LayoutParams ivLp =
                            new LinearLayout.LayoutParams(dp(34), dp(34));
                    ivLp.setMargins(0, 0, dp(12), 0);
                    iv.setLayoutParams(ivLp);
                    row.addView(iv, 0);
                } catch (Throwable ignored) {
                    // 取不到图标就保持纯文字，不影响选择
                }

                row.setOnClickListener(v -> {
                    // 追加到编辑框（保留用户已填的其它包名）
                    String cur = targetEdit.getText().toString().trim();
                    if (!cur.isEmpty() && !cur.endsWith("\n")) cur = cur + "\n";
                    targetEdit.setText(cur + pkg);
                    targetEdit.setSelection(targetEdit.getText().length());
                    if (dlg[0] != null) dlg[0].dismiss();
                    Toast.makeText(this, "已填入 " + pkg + "，点「添加」生效",
                            Toast.LENGTH_SHORT).show();
                });
                list.addView(row);
                shown++;
            }
            if (shown == 0) {
                TextView empty = UiKit.text(this, "没有匹配的应用", 13f, UiKit.INK3);
                empty.setPadding(dp(8), dp(14), dp(8), dp(14));
                list.addView(empty);
            }
        };
        render[0].run();

        search.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(android.text.Editable s) { render[0].run(); }
        });

        dlg[0] = UiKit.dialog(this, P, R.drawable.ic_grid, "选择应用",
                "选中后会填入包名，点「添加」生效", wrap,
                UiKit.ghost("取消", null));
        dlg[0].show();
    }

    // ================================================================
    //  规则
    // ================================================================

    private View buildRulesTab() {
        ScrollView sv = scrollPage();
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        sv.addView(box);

        // ---------- 0.16.0：规则域三件套统一收到规则页 ----------
        // 规则库 / AI 补漏识别 / AI 本机学习 三者本来就是规则域的入口，
        // 原先散在「设置 → 工具」里，和「写入目标」「链路测试」混在一张卡上，
        // 用户要从规则页跳去设置才能更新规则，路径是反的。
        // 这里在规则页顶部建一张「规则来源」卡：官方规则（检查更新）+
        // 两个 AI 辅助入口，用户认不出短信时就在原地处理。
        //
        // 0.17.0：设置页那三行已删除，这里成为唯一入口。
        // 当初两处都留是怕「入口消失」让用户困惑；实测下来同一功能出现在
        // 两个页面只会让人不知道该点哪个，用户明确要求收掉设置页那份。
        box.addView(UiKit.groupLabel(this, P, "规则来源"));
        LinearLayout srcCard = UiKit.card(this, P);

        TextView ruleBadge = UiKit.badgeAccent(this, P, "已是最新");
        ruleBadgeViews.add(ruleBadge);
        LinearLayout ruleRow = UiKit.row(this, P, R.drawable.ic_rules,
                "规则库 v" + PickupExtractor.getActiveRulesVersion(),
                "点击检查 · 长按强制覆盖", ruleBadge);
        ruleRow.setOnClickListener(v -> checkRulesManually());
        ruleRow.setOnLongClickListener(v -> {
            checkRulesManually(true);
            return true;
        });
        srcCard.addView(ruleRow);
        srcCard.addView(UiKit.divider(this, P));

        srcCard.addView(toolRow(R.drawable.ic_notebook, "AI 补漏识别",
                aiRuleAssistantSub(), v -> showAiSettingsDialog()));
        srcCard.addView(UiKit.divider(this, P));

        srcCard.addView(toolRow(R.drawable.ic_notebook, "AI 本机学习",
                aiLearningSub(), v -> showAiLearningDialog()));
        srcCard.addView(UiKit.divider(this, P));
        // 0.17.0：漏抓记录从「设置 → 关于」搬到这里。
        // 理由：漏抓样本的唯一用途就是「生成规则草稿」或「上报补模板」，
        // 它属于规则域，放在「关于」里用户根本想不到去那里找。
        srcCard.addView(buildMissedRow());
        box.addView(srcCard, UiKit.cardLp(this, 0f));

        // 0.6.3：说明只讲「什么情况下需要动手」，并直接给出两条路径；
        // 旧版「不需要在这里添加任何东西」与下方入口自相矛盾，已删除。
        // 0.16.0：入口已经搬到本页顶部，文案里的「设置 → 工具 → 规则库」同步改掉。
        TextView advNote = UiKit.text(this,
                "官方规则已覆盖菜鸟、京东、顺丰、丰巢、驿收发等主流驿站，通常不用改。\n\n"
                        + "收到取件短信却没认出来：先点上面的「规则库」更新一次；仍然认不出，"
                        + "再为那个驿站写一条规则，或用「AI 补漏识别」分析一条漏抓短信、生成草稿。",
                12.5f, UiKit.INK3);
        advNote.setLineSpacing(dp(3), 1.15f);
        advNote.setBackground(UiKit.bg(P.cardSoft, this, 14));
        advNote.setPadding(dp(15), dp(13), dp(15), dp(13));
        box.addView(advNote, UiKit.cardLp(this, 12));


        // v4.6：整张卡片可点击进入子页面；「新建规则」不再暴露在外（用户要求：
        // 新建/测试/停用/删除/编辑 全部收进「用户自定义引擎」页面内操作）
        box.addView(UiKit.groupLabel(this, P, "自定义规则"));
        LinearLayout urCard = UiKit.card(this, P);
        urSubView = UiKit.text(this, userRuleSummary(), 12.5f, UiKit.INK3);
        urBadgeView = UiKit.badgeMute(this, P, "未启用");
        LinearLayout urRow = UiKit.row(this, P, R.drawable.ic_rules,
                "自建规则", null, urBadgeView);
        urRow.setOnClickListener(v -> openUserRules());
        urCard.addView(urRow);
        urCard.addView(urSubView);
        // v4.6：子标题也绑定点击，避免「点了文字没反应」（用户反馈点不开）
        urSubView.setOnClickListener(v -> openUserRules());
        urCard.addView(UiKit.spacer(this, 10));
        urCard.setOnClickListener(v -> openUserRules());
        box.addView(urCard, UiKit.cardLp(this, 0f));

        box.addView(UiKit.groupLabel(this, P, "黑名单"));
        LinearLayout blCard = UiKit.card(this, P);
        TextView blHint = UiKit.text(this,
                "短信正文含这些词就整条跳过识别（验证码、银行、账单这类常混进假取件码）",
                11.5f, UiKit.INK3);
        blHint.setLineSpacing(dp(2), 1.05f);
        blHint.setPadding(dp(2), dp(4), dp(2), dp(6));
        blCard.addView(blHint);
        blPreview = UiKit.text(this, "", 12.5f, UiKit.INK3);
        blPreview.setLineSpacing(dp(1), 1.0f);
        LinearLayout blHead = UiKit.row(this, P, R.drawable.ic_ban, "黑名单关键词", null,
                UiKit.text(this, "修改", 13.5f, P.accentInk));
        blHead.setOnClickListener(v -> enterBlacklistEdit());
        blCard.addView(blHead);
        blCard.addView(blPreview);
        blCard.addView(UiKit.spacer(this, 12));

        blEdit = new EditText(this);
        blEdit.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        blEdit.setTextColor(UiKit.INK2);
        blEdit.setBackground(UiKit.bg(P.cardSoft, this, 12, P.line, 1f));
        blEdit.setPadding(dp(12), dp(10), dp(12), dp(10));
        blEdit.setHint("逗号分隔，如：12306,验证码,银行");
        blEdit.setVisibility(View.GONE);
        blCard.addView(blEdit, UiKit.cardLp(this, 6));

        blBtnRow = new LinearLayout(this);
        blBtnRow.setOrientation(LinearLayout.HORIZONTAL);
        blBtnRow.setVisibility(View.GONE);
        TextView blSave = smallButton("保存", "primary");
        TextView blReset = smallButton("恢复默认", "mute");
        TextView blCancel = smallButton("取消", "mute");
        blBtnRow.addView(blSave, weighted(1f, 0));
        blBtnRow.addView(blReset, weighted(1f, 8));
        blBtnRow.addView(blCancel, weighted(1f, 8));
        blCard.addView(blBtnRow, UiKit.cardLp(this, 8));

        blSave.setOnClickListener(v -> saveBlacklist());
        blReset.setOnClickListener(v -> {
            blEdit.setText(BLACKLIST_DEFAULT);
            blEdit.setSelection(blEdit.getText().length());
            Toast.makeText(this, "已填入默认关键词，点「保存」生效", Toast.LENGTH_SHORT).show();
        });
        blCancel.setOnClickListener(v -> exitBlacklistEdit());
        refreshBlacklistPreview();
        box.addView(blCard, UiKit.cardLp(this, 0f));

        // 4.1：「工具」组已拆分——链路测试→速览；盲区档案/诊断向导/诊断报告→中枢→排查
        return sv;
    }

    private LinearLayout toolRow(int iconRes, String title, String sub, View.OnClickListener cb) {
        LinearLayout r = UiKit.row(this, P, iconRes, title, sub, UiKit.chevron(this, P));
        r.setOnClickListener(cb);
        return r;
    }

    /**
     * 0.8.6：取 UiKit.row 里那一行副标题 TextView，便于请求作用域后就地改文案。
     * 不要用 setTag 存 String 再强转 TextView——0.8.6 首发崩溃（ClassCastException）就是这么来的。
     */
    private static TextView subTextViewOf(LinearLayout row) {
        if (row == null) return null;
        for (int i = 0; i < row.getChildCount(); i++) {
            View ch = row.getChildAt(i);
            if (!(ch instanceof LinearLayout)) continue;
            LinearLayout col = (LinearLayout) ch;
            if (col.getChildCount() < 2) continue;
            View second = col.getChildAt(1);
            if (second instanceof TextView) return (TextView) second;
        }
        return null;
    }

    private void refreshBlacklistPreview() {
        String list = getSharedPreferences(PREFS, MODE_PRIVATE).getString("blacklist", BLACKLIST_DEFAULT);
        blPreview.setText("当前：" + list.replace(",", "，"));
    }

    private void enterBlacklistEdit() {
        String list = getSharedPreferences(PREFS, MODE_PRIVATE).getString("blacklist", BLACKLIST_DEFAULT);
        blEdit.setText(list);
        blEdit.setSelection(blEdit.getText().length());
        blEdit.setVisibility(View.VISIBLE);
        blBtnRow.setVisibility(View.VISIBLE);
        blPreview.setVisibility(View.GONE);
    }

    private void exitBlacklistEdit() {
        blEdit.setVisibility(View.GONE);
        blBtnRow.setVisibility(View.GONE);
        blPreview.setVisibility(View.VISIBLE);
        refreshBlacklistPreview();
    }

    private void saveBlacklist() {
        String newList = blEdit.getText().toString().trim();
        if (newList.isEmpty()) {
            Toast.makeText(this, "黑名单已清空（所有短信不再被关键词过滤）", Toast.LENGTH_SHORT).show();
        }
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString("blacklist", newList).apply();
        ProcessSync.push(this);
        if (!newList.isEmpty()) Toast.makeText(this, "黑名单已保存", Toast.LENGTH_SHORT).show();
        exitBlacklistEdit();
    }

    // ================================================================
    //  中枢
    // ================================================================

    private View buildSettingsTab() {
        ScrollView sv = scrollPage();
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        sv.addView(box);

        // 0.4.0：首页只放包裹记录，其余功能入口统一收到「设置 → 工具」。
        box.addView(UiKit.groupLabel(this, P, "工具"));
        LinearLayout toolCard = UiKit.card(this, P);
        // 0.14.0：从一次性弹窗改成独立清单页——可以反复打开、逐项对照 ✅/✗。
        toolCard.addView(toolRow(R.drawable.ic_rocket, "配置清单",
                "每项权限标 ✓/✗，点进去直接配置", v -> openSetupChecklist()));
        toolCard.addView(UiKit.divider(this, P));
        // 0.17.0：规则库 / AI 补漏识别 / AI 本机学习三行从这里移除 ——
        // 规则页顶部「规则来源」卡已经是它们唯一的家（0.16.0 建的那张）。
        // 此前两处都留，是为了「不制造入口消失的困惑」；实测下来同一功能
        // 出现在两个页面只会让人不知道该点哪个，用户明确要求删掉设置页这份。
        // 0.17.0：「写入目标」搬到首页底部（折叠区），这里不再重复。
        // backendToolSubView 仍由首页那份持有，afterTargetChanged() 照常刷新。
        toolCard.addView(toolRow(R.drawable.ic_flask, "链路测试",
                "验证短信 → 识别 → 写入", v -> precheckThenOpenChainTest()));
        toolCard.addView(UiKit.divider(this, P));
        // 0.17.0：AI 补漏识别 / AI 本机学习已移到规则页，见上方说明。
        toolCard.addView(toolRow(R.drawable.ic_shield, "体检与诊断",
                "校验清单与排查向导", v -> runTroubleshoot()));
        box.addView(toolCard, UiKit.cardLp(this, 0f));

        // ---------- 0.16.0：Hook 目标单独成组，从「工具」里摘出来 ----------
        //
        // 为什么不直接删：这是唯一能看出「某条链路到底跑没跑过」的地方
        // （HookStatus 读 hook_hits.json，显示「3 分钟前 · 累计 12 次」）。
        // 删掉之后出问题就只剩 logcat 可查，对普通用户等于没有取证手段。
        //
        // 为什么从「工具」里摘出来：它和「写入目标」「链路测试」不是一类东西 ——
        // 那几个是日常操作，这个是排查工具，平时不该占视线。放到设置页末尾
        // 单独一组，副标题直接给汇总（「6 项 · 5 项已触发」），一眼能看出有没有异常。
        //
        // 「补全作用域」已删除：SetupChecklistActivity 里的「LSPosed 作用域」那项
        // 点进去就是同一个动作（confirmRequestScope），两个入口做同一件事只会
        // 让用户不知道该点哪个。作用域相关的动作统一走「配置清单」。
        box.addView(UiKit.groupLabel(this, P, "排查"));
        LinearLayout diagCard = UiKit.card(this, P);
        diagCard.addView(toolRow(R.drawable.ic_shield, "Hook 目标",
                hookTargetsSub(), v -> showHookTargetsDialog()));
        box.addView(diagCard, UiKit.cardLp(this, 0f));

        // v4.3：「写入行为」分组按环境条件渲染：只有当冻结免疫直写真的可见时，才建这个卡片。
        sdwRow = new LinearLayout(this);
        sdwRow.setOrientation(LinearLayout.VERTICAL);
        boolean sdwOn = getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(KEY_SYS_DIRECT, false);
        sdwSw = new UiKit.Switch(this, P, sdwOn);
        sdwSw.setOnToggle(this::onSdwToggle);
        LinearLayout sdwItem = UiKit.row(this, P, R.drawable.ic_shield, "冻结免疫直写",
                "划掉后台仍可写入（需给系统进程授权 root）", sdwSw);
        sdwRow.addView(sdwItem);
        updateSdwDisplay();
        // updateSdwDisplay() 内部会按环境把 sdwRow 设为 GONE/VISIBLE，这里先挂上再判断
        LinearLayout sdwCard = UiKit.card(this, P);
        sdwCard.addView(sdwRow);
        box.addView(sdwCard, UiKit.cardLp(this, 0f));
        sdwCard.setVisibility(sdwRow.getVisibility());

        // v4.5：「外观与更新」→「偏好」。
        //
        // v4.0 收口：这一版把入口做了合并，理由是「中枢里同一个去处出现多次」
        // 会让人以为有好几件事要做。合并后：
        //   · 外观 + 主题       → 一个「外观」入口（弹窗里分两段）
        //   · 自动检查 + 手动查 → 一个「版本中心」（右侧开关 + 点行立即查）
        //   · QQ群 / GitHub / 诊断报告 / 盲区档案 / sqlite3 自检
        //                       → 一个「反馈与支持」入口（弹窗里列全部渠道）
        //   · 项目仓库 + GitHub 反馈 + 版本轨迹 → 一个「源码仓库」
        // 中枢页行数从 21 降到 13，功能一项没少。
        // v4.8.0（界面精简）：打赏 / 反馈两张卡从页首移入「关于」组——
        // 中枢页打开即见「偏好」，低频入口不再占首屏。
        box.addView(UiKit.groupLabel(this, P, "偏好"));
        LinearLayout perCard = UiKit.card(this, P);

        // 4.0：视图模式切换（简洁 / 进阶），放在偏好第一位。
        // v4.2.1：右侧原来是一个「进阶」文字 + 箭头，看不出这两个是能互相切的状态。
        // 改成两段式开关（和「写入格式」那条同一套样式）：两个选项都在，
        // 当前那个填色，另一个点一下就切过去 —— 不再需要先点进弹窗才发现能换。
        LinearLayout modeRow = UiKit.row(this, P, R.drawable.ic_grid, "视图模式",
                "首页一页 · 进阶分四区", buildModeSegments());
        modeRow.setOnClickListener(v -> showModeSwitchDialog());
        perCard.addView(modeRow);
        perCard.addView(UiKit.divider(this, P));

        // 4.0：玻璃组件外观中枢（改为二级页入口；右侧不再重复报「字号 · 条数」）
        // v4.0.3 第二轮：内部记录关着时不出现——组件读的就是那份记录，
        // 记录关了它没有内容，Provider 也已经被停用，点进去只会一脸问号。
        if (LocalRecord.isOn(this)) {
            perCard.addView(toolRow(R.drawable.ic_home, "小组件",
                    "显示什么、显示几条 · 样式在「外观」里",
                    v -> startActivity(new Intent(this, WidgetSettingsActivity.class))));
        }

        // 4.0：外观（主题 + 配色合并成一个入口）
        perCard.addView(UiKit.divider(this, P));
        appearanceRow = UiKit.row(this, P, R.drawable.ic_palette, "外观",
                appearanceLabel(), UiKit.chevron(this, P));
        appearanceRow.setOnClickListener(v -> showAppearanceDialog());
        perCard.addView(appearanceRow);

        // v4.2.1：到件提醒开关（用户要求，默认开，可手动关）。
        // 副标题按开关状态实时切一行，跟其他开关行等高，不让两三行说明把中枢页撑臃肿。
        perCard.addView(UiKit.divider(this, P));
        pickupNotifySw = new UiKit.Switch(this, P, Notifier.isEnabled(this));
        pickupNotifySw.setOnToggle(on -> {
            getSharedPreferences("dedup", MODE_PRIVATE).edit()
                    .putBoolean(Notifier.KEY_PICKUP_NOTIFY, on).apply();
            refreshPickupNotifyRow();
            Toast.makeText(this, on ? "已开启通知" : "已关闭通知",
                    Toast.LENGTH_SHORT).show();
        });
        pickupNotifyRow = UiKit.row(this, P, R.drawable.ic_bell, "通知",
                pickupNotifySub(), pickupNotifySw);
        perCard.addView(pickupNotifyRow);

        // 0.17.0：「包裹状态」搬到首页底部（折叠区），这里不再重复。

        // 4.0：版本中心（自动开关与手动检查合并为一行）
        perCard.addView(UiKit.divider(this, P));
        netSw = new UiKit.Switch(this, P, NetPolicy.autoNetAllowed(this));
        netSw.setOnToggle(on -> {
            NetPolicy.setAutoNetAllowed(this, on);
            Toast.makeText(this, on
                    ? "已开启自动联网（3 天一次静默检查软件与规则更新）"
                    : "已进入纯离线模式 ✓\n自动联网已停止；核心功能不受影响，仍可手动更新",
                    Toast.LENGTH_LONG).show();
            refreshUpdateRow();
        });
        updateRow = UiKit.row(this, P, R.drawable.ic_refresh, "更新",
                updateLabel(), netSw);
        updateRow.setOnClickListener(v -> checkUpdateNow());
        perCard.addView(updateRow);

        box.addView(perCard, UiKit.cardLp(this, 0f));

        // ==================== 关于 ====================
        // v4.0.2 第三轮：「排查问题向导」并入速览状态卡
        // （点状态卡 → 校验清单 → 「进入诊断向导」），
        // 「反馈与支持」移到「关于」分组里。
        //
        // 用户原话：「把中枢里的『反馈与支持』内容放到『关于』里面去。
        // 这样中枢里面就可以少一个细分类，界面清爽一点。」
        //
        // 中枢页于是只剩「偏好」+「关于」两组，入口不再分散在多处。
        box.addView(UiKit.groupLabel(this, P, "关于"));
        LinearLayout aboutCard = UiKit.card(this, P);
        aboutCard.addView(toolRow(R.drawable.ic_info, "关于 HyperPickup",
                appVersionLabel() + " · 软件简介", v -> showAboutDialog()));
        aboutCard.addView(UiKit.divider(this, P));
        aboutCard.addView(toolRow(R.drawable.ic_github, "源码仓库",
                "GitHub · 仓库、版本轨迹与 Issue", v -> openUrl(REPO_URL)));
        // v4.0.3 第二轮：原来这里是一个「反馈与支持」入口，点开再套一层弹窗，
        // 弹窗里还有「复制 JSON 诊断报告」和「GitHub Issues」。用户的要求是：
        // 那两项都去掉，剩下的三项直接平铺——中枢页里不必再套一层。
        aboutCard.addView(UiKit.divider(this, P));
        // 0.17.0：「漏抓记录」搬到规则页（它本来就是规则域的东西）。
        // 0.9.0：作者主页与酷安主页合并成一行，点开再选去哪个。
        aboutCard.addView(toolRow(R.drawable.ic_globe, "作者主页",
                "GitHub github.com/oi · 酷安 u/1083447", v -> showAuthorLinks()));
        aboutCard.addView(UiKit.divider(this, P));
        // v4.8.0：反馈 / 打赏从页首移入「关于」组（界面精简）。
        aboutCard.addView(toolRow(R.drawable.ic_github, "反馈",
                "GitHub Issues 或 QQ 群 " + QQ_GROUP, v -> showFeedbackChannels()));
        aboutCard.addView(UiKit.divider(this, P));
        aboutCard.addView(toolRow(R.drawable.ic_heart, "打赏",
                "纯自愿，不影响任何功能",
                v -> startActivity(new Intent(this, DonateActivity.class))));
        aboutCard.addView(UiKit.divider(this, P));
        // v4.0.2 第八轮：卸载残留清理。
        //
        // sqlite3 与依赖库现在装在应用私有目录，卸载时系统会一起删掉；
        // 但旧版本把它们放在 /data/local/tmp（应用数据之外），
        // 升级上来的用户那里还留着约 1.5MB。这里手动清一次。
        // v4.0.3：原来这条只叫「清理旧版本残留」，现在把「卸载前清理」也收进来，
        // 但不新增分组/按钮——中枢页仍然只有两组，这条也只是一行。
        aboutCard.addView(toolRow(R.drawable.ic_refresh, "清理",
                "旧版本残留 · 卸载后会在手机上留下什么",
                v -> showCleanupDialog()));
        box.addView(aboutCard, UiKit.cardLp(this, 0f));

        return sv;
    }

    /**
     * 更新说明 / 版本轨迹（v4.2.1）。
     *
     * @param auto true = 版本变化后自动弹的那次（标题「本次更新」）；
     *             false = 点速览版本号打开（标题「版本轨迹」，含历史版本概览）。
     *             两种都：点任意处关闭，点「反馈」那一行打开 GitHub Issues。
     */
    private void showWhatsNew(boolean auto) {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);

        // 反馈入口放在第一眼就能看见的位置 —— 不再埋在历史版本下面。
        LinearLayout qq = UiKit.row(this, P, R.drawable.ic_github, "反馈",
                "GitHub Issues · 附上诊断信息最快定位", copyPill());
        qq.setOnClickListener(v2 -> openFeedbackIssues());
        wrap.addView(qq);

        wrap.addView(UiKit.divider(this, P));

        // 只放当前版本要点、一屏显示完、不滚动。
        // 标题一行、说明紧接着下一行，全部左对齐 —— 不做左右两列（对不齐、显得乱）。
        for (String[] h : ReleaseNotes.HIGHLIGHTS) {
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);

            TextView key = UiKit.text(this, h[0], 15f, P.accentInk);
            key.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            item.addView(key);

            TextView detail = UiKit.text(this, h[1], 12.5f, UiKit.INK2);
            detail.setLineSpacing(dp(3), 1f);
            detail.setPadding(0, dp(4), 0, 0);
            item.addView(detail);

            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            ilp.setMargins(0, dp(10), 0, 0);
            wrap.addView(item, ilp);

            if (h != ReleaseNotes.HIGHLIGHTS[ReleaseNotes.HIGHLIGHTS.length - 1]) {
                View sep = new View(this);
                sep.setBackgroundColor(P.line);
                LinearLayout.LayoutParams splp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, 1);
                splp.setMargins(0, dp(9), 0, 0);
                wrap.addView(sep, splp);
            }
        }

        final android.app.Dialog[] holder = new android.app.Dialog[1];
        holder[0] = UiKit.dialog(this, P, R.drawable.ic_sparkle,
                auto ? "本次更新" : "版本轨迹",
                ReleaseNotes.CURRENT_VERSION + " · 点首屏版本号可随时回看",
                wrap, 0);
        final android.app.Dialog dlg = holder[0];

        if (dlg != null) {
            android.view.Window w = dlg.getWindow();
            if (w != null) {
                w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT);
                w.setGravity(Gravity.CENTER);
                // contentView 默认贴在 decor 顶部；把整张卡片放到真正的屏幕中央
                android.view.View decor = w.getDecorView();
                android.view.View content = decor.findViewById(android.R.id.content);
                if (content instanceof ViewGroup) {
                    ViewGroup cg = (ViewGroup) content;
                    if (cg.getChildCount() > 0) {
                        android.view.View child = cg.getChildAt(0);
                        ViewGroup.LayoutParams clp = child.getLayoutParams();
                        // UiKit.dialog 的外层容器高度是 MATCH_PARENT，
                        // 改 layoutParams.gravity 没用 —— 要改容器自身的 gravity。
                        if (child instanceof LinearLayout) {
                            ((LinearLayout) child).setGravity(Gravity.CENTER_VERTICAL);
                        }
                        if (clp instanceof android.widget.FrameLayout.LayoutParams) {
                            ((android.widget.FrameLayout.LayoutParams) clp).gravity = Gravity.CENTER;
                            child.setLayoutParams(clp);
                        }
                    }
                }
            }

            // 从速览版本号那里展开；关闭时收回到版本号。
            // 注意：必须缩放【整张白色卡片】，不能只缩放内容 ——
            // 只缩内容的话卡片不动，看着就不像从版本号长出来。
            final android.view.View[] card = { null };
            if (w != null) {
                android.view.View content = w.getDecorView().findViewById(android.R.id.content);
                if (content instanceof ViewGroup) {
                    ViewGroup outer = (ViewGroup) content;
                    if (outer.getChildCount() > 0 && outer.getChildAt(0) instanceof ViewGroup) {
                        ViewGroup shell = (ViewGroup) outer.getChildAt(0);
                        if (shell.getChildCount() > 0) card[0] = shell.getChildAt(0);
                    }
                }
            }

            Runnable playOpen = () -> {
                if (!dlg.isShowing() || card[0] == null) return;
                int[] a = new int[2], b = new int[2];
                if (headerSub != null) headerSub.getLocationOnScreen(a);
                card[0].getLocationOnScreen(b);
                // headerSub 本身是 MATCH_PARENT 宽，它的中心就是屏幕中心 ——
                // 用它会「只往上缩」。版本号文字在左边缘，取文字中心。
                float verX = a[0] + dp(36);
                float verY = a[1] + (headerSub == null ? 0 : headerSub.getHeight() / 2f);
                float curX = b[0] + card[0].getWidth() / 2f;
                float curY = b[1] + card[0].getHeight() / 2f;
                card[0].setPivotX(card[0].getWidth() / 2f);
                card[0].setPivotY(card[0].getHeight() / 2f);
                card[0].setScaleX(0.06f);
                card[0].setScaleY(0.06f);
                card[0].setAlpha(0f);
                card[0].setTranslationX(verX - curX);
                card[0].setTranslationY(verY - curY);
                card[0].animate().scaleX(1f).scaleY(1f).alpha(1f)
                        .translationX(0f).translationY(0f)
                        .setDuration(280)
                        .setInterpolator(new android.view.animation.DecelerateInterpolator(1.3f))
                        .start();
            };
            if (card[0] != null) card[0].post(playOpen);

            final boolean[] closing = { false };
            Runnable closeWithAnim = () -> {
                if (closing[0]) return;
                closing[0] = true;
                if (card[0] == null) {
                    if (dlg.isShowing()) dlg.dismiss();
                    return;
                }
                int[] a = new int[2], b = new int[2];
                if (headerSub != null) headerSub.getLocationOnScreen(a);
                card[0].getLocationOnScreen(b);
                float verX = a[0] + dp(36);
                float verY = a[1] + (headerSub == null ? 0 : headerSub.getHeight() / 2f);
                float curX = b[0] + card[0].getWidth() / 2f;
                float curY = b[1] + card[0].getHeight() / 2f;
                card[0].animate().scaleX(0.06f).scaleY(0.06f).alpha(0f)
                        .translationX(verX - curX).translationY(verY - curY)
                        .setDuration(200)
                        .setInterpolator(new android.view.animation.AccelerateInterpolator())
                        .withEndAction(() -> {
                            if (dlg.isShowing()) dlg.dismiss();
                        }).start();
            };

            // 点内容任意处关闭（反馈那一行有自己的监听，不会误关）
            wrap.setOnClickListener(v2 -> closeWithAnim.run());
            // 卡片外面：把窗口撑成全屏，未被子 View 消费的点击都算「点空白」
            if (w != null) {
                w.getDecorView().setOnTouchListener((vv, ev) -> {
                    if (ev.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) {
                        closeWithAnim.run();
                        return true;
                    }
                    return false;
                });
            }
        }
    }

    /**
     * 「视图模式」用的两段开关（v4.2.1）。
     *
     * <p>中枢页和简洁模式的「更多选项」共用同一个控件——两处长得一样、行为一样，
     * 用户在哪边看到的都是「简洁 | 进阶」两个选项，点一下就能换。
     * 点当前那个不切换，改成弹说明（否则点了没反应像坏了）。
     */
    private View buildModeSegments() {
        LinearLayout seg = new LinearLayout(this);
        seg.setOrientation(LinearLayout.HORIZONTAL);
        seg.setBackground(UiKit.bg(P.track, this, 13));
        seg.setPadding(dp(3), dp(3), dp(3), dp(3));
        String[] labels = {"简洁", "进阶"};
        for (int i = 0; i < 2; i++) {
            final boolean wantSimple = (i == 0);
            boolean sel = wantSimple == simpleMode;
            TextView b = UiKit.text(this, labels[i], 12.5f, sel ? P.onAccent : UiKit.INK2);
            b.setGravity(Gravity.CENTER);
            b.setTypeface(null, sel ? Typeface.BOLD : Typeface.NORMAL);
            b.setPadding(dp(13), dp(6), dp(13), dp(6));
            b.setBackground(sel ? UiKit.bg(P.accent, this, 10) : UiKit.bg(0, this, 10));
            b.setOnClickListener(v -> {
                if (wantSimple == simpleMode) {
                    showModeSwitchDialog();
                    return;
                }
                UiMode.set(this, wantSimple ? UiMode.SIMPLE : UiMode.ADVANCED);
                Toast.makeText(this, wantSimple ? "已切到简洁模式" : "已切到进阶模式",
                        Toast.LENGTH_SHORT).show();
                recreate();
            });
            seg.addView(b);
        }
        return seg;
    }

    /** 右侧的小按钮（v4.2.1）：说清楚「点一下会复制」，比箭头明确 */
    private View copyPill() {
        TextView t = UiKit.text(this, "反馈", 12f, P.onAccent);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(14), dp(6), dp(14), dp(6));
        t.setBackground(UiKit.bg(P.accent, this, 20));
        t.setOnClickListener(v -> openFeedbackIssues());
        return t;
    }

    /** 「外观」行的副标题：主题 + 当前配色 */
    private String appearanceLabel() {
        // v4.2.1：底栏效果搬进外观后，副标题也带上它，一眼看全三项视觉中枢
        return UiKit.themeModeLabel(this) + " · " + P.name
                + " · " + (UiKit.navBlur(this) ? "半透明底栏" : "实底栏");
    }

    /** 「版本中心」行的副标题：说明自动检查状态，点行立即检查 */
    private String updateLabel() {
        return NetPolicy.autoNetAllowed(this)
                ? "每 3 天自动巡检 · 点此立即检查"
                : "自动检查已关闭 · 点此手动检查一次";
    }

    private void refreshUpdateRow() {
        if (updateRow == null) return;
        LinearLayout col = (LinearLayout) updateRow.getChildAt(1);
        if (col == null || col.getChildCount() < 2) return;
        TextView sub = (TextView) col.getChildAt(1);
        if (sub != null) sub.setText(updateLabel());
    }

    private static String modeLabel(int mode) {
        if (mode == TodoWriter.MODE_MIN) return "极简";
        if (mode == TodoWriter.MODE_CUSTOM) return "自定义";
        return "完整";
    }

    /**
     * v4.8：写入格式这一行现在**不再可折叠**。
     *
     * v4.5 起编辑器默认展开（用户要求三种模式都要直接看到效果预览），
     * 但 toggleTplEditor 的折叠逻辑还留着——于是点一下这一行反而把编辑器
     * 收起来、页面突然变短（用户说的「它会缩小」），右侧值也跟着消失。
     *
     * 现在点击这一行只做一件事：确保编辑器展开（幂等），不收起。
     */
    private void toggleTplEditor() {
        if (tplEditorBox.getVisibility() != View.VISIBLE) {
            tplEditorBox.setVisibility(View.VISIBLE);
        }
        if (tplValueView != null) tplValueView.setVisibility(View.VISIBLE);
    }

    /** 模板编辑器（就地展开）：三模式分段 + 效果预览 + 自定义编辑 */
    private void buildTplEditor() {
        tplEditorBox.setPadding(0, dp(6), 0, dp(12));

        LinearLayout seg = new LinearLayout(this);
        seg.setOrientation(LinearLayout.HORIZONTAL);
        seg.setBackground(UiKit.bg(P.track, this, 14));
        seg.setPadding(dp(3), dp(3), dp(3), dp(3));
        String[] labels = { "极简", "完整", "自定义" };
        modeBtns.clear();
        for (int i = 0; i < 3; i++) {
            final int mode = modeIds[i];
            TextView b = UiKit.text(this, labels[i], 13.5f, UiKit.INK2);
            b.setGravity(Gravity.CENTER);
            b.setPadding(0, dp(8), 0, dp(8));
            b.setOnClickListener(v -> switchMode(mode, labels[indexOfMode(mode)]));
            modeBtns.add(b);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.setMargins(dp(3), 0, dp(3), 0);
            seg.addView(b, lp);
        }
        tplEditorBox.addView(seg);
        restyleModes();

        // 效果预览：标签 + 矢量图标（替代模板开头的 emoji）+ 文本
        tplPreview = new LinearLayout(this);
        tplPreview.setOrientation(LinearLayout.VERTICAL);
        tplPreview.setBackground(UiKit.bg(P.cardSoft, this, 12));
        tplPreview.setPadding(dp(12), dp(10), dp(12), dp(10));
        tplPreview.addView(UiKit.text(this, "效果预览：", 12.5f, UiKit.INK3));
        LinearLayout pvRow = new LinearLayout(this);
        pvRow.setOrientation(LinearLayout.HORIZONTAL);
        pvRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams pvLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pvLp.setMargins(0, dp(4), 0, 0);
        tplPreview.addView(pvRow, pvLp);
        tplPreviewIcon = UiKit.icon(this, R.drawable.ic_box, 16, UiKit.INK2);
        LinearLayout.LayoutParams pilp = new LinearLayout.LayoutParams(dp(16), dp(16));
        pilp.setMargins(0, 0, dp(6), 0);
        tplPreviewIcon.setLayoutParams(pilp);
        pvRow.addView(tplPreviewIcon);
        tplPreviewText = UiKit.text(this, "", 12.5f, UiKit.INK2);
        tplPreviewText.setLineSpacing(dp(2), 1.05f);
        pvRow.addView(tplPreviewText, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        tplEditorBox.addView(tplPreview, UiKit.cardLp(this, 8));

        tplEditBtn = smallButton("编辑模板", "ghostLine", R.drawable.ic_template);
        tplEditorBox.addView(tplEditBtn, UiKit.cardLp(this, 8));
        // v4.5：编辑按钮只在「自定义」模式下可见（极简/完整是预设格式，无可编辑内容）
        tplEditBtn.setVisibility(
                currentMode == TodoWriter.MODE_CUSTOM ? View.VISIBLE : View.GONE);
        tplEditBtn.setOnClickListener(v -> {
            tplEdit.setText(getSharedPreferences(PREFS, MODE_PRIVATE).getString("todo_custom", TPL_DEFAULT));
            tplEdit.setVisibility(View.VISIBLE);
            tplBtnRow.setVisibility(View.VISIBLE);
            tplEditBtn.setVisibility(View.GONE);
            tplPreview.setVisibility(View.GONE);
            // v4.3：进入编辑态时才露出占位符说明
            if (tplVarHelp != null) tplVarHelp.setVisibility(View.VISIBLE);
        });

        tplEdit = new EditText(this);
        tplEdit.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        tplEdit.setTextColor(UiKit.INK2);
        tplEdit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        tplEdit.setBackground(UiKit.bg(P.cardSoft, this, 12, P.line, 1f));
        tplEdit.setPadding(dp(12), dp(10), dp(12), dp(10));
        tplEdit.setHint("自定义模板，占位符：{code} {source} {place} {time}");
        tplEdit.setVisibility(View.GONE);
        tplEditorBox.addView(tplEdit, UiKit.cardLp(this, 8));

        // v4.2：自定义模式的占位符说明。
        // 用户反馈：选了「自定义」却看不到有哪些占位符，占位符被删掉后就不知道怎么写了。
        // 这里在编辑框下方常驻一张说明卡，逐条列出占位符与它代表的内容。
        tplVarHelp = UiKit.card(this, P);
        tplVarHelp.setPadding(dp(13), dp(11), dp(13), dp(11));
        TextView vhTitle = UiKit.text(this, "可用占位符（点击可插入）", 12.5f, UiKit.INK3);
        tplVarHelp.addView(vhTitle);
        String[][] vars = {
                {"{code}", "取件码，如 6-4-3009（必填）"},
                {"{source}", "来源，如 菜鸟驿站（识别不到显示 —）"},
                {"{place}", "地点，如 江南绿城西门（识别不到显示 —）"},
                {"{time}", "写入时间，如 2026-10-22 00:39"},
        };
        for (String[] v : vars) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setPadding(0, dp(7), 0, 0);
            TextView key = UiKit.text(this, v[0], 12.5f, P.accentInk);
            key.setTypeface(Typeface.create("monospace", Typeface.NORMAL));
            LinearLayout.LayoutParams klp = new LinearLayout.LayoutParams(
                    dp(66), ViewGroup.LayoutParams.WRAP_CONTENT);
            row.addView(key, klp);
            row.addView(UiKit.text(this, v[1], 12f, UiKit.INK3),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            row.setOnClickListener(click -> {
                int st = tplEdit.getSelectionStart();
                if (st < 0) st = tplEdit.getText().length();
                tplEdit.getText().insert(st, v[0]);
            });
            tplVarHelp.addView(row);
        }
        // v4.3：占位符说明默认隐藏，只有「自定义模式 + 点了编辑模板」时才显示。
        // 用户要求：正常状态下不要把这些没意义的东西显示出来。
        tplVarHelp.setVisibility(View.GONE);
        tplEditorBox.addView(tplVarHelp, UiKit.cardLp(this, 8));

        tplBtnRow = new LinearLayout(this);
        tplBtnRow.setOrientation(LinearLayout.HORIZONTAL);
        tplBtnRow.setVisibility(View.GONE);
        TextView save = smallButton("保存", "primary");
        TextView reset = smallButton("恢复默认", "mute");
        TextView cancel = smallButton("取消", "mute");
        tplBtnRow.addView(save, weighted(1f, 0));
        tplBtnRow.addView(reset, weighted(1f, 8));
        tplBtnRow.addView(cancel, weighted(1f, 8));
        tplEditorBox.addView(tplBtnRow, UiKit.cardLp(this, 8));
        cancel.setOnClickListener(v -> collapseTplEditState());
        reset.setOnClickListener(v -> {
            tplEdit.setText(TPL_DEFAULT);
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString("todo_custom", TPL_DEFAULT).apply();
            ProcessSync.push(this);
            Toast.makeText(this, "已恢复默认模板", Toast.LENGTH_SHORT).show();
            collapseTplEditState();
        });
        save.setOnClickListener(v -> {
            String t = tplEdit.getText().toString().trim();
            if (t.isEmpty()) {
                getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString("todo_custom", TPL_DEFAULT).apply();
                ProcessSync.push(this);
                Toast.makeText(this, "内容为空，已恢复默认模板", Toast.LENGTH_SHORT).show();
                collapseTplEditState();
                return;
            }
            if (t.length() > 500) {
                Toast.makeText(this, "模板过长（" + t.length() + "/500 字），请精简", Toast.LENGTH_SHORT).show();
                return;
            }
            if (!t.contains("{code}")) {
                Toast.makeText(this, "模板必须包含 {code} 占位符（否则待办里看不到取件码）",
                        Toast.LENGTH_LONG).show();
                return;
            }
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString("todo_custom", t).apply();
            ProcessSync.push(this);
            Toast.makeText(this, "自定义模板已保存并生效 ✓", Toast.LENGTH_SHORT).show();
            collapseTplEditState();
        });

        renderTplPreview();
    }

    private void collapseTplEditState() {
        if (tplEdit != null) tplEdit.setVisibility(View.GONE);
        if (tplBtnRow != null) tplBtnRow.setVisibility(View.GONE);
        if (tplPreview != null) tplPreview.setVisibility(View.VISIBLE);
        if (tplVarHelp != null) tplVarHelp.setVisibility(View.GONE);   // v4.3：收起时一并隐藏
        if (tplEditBtn != null) {
            tplEditBtn.setVisibility(currentMode == TodoWriter.MODE_CUSTOM ? View.VISIBLE : View.GONE);
        }
        renderTplPreview();
    }

    private int indexOfMode(int mode) {
        for (int i = 0; i < modeIds.length; i++) if (modeIds[i] == mode) return i;
        return 1;
    }

    private void switchMode(int mode, String label) {
        if (mode == currentMode) return;
        currentMode = mode;
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putInt("todo_mode", mode).apply();
        ProcessSync.push(this);
        restyleModes();
        // v4.4：切换模式时先收起编辑态（否则自定义→极简时编辑框会残留），
        // 再渲染预览——三种模式都必须能看到效果预览
        collapseTplEditState();
        if (tplPreview != null) tplPreview.setVisibility(View.VISIBLE);
        renderTplPreview();
        // v4.8：同步刷新右侧的值文字。
        // 之前这里漏了——tplValueView 在创建后再没被更新过，
        // 于是无论切到哪个模式，右边永远显示进入页面时的那个值，
        // 必须退出重进才正确。这是「很低级的错误」的真正原因。
        syncTplValueView();
        Toast.makeText(this, "待办模板已切换为「" + label + "」", Toast.LENGTH_SHORT).show();
    }

    /**
     * v4.8：把「写入格式」右侧的值文字同步成当前模式。
     *
     * 注意可见性：编辑器展开时该文字是被隐藏的（由 toggleTplEditor 控制），
     * 所以这里只改文字、不动可见性，避免把收起状态下的文字又露出来。
     */
    private void syncTplValueView() {
        if (tplValueView == null) return;
        tplValueView.setText(modeLabel(currentMode));
    }

    private void restyleModes() {
        for (int i = 0; i < modeBtns.size(); i++) {
            boolean sel = modeIds[i] == currentMode;
            TextView b = modeBtns.get(i);
            b.setTextColor(sel ? P.onAccent : UiKit.INK2);
            b.setTypeface(null, sel ? Typeface.BOLD : Typeface.NORMAL);
            b.setBackground(sel ? UiKit.bg(P.accent, this, 11) : UiKit.bg(0x00000000, this, 11));
        }
    }

    private void renderTplPreview() {
        if (tplPreviewText == null) return;
        String savedTpl = getSharedPreferences(PREFS, MODE_PRIVATE).getString("todo_custom", TPL_DEFAULT);
        String text;
        if (currentMode == TodoWriter.MODE_CUSTOM) {
            text = renderTemplate(savedTpl, "99-9-8888", "菜鸟驿站", "XX小区", "09-06 18:00");
        } else if (currentMode == TodoWriter.MODE_MIN) {
            text = "99-9-8888";
        } else {
            text = "取件码 99-9-8888｜菜鸟驿站｜XX小区｜09-06 18:00";
        }
        // 开头的 emoji 用矢量图标呈现（写入待办的文本本身不变）
        boolean hasEmoji = !text.isEmpty() && isEmoji(text.codePointAt(0));
        tplPreviewIcon.setVisibility(hasEmoji ? View.VISIBLE : View.GONE);
        tplPreviewText.setText(hasEmoji ? stripLeadingEmoji(text) : text);
    }

    /** 判断码点是否属于常见 emoji 区段 */
    private static boolean isEmoji(int cp) {
        return (cp >= 0x1F000 && cp <= 0x1FAFF) || (cp >= 0x2600 && cp <= 0x27BF)
                || (cp >= 0x2B00 && cp <= 0x2BFF) || cp == 0x2705 || cp == 0x274C;
    }

    /** 去掉开头连续的 emoji 与其后的空白 */
    private static String stripLeadingEmoji(String s) {
        if (s == null || s.isEmpty()) return "";
        int i = 0;
        while (i < s.length()) {
            int cp = s.codePointAt(i);
            if (isEmoji(cp) || cp == 0xFE0F) i += Character.charCount(cp);
            else break;
        }
        String rest = s.substring(i);
        while (rest.startsWith(" ") || rest.startsWith("\u3000")) rest = rest.substring(1);
        return rest;
    }

    private static String renderTemplate(String tpl, String code, String source, String place, String time) {
        if (tpl == null || tpl.isEmpty()) return "（空模板）";
        return tpl.replace("{code}", code).replace("{source}", source)
                .replace("{place}", place).replace("{time}", time);
    }

    /**
     * 外观面板：主题（跟随系统 / 浅色 / 深色）与配色（四套）合并到一个弹窗。
     *
     * <p>v4.0 收口：原先这是中枢里两个独立入口（「外观」「主题」），
     * 两者都是"改界面长什么样"，分开摆会让人以为是两件事。
     */
    private void showAppearanceDialog() {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);

        wrap.addView(UiKit.text(this, "主题", 12.5f, UiKit.INK3));
        String[] themes = {"跟随系统", "浅色", "深色", "MIUIX 原生"};
        int themeChecked = UiKit.themeMode(this);
        wrap.addView(segmentRow(themes, themeChecked, w -> {
            UiKit.setThemeMode(this, w);
            rebuildUi();
        }));

        wrap.addView(UiKit.spacer(this, 16));
        wrap.addView(UiKit.text(this, "配色", 12.5f, UiKit.INK3));
        String[] palettes = new String[UiKit.ALL.length];
        int paletteChecked = 0;
        for (int i = 0; i < UiKit.ALL.length; i++) {
            palettes[i] = UiKit.ALL[i].name;
            if (UiKit.ALL[i].id.equals(P.id)) paletteChecked = i;
        }
        final int pc = paletteChecked;
        wrap.addView(segmentRow(palettes, pc, w -> {
            UiKit.setPalette(this, UiKit.ALL[w]);
            rebuildUi();
        }));

        // 0.6.3：材质（磨砂 / 玻璃 / 液态）只改卡片与页面透明度、高光，不动深浅与配色。
        wrap.addView(UiKit.spacer(this, 16));
        wrap.addView(UiKit.text(this, "材质", 12.5f, UiKit.INK3));
        String[] materials = {"磨砂", "玻璃", "液态"};
        String[] materialIds = {UiKit.MATERIAL_FROSTED, UiKit.MATERIAL_GLASS, UiKit.MATERIAL_LIQUID};
        int materialChecked = 1;
        for (int i = 0; i < materialIds.length; i++) {
            if (materialIds[i].equals(UiKit.material(this))) materialChecked = i;
        }
        wrap.addView(segmentRow(materials, materialChecked, w -> {
            UiKit.setMaterial(this, materialIds[w]);
            rebuildUi();
        }));
        wrap.addView(UiKit.text(this,
                "磨砂最实、玻璃适中、液态最透；卡片和页面的透明度跟着变，深浅与配色不受影响。",
                11.5f, UiKit.INK3));

        // 自定义背景图：只在有图时叠遮罩，避免文字被杂色吃掉。
        wrap.addView(UiKit.spacer(this, 16));
        wrap.addView(UiKit.text(this, "背景图片", 12.5f, UiKit.INK3));
        boolean hasWp = UiKit.hasWallpaper(this);
        wrap.addView(segmentRow(
                hasWp ? new String[]{"更换图片", "移除"} : new String[]{"选择图片"},
                -1, w -> {
                    if (hasWp && w == 1) {
                        UiKit.clearWallpaper(this);
                        Toast.makeText(this, "背景图片已移除", Toast.LENGTH_SHORT).show();
                        rebuildUi();
                    } else {
                        pickWallpaper();
                    }
                }));
        wrap.addView(UiKit.text(this,
                hasWp ? "当前已设置。图片会压暗/提亮后铺在页面底层，卡片会透出一点。"
                        : "从相册选一张，会复制一份到应用私有目录；卸载应用时一起删除。",
                11.5f, UiKit.INK3));

        // v4.2.1：底栏效果从中枢页独立行搬进来——同为视觉样式，跟主题/配色放一起。
        wrap.addView(UiKit.spacer(this, 16));
        wrap.addView(UiKit.text(this, "底栏效果", 12.5f, UiKit.INK3));
        String[] navStyles = {"半透明", "纯实底"};
        int navChecked = UiKit.navBlur(this) ? 0 : 1;
        wrap.addView(segmentRow(navStyles, navChecked, w -> {
            UiKit.setNavBlur(this, w == 0);
            rebuildUi();
        }));

        UiKit.dialog(this, P, R.drawable.ic_palette, "外观", null, wrap, 0);
    }

    /** 一排分段按钮 */
    private LinearLayout segmentRow(String[] labels, int checked,
                                    java.util.function.IntConsumer onPick) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            boolean on = i == checked;
            TextView seg = UiKit.text(this, labels[i], 13.5f, on ? P.onAccent : P.accentInk);
            seg.setGravity(Gravity.CENTER);
            seg.setTypeface(null, on ? Typeface.BOLD : Typeface.NORMAL);
            seg.setPadding(0, dp(10), 0, dp(10));
            seg.setBackground(UiKit.bg(on ? P.accent : P.chipBg, this, 12));
            seg.setOnClickListener(v -> {
                if (onPick != null) onPick.accept(idx);
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.setMargins(i == 0 ? 0 : dp(8), 0, 0, 0);
            seg.setLayoutParams(lp);
            row.addView(seg);
        }
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.setMargins(0, dp(8), 0, 0);
        row.setLayoutParams(rlp);
        return row;
    }

    /**
     * 「漏抓盲区档案」这一行（v4.0.3 第二轮：从弹窗里搬出来，直接平铺）。
     *
     * <p>副标题里的条数会随清空变化，所以这里把「清空后刷新自己」的回调
     * 直接绑在行上——外层页面<strong>不能</strong>靠 {@link #rebuildUi()}
     * 来刷新：那个方法是 recreate()，会把正在显示的对话框一起销毁，
     * 用户点完「确认清空」会莫名其妙回到上一页。
     */
    private LinearLayout buildMissedRow() {
        final LinearLayout row = toolRow(R.drawable.ic_notebook, "漏抓记录",
                missedSub(missedCount()), null);
        // 点击事件单独设：toolRow 的参数里不能再引用 row 自己（「可能尚未初始化」）
        row.setOnClickListener(v -> showMissedSmsDialog(
                () -> setRowSub(row, missedSub(missedCount()))));
        return row;
    }

    /** 盲区档案当前条数（读失败时按 0，不让一行副标题把页面拖崩） */
    private int missedCount() {
        try {
            return MissedSmsStore.getAll(this).size();
        } catch (Throwable t) {
            return 0;
        }
    }

    private static String missedSub(int n) {
        return "当前 " + n + " 条 · 可复制上报或交 AI 分析";
    }

    /** 就地改某一行的副标题（行结构固定：图标 / 文字列 / 右侧箭头） */
    private void setRowSub(LinearLayout row, String text) {
        if (row == null || text == null) return;
        try {
            LinearLayout col = (LinearLayout) row.getChildAt(1);
            ((TextView) col.getChildAt(1)).setText(text);
        } catch (Throwable ignored) {
        }
    }

    /**
     * 简洁模式的「更多选项」。
     *
     * <p>v4.0.3 第二轮：这些原本摊在速览最下面——5 行卡片，用户得滚过整张
     * 写入格式卡才看得到，等于「藏起来了」；而它们全是低频操作。
     * 收进一个弹窗后，速览只留一个和「全链路脉冲」同样分量的入口。
     *
     * <p>顺序：打赏在最前（用户要求，与进阶中枢页把打赏提到最上方一致），
     * 之后是反馈 / 联系作者 / 关于，最后是「进阶模式」——
     * 它是切换形态的动作，放最末符合导航直觉。
     */
    private void showMoreOptionsDialog() {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);

        wrap.addView(toolRow(R.drawable.ic_heart, "打赏",
                "纯自愿，不影响任何功能",
                v -> startActivity(new Intent(this, DonateActivity.class))));
        wrap.addView(UiKit.divider(this, P));
        wrap.addView(buildMissedRow());
        wrap.addView(UiKit.divider(this, P));
        LinearLayout qqRow2 = UiKit.row(this, P, R.drawable.ic_github, "反馈",
                "GitHub Issues 或 QQ 群 " + QQ_GROUP, copyPill());
        qqRow2.setOnClickListener(v -> showFeedbackChannels());
        wrap.addView(qqRow2);
        wrap.addView(UiKit.divider(this, P));
        // 0.9.0：简洁模式同样合并成一行。
        wrap.addView(toolRow(R.drawable.ic_globe, "作者主页",
                "GitHub github.com/oi · 酷安 u/1083447", v -> showAuthorLinks()));
        wrap.addView(UiKit.divider(this, P));
        wrap.addView(toolRow(R.drawable.ic_info, "关于 HyperPickup",
                appVersionLabel() + " · 软件简介", v -> showAboutDialog()));
        wrap.addView(UiKit.divider(this, P));
        // v4.2.1：和中枢页的「视图模式」完全对称——标题、副标题、右侧两段开关都一样，
        // 点这一行仍然弹切换说明。
        LinearLayout modeRow2 = UiKit.row(this, P, R.drawable.ic_grid, "视图模式",
                "首页一页 · 进阶分四区", buildModeSegments());
        modeRow2.setOnClickListener(v -> showModeSwitchDialog());
        wrap.addView(modeRow2);

        UiKit.dialog(this, P, R.drawable.ic_grid, "更多选项", null, wrap, 0);
    }

    // ================================================================
    //  事件：更新 / 反馈 / 关于
    // ================================================================

    private void checkUpdateNow() {
        Toast.makeText(this, "正在更新…", Toast.LENGTH_SHORT).show();
        UpdateCenter.checkNow(this, this::refreshHealth);
    }

    private void deploySqlite3() {
        if (deployBtn != null) deployBtn.setEnabled(false);
        Toast.makeText(this, "正在部署 sqlite3…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            String res;
            try {
                res = Repair.deploySqlite3(this);
                // v4.0.3：部署没成功就直接做一次深度自检 + 自动修复。
                // 原先「sqlite3 自检与修复」是「反馈与支持」里的一个独立入口，
                // 现在那个入口删掉了——这条能力并进部署流程更合理：
                // 用户点「一键部署」要的就是「让它能用」，中间步骤不该让他再点一次。
                if (res == null || !res.contains("部署成功")) {
                    String repair = Repair.repairSqlite3(this);
                    res = res + "\n\n—— 已自动做一次深度自检 ——\n" + repair;
                }
            } catch (Throwable t) {
                res = "部署异常：" + t.getMessage();
            }
            final String r2 = res;
            runOnUiThread(() -> {
                if (deployBtn != null) deployBtn.setEnabled(true);
                Toast.makeText(this, r2, Toast.LENGTH_LONG).show();
            });
        }).start();
    }

    /** 读系统属性（反射，不依赖隐藏 API；与 Diagnostics.prop 同款写法） */
    private static String sysProp(String key) {
        try {
            Class<?> sp = Class.forName("android.os.SystemProperties");
            return (String) sp.getMethod("get", String.class).invoke(null, key);
        } catch (Throwable t) {
            return "";
        }
    }

    private void showVersionDialog() {
        ExtractorRules r = PickupExtractor.getActiveRules();
        String counts = r == null ? "—" :
                r.keywordAnchors.size() + " 组锚点词 / " + r.featureWords.size() + " 特征词 / "
                        + r.negativeKeywords.size() + " 负向词";
        // v4.2.1：设备名用 marketname（Build.MODEL 只是代号，如 25102RKBEC）；
        // HyperOS 完整版本号从 ro.build.version.incremental 读（如 OS4.0.8.0.XPMCNXM）。
        // 这两项用户提交 bug 时最常用，给全才不用回头再问。
        String market = sysProp("ro.product.marketname");
        String device = (market == null || market.trim().isEmpty())
                ? android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL : market.trim();
        String miuiVer = sysProp("ro.miui.ui.version.name");     // 内部代号，如 V816
        String osFull = sysProp("ro.build.version.incremental"); // 完整版本号
        String sysLine = "小米 HyperOS " + (osFull == null || osFull.trim().isEmpty()
                ? (miuiVer == null ? "" : miuiVer) : osFull.trim());
        String msg = "模块版本：" + appVersionLabel() + "\n"
                + "设计：帅气的欧巴\n"
                + "规则集：v" + PickupExtractor.getActiveRulesVersion() + "\n"
                + "词表规模：" + counts + "\n"
                + "许可协议：MIT License\n\n"
                + "设备：" + device + "\n"
                + "系统：" + sysLine + "\n"
                + "Android " + android.os.Build.VERSION.RELEASE
                + " (API " + android.os.Build.VERSION.SDK_INT + ")\n"
                + "架构：" + String.join(", ", android.os.Build.SUPPORTED_ABIS) + "\n"
                + "写入目标：" + backendLabel();
        UiKit.dialog(this, P, R.drawable.ic_box, "项目版本信息", msg, null,
                UiKit.primary("知道了", null),
                UiKit.ghost("项目仓库", () -> openUrl(REPO_URL)));
    }

    private void showAgreementDialog() {
        UiKit.dialog(this, P, R.drawable.ic_file, "用户协议与隐私说明",
                "· 本项目以 MIT License 开源，仅供学习交流；使用前请了解 Root 与 LSPosed 的工作方式。\n\n"
                        + "· 本地处理：短信与通知内容由已启用的系统 Hook 在设备上提取；AI 本机学习样本保存在本机。"
                        + "模块不申请 READ_SMS/短信读取权限。\n\n"
                        + "· 可选 AI 联网：设置并启用「AI 补漏识别」后，只有你逐条选择漏抓样本并确认，"
                        + "才会把本机掩码手机号与链接后的正文、发送方发给你配置的 HTTPS 服务。"
                        + "其他个人信息不保证自动脱敏；请先检查确认预览。AI 服务按其自身政策处理收到的内容。\n\n"
                        + "· 更新联网：「更新」开关仅控制自动检查；关闭后停止自动检查，但仍可手动检查。"
                        + "它不关闭 AI 服务请求；如需停止 AI 联网，请关闭 AI 补漏识别或清除其配置。\n\n"
                        + "· 风险提示：「冻结免疫直写」会给系统进程授权 root；仅在理解后启用。\n"
                        + "· 清除说明：清除 AI 配置会清除本地配置并尝试删除加密 Key；漏抓样本和 AI 本机学习样本需分别在各自页面清除。\n"
                        + "请自行评估后再开启。", null,
                UiKit.primary("我知道了", null),
                UiKit.ghost("完整协议", () -> openUrl(REPO_URL + "/blob/main/LICENSE")));
    }

    private void showAboutDialog() {
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);

        TextView intro = UiKit.text(this,
                "HyperPickup 是一款本地优先的快递取件码助手。它可从收到的快递短信中识别取件码与驿站信息，\n\n"
                        + "并按设置写入支持的系统待办；同时在应用内保存包裹记录，方便查看待取、已取和超时状态。\n\n"
                        + "你可以管理自定义识别规则、黑名单与小组件外观。AI 补漏识别为可选功能，需自行配置并逐条确认后才会发送样本。",
                13.5f, UiKit.INK);
        intro.setLineSpacing(dp(4), 1.08f);
        content.addView(intro);

        UiKit.dialog(this, P, R.drawable.ic_info, "HyperPickup · 软件简介",
                appVersionLabel(), null, content, 20,
                UiKit.primary("知道了", null),
                UiKit.ghost("用户协议", this::showAgreementDialog),
                UiKit.ghost("版本轨迹", () -> openUrl(CHANGELOG_URL)));
    }

    private void addCredit(LinearLayout parent, int no, String name, String role, String detail) {
        TextView line = UiKit.text(this, no + ". " + name + " · " + role, 13.5f, UiKit.INK);
        line.setTypeface(null, Typeface.BOLD);
        line.setLineSpacing(dp(2), 1.05f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(8), 0, 0);
        parent.addView(line, lp);

        TextView sub = UiKit.text(this, detail, 12f, UiKit.INK3);
        sub.setLineSpacing(dp(3), 1.05f);
        sub.setPadding(dp(18), dp(2), 0, 0);   // 缩进对齐到名字之后，视觉上从属
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        parent.addView(sub, slp);
    }

    // ================================================================
    //  通知取件 / 冻结直写 / 写入目标
    // ================================================================

    private void onNotiToggle(boolean next) {
        boolean wasBlocked = Boolean.TRUE.equals(notiScopeBlocked);
        notiSwitchOn = next;
        toggleNotiHookFlag(next);
        notiScopeBlocked = null;
        if (next) checkNotiHookScopeAsync(true);
        renderNotiSwitchUi();
        String tip;
        if (!next) {
            tip = "通知取件提取已关闭（约 30 秒生效）";
        } else if (wasBlocked) {
            tip = NOTI_SCOPE_TOAST;
        } else {
            tip = "通知取件提取已开启 ✓（约 30 秒生效）\n"
                    + "将拦截菜鸟/京东/淘宝/拼多多等 App 的取件通知";
        }
        Toast.makeText(this, tip, Toast.LENGTH_LONG).show();
    }

    /** 渲染通知开关的「真实可用状态」：开关开着但缺 android 作用域时露出灰字说明 */
    private void renderNotiSwitchUi() {
        if (notiScopeHintView == null) return;
        boolean blocked = notiSwitchOn && Boolean.TRUE.equals(notiScopeBlocked);
        notiScopeHintView.setVisibility(blocked ? View.VISIBLE : View.GONE);
    }

    private void onSdwToggle(boolean next) {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_SYS_DIRECT, next).apply();
        new Thread(() -> {
            String flag = Repair.TARGET_DIR + "/enable_sys_direct_write";
            try {
                Diagnostics.suExecPublic("mkdir -p " + Repair.TARGET_DIR + "; "
                        + "echo " + (next ? "1" : "0") + " > " + flag + "; chmod 644 " + flag, 15);
            } catch (Throwable ignored) { }
        }).start();
        if (next) {
            Toast.makeText(this, "已开启冻结免疫直写 ✓\n还需两步：\n"
                    + "1. Magisk/KernelSU 给「com.android.providers.telephony」（短信存储）授权 root\n"
                    + "2. 不用重启：开关约 5 秒生效，下一条短信就会走直写", Toast.LENGTH_LONG).show();
        } else {
            Toast.makeText(this, "已关闭冻结免疫直写（约 5 秒生效）",
                    Toast.LENGTH_SHORT).show();
        }
    }

    /** 冻结直写：仅非小米环境需要；本分支只服务 HyperOS／MIUI，直接隐藏并关掉。 */
    private void updateSdwDisplay() {
        sdwRow.setVisibility(View.GONE);
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_SYS_DIRECT, false).apply();
        if (sdwSw != null) sdwSw.setChecked(false, false);
    }

    /**
     * 落点配置（v4.0.3 第二轮：待办 + 软件内部记录）。
     *
     * <p>模型只有两处落点，默认都开：
     * <ul>
     *   <li><b>系统待办</b>——小米笔记待办</li>
     *   <li><b>软件内部记录</b>——取件码落进本地库，速览顶部出现「行动清单」，
     *       玻璃组件读的也是它</li>
     * </ul>
     *
     * <p>玻璃组件不在这张清单里。它不是一个写入目标：它没有自己的库，
     * 只是内部记录的展示投影——内部记录关掉，它自然没有内容可显示。
     */
    private void showBackendPicker() {
        java.util.Set<String> sel = NotesBackend.selection(this);

        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);

        // 0.11.1：顶部一条「当前落到哪」的实时状态。
        // 用户问过「能不能不关联小米笔记待办」——说明光看两个开关不确定结果，
        // 这里直接用一句话告诉他现在是「仅本机」还是「含系统待办」。
        final TextView stateHint = UiKit.text(this, backendStateLine(), 12.5f, UiKit.INK2);
        stateHint.setLineSpacing(dp(2), 1.1f);
        stateHint.setBackground(UiKit.bg(P.cardSoft, this, 12));
        stateHint.setPadding(dp(13), dp(10), dp(13), dp(10));
        wrap.addView(stateHint);
        wrap.addView(spacer(4));

        for (String t : NotesBackend.availableTodoTargets()) {
            addTargetRow(wrap, todoLabel(t), todoSub(t), t, sel, stateHint);
            wrap.addView(UiKit.divider(this, P));
        }

        boolean onDesk = WidgetPresence.has(this);
        addTargetRow(wrap, "软件内部记录",
                onDesk
                        ? "首页「待取」和小组件都读它"
                        : "首页显示「待取」 · 可添加到桌面",
                NotesBackend.TARGET_LOCAL, sel, stateHint);

        UiKit.dialog(this, P, R.drawable.ic_target, "写入目标",
                "取件码最多可以同时存到两处，默认都开。\n\n"
                        + "· 系统待办：写进笔记 / 日历，跟着" + NotesBackend.cloudAccountName()
                        + "云同步——同账号的平板、另一台手机也能收到。\n"
                        + "· 软件内部记录：只在这台手机上。App 顶部显示「待取」，"
                        + "小组件读的也是它。\n\n"
                        + "想跨设备看就选系统待办，只想本机留一份选内部记录——"
                        + "所以默认两处都开。\n"
                        + "两处至少保留一个；关掉内部记录会清空 App 内的记录并移除小组件，"
                        + "系统待办里的记录不受影响。\n\n"
                        + "不想关联系统待办？把上面「" + todoLabel(NotesBackend.BACKEND_XIAOMI)
                        + "」关掉即可：取件码只留在本机，不进笔记、不跨设备同步，"
                        + "识别、提醒、首页「待取」和小组件全都照常工作。",
                wrap, 0, UiKit.primary("完成", null));
    }

    /** 一行「目标 + 开关」 */
    private void addTargetRow(LinearLayout parent, String title, String sub,
                              String target, java.util.Set<String> sel) {
        addTargetRow(parent, title, sub, target, sel, null);
    }

    /**
     * 一行「目标 + 开关」，{@code stateHint} 非空时在切换后就地刷新那句状态说明。
     *
     * <p>不重建整个弹窗：重建会让用户正在拨的开关位置跳掉，
     * 而且每次切换都重新走一遍 addTargetRow 容易把监听套娃。
     */
    private void addTargetRow(LinearLayout parent, String title, String sub,
                              String target, java.util.Set<String> sel,
                              final TextView stateHint) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(12), 0, dp(12));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView t = UiKit.text(this, title, 14.5f, P.navInk);
        col.addView(t);
        TextView s2 = UiKit.text(this, sub, 11.5f, P.muteInk);
        s2.setLineSpacing(dp(1), 1f);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.setMargins(0, dp(3), 0, 0);
        col.addView(s2, slp);
        row.addView(col, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        UiKit.Switch sw = new UiKit.Switch(this, P, sel.contains(target));
        col.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        UiKit.bindSwitchRow(row, sw, title + "，" + sub);
        sw.setOnToggle(checked -> {
            java.util.Set<String> now = NotesBackend.selection(this);

            // ---------- 打开 ----------
            if (checked) {
                now.add(target);
                NotesBackend.saveSelection(this, now);
                if (NotesBackend.TARGET_LOCAL.equals(target)) {
                    // 组件被停用时就一起放回来；桌面上原来那个实例已经被系统摘掉，
                    // 需要用户重新添加——这正是「关掉就没意义，打开再加回来」的路径。
                    LocalRecord.restoreWidget(this);
                }
                afterTargetChanged();
                if (stateHint != null) stateHint.setText(backendStateLine());
                return;
            }

            // ---------- 关闭 ----------
            if (NotesBackend.TARGET_LOCAL.equals(target)) {
                if (!NotesBackend.canTurnLocalOff(this)) {
                    sw.setChecked(true, false);
                    UiKit.info(this, P, R.drawable.ic_target, "先勾一个系统待办",
                            "「软件内部记录」关掉之后，取件码就只剩系统待办这一个去处。\n\n"
                                    + "请先打开上面任意一个待办目标，再回来关它。");
                    return;
                }
                // 关它等于删数据，必须先确认；取消时把开关恢复原位
                sw.setChecked(false, false);
                sw.setEnabled(false); // wait for the asynchronous count and confirmation
                confirmTurnLocalOff(() -> {
                    sw.setChecked(true, false);
                    sw.setEnabled(true);
                });
                return;
            }

            now.remove(target);
            if (now.isEmpty()) {
                // 内部记录也关着，再关最后一个待办就什么都不剩了
                sw.setChecked(true, false);
                Toast.makeText(this, "至少要保留一个写入目标", Toast.LENGTH_SHORT).show();
                return;
            }
            NotesBackend.saveSelection(this, now);
            afterTargetChanged();
            if (stateHint != null) stateHint.setText(backendStateLine());
        });
        row.addView(sw, new LinearLayout.LayoutParams(dp(52), dp(31)));
        parent.addView(row);
    }

    /** 目标变了之后要一起刷新的一串界面与跨进程状态 */
    private void afterTargetChanged() {
        ProcessSync.push(this);
        refreshBackendValue();
        if (backendToolSubView != null) backendToolSubView.setText(backendToolSub());
        applyBackendDependentUi();
        headerSub.setText(headerSubtitle(currentTab));
        refreshHealth();

        // 速览最上面那块「行动清单」是 build 时就定死的结构：内部记录关着时
        // 根本没创建这张卡。开关一变，结构就变了，只能整页重建；
        // 只切换「待办目标」时结构没变，不重建（否则会打断用户连续调整）。
        boolean localOn = LocalRecord.isOn(this);
        boolean cardBuilt = pickupCard != null;
        if (localOn != cardBuilt) {
            recreate();
        }
    }

    /**
     * 关闭「软件内部记录」前的二次确认。
     *
     * <p>用户的要求是「只要调整开关，记录就清除」——所以要真的清，但清之前
     * 必须把「会删多少条、删了就回不来」说清楚。条数走 Room 异步查询，
     * 主线程同步查会被 Room 拒绝并吞掉异常（那边永远是 0）。
     *
     * @param onCancel 用户点了「取消」时把开关拨回去
     */
    private void confirmTurnLocalOff(Runnable onCancel) {
        PickupRepository.get(this).countAllAsync(n -> {
            if (isFinishing() || isDestroyed()) return;
            String msg = (n > 0
                    ? "App 内的 " + n + " 条包裹记录会被立即删除，不可恢复。\n\n"
                    : "App 内当前没有包裹记录。\n\n")
                    + "桌面上的小组件也会一起移除。系统待办里的记录不受影响。\n\n"
                    + "重新打开后可以从头开始记录；想在桌面再看，到「设置 → 小组件」"
                    + "重新添加即可。";
            android.app.Dialog confirmation = UiKit.dialog(this, P, R.drawable.ic_target, "关闭「软件内部记录」", msg, null,
                    UiKit.primary("关闭并清空", () -> {
                        // 先把开关落盘：清库是异步的，这中间万一来了新短信，
                        // 也不该再往「已经关掉」的库里写。
                        NotesBackend.setLocalSelected(this, false);
                        LocalRecord.clearAllAsync(this, cleared -> {
                            // 清完再让组件退场，否则它刷新的还是清库前的旧内容
                            LocalRecord.retireWidget(this);
                            ProcessSync.push(this);
                            android.util.Log.i("PICKUPDEBUG",
                                    "local record OFF: cleared=" + cleared);
                            Toast.makeText(this,
                                    cleared > 0 ? "已删除 " + cleared + " 条记录" : "已关闭软件内部记录",
                                    Toast.LENGTH_SHORT).show();
                            // 速览整块要消失，直接重建最省事（与模式切换同一套做法）
                            recreate();
                        });
                    }),
                    UiKit.ghost("取消", onCancel));
            // Back/outside cancellation is the same as pressing the explicit Cancel button.
            confirmation.setOnCancelListener(d -> onCancel.run());
        });
    }

    private String todoLabel(String backend) {
        return "小米笔记 待办";
    }

    private String todoSub(String backend) {
        return "写进小米笔记的待办列表";
    }

    /**
     * 写入目标变了之后，联动其它行的可见性（v4.0.3）。
     *
     * <p>目前只有一条：「仅内部记录」（不写任何系统待办）时隐藏「写入格式」——
     * 那个模板只决定**写进待办的文字长什么样**，不写待办了，留着一张
     * 点了没效果的卡片只会让人困惑。
     */
    private void applyBackendDependentUi() {
        boolean noTodo = NotesBackend.todoTargets(this).isEmpty();
        if (tplCardRef != null) {
            // 0.4.0：首页只放包裹记录，写入格式卡常驻隐藏
            tplCardRef.setVisibility(View.GONE);
        }
    }

    /**
     * v4.6：就地重建「落点配置」右侧的值视图。
     *
     * 该行右侧不是单个 TextView，而是「自动/手动 · 目标名」的组合 View，
     * 无法靠 setText 更新，只能把它从父容器里换掉。
     */
    private void refreshBackendValue() {
        if (backendRowRef == null || backendValueHolder == null) return;
        View fresh = buildBackendValueView();
        // 组合 View 是 backendAcc 里的子项，用新的替换旧的
        backendValueHolder.removeAllViews();
        backendValueHolder.addView(fresh);
    }

    /**
     * 写入目标的摘要文案（v4.0.3 第二轮）。
     *
     * <p>两处落点的组合只有三种形态：
     * 「小米笔记待办 · 内部记录」「日历待办 + 便签 · 内部记录」「仅内部记录」。
     * 不写待办时用「仅」开头，是为了让「我只想让 App 自己记着」一眼可辨。
     */
    private String backendLabel() {
        java.util.List<String> targets = NotesBackend.todoTargets(this);
        boolean local = NotesBackend.localSelected(this);
        StringBuilder sb = new StringBuilder();
        if (targets.isEmpty()) {
            return local ? "仅内部记录" : "未选择";
        }
        for (int i = 0; i < targets.size(); i++) {
            if (i > 0) sb.append(" + ");
            sb.append(shortName(targets.get(i)));
        }
        if (local) sb.append(" · 内部记录");
        return sb.toString();
    }

    private String shortName(String backend) {
        return "小米笔记待办";
    }

    /**
     * 「落点配置」右侧的值。
     *
     * <p>v4.0.3 第二轮去掉了「自动 / 手动」前缀：新模型下这两处是并列的落点，
     * 「自动识别一个后端」这个概念已经不存在了。再挂一个「自动」，
     * 用户看到「自动 · 小米笔记待办 · 内部记录」只会更困惑。
     */
    private View buildBackendValueView() {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.HORIZONTAL);
        wrap.setGravity(Gravity.CENTER_VERTICAL);

        TextView target = UiKit.text(this, backendLabel(), 13f, UiKit.INK2);
        target.setSingleLine(true);
        wrap.addView(target);
        return wrap;
    }

    /**
     * v4.5：规则库右侧的徽标。
     *
     * <p>0.16.0：规则库入口现在规则页与设置页各有一份（两处都能进，不制造
     * 「入口消失」的困惑），所以徽标也变成多份 —— 单个字段会被后建的那份
     * 覆盖，前一份就永远停在构建时的「已是最新」。这里改成列表，
     * 刷新时统一遍历。
     */
    private final java.util.List<TextView> ruleBadgeViews = new java.util.ArrayList<>();
    /** 0.16.0：规则库徽标有多份（规则页 + 设置页），统一刷新。 */
    private void setRuleBadgeText(String text) {
        for (TextView v : ruleBadgeViews) {
            if (v != null) v.setText(text);
        }
    }

    /** v4.5：手动拉取规则的节流时间戳（毫秒） */
    private long lastRuleCheckMs = 0L;
    /** v4.5：手动拉取规则的最小间隔（8 秒，防止连点） */
    private static final long RULE_CHECK_INTERVAL_MS = 8_000L;

    /**
     * v4.5：点「识别内核」手动拉取最新规则。
     *
     * 设计要点：
     *  1. 节流：8 秒内只允许触发一次，连点无效（用户要求 5–10 秒）
     *  2. 复用现成的 UpdateCenter 检查逻辑，不另写一套网络请求
     *  3. 过程中把徽标改成「检查中…」，给用户明确反馈
     *  4. 结束后恢复徽标并 Toast 结果；规则真的更新了才提示重启相关通道
     */
    private void checkRulesManually() { checkRulesManually(false); }

    /** @param force true=长按强制用云端覆盖本地（跳过版本/时间仲裁，安全检查保留） */
    private void checkRulesManually(boolean force) {
        long now = System.currentTimeMillis();
        long delta = now - lastRuleCheckMs;
        if (delta < RULE_CHECK_INTERVAL_MS) {
            // 0.8.2：节流不再静默——否则连点时界面毫无反应，看起来像“点不动”。
            long left = Math.max(1L, (RULE_CHECK_INTERVAL_MS - delta + 999L) / 1000L);
            Toast.makeText(this, "刚检查过，请 " + left + " 秒后再试", Toast.LENGTH_SHORT).show();
            return;
        }
        lastRuleCheckMs = now;

        final int before = PickupExtractor.getActiveRulesVersion();
        setRuleBadgeText("检查中…");
        Toast.makeText(this, force ? "正在强制同步云端规则…" : "正在检查规则库…",
                Toast.LENGTH_SHORT).show();

        final Context appCtx = getApplicationContext();
        new Thread(() -> {
            final int rr;
            try {
                rr = force ? UpdateCenter.fetchRulesForced(appCtx)
                        : UpdateCenter.fetchRules(appCtx);
            } catch (Throwable t) {
                runOnUiThread(() -> {
                    setRuleBadgeText("检查失败");
                    Toast.makeText(this, "规则检查失败，请检查网络后重试",
                            Toast.LENGTH_SHORT).show();
                });
                return;
            }
            final int after = PickupExtractor.getActiveRulesVersion();
            runOnUiThread(() -> {
                String label;
                String msg;
                if (rr == 1) {
                    label = "已更新";
                    msg = "规则集已更新到 v" + after + " ✓";
                } else if (rr == 2) {
                    label = "已是最新";
                    msg = force ? "云端规则已与本地一致（v" + after + "）"
                            : "规则集已是最新（v" + after + "）";
                } else if (rr == 4) {
                    label = "校验未过";
                    msg = "规则校验未通过，已拒绝更新（镜像不一致或版本不兼容）";
                } else {
                    label = "已是最新";
                    msg = "网络不可用，请检查网络后重试";
                }
                setRuleBadgeText(label);
                // 0.8.2：结果统一 Toast 说清楚——只靠徽标时，非设置页触发等于没有反馈。
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
                if (rr == 1 && after != before) rebuildUi();
            });
        }).start();
    }

    // ================================================================
    //  通知取件开关的真实可用状态（v3.1.1 逻辑原样保留）
    // ================================================================

    /**
     * 通知开关的当前状态。
     *
     * <p>v4.0.2 第八轮（来自 PR #14）：<b>不再直接读标志文件</b>。
     * App 沙箱根本进不去 /data/local/tmp（属主 shell:shell，权限 0771），
     * 旧实现每次 `f.exists()` 都是 false —— 于是<b>开关永远显示为「已关闭」</b>，
     * 哪怕通知通道其实是开着的。这正是 PR 里报的那个现象。
     *
     * <p>现在以本地偏好为准（开关每次改动都会同步写偏好，两者本来就是一起写的），
     * 再由 {@link #verifyNotiFlagIfRootReady()} 在有 root 会话时静默校对一次。
     */
    private boolean isNotiHookFlagOn() {
        return getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean("noti_hook", false);
    }

    /**
     * 有常驻 root 通道时，顺手把标志文件的真实值读回来校对（不额外唤 su）。
     *
     * <p>为什么不在页面渲染时直接跑 su：那会让用户每次打开中枢都看到一次
     * Magisk 的「已授予超级用户权限」提示——正是上一轮刚清掉的东西。
     * 这里只在「本进程已经有 root 通道」时读，属于搭便车。
     */
    private void verifyNotiFlagIfRootReady() {
        if (!RootShell.isReady()) return;
        new Thread(() -> {
            String out;
            try {
                // 0.16.0：读的必须是 NotiHook 真正读的那份。
                // 原来这里读 Repair.TARGET_DIR（应用私有 files/rt），而
                // NotiHook.readFlagFile() 读 RuntimePaths.FLAG_FILE
                // （/data/local/tmp/pickup_sqlite）。两个不同文件：
                // 开关写 A、Hook 读 B，靠 RemotePreferences 兜着才没暴露；
                // 一旦 Binder 通道不可用退回读文件，关掉抓取就会失效。
                out = RootShell.exec("cat " + RuntimePaths.FLAG_FILE + " 2>/dev/null",
                        5000);
            } catch (Throwable t) {
                return;
            }
            if (out == null) return;
            String v = out.trim();
            if (!"0".equals(v) && !"1".equals(v)) return;
            final boolean actual = "1".equals(v);
            final boolean cached = isNotiHookFlagOn();
            if (actual == cached) return;
            getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                    .putBoolean("noti_hook", actual).apply();
            runOnUiThread(() -> {
                notiSwitchOn = actual;
                if (notiSw != null) notiSw.setChecked(actual);
                renderNotiSwitchUi();
            });
            android.util.Log.i("PICKUPDEBUG", "noti flag corrected from file: " + actual);
        }, "pickup-noti-flag-verify").start();
    }

    private void toggleNotiHookFlag(boolean on) {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean("noti_hook", on).apply();
        // 0.9.4：主通道先走 RemotePreferences（Binder），文件只作为兼容兜底。
        // 原因：文件标签是 shell_data_file，system_server 读它被 SELinux 拒绝
        // （avc: denied { open } ... tclass=file），只写文件等于开关对 Hook 完全不可见，
        // 实测表现为每条通知都停在「GD 总开关关」。
        if (NotiSources.pushEnabledRemote(on)) {
            android.util.Log.i("PICKUPDEBUG", "noti_enabled pushed via remote prefs: " + on);
            try { ModuleReloader.reloadSystem(); } catch (Throwable ignored) { }
        }
        new Thread(() -> {
            // 0.16.0：写到 NotiHook 真正读的那份（RuntimePaths.FLAG_FILE）。
            // 原来写 Repair.TARGET_DIR（私有 files/rt），Hook 侧读的是
            // /data/local/tmp/pickup_sqlite/enable_noti_hook —— 两个文件。
            // 那份目录由 ProcessSync 建好并 chcon 成 shell_data_file，
            // 所以这里只需要 echo + chmod，目录权限沿用 ProcessSync 的 0755。
            String flag = RuntimePaths.FLAG_FILE;
            try {
                // 写完立刻回读：写入失败（没 root / 被拒绝）时不留「界面显示开着、
                // 实际没生效」的假象。回读结果同时作为界面的真实状态。
                String[] r = Diagnostics.suExecPublic("mkdir -p " + RuntimePaths.SYNC_DIR + "; "
                        + "echo " + (on ? "1" : "0") + " > " + flag + "; chmod 644 " + flag
                        + ProcessSync.readableConfigCommand(flag)
                        + "; cat " + flag + " 2>/dev/null", 15);
                String v = r != null && r.length > 0 && r[0] != null ? r[0].trim() : "";
                boolean actual = v.contains("1") && !v.contains("0");
                if (!v.isEmpty() && actual != on) {
                    getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                            .putBoolean("noti_hook", actual).apply();
                    runOnUiThread(() -> {
                        notiSwitchOn = actual;
                        if (notiSw != null) notiSw.setChecked(actual);
                        renderNotiSwitchUi();
                    });
                }
            } catch (Throwable ignored) { }
        }).start();
    }

    /**
     * 后台核对 LSPosed 作用域里有没有勾框架那一项（系统框架 system / 旧版 Android 系统 android）。
     *
     * 复用现成能力，不自己重写查库逻辑：Diagnostics.checkScope 内部就是调
     * Repair.lsposedStatus(ctx)（root 跑 sqlite3 读 /data/adb/lspd/config/modules_config.db），
     * 但它是 private 且需要先知道 root 是否可用；这里直接用底层的公开方法
     * Repair.lsposedStatus，拿它已经算好的 missingScope 即可。
     *
     * 取舍（简化版）：**只在开关为「已开启」时才查**——
     *  ① 作用域检查要 root + sqlite3，约 2-5 秒，不能同步跑在按钮初始化里（界面必须秒开）；
     *  ② 开关默认关闭，对绝大多数用户这次查库毫无意义，白白多一次 su；
     *  ③ 「缺 android」这个结论只在开关打开时才有意义，关着时按钮本来就显示「已关闭」。
     * 另外：配置库读不到（没 root / 没装 LSPosed）或模块未启用时不下结论，
     * 保持标志文件的原始显示——这两种情况由上方「🔍 排查问题」向导负责。
     *
     * @param force true=忽略节流强制复查（开关刚被切换时用）
     */
    /**
     * 通知作用域检查。
     *
     * <p>v4.0.1：这一步要读 LSPosed 配置库，走的是 su ——于是每次回到前台
     * 都会触发一次 Magisk 的「已授予超级用户权限」提示。
     * 用户反馈这个提示「没有价值、没有意义」。
     *
     * <p>改法：默认<b>不自动检查</b>。它要回答的是「捕获能不能用」，
     * 而这个问题的答案在用户打开「捕获」页时才有意义——
     * 所以改成：进入那一页时才查一次（并缓存结果），
     * 以及用户主动打开通知开关时才查。
     */
    private void checkNotiHookScopeAsync(boolean force) {
        long now = System.currentTimeMillis();
        if (!force && now - lastNotiScopeCheck < NOTI_SCOPE_CHECK_INTERVAL) return;
        lastNotiScopeCheck = now;
        if (!notiSwitchOn) {
            notiScopeBlocked = null;
            renderNotiSwitchUi();
            return;
        }
        new Thread(() -> {
            boolean blocked = false;
            try {
                blocked = androidMissingFromScope(Repair.lsposedStatus(this));
            } catch (Throwable ignored) { }
            final boolean b = blocked;
            runOnUiThread(() -> {
                notiScopeBlocked = b;
                renderNotiSwitchUi();
                if (b) Toast.makeText(this, NOTI_SCOPE_TOAST, Toast.LENGTH_LONG).show();
            });
        }).start();
    }

    private boolean androidMissingFromScope(Repair.LsposedStatus st) {
        if (st == null) return false;
        if (!st.dbReadable || !st.moduleEnabled) return false;
        if (st.missingScope == null) return false;
        for (String p : st.missingScope.split("[、,，]")) {
            if ("android".equals(p.trim())) return true;
        }
        return false;
    }

    // ================================================================
    //  体检（速览状态卡 + 清单）
    // ================================================================

    private void refreshHealth() {
        refreshHealth(false);
    }

    /**
     * 体检分两级（v4.0.1）。
     *
     * <p><b>轻量体检</b>（默认，自动跑）：只查不需要 root 的两项
     * （LSPosed 注入 + 通知权限），<b>完全不调 su</b>，所以不会触发
     * Magisk 的「已授予超级用户权限」提示框。
     *
     * <p><b>完整体检</b>（需用户主动触发）：包含 root 授权、作用域、
     * sqlite3 部署、待办库访问——这些都要 su，会弹授权框。
     * 由用户长按状态卡或点清单里的「重新体检」触发。
     *
     * <p>为什么这么分：用户反馈「每次打开软件都弹超级用户授权提示，
     * 这信息没有价值、没有意义，因为我本身都已经一切正常了」。
     * 确实如此——环境正常时这个框提供不了任何信息，只是噪音。
     * 所以默认不再自动跑；真出问题时，用户主动点一下就能看到完整诊断。
     */
    private void refreshHealth(boolean force) {
        // 体检入口已迁入「设置 → 工具」，首页只保留包裹记录。
        if (heroCard == null || heroTitle == null || heroSub == null || heroIcon == null
                || checklistCard == null || checklistBox == null || deployBtn == null
                || troubleshootBtn == null) return;
        // v4.0.2 第三轮：手动点的体检，跑完后清单保持展开（结果留在眼前）
        healthManual = force;
        if (!force && lastHealthChecks != null
                && System.currentTimeMillis() - lastHealthAt < HEALTH_CACHE_TTL) {
            renderHealth(lastHealthChecks, lastHealthOk, lastHealthDeploy, lastHealthErr);
            return;
        }
        heroTitle.setText("正在检查…");
        heroSub.setText(force ? "完整体检需要 root 授权，约需 2-5 秒" : "快速检查，不触发 root 授权");
        heroIcon.setImageResource(R.drawable.ic_check);
        heroCard.setBackground(UiKit.bg(P.hero, this, 18));
        heroIcon.setColorFilter(P.heroInk, android.graphics.PorterDuff.Mode.SRC_IN);
        heroTitle.setTextColor(P.heroInk);
        heroSub.setTextColor(P.heroSubInk);
        // 手动体检时不要收起清单（用户正在看这一块）
        checklistCard.setVisibility(View.GONE);   // 0.4.0：首页只放包裹记录
        deployBtn.setVisibility(View.GONE);
        troubleshootBtn.setVisibility(View.GONE);

        final boolean full = force;
        new Thread(() -> {
            List<Diagnostics.Check> checks;
            boolean needDeploy = false;
            boolean allOk = true;
            String err = null;
            try {
                // force=false → 轻量体检（不碰 su）；force=true → 完整体检
                checks = full ? Diagnostics.healthCheck(this)
                        : Diagnostics.lightHealthCheck(this);
                for (Diagnostics.Check c : checks) {
                    if (!c.ok) allOk = false;
                    if ("sqlite3 部署".equals(c.title) && !c.ok
                            && c.detail != null && c.detail.contains("一键部署")) {
                        needDeploy = true;
                    }
                }
            } catch (Throwable t) {
                checks = null;
                allOk = false;
                err = String.valueOf(t.getMessage());
            }
            // 完整体检刚用过 root（常驻通道已建立）：
            // 顺手把跨进程配置快照同步出去、并把旧版本留在 /data/local/tmp 的
            // sqlite3 + 依赖库清掉 —— 这两件事都不再额外唤 su，不会再弹授权框。
            if (full) {
                try { ProcessSync.flushIfReady(this); } catch (Throwable ignored) { }
                try { Repair.autoCleanupLegacyOnce(this); } catch (Throwable ignored) { }
            }
            final List<Diagnostics.Check> cs = checks;
            final boolean show = needDeploy, ok = allOk;
            final String errMsg = err;
            lastHealthChecks = cs;
            lastHealthOk = ok;
            lastHealthDeploy = show;
            lastHealthErr = errMsg;
            lastHealthAt = System.currentTimeMillis();
            lastHealthFull = full;
            runOnUiThread(() -> renderHealth(cs, ok, show, errMsg, full));
        }).start();
    }

    private void renderHealth(List<Diagnostics.Check> checks, boolean allOk, boolean needDeploy,
                              String err) {
        renderHealth(checks, allOk, needDeploy, err, lastHealthFull);
    }

    /**
     * @param full true = 完整体检结果；false = 轻量体检结果（2 项）。
     */
    private void renderHealth(List<Diagnostics.Check> checks, boolean allOk, boolean needDeploy,
                              String err, boolean full) {
        healthAllOk = allOk;
        int failed = 0;
        if (checks != null) for (Diagnostics.Check c : checks) if (!c.ok) failed++;
        int total = checks == null ? 0 : checks.size();

        if (err != null) {
            heroTitle.setText("体检异常");
            heroSub.setText(err);
            heroIcon.setImageResource(R.drawable.ic_alert);
            heroCard.setBackground(UiKit.bg(P.heroWarn, this, 18));
            heroIcon.setColorFilter(P.heroWarnInk, android.graphics.PorterDuff.Mode.SRC_IN);
            heroTitle.setTextColor(P.heroWarnInk);
            heroSub.setTextColor(P.heroWarnSubInk);
        } else if (allOk) {
            heroTitle.setText("一切正常 · 已激活");
            if (full) {
                // 项数不再写死：体检项增加时（这轮加了「配置快照」）文案会自己跟上，
                // 否则会出现「清单里 7 项、副标题说 6 项」这种自相矛盾。
                int n = checks == null ? 0 : checks.size();
                heroSub.setText(n > 0
                        ? "LSPosed 已注入 · " + n + " 项体检全部通过"
                        : "LSPosed 已注入 · 体检全部通过");
            } else {
                // v4.0.2：轻量体检只覆盖 2 项，措辞必须准确——
                // 说「全部通过」会让用户以为跑过完整检测，那是骗人。
                //
                // v4.0.2 第三轮：点击语义变了（现在是展开清单，不是跑体检），
                // 文案跟着改，否则会误导用户以为点一下就会弹 root 授权。
                heroSub.setText("LSPosed 已注入 · 点此查看校验清单");
                heroSub.setMaxLines(1);
                heroSub.setEllipsize(android.text.TextUtils.TruncateAt.END);
            }
            heroIcon.setImageResource(R.drawable.ic_check);
            heroCard.setBackground(UiKit.bg(P.hero, this, 18));
            heroIcon.setColorFilter(P.heroInk, android.graphics.PorterDuff.Mode.SRC_IN);
            heroTitle.setTextColor(P.heroInk);
            heroSub.setTextColor(P.heroSubInk);
        } else {
            heroTitle.setText(failed + " 项待处理");
            heroSub.setText("体检 " + (total - failed) + "/" + total + " 通过 · 点此查看清单");
            heroIcon.setImageResource(R.drawable.ic_alert);
            heroCard.setBackground(UiKit.bg(P.heroWarn, this, 18));
            heroIcon.setColorFilter(P.heroWarnInk, android.graphics.PorterDuff.Mode.SRC_IN);
            heroTitle.setTextColor(P.heroWarnInk);
            heroSub.setTextColor(P.heroWarnSubInk);
        }

        // 清单
        checklistBox.removeAllViews();
        if (checks != null) {
            for (int i = 0; i < checks.size(); i++) {
                Diagnostics.Check c = checks.get(i);
                if (i > 0) checklistBox.addView(UiKit.divider(this, P));
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(0, dp(11), 0, dp(11));
                ImageView dot = UiKit.icon(this, c.ok ? R.drawable.ic_check : R.drawable.ic_x, 21,
                        UiKit.inkOn(c.ok ? UiKit.OK : UiKit.DANGER));
                dot.setBackground(UiKit.bg(c.ok ? UiKit.OK : UiKit.DANGER, this, 999));
                dot.setPadding(dp(4), dp(4), dp(4), dp(4));
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(21), dp(21));
                dlp.setMargins(0, 0, dp(11), 0);
                dot.setLayoutParams(dlp);
                row.addView(dot);
                row.addView(UiKit.text(this, c.title, 14f, UiKit.INK2),
                        new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                // v4.0.1：只显示结论（通过 / 未通过），具体原因交给「排查问题向导」——
                // 长错误串塞在清单里既难读，也和绿色通过的排版不一致
                TextView why = UiKit.text(this, c.ok ? "通过" : "未通过", 12f,
                        c.ok ? UiKit.INK3 : UiKit.DANGER);
                why.setGravity(Gravity.END);
                row.addView(why);
                checklistBox.addView(row);
            }
        }
        // 全绿时默认收起清单（点状态卡可展开）；异常时强制展开，不让红字被藏起来。
        // v4.0.2 第三轮：手动点「点击体检」跑完体检后，清单要保持展开——
        // 用户刚点的按钮，结果应该留在眼前，而不是又缩回去。
        checklistCard.setVisibility(View.GONE);   // 0.4.0：首页只放包裹记录
        deployBtn.setVisibility(needDeploy ? View.VISIBLE : View.GONE);
        // 「进入诊断向导」始终保留：状态正常时用户也可能想主动做一次深度排查。
        troubleshootBtn.setVisibility(View.VISIBLE);
        if (healthBtn != null) {
            healthBtn.setEnabled(true);
            healthBtn.setText("点击体检（完整校验，含 root）");
        }
    }

    /**
     * 点状态卡：展开 / 收起校验清单。
     *
     * <p>v4.0.2 第三轮恢复的行为——原先点一下就跑完整体检，
     * 用户反馈「正常情况下一切都正常，不用整天体检」，
     * 所以改成只展开清单，完整体检由清单里的「点击体检」手动触发。
     */
    private void toggleChecklist() {
        if (checklistCard == null) return;
        boolean show = checklistCard.getVisibility() != View.VISIBLE;
        checklistCard.setVisibility(View.GONE);   // 0.4.0：首页只放包裹记录
    }

    /** 设置内的配置入口；权限行负责跳转对应管理器或系统设置。 */
    /** 0.14.0：打开配置清单页（替代原来的一次性「开始配置」弹窗）。 */
    private void openSetupChecklist() {
        try {
            startActivity(new Intent(this, SetupChecklistActivity.class));
        } catch (Throwable t) {
            Toast.makeText(this, "打开配置清单失败：" + t.getMessage(),
                    Toast.LENGTH_LONG).show();
        }
    }

    private void showSetupGuide() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(false);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.addView(UiKit.text(this,
                "按需完成以下设置。点每一项可直接打开对应的管理器或系统设置；设置完成后回到这里继续。",
                13f, UiKit.INK2));
        content.addView(UiKit.spacer(this, 10));

        addSetupAction(content, R.drawable.ic_shield, "启用模块与配置作用域",
                "打开 LSPosed，启用 HyperPickup 并勾选所需系统/短信/电话作用域",
                this::openLsposedManager);
        addSetupDivider(content);
        addSetupAction(content, R.drawable.ic_shield, "授予 HyperPickup Root",
                "打开 KernelSU / Magisk 管理器，在超级用户列表允许本应用",
                this::openRootManager);
        addSetupDivider(content);
        addSetupAction(content, R.drawable.ic_bell, "通知权限",
                "打开 HyperPickup 的系统通知权限设置",
                this::openNotificationSettings);
        addSetupDivider(content);
        addSetupAction(content, R.drawable.ic_rocket, "部署 sqlite3",
                "补齐写入待办所需组件（已部署时可跳过）",
                this::deploySqlite3);
        addSetupDivider(content);
        addSetupAction(content, R.drawable.ic_target, "写入目标",
                backendToolSub(), this::showBackendPicker);
        addSetupDivider(content);
        addSetupAction(content, R.drawable.ic_flask, "测试识别与写入",
                "打开链路测试验证短信 → 识别 → 写入",
                this::precheckThenOpenChainTest);
        scroll.addView(content);
        // 0.12.3：内容区高度从 24% 提到 88%，原来只显示前 4 项。
        UiKit.dialog(this, P, R.drawable.ic_rocket, "开始配置",
                null, scroll, 88,
                UiKit.primary("完成", null),
                UiKit.ghost("检查状态", this::runTroubleshoot)).show();
    }

    private void addSetupAction(LinearLayout parent, int icon, String title, String subtitle,
                                Runnable action) {
        LinearLayout row = toolRow(icon, title, subtitle, v -> action.run());
        parent.addView(row);
    }

    private void addSetupDivider(LinearLayout parent) {
        parent.addView(UiKit.divider(this, P));
    }

    /** 打开 KernelSU/Magisk 等已安装的 Root 管理器。 */
    private void openRootManager() {
        String[] packages = {
                "me.weishu.kernelsu", "com.rifsxd.ksunext", "io.github.rifsxd.ksunext",
                "com.topjohnwu.magisk"
        };
        for (String pkg : packages) {
            try {
                Intent launch = getPackageManager().getLaunchIntentForPackage(pkg);
                if (launch != null) {
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(launch);
                    return;
                }
            } catch (Throwable ignored) { }
        }
        Toast.makeText(this,
                "未找到 Root 管理器入口。请打开设备上的 KernelSU/Magisk 应用，在「超级用户」中允许 HyperPickup。",
                Toast.LENGTH_LONG).show();
    }

    /** 跳转到系统的本应用通知权限页；旧系统回退到应用详情页。 */
    private void openNotificationSettings() {
        try {
            Intent i = new Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS);
            i.putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, getPackageName());
            startActivity(i);
        } catch (Throwable t) {
            try {
                Intent i = new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + getPackageName()));
                startActivity(i);
            } catch (Throwable ignored) {
                Toast.makeText(this, "无法打开系统应用设置", Toast.LENGTH_SHORT).show();
            }
        }
    }

    // ================================================================
    //  用户规则卡片 / 通知与意图处理 / 反馈
    // ================================================================

    private String userRuleSummary() {
        try {
            boolean on = UserRules.isEnabled(this);
            int total = UserRules.loadAll(this).size();
            int enabled = 0;
            for (UserRules.Rule r : UserRules.loadAll(this)) if (r.enabled) enabled++;
            if (total == 0) return "还没有自建规则 · 点此新建";
            return "共 " + total + " 条，已启用 " + enabled + " 条｜" + (on ? "已开启" : "已关闭");
        } catch (Throwable t) {
            return "为自家驿站 / 学校自提柜写专属提取规则";
        }
    }

    private void refreshUserRuleCard() {
        if (urSubView == null) return;
        try {
            boolean on = UserRules.isEnabled(this);
            int total = UserRules.loadAll(this).size();
            urSubView.setText(userRuleSummary());
            urBadgeView.setText(on ? "已启用" : "未启用");
            urBadgeView.setBackground(UiKit.bg(on ? UiKit.OK_SOFT : P.muteBg, this, 999));
            urBadgeView.setTextColor(on ? UiKit.OK : P.muteInk);
            if (total == 0) urBadgeView.setText("0 条");
        } catch (Throwable ignored) { }
    }

    private void openUserRules() {
        try {
            startActivity(new Intent(this, UserRulesActivity.class));
        } catch (Throwable t) {
            Toast.makeText(this, "打开失败：" + t.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        // v4.2.1：长按图标的「添加小部件」快捷方式。桌面若复用了已有的任务，
        // 走的是 onNewIntent 而不是 onCreate —— 两条路都要接住。
        setIntent(intent);
        if (intent != null && WidgetPin.ACTION_ADD_WIDGET.equals(intent.getAction())) {
            try {
                startActivity(new Intent(this, WidgetSettingsActivity.class)
                        .putExtra(WidgetPin.EXTRA_AUTO_PIN, true));
            } catch (Throwable ignored) { }
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (!uiReady) return;
        if (pickupListener == null) {
            pickupListener = this::refreshPickupCard;
        }
        PickupRepository.addChangeListener(pickupListener);
    }

    @Override
    protected void onStop() {
        if (uiReady) {
            PickupRepository.removeChangeListener(pickupListener);
        }
        super.onStop();
    }

    /** 4.0：导出/导入走系统文件选择器，结果交给 RecordManager 处理 */
    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_WALLPAPER) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                applyWallpaper(data.getData());
            }
            return;
        }
        recordManager.onActivityResult(requestCode, resultCode, data);
    }

    /** 打开系统文件选择器挑一张背景图 */
    private void pickWallpaper() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("image/*");
        try {
            startActivityForResult(i, REQ_PICK_WALLPAPER);
        } catch (Throwable t) {
            Toast.makeText(this, "没有可用的图片选择器", Toast.LENGTH_SHORT).show();
        }
    }

    /** 导入选中的图片；失败时保留原背景并说明原因 */
    private void applyWallpaper(android.net.Uri uri) {
        try {
            UiKit.importWallpaper(this, uri);
            Toast.makeText(this, "背景图片已更新", Toast.LENGTH_SHORT).show();
            rebuildUi();
        } catch (Throwable t) {
            String msg = t.getMessage() == null ? "读取失败" : t.getMessage();
            Toast.makeText(this, "背景图设置失败：" + msg, Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onDestroy() {
        // 静态监听表不能留 Activity 引用，否则重建时旧界面会被一起回调。
        if (scopeConnectCb != null) ScopeRequester.removeConnectListener(scopeConnectCb);
        scopeConnectCb = null;
        super.onDestroy();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 0.8.6：框架递 Binder 是异步的，通常晚于界面构建；这里补刷一次，
        // 免得用户看到「通道未连接」而实际已连上。
        refreshScopeRow();
        // 首启模式选择 / 简洁模式跳转时没有建界面，此时不能碰任何视图
        if (!uiReady) return;
        // v4.0.2：启动时自动清理过期记录。
        // 用户原话：「如果中枢的过期时间是 90 天，那么过了日期应该立马就被清理掉，
        // 不需要我再点击管理并选择『立刻清理已过期的记录』」。
        // 所以保留期必须真的自动生效——用户不点按钮，记录也会按期消失。
        PickupRepository.get(this).autoPurgeAsync(this);
        // v4.0.6：进 App 顺手刷一次桌面组件。
        // 组件原先只在「数据经 Room 写入成功后」刷新；库被别的途径改过、
        // 或某次刷新回调丢了，组件就会停在旧快照上（真机上出现过：库里已删的码
        // 还挂在组件第一行）。这条刷新很便宜，相当于给组件一个自愈机会。
        PickupWidgetProvider.refreshAsync(this);
        maybeGuideMissingScope();
        refreshPickupCard();
        refreshHealth();
        notiSwitchOn = isNotiHookFlagOn();
        verifyNotiFlagIfRootReady();
        if (notiSw != null) notiSw.setChecked(notiSwitchOn, false);
        renderNotiSwitchUi();
        // v4.0.1：不再在这里自动查 LSPosed 作用域——那一步要走 su，
        // 会触发 Magisk 的「已授予超级用户权限」提示，用户明确表示这提示没有意义。
        // 改为进入「捕获」页时才查一次（那时这个信息才有价值）。
        if (currentTab == 2) {
            checkNotiHookScopeAsync(false);
        }
        UpdateCenter.maybeCheck(this);
        refreshUserRuleCard();
    }

    /** v2.8.0：漏抓盲区档案（菜单入口 → 现在挂在「规则 → 工具」） */
    /**
     * 漏抓盲区档案详情。
     *
     * @param onCleared 清空成功后的回调。外层那一行显示的「当前 N 条」是
     *                  构建时算好的静态文字，清空后必须靠这个回调就地更新——
     *                  外层页面不能 recreate（会把本对话框一起销毁，
     *                  用户点完「确认清空」会莫名其妙回到上一页）。
     */
    /** 0.5.0：用户自配 OpenAI-compatible AI 设置。Key 保存在本机 Keystore 加密区。 */
    private void showAiSettingsDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        TextView explain = UiKit.text(this,
                "只在你手动点「AI 分析」时，把所选漏抓短信发到下方配置的服务。"
                        + "AI 结果只生成待审核规则草稿；必须通过本地样本自测才可保存。",
                12f, UiKit.INK3);
        explain.setLineSpacing(dp(2), 1f);
        box.addView(explain);

        final boolean[] enableAi = { AiRuleAssistant.isEnabled(this) };
        UiKit.Switch enabledSwitch = new UiKit.Switch(this, P, enableAi[0]);
        enabledSwitch.setOnToggle(on -> enableAi[0] = on);
        box.addView(UiKit.row(this, P, R.drawable.ic_check, "启用 AI 分析",
                "关闭后保留配置，但不会发送请求", enabledSwitch));

        EditText endpoint = new EditText(this);
        endpoint.setSingleLine(true);
        endpoint.setText(AiRuleAssistant.endpoint(this));
        endpoint.setHint("HTTPS Chat Completions URL");
        endpoint.setTextSize(13f);
        endpoint.setTextColor(UiKit.INK);
        box.addView(labelField("接口地址", endpoint));

        EditText model = new EditText(this);
        model.setSingleLine(true);
        model.setText(AiRuleAssistant.model(this));
        model.setHint("填写服务商支持的模型名");
        model.setTextSize(13f);
        model.setTextColor(UiKit.INK);
        box.addView(labelField("模型", model));

        EditText key = new EditText(this);
        key.setSingleLine(true);
        key.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        key.setHint(AiRuleAssistant.isConfigured(this) ? "已保存（留空保持原 Key）" : "API Key");
        key.setTextSize(13f);
        key.setTextColor(UiKit.INK);
        box.addView(labelField("API Key（本机 Keystore 加密）", key));

        UiKit.dialog(this, P, R.drawable.ic_rules, "AI 补漏识别", null, box, 0,
                UiKit.primary("保存设置", () -> {
                    try {
                        AiRuleAssistant.save(this, enableAi[0],
                                endpoint.getText().toString(), model.getText().toString(),
                                key.getText().toString());
                        Toast.makeText(this, enableAi[0] ? "AI 补漏识别已启用；分析前会先让你确认发送样本"
                                        : "AI 已关闭，配置保留在本机",
                                Toast.LENGTH_LONG).show();
                    } catch (Throwable t) {
                        Toast.makeText(this, "保存失败：" + t.getMessage(), Toast.LENGTH_LONG).show();
                    }
                }),
                UiKit.ghost("清除配置", () -> {
                    AiRuleAssistant.clear(this);
                    Toast.makeText(this, "AI 配置与本机加密 Key 已清除", Toast.LENGTH_SHORT).show();
                }),
                UiKit.ghost("取消", null));
    }

    private View labelField(String label, EditText field) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView title = UiKit.text(this, label, 12f, UiKit.INK2);
        title.setPadding(0, dp(10), 0, dp(2));
        col.addView(title);
        col.addView(field);
        return col;
    }

    // ==================== 0.8.6：libxposed service 通道补作用域 ====================

    /** 「补全作用域」行副标题：通道状态 + 还缺几项。 */
    private String scopeRowSubtext() {
        if (scopeRequester == null) return "通道未初始化 · 重开应用或重启手机后再试";
        if (!scopeRequester.isConnected()) {
            return "通道未连接 · 确认 LSPosed 已启用本模块后重启手机";
        }
        String fw = scopeRequester.frameworkDesc();
        List<String> missing = scopeRequester.missingScope();
        if (missing.isEmpty()) return "已连接 " + fw + " · 6 项作用域齐全";
        return "已连接 " + fw + " · 缺 " + missing.size() + " 项，点击补全";
    }

    /** 点「补全作用域」：先确认，再经框架侧请求。 */
    private void confirmRequestScope() {
        // 0.9.0：补全作用域不改开关，但顺手校验一次轻量开关文件是否与
        // SharedPreferences 一致——升级上来的用户第一次进来可能还没有这个文件，
        // 而 Hook 进程侧只会按「文件不存在 → 沿用快照」处理，容易长期停在旧值。
        try { HookTargets.writeQuickHookOff(HookTargets.disabledCsv(this)); }
        catch (Throwable ignored) { }
        if (scopeRequester == null) {
            Toast.makeText(this, "通道未初始化，重开应用再试", Toast.LENGTH_LONG).show();
            return;
        }
        if (!scopeRequester.isConnected()) {
            UiKit.dialog(this, P, R.drawable.ic_alert, "通道未连接",
                    "没收到框架侧递来的 IXposedService。请确认：\n"
                            + "1）已安装 LSPosed 并启用 HyperPickup 模块；\n"
                            + "2）改动模块后重启过手机；\n"
                            + "3）作用域里至少勾了「系统框架」。\n\n"
                            + "都确认后重开本应用，这一行会变成「已连接」。",
                    null, UiKit.primary("重新检测", () -> {
                        if (scopeRequester != null) scopeRequester.init();
                        refreshScopeRow();
                        Toast.makeText(this, scopeRowSubtext(), Toast.LENGTH_LONG).show();
                    }), UiKit.ghost("返回", null));
            return;
        }
        List<String> missing = scopeRequester.missingScope();
        if (missing.isEmpty()) {
            Toast.makeText(this, "6 项作用域已齐全，无需补全", Toast.LENGTH_SHORT).show();
            refreshScopeRow();
            return;
        }
        StringBuilder sb = new StringBuilder();
        sb.append("将通过 LSPosed 官方通道请求补上这 ").append(missing.size()).append(" 项：\n\n");
        for (String p : missing) sb.append("· ").append(scopeLabel(p)).append("\n");
        sb.append("\n框架会弹出授权确认；授权后需重启对应进程（或重启手机）才生效。");
        UiKit.dialog(this, P, R.drawable.ic_target, "补全作用域", sb.toString(), null,
                UiKit.primary("请求补全", this::doRequestScope),
                UiKit.ghost("取消", null));
    }

    private void doRequestScope() {
        final ScopeRequester req = scopeRequester;
        if (req == null) return;
        Toast.makeText(this, "已向框架侧提交请求…", Toast.LENGTH_SHORT).show();
        req.requestMissing(new ScopeRequester.Callback() {
            @Override
            public void onDone(List<String> approved, List<String> missing) {
                refreshScopeRow();
                if (approved.isEmpty() && missing.isEmpty()) {
                    Toast.makeText(LauncherActivity.this, "作用域已齐全", Toast.LENGTH_SHORT).show();
                    return;
                }
                String msg = "已授权 " + approved.size() + " 项";
                if (!missing.isEmpty()) msg += "，仍缺 " + missing.size() + " 项：" + joinPkg(missing);
                msg += "。重启手机后 Hook 才会对这些进程生效。";
                UiKit.dialog(LauncherActivity.this, P, R.drawable.ic_check, "作用域已更新", msg,
                        null, UiKit.primary("知道了", null));
            }

            @Override
            public void onFailed(String reason) {
                refreshScopeRow();
                UiKit.dialog(LauncherActivity.this, P, R.drawable.ic_alert, "补全没成功",
                        reason + "\n\n可改用 root 直写方案（先备份、可回滚），或到 LSPosed 里手动勾选。",
                        null, UiKit.ghost("知道了", null));
            }

            @Override
            public void onUnavailable(String reason) {
                refreshScopeRow();
                Toast.makeText(LauncherActivity.this, reason, Toast.LENGTH_LONG).show();
            }
        });
    }

    /** 请求回来后刷新那一行副标题（页面已重建则忽略）。 */
    private void refreshScopeRow() {
        if (scopeRowSub != null && scopeRowSub.getParent() != null) {
            scopeRowSub.setText(scopeRowSubtext());
        }
    }

    // ==================== 0.8.7：Hook 目标开关与逐项生效判定 ====================

    /** 设置页那一行的副标题：开关状态 + 生效统计。 */
    /**
     * 0.9.0（P2-1）：这个副标题每次 rebuildUi 都会被调用，而
     * {@link #injectedProcesses()} 内部是 `su -c tail -n 400 <LSPosed 日志>`——
     * 设置页一进来就跑一次 root 命令，日志现在已经 700KB。
     * 加 60 秒缓存：用户真正需要新鲜值时，点进弹窗会强制刷新（见下方 invalidate）。
     */
    private String hookTargetsSubCached;
    private long hookTargetsSubAt;

    private String hookTargetsSub() {
        long now = System.currentTimeMillis();
        if (hookTargetsSubCached != null && now - hookTargetsSubAt < 60_000L) {
            return hookTargetsSubCached;
        }
        try {
            List<HookStatus.Item> items = HookStatus.collect(this, injectedProcesses(), currentScope());
            hookTargetsSubCached = HookStatus.summary(items);
        } catch (Throwable t) {
            hookTargetsSubCached = "点此开关各项 Hook 目标";
        }
        hookTargetsSubAt = now;
        return hookTargetsSubCached;
    }

    /** 0.9.0：进弹窗 / 改完开关后让缓存失效，下次重建拿真实值。 */
    private void invalidateHookTargetsSub() {
        hookTargetsSubCached = null;
        hookTargetsSubAt = 0L;
    }

    /** 框架侧作用域；未连接返回 null（未知，不当作缺项）。 */
    private List<String> currentScope() {
        try {
            return scopeRequester == null ? null : scopeRequester.currentScope();
        } catch (Throwable t) {
            return null;
        }
    }

    /** 从 LSPosed 日志里读已注入进程；读不到返回 null（未知）。 */
    private List<String> injectedProcesses() {
        try {
            return Diagnostics.injectedPackages();
        } catch (Throwable t) {
            return null;
        }
    }

    /** 「Hook 目标」页：逐项开关 + 生效状态 + 自定义包名。 */
    private void showHookTargetsDialog() {
        // 0.9.0（P2-1）：进弹窗要真实数据，绕过 sub 的 60 秒缓存。
        invalidateHookTargetsSub();
        // 开关后要重开一次弹窗：rebuildUi() 只重建主界面，
        // 弹窗里各行的 label()/副标题仍是打开那一刻的快照，用户会以为没生效。
        final android.app.Dialog[] hookDlg = new android.app.Dialog[1];
        final List<HookStatus.Item> items = HookStatus.collect(this, injectedProcesses(), currentScope());
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), 0);

        TextView explain = UiKit.text(this,
                "关闭某项 = 不再为它装 Hook，也不需要它的作用域；改完需重启对应进程才生效。\n"
                        + "「已生效」= 作用域勾了 + 进程已注入 + 最近确实处理过一次；"
                        + "「已就绪」只差最后一步。",
                12f, UiKit.INK3);
        explain.setLineSpacing(dp(2), 1f);
        box.addView(explain);

        for (final HookStatus.Item it : items) {
            boolean on = it.enabled;
            UiKit.Switch sw = new UiKit.Switch(this, P, on);
            boolean blocked = it.target.dependsOn != null && !HookTargets.isEnabled(this, it.target.dependsOn);
            sw.setEnabled(!blocked);
            sw.setOnToggle(checked -> {
                HookTargets.setEnabled(this, it.target.pkg, checked);
                // 0.9.0：开关变了，副标题缓存必须失效。
                invalidateHookTargetsSub();
                // 0.8.9：先落轻量开关文件（无需 root，立即生效），再尝试整份快照。
                HookTargets.writeQuickHookOff(HookTargets.disabledCsv(this));
                // 选项 B：先落快照，再真正让进程重走注入；快照只影响「下一次」。
                ProcessSync.push(this);
                // 待重启标记交给 HookReload 维护，别在这里无条件清掉。
                String msg = HookReload.reload(this, it.target.pkg);
                Toast.makeText(this, (checked ? "已开启 " : "已关闭 ") + it.target.name + "：" + msg,
                        Toast.LENGTH_LONG).show();
                rebuildUi();
                if (hookDlg[0] != null && hookDlg[0].isShowing()) hookDlg[0].dismiss();
                // 不能同步重开：本次点击的 UP 会落到新弹窗外部区域，
                // Dialog 默认「点外部关闭」，表现为「点一下开关，弹窗就没了」。
                // 用主线程 Handler 延到这次手势之后，再带上新状态打开。
                new android.os.Handler(android.os.Looper.getMainLooper())
                        .postDelayed(this::showHookTargetsDialog, 250);
            });
            String sub = it.sub();
            if (blocked) sub = "已随上游关闭而停用 · " + sub;
            box.addView(UiKit.row(this, P, 0, it.target.name + "  " + it.label(), sub, sw));
            box.addView(UiKit.divider(this, P));
        }

        // 自定义包名
        TextView customTitle = UiKit.text(this, "自定义包名", 12f, UiKit.INK2);
        customTitle.setPadding(0, dp(12), 0, dp(4));
        box.addView(customTitle);
        List<String> customs = HookTargets.custom(this);
        if (customs.isEmpty()) {
            box.addView(UiKit.text(this, "还没有追加。只在需要让某条链路也注入本模块时用。", 12f, UiKit.INK3));
        } else {
            for (String p : customs) {
                box.addView(customRow(p));
            }
        }

        hookDlg[0] = UiKit.dialog(this, P, R.drawable.ic_shield, "Hook 目标", null, box, 70,
                UiKit.primary("添加包名", this::promptCustomTarget),
                UiKit.ghost("恢复默认", () -> {
                    HookTargets.resetDefaults(this);
                    invalidateHookTargetsSub();
                    HookTargets.writeQuickHookOff("");
                    ProcessSync.push(this);
                    rebuildUi();
                    Toast.makeText(this, "已恢复默认：全部开启、自定义清空", Toast.LENGTH_SHORT).show();
                }),
                UiKit.ghost("关闭", null));
    }

    /** 一行自定义包名：点右侧「删除」移除。 */
    private LinearLayout customRow(final String pkg) {
        LinearLayout r = UiKit.row(this, P, 0, pkg, "自定义 · 仅请求作用域并校验注入",
                UiKit.value(this, P, "删除"));
        // 整行可点 = 一碰就删，误触代价是「配置没了还以为是别人删的」，补一次确认。
        r.setOnClickListener(v -> UiKit.dialog(this, P, R.drawable.ic_alert, "移除自定义包名",
                pkg + " 会从作用域清单里去掉；已注入的进程要重启才会断开。", null,
                UiKit.primary("移除", () -> {
                    HookTargets.removeCustom(this, pkg);
                    HookTargets.writeQuickHookOff(HookTargets.disabledCsv(this));
                    ProcessSync.push(this);
                    rebuildUi();
                    Toast.makeText(this, "已移除 " + pkg, Toast.LENGTH_SHORT).show();
                }),
                UiKit.ghost("取消", null)));
        return r;
    }

    /**
     * 添加自定义包名。
     *
     * <p>选项 C 与 D 合并落地：默认给「已安装应用列表」（D，能做名字翻译、选不错），
     * 但保留「手填包名」入口（C），任意合法包名都能存；只把手填路径上的
     * 未安装 / 系统框架两项做成一次确认，不硬禁。
     */
    private void promptCustomTarget() {
        // 0.8.8：原来是 chooser 一次性列全部已安装应用（本机 160+），
        // 既没有搜索也没有分页，翻到目标要滑很久。改成带搜索框的列表，最多显示 60 行。
        final List<HookTargets.Target> installed = HookTargets.installedTargets(this);
        if (installed.isEmpty()) {
            // HyperOS 把「列出已安装应用」做成运行时权限：未授权时 getInstalledApplications
            // 只会返回空表，界面若不解释，用户看到的就是「没有匹配的应用」——像是软件坏了。
            UiKit.dialog(this, P, R.drawable.ic_alert, "读不到已安装应用",
                    "系统需要「获取已安装的应用信息」权限才能列出应用。\n"
                            + "到 系统设置 → 应用 → HyperPickup → 权限 里允许后再试；\n"
                            + "也可以直接手动输入包名。", null,
                    UiKit.primary("手动输入", this::promptCustomTargetManual),
                    UiKit.ghost("取消", null));
            return;
        }
        final android.app.Dialog[] picker = new android.app.Dialog[1];

        EditText search = new EditText(this);
        search.setSingleLine(true);
        search.setHint("搜索应用名或包名");
        search.setTextSize(13f);
        search.setTextColor(UiKit.INK);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        box.addView(labelField("搜索", search));

        final LinearLayout listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        box.addView(listBox);

        final Runnable[] rebuild = new Runnable[1];
        rebuild[0] = () -> {
            listBox.removeAllViews();
            String q = search.getText().toString().trim().toLowerCase(java.util.Locale.ROOT);
            int shown = 0;
            for (final HookTargets.Target t : installed) {
                if (!q.isEmpty()
                        && !t.name.toLowerCase(java.util.Locale.ROOT).contains(q)
                        && !t.pkg.toLowerCase(java.util.Locale.ROOT).contains(q)) continue;
                if (shown++ >= 60) {
                    listBox.addView(UiKit.text(this, "已显示前 60 项，继续输入可缩小范围", 11.5f, UiKit.INK3));
                    break;
                }
                LinearLayout row = UiKit.row(this, P, 0, t.name, t.pkg, UiKit.value(this, P, "添加"));
                row.setOnClickListener(v -> {
                    if (picker[0] != null && picker[0].isShowing()) picker[0].dismiss();
                    commitCustomTarget(t.pkg, true);
                });
                listBox.addView(row);
                listBox.addView(UiKit.divider(this, P));
            }
            if (shown == 0) {
                listBox.addView(UiKit.text(this, "没有匹配的应用", 12f, UiKit.INK3));
            }
        };
        rebuild[0].run();

        search.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { rebuild[0].run(); }
            @Override public void afterTextChanged(android.text.Editable s) { }
        });

        picker[0] = UiKit.dialog(this, P, R.drawable.ic_target, "选择应用", null, box, 70,
                UiKit.ghost("手动输入包名", this::promptCustomTargetManual),
                UiKit.ghost("取消", null));
    }

    /** 手填路径（C）：任意包名，只做格式校验。 */
    private void promptCustomTargetManual() {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setHint("例如 com.example.app");
        input.setTextSize(13f);
        input.setTextColor(UiKit.INK);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        box.addView(labelField("包名", input));
        box.addView(UiKit.text(this,
                "只做格式校验，不要求已安装；写错不会崩，但也不会有任何效果。"
                        + "自定义项只参与「作用域 + 注入校验」，日志里会出现 SCOPE-NOT-TARGET。",
                11.5f, UiKit.INK3));
        UiKit.dialog(this, P, R.drawable.ic_target, "手动输入包名", null, box, 0,
                UiKit.keepOpen("添加", () -> {
                    commitCustomTarget(input.getText().toString().trim(), true);
                }),
                UiKit.ghost("取消", null));
    }

    /**
     * 落库前按 precheck 分流。
     *
     * @param allowWarn true = 手填路径，未安装/系统框架给一次确认；false = 列表选择，直接落
     */
    private void commitCustomTarget(final String p, boolean allowWarn) {
        int code = HookTargets.precheck(this, p);
        if (code == HookTargets.Verdict.OK) {
            doAddCustom(p);
            return;
        }
        String msg = HookTargets.Verdict.message(code, p);
        if (!allowWarn || code == HookTargets.Verdict.BAD_FORMAT
                || code == HookTargets.Verdict.SELF
                || code == HookTargets.Verdict.DUPLICATE
                || code == HookTargets.Verdict.LIMIT) {
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
            return;
        }
        // NOT_INSTALLED / FORBIDDEN：说清代价，用户点头再加
        UiKit.dialog(this, P, R.drawable.ic_alert, "确认添加", msg, null,
                UiKit.primary("仍然添加", () -> doAddCustom(p)),
                UiKit.ghost("取消", null));
    }

    private void doAddCustom(final String p) {
        if (!HookTargets.addCustom(this, p)) {
            Toast.makeText(this, "已在列表里", Toast.LENGTH_SHORT).show();
            return;
        }
        HookTargets.writeQuickHookOff(HookTargets.disabledCsv(this));
        ProcessSync.push(this);
        rebuildUi();
        Toast.makeText(this,
                "已添加 " + p + "；到 LSPosed 勾上它的作用域，再重新打开一次该应用", Toast.LENGTH_LONG).show();
    }

    private static String scopeLabel(String pkg) {
        if ("system".equals(pkg)) return "系统框架";
        if ("com.android.phone".equals(pkg)) return "电话（Telephony）";
        if ("com.miui.home".equals(pkg)) return "桌面 com.miui.home";
        if ("com.miui.personalassistant".equals(pkg)) return "负一屏 com.miui.personalassistant";
        if ("com.android.mms".equals(pkg)) return "短信 com.android.mms";
        if ("com.android.providers.telephony".equals(pkg)) return "短信 Provider";
        return pkg;
    }

    private static String joinPkg(List<String> pkgs) {
        StringBuilder sb = new StringBuilder();
        for (String p : pkgs) {
            if (sb.length() > 0) sb.append("、");
            sb.append(p);
        }
        return sb.toString();
    }

    /** 让用户选定单条样本，明确确认后才把正文发给其配置的模型服务。 */
    private void chooseAiSample(List<MissedSmsStore.Sample> samples) {
        if (!AiRuleAssistant.isEnabled(this) || !AiRuleAssistant.isConfigured(this)) {
            UiKit.dialog(this, P, R.drawable.ic_rules, "先配置 AI 服务",
                    "需要先设置 HTTPS 接口地址、模型和 API Key。设置保存于本机；不会自动上传漏抓短信。",
                    null, UiKit.primary("打开配置", this::showAiSettingsDialog),
                    UiKit.ghost("取消", null));
            return;
        }
        CharSequence[] labels = new CharSequence[samples.size()];
        for (int i = 0; i < samples.size(); i++) {
            MissedSmsStore.Sample sample = samples.get(i);
            String text = MissedSmsStore.sanitize(sample.body);
            if (text.length() > 76) text = text.substring(0, 76) + "…";
            String sender = MissedSmsStore.sanitize(sample.sender);
            if (sender.length() > 40) sender = sender.substring(0, 40) + "…";
            labels[i] = (sender.isEmpty() ? "短信" : sender) + " · " + text;
        }
        UiKit.chooser(this, P, R.drawable.ic_rules, "选择一条漏抓短信", labels, -1,
                index -> confirmAiSend(samples.get(index)));
    }

    private void confirmAiSend(MissedSmsStore.Sample sample) {
        String sender = MissedSmsStore.sanitize(sample.sender);
        String body = MissedSmsStore.sanitize(sample.body);
        if (sender.length() > 160) sender = sender.substring(0, 160);
        if (body.length() > 4000) body = body.substring(0, 4000);
        String message = "将把下方预览中的内容发送到你配置的 AI 服务。手机号与链接会在本机掩码；"
                + "其他个人信息不保证自动识别脱敏。\n"
                + "用途：分析取件码、来源和地点并生成规则草稿；结果不会自动保存或启用规则。\n\n"
                + "发送方（脱敏后）：\n" + (sender.isEmpty() ? "（空）" : sender)
                + "\n\n短信正文（脱敏后，最多 4000 字）：\n" + (body.isEmpty() ? "（空）" : body)
                + "\n\n确认发送后仍需你检查候选并通过本地自测才可保存。";
        UiKit.dialog(this, P, R.drawable.ic_alert, "确认发送所选样本", message, null,
                UiKit.primary("发送并分析", () -> runAiAnalysis(sample)),
                UiKit.ghost("取消", null));
    }

    private void runAiAnalysis(MissedSmsStore.Sample sample) {
        final android.app.Dialog progress = UiKit.dialog(this, P, R.drawable.ic_rules,
                "AI 正在分析", "正在等待模型返回结构化候选…", null,
                UiKit.ghost("后台继续", null));
        AiRuleAssistant.analyze(this, sample, (analysis, error) -> {
            if (progress.isShowing()) progress.dismiss();
            if (isFinishing() || isDestroyed()) return;
            if (error != null || analysis == null) {
                UiKit.dialog(this, P, R.drawable.ic_alert, "分析失败",
                        error == null ? "没有可用结果" : error, null, UiKit.primary("知道了", null));
                return;
            }
            if (!analysis.pickup || analysis.code.isEmpty()) {
                UiKit.dialog(this, P, R.drawable.ic_alert, "未确认是取件短信",
                        "AI 未找到可信的取件码候选。原样本保留在漏抓记录中，没有生成或保存规则。\n"
                                + analysis.explanation,
                        null, UiKit.primary("知道了", null));
                return;
            }
            showAiDraft(sample, analysis);
        });
    }

    private void showAiDraft(MissedSmsStore.Sample sample, AiRuleAssistant.Analysis a) {
        String summary = "候选取件码：" + a.code + "\n来源：" + (a.source.isEmpty() ? "（留空，沿用自动识别）" : a.source)
                + "\n地点：" + (a.place.isEmpty() ? "（留空，沿用自动识别）" : a.place)
                + "\n码正则：" + a.codeRegex + "\n码捕获组：" + a.codeGroup
                + "\n地点正则：" + (a.placeRegex.isEmpty() ? "（无）" : a.placeRegex)
                + "\n说明：" + a.explanation
                + "\n\n生成的规则会保持停用/待审核状态，并使用这条短信作为必填自测样本。";
        UiKit.dialog(this, P, R.drawable.ic_rules, "AI 规则草稿", summary, null,
                UiKit.primary("生成可编辑规则", () -> openAiRuleDraft(sample, a)),
                UiKit.ghost("取消", null));
    }

    private void openAiRuleDraft(MissedSmsStore.Sample sample, AiRuleAssistant.Analysis a) {
        Intent i = new Intent(this, UserRulesActivity.class);
        i.putExtra(UserRulesActivity.EXTRA_AI_DRAFT, true);
        i.putExtra(UserRulesActivity.EXTRA_AI_CODE, a.code);
        i.putExtra(UserRulesActivity.EXTRA_AI_CODE_REGEX, a.codeRegex);
        i.putExtra(UserRulesActivity.EXTRA_AI_CODE_GROUP, a.codeGroup);
        i.putExtra(UserRulesActivity.EXTRA_AI_SOURCE, a.source);
        i.putExtra(UserRulesActivity.EXTRA_AI_PLACE, a.place);
        i.putExtra(UserRulesActivity.EXTRA_AI_PLACE_REGEX, a.placeRegex);
        i.putExtra(UserRulesActivity.EXTRA_AI_PLACE_GROUP, a.placeGroup);
        i.putExtra(UserRulesActivity.EXTRA_AI_SMS, sample.body);
        i.putExtra(UserRulesActivity.EXTRA_AI_SENDER, sample.sender);
        i.putExtra(UserRulesActivity.EXTRA_AI_EXPLANATION, a.explanation);
        startActivity(i);
    }

    private void showMissedSmsDialog(Runnable onCleared) {
        List<MissedSmsStore.Sample> list = MissedSmsStore.getAll(this);
        boolean enabled = MissedSmsStore.isEnabled(this);

        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);

        // v4.0 收口：盲区档案默认关闭（P0-10「盲区档案默认关闭」）。
        // 这里给出显式开关，用户想用再打开。
        UiKit.Switch sw = new UiKit.Switch(this, P, enabled);
        sw.setOnToggle(on -> {
            MissedSmsStore.setEnabled(this, on);
            Toast.makeText(this, on
                    ? "已开启：疑似漏抓的短信会被记在本机（30 天后自动过期）"
                    : "已关闭：不再记录任何短信正文片段",
                    Toast.LENGTH_LONG).show();
        });
        LinearLayout swRow = UiKit.row(this, P, R.drawable.ic_notebook, "记录疑似漏抓短信",
                "未识别的短信片段存本机、30 天过期；关闭只停新增，已有记录仍在", sw);
        wrap.addView(swRow);
        wrap.addView(UiKit.spacer(this, 12));

        if (list.isEmpty()) {
            TextView empty = UiKit.text(this,
                    enabled
                            ? "当前漏抓记录为空。\n系统收到含快递特征词但没能提取出取件码的短信时，会记在这里供一键脱敏上报。"
                            : "漏抓记录未启用，且当前为空。\n打开上面的开关后，系统收到「有快递特征词但没识别出取件码」的短信会记在这里。",
                    12.5f, UiKit.INK3);
            empty.setLineSpacing(dp(3), 1.15f);
            wrap.addView(empty);
            UiKit.dialog(this, P, R.drawable.ic_notebook, "漏抓记录", null, wrap, 0,
                    UiKit.primary("知道了", null),
                    UiKit.ghost("手动上报", this::openGithubIssueManual));
            return;
        }

        StringBuilder sb = new StringBuilder();
        sb.append("本地共识别 ").append(list.size()).append(" 条疑似漏抓短信：\n\n");
        for (int i = 0; i < list.size(); i++) {
            sb.append(i + 1).append(". ").append(MissedSmsStore.sanitize(list.get(i).body)).append("\n\n");
        }
        TextView body = UiKit.text(this, sb.toString().trim(), 12.5f, UiKit.INK2);
        body.setLineSpacing(dp(3), 1.15f);
        // v4.1.0：样本放进单独的滚动容器，开关那一行留在滚动区外面。
        // 否则滚动条会从开关旁边开始，看着像「开关也能滚」。
        LinearLayout bodyWrap = new LinearLayout(this);
        bodyWrap.setOrientation(LinearLayout.VERTICAL);
        bodyWrap.addView(body);

        // 先声明再赋值：清空后要能关掉这一层，而 lambda 里需要引用它自己。
        final android.app.Dialog[] outer = new android.app.Dialog[1];
        // v4.1.0：正文限高。20 条样本时内容比屏幕还高，按钮会被顶出去——
        // 表现就是「手动上报 / 清空」凭空消失。给个 45% 的高度让它自己滚。
        outer[0] = UiKit.dialog(this, P, R.drawable.ic_notebook, "漏抓记录（" + list.size() + " 条）",
                null, wrap, bodyWrap, 45,
                UiKit.primary("复制上报文本", () -> {
                    String report = MissedSmsStore.formatReport(list);
                    try {
                        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                        cm.setPrimaryClip(ClipData.newPlainText("missed_sms_report", report));
                        Toast.makeText(this, "已复制脱敏上报文本 ✓", Toast.LENGTH_LONG).show();
                    } catch (Throwable t) {
                        Toast.makeText(this, "复制失败: " + t.getMessage(), Toast.LENGTH_SHORT).show();
                    }
                }),
                UiKit.ghost("AI 分析样本", () -> chooseAiSample(list)),
                UiKit.ghost("手动上报", this::openGithubIssueManual),
                UiKit.ghost("清空", () -> UiKit.dialog(this, P, R.drawable.ic_ban, "清空漏抓记录",
                        "将删除本机保存的全部 " + list.size() + " 条疑似漏抓样本。\n\n"
                                + "如果还没上报，建议先「复制上报文本」。", null,
                        UiKit.primary("确认清空", () -> {
                            MissedSmsStore.clear(this);
                            Toast.makeText(this, "漏抓记录已清空 ✓", Toast.LENGTH_SHORT).show();
                            // 顺序不能反：先刷新外层那行的条数，再关掉详情页。
                            // 反过来的话用户先看到「当前 0 条」的旧数字，才看到它变，
                            // 正是这个 bug 最初的样子。
                            if (onCleared != null) onCleared.run();
                            if (outer[0] != null) outer[0].dismiss();
                        }),
                        UiKit.ghost("取消", null))));
    }

    private void openGithubIssueManual() {
        try {
            String title = "【短信样本上报】未识别或误识别取件码";
            String tpl = "### 1. 收到怎样的短信（请自行将姓名、手机号等隐私脱敏）\n"
                    + "【示例驿站】您的包裹已到站，取件码为...\n\n"
                    + "### 2. 实际得到了怎样的反馈？\n"
                    + "- [ ] 毫无反应（未写入待办）\n"
                    + "- [ ] 错误提取（如将小时、单号误认为取件码）\n"
                    + "- [ ] 地点或来源识别错误\n\n"
                    + "具体情况说明：\n\n"
                    + "### 3. 运行环境\n"
                    + "- 模块版本：" + appVersionLabel() + "\n"
                    + "- 规则版本：v" + PickupExtractor.getActiveRulesVersion() + "\n"
                    + "- 当前系统：Android " + android.os.Build.VERSION.RELEASE
                    + " (" + android.os.Build.MANUFACTURER + ")\n";
            openUrl(ISSUES_URL + "/new?title=" + Uri.encode(title) + "&body=" + Uri.encode(tpl));
        } catch (Throwable t) {
            openUrl(ISSUES_URL);
        }
    }

    /** 打开本仓库的 Issue 新建页（派生版统一反馈入口）。 */
    private void openFeedbackIssues() {
        try {
            openUrl(ISSUES_URL + "/new?title=" + Uri.encode("【反馈】HyperPickup " + appVersionLabel()));
        } catch (Throwable t) {
            openUrl(ISSUES_URL);
        }
    }

    /**
     * 反馈渠道（诊断向导失败时的出口）。
     *
     * <p>派生版：统一走本仓库的 GitHub Issues，不再维护第三方群组/社区入口。
     */
    /** 0.9.0：作者主页的两个入口（GitHub / 酷安）合成一个弹窗。 */
    private void showAuthorLinks() {
        UiKit.chooser(this, P, R.drawable.ic_globe, "作者主页",
                new CharSequence[]{
                        "GitHub · github.com/oi",
                        "酷安 · u/1083447"
                }, -1, which -> {
                    if (which == 0) openUrl(AUTHOR_URL);
                    else openUrl(COOLAPK_URL);
                });
    }

    private void showFeedbackChannels() {
        // 0.9.0：源码仓库已放在「关于」里的独立一行，反馈弹窗不再重复。
        UiKit.chooser(this, P, R.drawable.ic_chat, "反馈",
                new CharSequence[]{
                        "QQ 群 " + QQ_GROUP + "（点按复制群号）",
                        "GitHub Issues（附诊断信息最快定位）"
                }, -1, which -> {
                    if (which == 0) {
                        copyText(QQ_GROUP, "已复制 QQ 群号 " + QQ_GROUP + "，在 QQ 里搜索加入");
                    } else {
                        openFeedbackIssues();
                    }
                });
    }

    /** 0.8.9：复制到剪贴板并提示（反馈渠道用，不落盘、不写日志）。 */
    private void copyText(String text, String toast) {
        try {
            android.content.ClipboardManager cm =
                    (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("HyperPickup", text));
            Toast.makeText(this, toast, Toast.LENGTH_LONG).show();
        } catch (Throwable t) {
            UiKit.dialog(this, P, R.drawable.ic_chat, "QQ 群",
                    "群号：" + text + "\n在 QQ 里搜索该群号即可加入。", null,
                    UiKit.primary("知道了", null));
        }
    }

    private void exportDiag() {
        Toast.makeText(this, "正在生成诊断报告…（含日志提取，约 5-10 秒）", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            try {
                String report = Diagnostics.collectReport(this);
                String where = Diagnostics.exportAndShare(this, report);
                runOnUiThread(() -> Toast.makeText(this,
                        "报告已生成：" + where + "（已自动脱敏）\n"
                                + "反馈渠道：GitHub Issues（我的项目）",
                        Toast.LENGTH_LONG).show());
            } catch (Throwable t) {
                runOnUiThread(() -> Toast.makeText(this,
                        "报告生成失败：" + t.getMessage(), Toast.LENGTH_LONG).show());
            }
        }).start();
    }

    /**
     * 滚动区底部留白：底栏是悬浮的，底下必须留出足够空间，
     * 否则最后一张卡会被底栏压住（1.0x 时 148dp 就够）。
     *
     * <p>系统字体放大后（老人常用 1.3x / 1.5x），底栏高度与文字行数都会变长，
     * 这里按 fontScale 额外补一点，避免内容被遮。
     */
    private int bottomSafePadding(int baseDp) {
        float fs = getResources().getConfiguration().fontScale;
        int base = dp(baseDp);
        // 简洁模式没有底栏（baseDp 很小），不需要额外留白
        if (fs <= 1.05f || baseDp < 60) return base;
        int extra = (int) (base * Math.min(0.45f, (fs - 1f) * 0.8f));
        return base + extra;
    }

    /** 到件提醒开关的副标题：一行说清当前状态，与其他开关行等高 */
    private String pickupNotifySub() {
        return Notifier.isEnabled(this) ? "识别到新码时弹一条提醒" : "通知栏不显示识别到的取件码";
    }

    /** 开关切换后就地更新副标题（不重建整页，避免闪一下） */
    private void refreshPickupNotifyRow() {
        if (pickupNotifyRow == null) return;
        try {
            LinearLayout col = (LinearLayout) pickupNotifyRow.getChildAt(1);
            if (col != null && col.getChildCount() >= 2) {
                TextView sub = (TextView) col.getChildAt(1);
                if (sub != null) sub.setText(pickupNotifySub());
            }
        } catch (Throwable ignored) { }
    }

    /**
     * 「清理」主弹窗（v4.0.3）。
     *
     * <p>把两件相关但不同的事放在同一个入口下：
     * <ul>
     *   <li><b>清理旧版本残留</b>——升级上来的用户，旧目录里还留着 1.5MB 的二进制；</li>
     *   <li><b>卸载前说明</b>——卸载后到底会留下什么，要不要在卸载前手动清一次。</li>
     * </ul>
     *
     * <p>为什么不拆成两行：这两件事都属于「低频、点一次就完」的操作，
     * 拆开会让中枢页多一个看起来很有内容的入口，反而诱导用户去点。
     * 现在只占一行，点开才展开说明。
     */
    private void showCleanupDialog() {
        UiKit.dialog(this, P, R.drawable.ic_refresh, "清理",
                "旧版本把 sqlite3 与依赖库放在系统临时目录"
                        + "（/data/local/tmp/pickup_sqlite），卸载 App 时系统不会清理，"
                        + "会一直占着约 1.5MB。\n\n"
                        + "新版本已经改到应用私有目录，卸载时会随应用数据一起删除。"
                        + "\n\n下面两个操作都只影响这个旧目录，不动你的包裹记录。",
                null, 0,
                UiKit.primary("清理旧版本残留", this::runCleanupLegacy),
                UiKit.ghost("卸载前说明", this::showUninstallInfo));
    }

    /** 执行旧版本残留清理（只删二进制，保留配置——还在用的用户需要它们） */
    private void runCleanupLegacy() {
        Toast.makeText(this, "正在清理…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            final String msg = Repair.cleanupLegacy(this);
            runOnUiThread(() -> Toast.makeText(this, msg, Toast.LENGTH_LONG).show());
        }).start();
    }

    /**
     * 卸载后残留说明（v4.0.3）。
     *
     * <p>要回答三个问题：系统会自动删什么、还会留下什么、为什么不能一起删。
     * 用户明确要求「所有的情况都表达清楚」——所以把三个文件连路径一起列出来，
     * 而不是只说「会留几 KB」。
     */
    private void showUninstallInfo() {
        UiKit.dialog(this, P, R.drawable.ic_refresh, "卸载会留下什么",
                "卸载 App 时，系统会自动删除：\n"
                        + "· 应用私有目录里的全部内容——sqlite3、依赖库、"
                        + "本地包裹记录、所有设置\n"
                        + "· 桌面上的小组件\n\n"
                        + "卸载后仍会留下（约 5KB，3 个文本文件，都在 "
                        + RuntimePaths.SYNC_DIR + "）：\n"
                        + "· app_state.json　　规则与通知白名单\n"
                        + "· enable_noti_hook　通知通道开关\n"
                        + "· user_rules.json　　用户规则\n\n"
                        + "为什么不能一起删：抓取时是系统进程去读这些配置，"
                        + "而它进不去应用私有目录，只能放在这个公共位置。\n\n"
                        + "想彻底不留，就在卸载之前点下面的按钮。"
                        + "清掉之后通知抓取会先失效——做一次体检、或标记一次取件，"
                        + "配置就会自动重建。",
                null, 0,
                UiKit.primary("彻底清理（含配置）", () -> {
                    Toast.makeText(this, "正在清理…", Toast.LENGTH_SHORT).show();
                    new Thread(() -> {
                        final String msg = Repair.purgeSyncDir(this);
                        runOnUiThread(() -> Toast.makeText(this, msg, Toast.LENGTH_LONG).show());
                    }).start();
                }),
                UiKit.ghost("关闭", null));
    }

    private void openUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Throwable t) {
            Toast.makeText(this, "未找到可用的浏览器", Toast.LENGTH_SHORT).show();
        }
    }

    // ================================================================
    //  诊断向导（决策树原样保留）
    // ================================================================

    private void runTroubleshoot() {
        Toast.makeText(this, "正在检查配置…（约 2-5 秒）", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            final List<Diagnostics.Check> checks;
            try {
                checks = Diagnostics.healthCheck(this);
            } catch (Throwable t) {
                runOnUiThread(() -> UiKit.dialog(this, P, R.drawable.ic_alert,
                        "配置检查失败", String.valueOf(t.getMessage()), null,
                        UiKit.primary("知道了", null)));
                return;
            }
            runOnUiThread(() -> showConfigurationResults(checks));
        }, "hyperpickup-config-check").start();
    }

    /** 汇总显示全部配置项，不在遇到第一个问题时就提前结束。 */
    private void showConfigurationResults(List<Diagnostics.Check> checks) {
        if (checks == null || checks.isEmpty()) {
            UiKit.dialog(this, P, R.drawable.ic_alert, "配置检查", "没有取得检查结果，请稍后重试。", null,
                    UiKit.primary("知道了", null));
            return;
        }
        int passed = 0;
        StringBuilder report = new StringBuilder();
        for (Diagnostics.Check check : checks) {
            if (check.ok) passed++;
            report.append(check.ok ? "✓ 已配置：" : "✗ 未配置：")
                    .append(check.title == null ? "配置项" : check.title);
            if (!check.ok && check.detail != null && !check.detail.trim().isEmpty()) {
                report.append("\n   ").append(check.detail.trim());
            }
            report.append("\n\n");
        }
        String title = passed == checks.size() ? "配置已就绪" : "配置检查结果";
        String subtitle = passed + " / " + checks.size() + " 项已配置";
        ScrollView scroll = new ScrollView(this);
        TextView body = UiKit.text(this, report.toString().trim(), 12.5f, UiKit.INK2);
        body.setLineSpacing(dp(3), 1.05f);
        body.setPadding(dp(3), dp(3), dp(3), dp(3));
        scroll.addView(body);
        UiKit.dialog(this, P, R.drawable.ic_shield, title, subtitle, scroll, 40,
                UiKit.primary("去 LSPosed 配置", this::openLsposedManager),
                UiKit.ghost("打开配置向导", this::showSetupGuide),
                UiKit.ghost("导出诊断", this::exportDiag),
                UiKit.ghost("关闭", null));
    }

    private void showTroubleshootDialog(String msg, String actionLabel, String actionPkg) {
        runOnUiThread(() -> {
            UiKit.Action act = (actionPkg != null && actionLabel != null)
                    ? UiKit.ghost(actionLabel, () -> {
                        try {
                            Intent li = getPackageManager().getLaunchIntentForPackage(actionPkg);
                            if (li != null) startActivity(li);
                            else openUrl(REPO_URL);
                        } catch (Throwable t) {
                            openUrl(REPO_URL);
                        }
                    })
                    : UiKit.ghost("反馈给作者", this::showFeedbackChannels);
            UiKit.dialog(this, P, R.drawable.ic_search, "排查结果", msg, null,
                    UiKit.primary("导出诊断报告", this::exportDiag),
                    act,
                    UiKit.ghost("知道了", null));
        });
    }

    private Diagnostics.Check findCheck(List<Diagnostics.Check> checks, String titlePrefix) {
        for (Diagnostics.Check c : checks) {
            if (c.title != null && c.title.startsWith(titlePrefix)) return c;
        }
        return null;
    }

    // ================================================================
    //  链路测试入口（体检预检 + 分级提示）
    // ================================================================

    private void precheckThenOpenChainTest() {
        new Thread(() -> {
            final List<String> blocking = new ArrayList<>();
            final List<String> warning = new ArrayList<>();
            try {
                // v4.0.1：预检用【轻量体检】——不调 su，因此不会触发
                // Magisk 的「已授予超级用户权限」提示。
                // 需要 root 的检查留到链路测试第 3 步（真正写入时）再做，
                // 那时候用户本来就知道这一步要写系统待办库。
                for (Diagnostics.Check c : Diagnostics.lightHealthCheck(this)) {
                    if (!c.ok) {
                        warning.add("· " + c.title + "：" + c.detail);
                    }
                }
            } catch (Throwable t) {
                blocking.add("体检执行异常：" + t.getMessage());
            }
            runOnUiThread(() -> showPrecheckResult(blocking, warning));
        }).start();
    }

    private void showPrecheckResult(List<String> blocking, List<String> warning) {
        if (blocking.isEmpty() && warning.isEmpty()) {
            openChainTest();
            return;
        }
        StringBuilder sb = new StringBuilder();
        if (!blocking.isEmpty()) {
            sb.append("以下问题可能影响写入环节：\n\n");
            for (String x : blocking) sb.append(x).append("\n");
        }
        if (!warning.isEmpty()) {
            sb.append("\n").append(blocking.isEmpty() ? "以下提示不影响测试：\n\n"
                    : "其他提示（不影响测试）：\n\n");
            for (String x : warning) sb.append(x).append("\n");
        }
        sb.append("\n\n仍想先试试完整流程？点「继续测试」。");
        if (!blocking.isEmpty()) sb.append("\n若确认是环境问题，点「去排查」按向导逐项处理。");

        UiKit.dialog(this, P,
                blocking.isEmpty() ? R.drawable.ic_flask : R.drawable.ic_alert,
                blocking.isEmpty() ? "可以测试" : "体检未全通过",
                sb.toString().trim(), null,
                UiKit.primary("继续测试", this::openChainTest),
                blocking.isEmpty() ? UiKit.ghost("取消", null) : UiKit.ghost("去排查", this::runTroubleshoot),
                UiKit.ghost("知道了", null));
    }

    private void openChainTest() {
        try {
            startActivity(new Intent(this, ChainTestActivity.class));
        } catch (Throwable t) {
            Toast.makeText(this, "打开失败：" + t.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    // ================================================================
    //  小工具
    // ================================================================

    /** 次要按钮（就地编辑区的保存 / 重置 / 取消） */
    private TextView smallButton(String label, String kind) {
        return smallButton(label, kind, 0);
    }

    /** v4.0.1：带矢量图标的小按钮（图标与文字同色） */
    private TextView smallButton(String label, String kind, int iconRes) {
        TextView b = UiKit.text(this, label, 13.5f, 0xFFFFFFFF);
        b.setGravity(Gravity.CENTER);
        b.setTypeface(null, Typeface.BOLD);
        b.setPadding(dp(8), dp(10), dp(8), dp(10));
        if ("primary".equals(kind)) {
            b.setTextColor(P.onAccent);
            b.setBackground(UiKit.bg(P.accent, this, 13));
        } else if ("warn".equals(kind)) {
            b.setTextColor(UiKit.inkOn(UiKit.WARN));
            b.setBackground(UiKit.bg(UiKit.WARN, this, 13));
        } else if ("ghostLine".equals(kind)) {
            b.setTextColor(P.accentInk);
            b.setBackground(UiKit.bg(0x00000000, this, 13, P.accent, 1.4f));
        } else {
            b.setTextColor(UiKit.INK2);
            b.setBackground(UiKit.bg(P.cardSoft, this, 13, P.line, 1f));
        }
        if (iconRes != 0) {
            android.graphics.drawable.Drawable d = getDrawable(iconRes);
            if (d != null) {
                d = d.mutate();
                d.setTint(b.getCurrentTextColor());
                d.setBounds(0, 0, dp(16), dp(16));
                b.setCompoundDrawables(d, null, null, null);
                b.setCompoundDrawablePadding(dp(6));
            }
        }
        return b;
    }

    /**
     * 版本显示：V + 点分版本号，例如 V4.0.0。
     *
     * <p>v4.0.1 起统一走 {@link AppVersion}，全项目只有一处取版本号的地方。
     * 此前这里显示的是「V400」（versionCode），而用户心里想的是「4.0.0」——
     * 两套数字并行的代价是：界面上的版本号和更新说明、热更兼容性都对不上。
     * versionCode 仍然保留，但只用于 Android 升级判定，不再参与展示。
     */
    private String appVersionLabel() {
        return AppVersion.label(this);
    }

    private static String nz(String s) { return s == null ? "" : s; }

    private int dp(int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                getResources().getDisplayMetrics());
    }
}
