package com.github.hyperpickup;

import android.app.Activity;
import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.Toast;

/**
 * 桌面小组件的添加 / 重新添加入口（v4.2.1 重写）。
 *
 * <p><b>为什么需要「重新添加」</b>：真机结论（K90 Pro Max / HyperOS）——
 * App 更新后，桌面<b>不会重建</b>已有小组件的视图树，新的 initialLayout 不生效，
 * 表现为「行距被压扁、标题不见」这类明显错乱。系统层面没有让 App 主动重建的 API，
 * 唯一的办法是移除旧的、重新添加一次。
 *
 * <p><b>为什么入口要自己造</b>：HyperOS 长按图标里那条「添加小部件」是桌面自己加的，
 * 只对它服务端清单里的合作应用显示（飞书 / Spotify 那种），标准 AppWidget 的
 * 第三方应用不会出现，也没有任何 manifest 字段能让它出现。所以本模块走两条自己的路：
 * <ul>
 *   <li>静态快捷方式 {@code res/xml/shortcuts.xml}：长按图标就能看到「添加小部件」；</li>
 *   <li>{@link AppWidgetManager#requestPinAppWidget} + 固定结果回调：点一下请求系统落到桌面。</li>
 * </ul>
 *
 * <p><b>HyperOS 的坑</b>：{@code requestPinAppWidget} 会返回 true，但桌面的
 * AddItemActivity 30ms 内自己结束 —— 不弹确认框、也不创建实例，等于被静默吞掉。
 * 所以这里带一个 {@code successCallback}：2.5 秒内收不到「已固定」回调就认为失败，
 * 退回「打开小部件列表 / 看手动步骤」。
 */
public final class WidgetPin {

    private static final String TAG = "PICKUPDEBUG";

    /** 长按图标那条快捷方式带过来的 action */
    public static final String ACTION_ADD_WIDGET = RuntimePaths.PKG + ".action.ADD_WIDGET";

    /** 小组件设置页的参数：进来后立刻发起一次「放到桌面」请求 */
    public static final String EXTRA_AUTO_PIN = "auto_pin";

    /**
     * MIUI 的「应用权限」页。
     *
     * <p>真机实测：`am start -a miui.intent.action.APP_PERM_EDITOR --es extra_pkgname <pkg>`
     * 直达「HyperPickup」的权限列表 →「其他权限」→「设置相关」里就有「桌面快捷方式」。
     * 比让用户自己从设置里翻快得多。
     */
    private static final String ACTION_MIUI_PERM_EDITOR = "miui.intent.action.APP_PERM_EDITOR";

    /**
     * 请求发出去之后，等「系统是否接管」的观察窗口。
     *
     * <p>2026-11-18 真机实测（K90 Pro Max / HyperOS）：
     * <ul>
     *   <li>有「桌面快捷方式」权限：{@code requestPinAppWidget} 6ms 返回，
     *       <b>100ms 后本页就已经失焦</b>（系统把桌面和确认框推到了前台）；</li>
     *   <li>没权限：同样的调用 9ms 返回，之后焦点一直不变，组件数也不变。</li>
     * </ul>
     * 所以这个窗口只是「给系统一个抢焦点的机会」：400ms（实测 100ms 的 4 倍），
     * 命中任一成功信号立刻收手，不弹任何东西。
     *
     * <p>为什么不能「先查权限再决定」：MIUI 的「桌面快捷方式」是自家权限
     * （真机确认它是 {@code MIUIOP(10017)}，既不是标准 runtime 权限、
     * 也不在 AppOps 的公开操作表里），第三方 App 没有任何公开接口能读到它。
     * 系统只把这个状态暴露在「行为」上：给不给弹确认框。
     */
    private static final int PIN_POLL_MS = 100;
    private static final int PIN_POLLS = 4;

    /**
     * 桌面可能的小部件列表页（尽力而为：命中就用，没命中就退回文字步骤）。
     *
     * <p>HyperOS 没有公开这个入口，组件名随版本变。这里只做「碰巧存在就省一步」，
     * 不存在也不会出错 —— 真正的可靠路径永远是「双指捏合 → 添加小部件」。
     */
    private static final String[][] LAUNCHER_WIDGET_PAGES = {
            {"com.miui.home", "com.miui.home.launcher.widget.WidgetsActivity"},
            {"com.miui.home", "com.miui.home.launcher.widgets.WidgetsActivity"},
    };

    /** 系统回调置 true：说明组件真的落到桌面了 */
    private static volatile boolean pinned;
    /** 每次请求递增，用来判断回调是不是这一次的 */
    private static volatile long requestSeq;
    /**
     * 「刚从权限页回来就自动再试一次」的标记。
     *
     * <p>置位的唯一时机是引导弹窗把用户送去「桌面快捷方式」页；
     * 由 {@code WidgetSettingsActivity.onResume} 取走（取一次就清）。
     * 不加这个的话，用户授权回来还得自己再点一遍按钮。
     */
    private static volatile boolean retryAfterPermission;

    private WidgetPin() {
    }

    // ==================== 对外 ====================

    static final String PA_PACKAGE = "com.miui.personalassistant";

    /** 无 Context 场景（Hook 侧）最近一次读到的 PA 包信息，进程内缓存。 */
    private static volatile android.content.pm.PackageInfo cachedPaInfo;

    /**
     * 负一屏（小米智能助手）实测适配的版本基线。
     *
     * <p>v4.6.0 起负一屏 Hook 改为按「方法签名特征」动态定位混淆类，
     * 不再写死 utils.e1 / o9.c 等混淆名，因此其它版本也具备通用适配能力；
     * 但业务类结构仍可能变化，基线只代表「完整实测过」。命中基线显示「已适配」，
     * 其它版本显示「未实测（已启用通用适配）」，异常时请带上
     * logcat 过滤 PickupNegative 的日志反馈。
     */
    public static final String PA_TESTED_VERSION_NAME = "25.41.91.00-11202016";
    public static final int PA_TESTED_VERSION_CODE = 2541910;
    /** 实测机型系统：Xiaomi 17 Ultra by Leica / HyperOS 4.0.7.0.XPACNXM。 */
    public static final String PA_TESTED_ROM = "HyperOS 4.0.7.0.XPACNXM";

    /** 已安装的负一屏版本名；未安装返回 null。 */
    public static String paVersionName(Context context) {
        android.content.pm.PackageInfo pi = paPackageInfo(context);
        return pi == null ? null : pi.versionName;
    }

    /** 已安装的负一屏 versionCode；未安装返回 0。 */
    public static long paVersionCode(Context context) {
        android.content.pm.PackageInfo pi = paPackageInfo(context);
        if (pi == null) return 0L;
        return android.os.Build.VERSION.SDK_INT >= 28
                ? pi.getLongVersionCode() : (long) pi.versionCode;
    }

    /**
     * 取负一屏的 PackageInfo（0.8.1 修复版本探测读到 null 的问题）。
     *
     * <p><b>为什么 getPackageInfo 不够</b>：HyperOS 4 上 com.miui.personalassistant 同时存在
     * 两条包记录——{@code /product/priv-app/MIUIPersonalAssistantPhoneOS4}（出厂
     * 25.40.37.10-10082009）与 {@code /data/app/…}（应用商店更新 25.41.91.00-11202016）。
     * {@code getPackageInfo(pkg, 0)} 返回的是「最先命中」的那条，本机实测拿到 null/空版本，
     * 于是日志打出 {@code v=null (code=0) [未实测，通用适配]}，基线判定失效。
     *
     * <p>改为全量扫描已安装包（GET_META_DATA 让 PackageParser 完整解析 versionName），
     * 按包名过滤后取 versionCode 最大的一条——正是系统当前实际加载的那个版本。
     */
    private static android.content.pm.PackageInfo paPackageInfo(Context context) {
        if (context == null) {
            // Hook 侧（system_server / PA 进程内）拿不到 Application Context 时，
            // 仍要能读版本：回落 ActivityThread.currentApplication()，再回落静态缓存。
            context = appContextFallback();
            if (context == null) return cachedPaInfo;
        }
        android.content.pm.PackageManager pm = context.getPackageManager();
        android.content.pm.PackageInfo best = null;
        try {
            java.util.List<android.content.pm.PackageInfo> all = pm.getInstalledPackages(
                    android.content.pm.PackageManager.GET_META_DATA);
            for (android.content.pm.PackageInfo pi : all) {
                if (pi == null || !PA_PACKAGE.equals(pi.packageName)) continue;
                // 同一包名可能有多条记录（出厂 /product 版 + 商店更新 /data 版），
                // 只认 codePath 在 /data/app 下的那条——那才是系统当前实际加载的版本。
                boolean updated = pi.applicationInfo != null
                        && pi.applicationInfo.sourceDir != null
                        && pi.applicationInfo.sourceDir.startsWith("/data/app");
                if (best == null) { best = pi; continue; }
                if (updated && !(best.applicationInfo != null
                        && best.applicationInfo.sourceDir != null
                        && best.applicationInfo.sourceDir.startsWith("/data/app"))) {
                    best = pi;
                } else if (updated == isUpdatedApk(best) && versionCodeOf(pi) > versionCodeOf(best)) {
                    best = pi;
                }
            }
        } catch (Throwable ignored) {
            best = null;
        }
        if (best == null) {
            try {
                best = pm.getPackageInfo(PA_PACKAGE, android.content.pm.PackageManager.GET_META_DATA);
            } catch (Throwable ignored) {
                best = null;
            }
        }
        if (best != null && best.versionName != null) cachedPaInfo = best;
        return best == null ? cachedPaInfo : best;
    }

    private static boolean isUpdatedApk(android.content.pm.PackageInfo pi) {
        return pi.applicationInfo != null && pi.applicationInfo.sourceDir != null
                && pi.applicationInfo.sourceDir.startsWith("/data/app");
    }

    /** 诊断用：一次把 PA 包探测的中间结果打平，便于定位读不到版本的原因。 */
    static String paVersionProbe(Context context) {
        StringBuilder sb = new StringBuilder("probe[");
        sb.append("ctx=").append(context == null ? "null" : "ok");
        Context c = context != null ? context : appContextFallback();
        if (c == null) return sb.append(" noAppCtx]").toString();
        try {
            android.content.pm.PackageManager pm = c.getPackageManager();
            int hits = 0;
            for (android.content.pm.PackageInfo pi : pm.getInstalledPackages(0)) {
                if (pi == null || !PA_PACKAGE.equals(pi.packageName)) continue;
                if (hits++ > 0) sb.append(" | ");
                sb.append("vn=").append(pi.versionName)
                        .append(",vc=").append(versionCodeOf(pi))
                        .append(",src=").append(pi.applicationInfo == null ? "?"
                                : String.valueOf(pi.applicationInfo.sourceDir));
            }
            if (hits == 0) sb.append("scan=0");
            sb.append(",hits=").append(hits);
        } catch (Throwable t) {
            sb.append("scanErr=").append(t.getClass().getSimpleName());
        }
        return sb.append("]").toString();
    }

    /** Hook 侧兜底：当前进程的 Application（ActivityThread.currentApplication）。 */
    private static Context appContextFallback() {
        try {
            Class<?> thread = Class.forName("android.app.ActivityThread");
            Object app = thread.getMethod("currentApplication").invoke(null);
            if (app instanceof Context) return (Context) app;
        } catch (Throwable ignored) { }
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            Object cur = at.getMethod("currentActivityThread").invoke(null);
            Object app = cur == null ? null
                    : at.getMethod("getApplication").invoke(cur);
            if (app instanceof Context) return (Context) app;
        } catch (Throwable ignored) { }
        return null;
    }

    private static long versionCodeOf(android.content.pm.PackageInfo pi) {
        return android.os.Build.VERSION.SDK_INT >= 28
                ? pi.getLongVersionCode() : (long) pi.versionCode;
    }

    /**
     * 负一屏入口是否可用。
     *
     * <p>0.18.3 起判据只有「系统是 HyperOS 3 及以上」，不再比对智能助手版本与机型
     * —— v4.6.0 起 Hook 已按方法签名动态定位，本来就不依赖某一版的类名。
     */
    public static boolean paVersionTested(Context context) {
        return DeviceProfile.isKnown(context);
    }

    /** HyperOS 4 使用 OS4.x 增量版本号；旧 HyperOS/MIUI 不显示负一屏入口。 */
    public static boolean isHyperOS4() {
        try {
            Class<?> props = Class.forName("android.os.SystemProperties");
            String incremental = (String) props.getMethod("get", String.class)
                    .invoke(null, "ro.build.version.incremental");
            if (incremental != null && incremental.trim().toUpperCase(java.util.Locale.ROOT)
                    .startsWith("OS4.")) return true;
            // V816 是 HyperOS 4 当前分支，但不将内部代号单独当作跨机型判据；
            // 只接受明确 OS4 增量串，避免误把旧 ROM 标成已适配。
            return false;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** 打开小米负一屏组件库。系统 Picker 内会列出由 NegativeScreenHook 注入的本地组件项。 */
    public static void openNegativeScreenPicker(Activity activity) {
        if (activity == null) return;
        if (paVersionName(activity) == null) {
            Toast.makeText(activity, "未检测到小米智能助手（负一屏）", Toast.LENGTH_SHORT).show();
            return;
        }
        // 0.18.3：不再按智能助手版本弹「未实测」提醒——判据只有系统 HyperOS 3 及以上。
        // 系统版本过低时给出明确说明，避免用户以为是适配失败。
        if (!paVersionTested(activity)) {
            Toast.makeText(activity,
                    "系统版本过低：负一屏组件库需要 HyperOS " + DeviceProfile.MIN_OS_CODE
                            + " 及以上（当前 " + DeviceProfile.osVersionName() + "）",
                    Toast.LENGTH_LONG).show();
            return;
        }
        // v4.8.0 机型适配：不同机型/PA 版本的 Picker 入口 Activity 与路由可能不同，
        // 按成功率依次尝试三级回退，任何一级成功即止：
        //   ① 显式 Activity + widget://picker/detail 路由（实测机型验证过）
        //   ② 同路由但不指定 Activity（交给系统解析，适配 PA 内部 Activity 改名）
        //   ③ 打开智能助手主界面，引导用户从负一屏右上角「+」手动添加
        Intent base = new Intent(Intent.ACTION_VIEW, new Uri.Builder()
                .scheme("widget")
                .authority("picker")
                .path("/detail")
                .appendQueryParameter("type", "3")
                .appendQueryParameter("packageName", RuntimePaths.PKG)
                .appendQueryParameter("appName", "HyperPickup")
                .appendQueryParameter("widgetName", "com.github.hyperpickup.PickupWidgetProvider")
                .appendQueryParameter("implUniqueCode", "pickup_widget")
                .appendQueryParameter("openSource", "3")
                .build());
        base.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);

        // ① 显式 Activity（实测机型路径）
        try {
            Intent i1 = new Intent(base);
            i1.setClassName(PA_PACKAGE,
                    PA_PACKAGE + ".picker.business.home.pages.PickerHomeActivity");
            activity.startActivity(i1);
            Toast.makeText(activity, "正在打开HyperPickup负一屏组件详情…", Toast.LENGTH_LONG).show();
            return;
        } catch (Throwable t1) {
            Log.w(TAG, "picker explicit activity failed", t1);
        }

        // ② 隐式路由（不指定 Activity，交给 PA 自行解析）
        try {
            activity.startActivity(new Intent(base));
            Toast.makeText(activity, "正在打开负一屏组件库…", Toast.LENGTH_LONG).show();
            return;
        } catch (Throwable t2) {
            Log.w(TAG, "picker implicit route failed", t2);
        }

        // ③ 打开智能助手主界面 + 手动引导
        try {
            Intent pa = activity.getPackageManager().getLaunchIntentForPackage(PA_PACKAGE);
            if (pa != null) {
                pa.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                activity.startActivity(pa);
                Toast.makeText(activity,
                        "已打开小米智能助手\n请进负一屏 → 右上角「+」→ 全部应用 → HyperPickup 手动添加",
                        Toast.LENGTH_LONG).show();
                return;
            }
        } catch (Throwable t3) {
            Log.w(TAG, "picker launch pa failed", t3);
        }
        Toast.makeText(activity, "未能打开负一屏组件库，请从负一屏右上角“+”添加", Toast.LENGTH_LONG).show();
    }

    /**
     * 一键添加：先请求系统直接落到桌面，失败再给可执行的退路。
     *
     * <p>由「添加到桌面」按钮和长按图标那条快捷方式调用。
     */
    public static void quickPin(Activity a) {
        quickPin(a, null, null);
    }

    /**
     * @param whenDone    有结果之后要做的事（成功，或引导已经处理完）。
     *                    设置页传 null；长按图标的透明中转页传 {@code finish}。
     * @param onNeedGuide 非 null 时：判定「系统没响应」**不在这里弹引导**，
     *                    而是回调给调用方。
     *                    透明页必须走这条 —— 那个页面没有自己的界面，
     *                    在它上面弹 Dialog 会出现「点不动、也不会自己消失」的僵尸窗口
     *                    （真机实测：输入焦点为空，按钮收不到点击）。
     *                    由调用方跳到正常页面再弹。
     */
    public static void quickPin(Activity a, Runnable whenDone, Runnable onNeedGuide) {
        quickPin(a, null, whenDone, onNeedGuide);
    }

    /**
     * 0.18.0：指定 provider 的一键添加（桌面多规格用）。
     *
     * @param providerClass null = 默认 {@link PickupWidgetProvider}
     */
    public static void quickPin(Activity a, Class<?> providerClass,
                                Runnable whenDone, Runnable onNeedGuide) {
        if (a == null) return;
        AppWidgetManager mgr = AppWidgetManager.getInstance(a);
        ComponentName provider = new ComponentName(a,
                providerClass == null ? PickupWidgetProvider.class : providerClass);

        if (!mgr.isRequestPinAppWidgetSupported()) {
            // 明确不支持（个别 ROM / 桌面），别装作成功
            if (!openWidgetPicker(a)) fail(a, "这个系统不支持一键添加", whenDone, onNeedGuide);
            else if (whenDone != null) whenDone.run();
            return;
        }

        final long seq = ++requestSeq;
        pinned = false;
        Log.i(TAG, "PIN enter from " + a.getClass().getSimpleName() + " widgets=" + countWidgets(a));
        final int before = countWidgets(a);
        try {
            Intent cb = new Intent(a, WidgetPinReceiver.class)
                    .setAction(WidgetPinReceiver.ACTION_PINNED);
            PendingIntent pi = PendingIntent.getBroadcast(a, 1001, cb,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            mgr.requestPinAppWidget(provider, null, pi);
            Log.i(TAG, "PIN requested");
        } catch (Throwable t) {
            Log.w(TAG, "PIN request failed: " + t);
            fail(a, "发起添加请求失败", whenDone, onNeedGuide);
            return;
        }

        Toast.makeText(a, "正在请求系统放到桌面…", Toast.LENGTH_SHORT).show();
        watchPin(a, seq, before, 0, whenDone, onNeedGuide);
    }

    /**
     * 盯着这次请求的结果（v4.2.1）。
     *
     * <p>三种「成功/正在成功」的信号，命中任一条就闭嘴、不再打扰用户：
     * <ol>
     *   <li>收到系统「已固定」回调；</li>
     *   <li>桌面上真的多了一个本 App 的组件（部分 ROM 不回回调，但组件确实加上了）；</li>
     *   <li>本页失去焦点 —— 说明系统界面（确认框 / 桌面）已经接管，用户在操作了。</li>
     * </ol>
     * 只有「4 秒里一直握着焦点、一个组件也没多出来」才判定为被系统吞掉，
     * 这时才弹「去打开桌面快捷方式」的引导。
     */
    private static void watchPin(Activity a, long seq, int before, int step,
                                 Runnable whenDone, Runnable onNeedGuide) {
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            Log.i(TAG, "PIN watch step=" + step + " focus=" + a.hasWindowFocus()
                    + " widgets=" + countWidgets(a) + " finishing=" + a.isFinishing());
            if (pinned || seq != requestSeq) {               // 已经加上了 / 又发起了新请求
                done(whenDone);
                return;
            }
            if (a.isFinishing() || a.isDestroyed()) {
                done(whenDone);
                return;
            }
            if (countWidgets(a) > before) {                  // 桌面上真的多了一个
                done(whenDone);
                return;
            }
            if (!a.hasWindowFocus()) {                       // 系统界面接管了，别插嘴
                done(whenDone);
                return;
            }
            if (step < PIN_POLLS) {
                watchPin(a, seq, before, step + 1, whenDone, onNeedGuide);
                return;
            }
            // 600ms 里既没新增组件、本页又一直握着焦点 → 系统把请求吞了
            if (openWidgetPicker(a)) {
                done(whenDone);
                return;
            }
            fail(a, "系统没有响应这次添加", whenDone, onNeedGuide);
        }, PIN_POLL_MS);
    }

    /** 判定失败：能给调用方处理就交给它，否则就地弹引导 */
    private static void fail(Activity a, String reason, Runnable whenDone, Runnable onNeedGuide) {
        if (onNeedGuide != null) {
            onNeedGuide.run();
            return;
        }
        showGuide(a, reason, whenDone);
    }

    /** 供正常页面（小组件设置页）主动弹一次引导用 */
    static void showGuideFor(Activity a) {
        showGuide(a, null, null);
    }

    private static void done(Runnable whenDone) {
        if (whenDone != null) whenDone.run();
    }

    /** 本 App 当前有几个组件实例（用来判断「这次到底加上没有」） */
    private static int countWidgets(android.content.Context ctx) {
        try {
            return AppWidgetManager.getInstance(ctx).getAppWidgetIds(
                    new ComponentName(ctx, PickupWidgetProvider.class)).length;
        } catch (Throwable t) {
            return 0;
        }
    }

    /** 系统回调：组件已经落到桌面 */
    public static void onPinned(android.content.Context ctx) {
        pinned = true;
        try {
            PickupWidgetProvider.refreshAsync(ctx);
        } catch (Throwable ignored) { }
        Toast.makeText(ctx, "已添加到桌面", Toast.LENGTH_SHORT).show();
    }

    // ==================== 内部 ====================

    /**
     * 试着打开桌面的「小部件列表」页。
     *
     * @return true = 已经打开了；false = 这个 ROM 上没有已知入口
     */
    private static boolean openWidgetPicker(Activity a) {
        for (String[] page : LAUNCHER_WIDGET_PAGES) {
            try {
                Intent it = new Intent();
                it.setComponent(new ComponentName(page[0], page[1]));
                if (it.resolveActivity(a.getPackageManager()) == null) continue;
                a.startActivity(it);
                return true;
            } catch (Throwable ignored) { }
        }
        return false;
    }

    private static boolean hasWidgetPicker(Activity a) {
        for (String[] page : LAUNCHER_WIDGET_PAGES) {
            try {
                Intent it = new Intent();
                it.setComponent(new ComponentName(page[0], page[1]));
                if (it.resolveActivity(a.getPackageManager()) != null) return true;
            } catch (Throwable ignored) { }
        }
        return false;
    }

    /**
     * 引导：路径按 HyperOS 实测写。
     *
     * <p>别再写「长按空白 → 小部件」这种通用说法 —— HyperOS 上标准安卓小部件
     * 藏在「小部件中心 → 搜索 → 安卓小部件」里，不点进去根本看不到本 App。
     *
     * <p>「桌面快捷方式」是这一整套里最关键的一道开关：真机实测，关着时
     * requestPinAppWidget 会返回 true 却什么都不发生（桌面 AddItemActivity
     * 立刻自己结束）。打开后同样的调用会正常弹出系统确认框。
     */
    private static void showGuide(Activity a, String reason, Runnable onDismiss) {
        UiKit.Palette p = UiKit.palette(a);
        String steps = "桌面快捷方式权限未开启，无法创建桌面组件。\n\n"
                + (reason == null ? "" : reason + "。\n\n")
                + "手动添加步骤：\n"
                + "第 1 步：点下面的按钮直达权限页 →「其他权限」→「桌面快捷方式」→ 打开\n"
                + "　　　　（HyperOS 默认关闭；关着时系统会静默丢弃添加请求）\n"
                + "第 2 步：回到桌面，双指捏合 → 点「添加小部件」\n"
                + "第 3 步：点右上角搜索，输入「安卓小部件」；或下拉到列表底部点它 →\n"
                + "　　　　找到「HyperPickup」，长按拖到桌面\n\n"
                + "负一屏只接受小米官方小部件，安卓小部件放不进去（系统限制）；\n"
                + "放到桌面第 1 页最接近。";

        boolean perm = canOpenPermissionEditor(a);
        boolean picker = !perm && hasWidgetPicker(a);
        String primaryLabel = perm ? "去打开「桌面快捷方式」"
                : (picker ? "打开小部件列表" : "立即重试");
        android.app.Dialog dlg = UiKit.dialog(a, p, R.drawable.ic_grid, "添加到桌面", steps, null,
                UiKit.primary(primaryLabel, () -> {
                    if (perm) {
                        if (!openPermissionEditor(a)) openAppDetails(a);
                    } else if (!openWidgetPicker(a)) {
                        quickPin(a);
                    }
                }),
                UiKit.ghost("知道了", null));
        if (onDismiss != null) dlg.setOnDismissListener(x -> onDismiss.run());
    }

    /**
     * 打开 MIUI 的「应用权限」页（真机实测可直达本 App 的权限列表）。
     *
     * @return true = 已跳转
     */
    private static boolean openPermissionEditor(Activity a) {
        try {
            Intent it = new Intent(ACTION_MIUI_PERM_EDITOR)
                    .putExtra("extra_pkgname", a.getPackageName())
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (it.resolveActivity(a.getPackageManager()) == null) return false;
            a.startActivity(it);
            retryAfterPermission = true;   // 用户回来时自动再试一次
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 取走「授权回来要自动重试」的标记（取一次即清） */
    public static boolean consumePermissionRetry() {
        boolean r = retryAfterPermission;
        retryAfterPermission = false;
        return r;
    }

    /**
     * 供「配置清单」等外部入口直达「桌面快捷方式」权限页。
     * 先试 MIUI 权限编辑页（真机可直达本 App 权限列表），失败退系统应用详情页。
     *
     * <p>注意：这个权限（MIUIOP 10017）第三方读不到真实开关状态，跳过去后
     * 只能靠用户自行核对开关。所以调用方应把它当「引导确认」而非「状态查询」。
     *
     * @return true = 已跳转
     */
    public static boolean openDesktopShortcutPermissionPage(Activity a) {
        if (openPermissionEditor(a)) return true;
        return openAppDetails(a);
    }

    private static boolean canOpenPermissionEditor(Activity a) {
        try {
            Intent it = new Intent(ACTION_MIUI_PERM_EDITOR);
            return it.resolveActivity(a.getPackageManager()) != null;
        } catch (Throwable t) {
            return false;
        }
    }

    /** 兜底：系统「应用信息」页（任何 ROM 都有） */
    private static boolean openAppDetails(Activity a) {
        try {
            Intent it = new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    android.net.Uri.parse("package:" + a.getPackageName()))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            a.startActivity(it);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }
}
