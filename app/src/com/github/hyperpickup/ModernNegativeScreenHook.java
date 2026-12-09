package com.github.hyperpickup;

import android.appwidget.AppWidgetManager;
import android.content.Context;
import android.util.Log;
import java.lang.reflect.Modifier;
import java.util.List;


/**
 * HyperOS 负一屏（com.miui.personalassistant）组件接入 Hook。
 *
 * <p>负一屏“添加小部件 → 全部应用”的清单来自小米服务端，默认不含本应用，
 * 但负一屏本身用标准 Android AppWidgetHost 承载组件，且 AppWidgetManager 能枚举到
 * 本应用的 NegativeScreenWidgetProvider。本 Hook 在负一屏进程内做三件事：
 *   1) 把本应用作为一行“支持小部件应用”注入 Picker 应用清单（已真机验证）；
 *   2) 当进入本应用的详情时，注入一个本地标准 AppWidget 详情项；
 *   3) 放行负一屏对本应用 Provider 的独立进程校验。
 *
 * <p><b>跨版本通用</b>（v4.6.0）：业务类（picker.business.*、bean.*）各版本都是完整包名，
 * 直接按名 Hook；版本敏感的混淆类（MIUIWidgetCompat、DragHelper）改为
 * {@link PaCompat} 按“方法签名特征”动态定位，不再写死 utils.e1 / o9.c；
 * bean 构造器签名变化时按“参数类型逐位填充”自适应。任一 Hook 点失效只会打日志降级，
 * 不影响功能主体，也不影响桌面小组件与短信抓取。
 */
final class ModernNegativeScreenHook {
    private ModernNegativeScreenHook() {}

    private static final String TAG = "PickupNegative";
    private static final String PA = "com.miui.personalassistant";
    private static final String SELF = RuntimePaths.PKG;
    private static final String PROVIDER = SELF + ".NegativeScreenWidgetProvider";
    /**
     * 0.6.0：按卡片尺寸选对应比例的预览图。
     *
     * <p>此前 2×2 / 4×2 / 4×4 共用一张 600×432 的图，卡片比例分别是 1.0 / 2.18 / 1.05，
     * PA 按卡片区域缩放后必然拉伸变形。现在每种尺寸各有一张同比例图。
     */
    private static String previewUrlFor(int originStyle) {
        String name;
        // 0.8.4：资源名带 v2 后缀，避开 PA 侧 Glide 的旧图缓存（URL 不变会继续用旧缓存）
        if (originStyle == 1) name = "widget_preview_v4_2x2";
        else if (originStyle == 4) name = "widget_preview_v4_4x4";
        else name = "widget_preview_v4_4x2";
        return "android.resource://" + SELF + "/drawable/" + name;
    }

    /**
     * 0.8.4：负一屏预览图不再拉伸。
     *
     * <p>PA 的 {@code PickerItemContainer.showPreviewImage(...)} 里有两次
     * {@code setScaleType(FIT_XY)}（smali 实测，PA 25.41.91.00），FIT_XY 会把预览图
     * 强行拉满控件——图片比例（4x2 = 2.184）与部分卡片（实测 359x188dp ≈ 1.91）不一致时就变形。
     *
     * <p>这里在方法返回后把 ImageView 的 scaleType 改成 FIT_CENTER：图片按原比例等比缩放、
     * 完整可见，留白交给卡片背景，内容既不拉伸也不裁切。
     */
    /**
     * 兜底：Hook {@code PickerDetailResponseWrapper.getAppIcon()} / {@code getAppName()}，
     * 返回 null 时补成 {@code ""}。
     *
     * <p>PA 的 {@code PickerDetailFragment.updateShow()} 第一步就是
     * {@code wrapper.getAppIcon().length() == 0}（Kotlin :183），而 Kotlin 里 appIcon 是非空
     * String——正常 wrapper 不会是 null。但我们注入的 wrapper 是反射拼的，若构造器参数顺序
     * 与推断不符，appIcon 就可能是 null，导致 updateShow 直接 NPE → PA 进程崩溃 → 详情页
     * 「闪一下就退」。崩溃栈取证见 .todo.md「0.18.7 续2/续3」。
     *
     * <p>这个 guard 不依赖我们构造器的参数顺序，无论哪个 wrapper（我们的或 PA 自己的）
     * 到达 updateShow，只要 appIcon/appName 为 null 就兜成空串，根治 .length() NPE。
     * appIcon 非空时完全不改行为（updateShow 走 length()==0 分支显示默认图）。
     */
    private static void installWrapperNullGuardModern(ModernHookRuntime runtime, ClassLoader cl) {
        Class<?> wrapper = findClass(cl,
                PA + ".picker.business.detail.bean.PickerDetailResponseWrapper");
        if (wrapper == null) {
            log("wrapper null-guard skipped: PickerDetailResponseWrapper not found");
            return;
        }
        // 自适应版：不写死字段名，遍历全部无参 getter，按【返回类型】兜 null。
        // 之前枚举 getAppIcon/getAppName 是被动打地鼠，PA 加字段或改构造器就得跟着改。
        int hooked = 0;
        for (java.lang.reflect.Method m : wrapper.getDeclaredMethods()) {
            final Class<?> rt = m.getReturnType();
            if (m.getParameterCount() != 0) continue;
            final Object defaultVal = nullDefaultFor(rt);
            if (defaultVal == null) continue; // 基本类型/Drawable/bean：PA 侧先判空，保持 null
            final String name = m.getName();
            if (!name.startsWith("get") && !name.startsWith("is")) continue;
            try {
                runtime.hookAllMethods(wrapper, name, chain -> {
                    Object result = chain.proceed();
                    return result != null ? result : defaultVal;
                });
                hooked++;
            } catch (Throwable t) {
                logErr("wrapper null-guard hook failed " + name + ": ", t);
            }
        }
        log("wrapper null-guard installed (type-adaptive) modern=" + hooked);
    }

    /**
     * 按返回类型给出 null 时的安全默认值；返回 null 表示该类型无需/无法兜底。
     * String 是硬崩溃点（updateShow 的 getAppIcon().length()），装箱数防拆箱 NPE，
     * List 防遍历 NPE；Drawable 与各 bean 保持 null（PA 侧都先判空，造实例反而可能错）。
     */
    private static Object nullDefaultFor(Class<?> rt) {
        if (rt == String.class) return "";
        if (rt == Long.class) return Long.valueOf(0L);
        if (rt == Integer.class) return Integer.valueOf(0);
        if (rt == Boolean.class) return Boolean.FALSE;
        if (rt == Float.class) return Float.valueOf(0f);
        if (rt == Double.class) return Double.valueOf(0d);
        if (java.util.List.class.isAssignableFrom(rt)) return new java.util.ArrayList<>();
        if (java.util.Collection.class.isAssignableFrom(rt)) return new java.util.ArrayList<>();
        return null;
    }

    private static void installPreviewScaleHookModern(ModernHookRuntime runtime, ClassLoader cl) {
        Class<?> container = findClass(cl,
                "com.miui.personalassistant.picker.business.detail.widget.PickerItemContainer");
        if (container == null) {
            log("preview scale hook skipped: PickerItemContainer not found");
            return;
        }
        int hooked = runtime.hookAllMethods(container, "showPreviewImage", chain -> {
            Object result = chain.proceed();
            try {
                Object image = ModernHookRuntime.getField(chain.getThisObject(), "mImageView");
                if (image instanceof android.widget.ImageView) {
                    ((android.widget.ImageView) image)
                            .setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
                }
            } catch (Throwable ignored) { }
            return result;
        }).size();
        log("preview scale hook installed modern=" + hooked);
    }
    private static final String APP_NAME = "HyperPickup";

    /** PA 稳定类：详情页宿主（版本间同名）。 */
    private static final String CLS_PICKER_HOME = PA + ".picker.business.home.pages.PickerHomeActivity";
    /** PA 稳定类：负一屏 widget 条目信息（bitmap / appPackageName / status 都在这里）。 */
    private static final String CLS_ITEM_INFO = PA + ".widget.entity.ItemInfo";

    private static volatile boolean detailPending = false;
    private static volatile boolean pickupDetailActive = false;

    // ===== 0.18.7 方案 A：负一屏系统级 bind 兜底 =====
    /** PA 负一屏宿主自己的 AppWidgetHost 实例（从它调 allocateAppWidgetId 的 this 抓）。
     *  widget id 是 per-host 的，必须用 PA 认的同一个 host 分配，负一屏才会显示。 */
    private static volatile android.appwidget.AppWidgetHost paNegativeHost = null;
    /** 本轮「添加」PA 是否已成功把我们的 NegativeScreenWidgetProvider bind 上系统。
     *  bindAppWidgetIdIfAllowed 返回 true 且 provider 是我们时置位。 */
    private static volatile boolean paBoundOurNegativeProvider = false;
    /** 负一屏宿主(com.miui.personalassistant)所用 AppWidgetHost 的 hostId。
     *  12 Pro HyperOS3 实测 dumpsys appwidget: host=HostId{hostId:2048, pkg:com.miui.personalassistant}。
     *  PA 连 allocateAppWidgetId 都没调时，兜底自建同 hostId 的 host 来分配 id。 */
    private static final int NEG_FALLBACK_HOST_ID = 2048;
    /** 【仅测试】强制丢弃首次 messenger 投递以验证重试链路；发布版须置 false。 */
    private static final boolean FORCE_DROP_FOR_TEST = false; // 竞态重试已实测通过(1210-004918: drop->retry try1 success)，发布版关闭强制丢弃
    private static volatile boolean testDropDone = false;

    /** Modern API 102 entry point. Runs once the PA classloader is ready. */
    static void installModern(final ModernHookRuntime runtime, final ClassLoader cl) {
        installModern(runtime, cl, null);
    }

    /**
     * @param apkPath PA 进程自己的 base.apk 路径（ApplicationInfo.sourceDir）。
     *                onPackageReady 阶段 Application 尚未创建，拿不到 PackageManager，
     *                版本号只能直接解析 APK 的 AndroidManifest.xml。
     */
    static void installModern(final ModernHookRuntime runtime, final ClassLoader cl,
                              final String apkPath) {
        PaCompat.setRuntime(runtime);
        final Context ctx = ctxForVersion();
        // Context 可能为 null（Application 还没建）：此时直接用 apkPath 解析版本。
        ApkVersion.Info apk = (ctx == null && apkPath != null)
                ? ApkVersion.parse(apkPath) : null;
        String paVer = apk != null && apk.ok() ? apk.versionName : WidgetPin.paVersionName(ctx);
        long paCode = apk != null && apk.ok() ? apk.versionCode : WidgetPin.paVersionCode(ctx);
        boolean paTested = WidgetPin.PA_TESTED_VERSION_NAME.equals(paVer)
                && WidgetPin.PA_TESTED_VERSION_CODE == paCode;
        runtime.log(Log.INFO, TAG, "install start, PA=" + WidgetPin.PA_PACKAGE
                + " v=" + paVer + " (code=" + paCode + ")"
                + (paTested ? " [实测基线]" : " [未实测，通用适配]")
                + (ctx == null ? " [无Context·APK直读]" : "")
                + moduleVersionSuffix(ctx, apkPath));
        try { installAppListHookModern(runtime, cl); }
        catch (Throwable t) { runtime.log(Log.ERROR, TAG, "modern app-list hook setup failed", t); }
        try { installDetailHookModern(runtime, cl); }
        catch (Throwable t) { runtime.log(Log.ERROR, TAG, "modern detail hook setup failed", t); }
        try { installDragGateHooksModern(runtime, cl); }
        catch (Throwable t) { runtime.log(Log.ERROR, TAG, "modern drag-gate setup failed", t); }
        try { installProcessCompatHookModern(runtime, cl); }
        catch (Throwable t) { runtime.log(Log.ERROR, TAG, "modern process-compat setup failed", t); }
        try { installAddFlowDiagnosticsModern(runtime, cl); }
        catch (Throwable t) { runtime.log(Log.ERROR, TAG, "modern add-flow setup failed", t); }
        try { installWidgetBindDiagnosticsModern(runtime, cl); }
        catch (Throwable t) { runtime.log(Log.ERROR, TAG, "modern add-bind setup failed", t); }
        try { installSystemBindDiagnostics(runtime, cl); }
        catch (Throwable t) { runtime.log(Log.ERROR, TAG, "modern sysbind setup failed", t); }
        try { installMessengerRetryHook(runtime, cl); }
        catch (Throwable t) { runtime.log(Log.ERROR, TAG, "modern messenger-retry setup failed", t); }
        try { installPreviewScaleHookModern(runtime, cl); }
        catch (Throwable t) { runtime.log(Log.ERROR, TAG, "preview scale setup failed", t); }
        try { installWrapperNullGuardModern(runtime, cl); }
        catch (Throwable t) { runtime.log(Log.ERROR, TAG, "wrapper null-guard setup failed", t); }
        try { dumpClassProbe(cl); }
        catch (Throwable t) { runtime.log(Log.WARN, TAG, "class probe failed", t); }
        runtime.log(Log.INFO, TAG, "install done");
    }

    /**
     * 0.12.0：类探测表——把「哪些期望类在这个 PA 版本里不存在」一次列清。
     *
     * <h3>为什么需要</h3>
     * 原来每个 install 点各自 log 成败，散在几十行里。换 ROM 版本时，
     * 要人工从日志里挑出哪几个类 MISS——而 MISS 的类名正是「该补哪个候选」的唯一线索。
     * 这里集中输出一张表，一眼可见。
     *
     * <h3>输出形态</h3>
     * <pre>
     * ---- 类探测（PA 25.41.91.00）----
     * [ OK ] picker.business.list.PickerListViewModel
     * [MISS] picker.business.detail.PickerDetailRepository
     * 汇总：8/10 命中，MISS 项需按新版本补候选
     * </pre>
     */
    private static void dumpClassProbe(ClassLoader cl) {
        String[] expected = {
                PA + ".picker.business.list.PickerListViewModel",
                PA + ".picker.business.list.bean.PickerListAppData",
                PA + ".picker.business.detail.PickerDetailRepository",
                PA + ".picker.business.detail.PickerDetailViewModel",
                PA + ".picker.business.detail.PickerDetailFragment",
                PA + ".picker.business.home.pages.PickerHomeActivity",
                PA + ".widget.entity.ItemInfo",
                PA + ".utils.e1",
                PA + ".picker.business.detail.widget.PickerItemContainer",
                PA + ".picker.business.detail.bean.PickerDetailResponseMaml",
        };
        StringBuilder sb = new StringBuilder();
        sb.append("---- 类探测 ----\n");
        int ok = 0;
        for (String name : expected) {
            boolean found = findClass(cl, name) != null;
            if (found) ok++;
            sb.append(found ? "[ OK ] " : "[MISS] ")
                    .append(name.substring(PA.length() + 1)).append('\n');
        }
        sb.append("汇总：").append(ok).append('/').append(expected.length).append(" 命中");
        if (ok < expected.length) sb.append("，MISS 项需按新版本补候选");
        // 用 rawLog 逐行写：一条 log 里带换行会被日志打包截断
        for (String line : sb.toString().split("\n")) log(line);
    }

    /** 由 XposedEntry 在命中负一屏进程时调用。 */
    /**
     * Picker 应用清单：PickerListViewModel.getMData() 返回服务端清单。
     * 若清单里没有本应用，追加一行，widget 数量取本机实际枚举值。
     *
     * <p>getMData 是业务方法名，跨版本大概率稳定；找不到时退化为
     * “该类里所有无参返回 List 的方法”全 Hook（候选兜底）。
     */
    private static void installAppListHookModern(final ModernHookRuntime runtime, ClassLoader cl) {
        Class<?> vm = findClass(cl, PA + ".picker.business.list.PickerListViewModel");
        if (vm == null) { log("app list hook failed: PickerListViewModel not found"); return; }
        final Class<?> rowModel = findClass(cl, PA + ".picker.business.list.bean.PickerListAppData");
        List<java.lang.reflect.Method> installed = runtime.hookAllMethods(vm, "getMData",
                chain -> injectAppRow((List<?>) chain.proceed(), rowModel));
        if (!installed.isEmpty()) {
            HookHit.record("com.miui.personalassistant", "负一屏组件列表");
        log("app list hook installed (getMData, modern)");
            return;
        }
        int fallbackCount = 0;
        for (java.lang.reflect.Method method : vm.getDeclaredMethods()) {
            if (method.getParameterCount() != 0 || method.getReturnType() != List.class) continue;
            try {
                runtime.hook(method, chain -> injectAppRow((List<?>) chain.proceed(), rowModel));
                fallbackCount++;
            } catch (Throwable t) { logErr("app list fallback hook failed " + method + ": ", t); }
        }
        log(fallbackCount > 0 ? "app list hook installed (list-return fallback, modern)"
                : "app list hook failed: no supported method");
    }

    @SuppressWarnings("unchecked")
    private static Object injectAppRow(List<?> result, Class<?> rowModel) throws Throwable {
        if (result == null) return null;
        List<Object> list = (List<Object>) result;
        for (Object item : list) {
            try {
                if (SELF.equals(String.valueOf(ModernHookRuntime.callMethod(item, "getAppPackage"))))
                    return result;
            } catch (Throwable ignored) { }
        }
        if (list.size() < 10) return result;
        try {
            Context ctx = ctxForVersion();
            if (ctx == null) { log("app row skipped: PA context unavailable"); return result; }
            final int widgetCount = 3;
            if (rowModel == null) { log("PickerListAppData not found"); return result; }
            Object icon = ctx.getPackageManager().getApplicationIcon(SELF);
            ConstructorArgs args = new ConstructorArgs("1.0", SELF, APP_NAME,
                    AppVersion.code(ctx), AppVersion.dotted(ctx), "", widgetCount,
                    "qujianmazhushou", icon, 0);
            Class<?>[] sig = {String.class, String.class, String.class, int.class,
                    String.class, String.class, int.class, String.class,
                    android.graphics.drawable.Drawable.class, int.class};
            java.lang.reflect.Constructor<?> ctor = PaCompat.findConstructor(rowModel, sig);
            if (ctor == null) {
                ctor = pickRowConstructor(rowModel);
                if (ctor == null) { log("app row ctor not found"); return result; }
                java.util.List<String> sq = java.util.Arrays.asList(
                        "1.0", SELF, APP_NAME, "", "", "",
                        String.valueOf(widgetCount), "qujianmazhushou");
                java.util.ArrayDeque<Integer> iq = new java.util.ArrayDeque<>(
                        java.util.Arrays.asList(AppVersion.code(ctx), widgetCount, 0));
                java.util.Map<Class<?>, Object> typed = new java.util.HashMap<>();
                typed.put(android.graphics.drawable.Drawable.class, icon);
                args = new ConstructorArgs(PaCompat.buildArgs(ctor, sq, iq, typed));
                log("app row ctor fallback used");
            }
            ctor.setAccessible(true);
            list.add(ctor.newInstance(args.values));
            log("app row injected, widgets=" + widgetCount);
        } catch (Throwable t) { logErr("app row failed: ", t); }
        return result;
    }

    /** 兜底构造器挑选：优先参数里带 Drawable 的、参数个数最接近 10 的。 */
    private static java.lang.reflect.Constructor<?> pickRowConstructor(Class<?> model) {
        java.lang.reflect.Constructor<?> best = null;
        try {
            for (java.lang.reflect.Constructor<?> c : model.getDeclaredConstructors()) {
                boolean hasDrawable = false;
                for (Class<?> t : c.getParameterTypes()) {
                    if (t == android.graphics.drawable.Drawable.class) { hasDrawable = true; break; }
                }
                if (!hasDrawable) continue;
                if (best == null || Math.abs(c.getParameterCount() - 10)
                        < Math.abs(best.getParameterCount() - 10)) best = c;
            }
        } catch (Throwable ignored) { }
        return best;
    }

    /** 构造参数的中转结构：要么是已排好的值序列，要么携带自适应填充所需的材料。 */
    private static final class ConstructorArgs {
        final Object[] values;
        ConstructorArgs(Object... v) { this.values = v; }
    }

    /**
     * 详情：进入本应用详情时，服务端没有对应数据，会显示“正在努力适配中”。
     * 识别 getPickerData(implType=3, appPackage=PA) 作为本应用详情入口，
     * 在 getPickerDetailList 执行前预设本地 wrapper，让详情卡片真正显示。
     */
    private static void installDetailHookModern(final ModernHookRuntime runtime, final ClassLoader cl) {
        Class<?> repo = findClass(cl, PA + ".picker.business.detail.PickerDetailRepository");
        if (repo != null) {
            int count = runtime.hookAllMethods(repo, "getPickerData", chain -> {
                Object[] args = chain.getArgs().toArray();
                if (args.length > 1 && "3".equals(String.valueOf(args[0]))
                        && PA.equals(String.valueOf(args[1]))) {
                    detailPending = true;
                    log("detail request recognized");
                }
                return chain.proceed();
            }).size();
            log(count > 0 ? "detail repo hook installed (modern)" : "detail repo hook missing method");
        } else log("detail repo hook failed: class not found");

        Class<?> vm = findClass(cl, PA + ".picker.business.detail.PickerDetailViewModel");
        if (vm == null) { log("detail list hook failed: ViewModel not found"); return; }
        final Class<?> wrapperClass = findClass(cl,
                PA + ".picker.business.detail.bean.PickerDetailResponseWrapper");
        final java.lang.reflect.Field dataField = wrapperClass == null ? null
                : PaCompat.findField(vm, wrapperClass, "mPickerDetailData", "pickerDetailData", "mData");
        // 0.18.7：点「添加到负一屏」走 PickerDetailFragment.processWidgetAdd →
        // ViewModel.getDragItemInfo(position) → 从 mDataList(ArrayList) 按 position 取，
        // 再由 PickerDetailUtil.getAddTargetItemInfo 转 ItemInfo。我们只注入了
        // mPickerDetailData(wrapper，预览用)，从没填 mDataList → 取出 null → 静默放弃。
        // 所以在同一处把 responses 也填进 mDataList。字段 final 但可反射写；
        // 跨版本名可能不同，先按名字找，找不到再按 List 类型兜底。
        final java.lang.reflect.Field listField = PaCompat.findField(vm, java.util.List.class,
                "mDataList", "dataList", "pickerDetailDataList");
        int count = runtime.hookAllMethods(vm, "getPickerDetailList", chain -> {
            try {
                Object[] args = chain.getArgs().toArray();
                Object bundle = args.length > 0 ? args[0] : null;
                boolean target = detailPending;
                if (bundle instanceof android.os.Bundle) {
                    android.os.Bundle b = (android.os.Bundle) bundle;
                    StringBuilder dump = new StringBuilder("detail bundle:");
                    for (String key : b.keySet()) {
                        Object val = b.get(key);
                        dump.append(' ').append(key).append('=').append(val);
                        String value = String.valueOf(val);
                        if ((("appPackage".equals(key) || "app_package".equals(key)) && SELF.equals(value))
                                || value.contains("PickupWidget") || value.contains("pickup_widget")
                                || APP_NAME.equals(value)) target = true;
                    }
                    log(dump.toString());
                }
                if (target && dataField != null) {
                    Object wrapper = buildDetailWrapper(cl, chain.getThisObject(), listField);
                    if (wrapper != null) {
                        dataField.set(chain.getThisObject(), wrapper);
                        detailPending = false;
                        pickupDetailActive = true;
                        log("detail wrapper preset -> success fast path (modern)");
                    }
                }
            } catch (Throwable t) {
                // 0.18.7：之前只打 t.toString()，InvocationTargetException 不展开 cause，
                // 真因（哪个构造器、抛了什么）进不了日志。改为完整堆栈。
                logErr("detail wrapper preset failed: ", t);
            }
            return chain.proceed();
        }).size();
        log(count > 0 ? "detail list hook installed (modern)"
                : "detail list hook failed: method unavailable");
    }

    /**
     * 拖拽门禁（DragHelper）：预览图加载失败 / 本地条目没有服务端 bitmap 时禁止拖拽。
     * 实测版混淆名是 o9.c（c + b 两个静态 boolean 方法）；跨版本改为
     * 「类里同时存在 (PickerHomeActivity, ItemInfo, View)→boolean 与 (Context, View)→boolean
     * 两个静态方法」的特征定位，并回退到实测版名字。
     */
    private static void installDragGateHooksModern(final ModernHookRuntime runtime, ClassLoader cl) {
        final Class<?> pickerHome = findClass(cl, CLS_PICKER_HOME);
        final Class<?> itemInfo = findClass(cl, CLS_ITEM_INFO);
        if (pickerHome == null || itemInfo == null) {
            log("drag gate failed: stable classes missing");
            return;
        }
        List<Class<?>> helpers = PaCompat.findClassesWithPair(cl,
                new Class<?>[]{pickerHome, itemInfo, android.view.View.class},
                new Class<?>[]{android.content.Context.class, android.view.View.class});
        if (helpers.isEmpty()) {
            Class<?> legacy = findClass(cl, "o9.c");
            if (legacy != null) helpers.add(legacy);
            log("drag gate fallback to o9.c");
        }
        for (Class<?> helper : helpers) {
            for (java.lang.reflect.Method method : helper.getDeclaredMethods()) {
                if (!Modifier.isStatic(method.getModifiers()) || method.getReturnType() != boolean.class) continue;
                Class<?>[] params = method.getParameterTypes();
                boolean three = params.length == 3 && params[0] == pickerHome && params[1] == itemInfo;
                boolean two = params.length == 2 && params[0] == android.content.Context.class
                        && params[1] == android.view.View.class;
                if (!three && !two) continue;
                try {
                    runtime.hook(method, chain -> {
                        boolean original = Boolean.TRUE.equals(chain.proceed());
                        try {
                            if (three) {
                                Object item = chain.getArg(1);
                                String app = item == null ? ""
                                        : String.valueOf(ModernHookRuntime.getField(item, "appPackageName"));
                                if (SELF.equals(app) && !original) {
                                    log("target widget bitmap gate bypassed (modern)");
                                    return true;
                                }
                            } else if (pickupDetailActive && !original) {
                                log("local preview gate bypassed for injected pickup detail (modern)");
                                return true;
                            }
                        } catch (Throwable t) { logErr("modern drag gate failed=", t); }
                        return original;
                    });
                } catch (Throwable t) { logErr("modern drag gate hook failed: " + method + ": ", t); }
            }
        }
    }

    /**
     * 独立进程校验放行：PA 用 MIUIWidgetCompat（实测版 utils.e1）检查
     * Provider 进程名 == 包名 + ":widgetProvider"；本应用走主进程，会被判不兼容。
     *
     * <p>跨版本通用的解法分三层，任一命中即可：
     * <ol>
     *   <li>框架层：Hook PackageManager.getReceiverInfo——PA 任何版本都走这个 API 查
     *       Provider 的 processName，对查询结果里属于本应用的那份，把 processName
     *       改成包名 + ":widgetProvider"，让任何版本的校验逻辑自然放行；</li>
     *   <li>特征层：按「(Context, AppWidgetProviderInfo)→boolean」签名扫混淆类；</li>
     *   <li>名字层：回退实测版 utils.e1.e。</li>
     * </ol>
     */
    private static void installProcessCompatHookModern(final ModernHookRuntime runtime, ClassLoader cl) {
        try {
            Class<?> apm = findClass(cl, "android.app.ApplicationPackageManager");
            if (apm == null) throw new IllegalStateException("ApplicationPackageManager not found");
            int count = runtime.hookAllMethods(apm, "getReceiverInfo", chain -> {
                Object result = chain.proceed();
                try {
                    Object[] args = chain.getArgs().toArray();
                    if (args.length < 2 || !(args[1] instanceof android.content.ComponentName)) return result;
                    android.content.ComponentName cn = (android.content.ComponentName) args[1];
                    if (SELF.equals(cn.getPackageName()) && result instanceof android.content.pm.ActivityInfo) {
                        ((android.content.pm.ActivityInfo) result).processName = cn.getPackageName() + ":widgetProvider";
                        log("receiverInfo processName adjusted for SELF (modern)");
                    }
                } catch (Throwable ignored) { }
                return result;
            }).size();
            log("framework getReceiverInfo hook installed modern count=" + count);
        } catch (Throwable t) { logErr("framework getReceiverInfo hook failed=", t); }

        try {
            int count = 0;
            for (java.lang.reflect.Method method : PaCompat.findStaticBooleanMethods(cl,
                    android.content.Context.class, android.appwidget.AppWidgetProviderInfo.class)) {
                runtime.hook(method, chain -> {
                    boolean result = Boolean.TRUE.equals(chain.proceed());
                    try {
                        Object info = chain.getArgs().size() > 1 ? chain.getArg(1) : null;
                        Object provider = info == null ? null : ModernHookRuntime.getField(info, "provider");
                        String pkg = provider == null ? "" : String.valueOf(
                                ModernHookRuntime.callMethod(provider, "getPackageName"));
                        if (SELF.equals(pkg) && !result) return true;
                    } catch (Throwable ignored) { }
                    return result;
                });
                count++;
            }
            log("compat gates hooked by signature modern=" + count);
        } catch (Throwable t) { logErr("compat signature hook failed=", t); }

        try {
            Class<?> compat = findClass(cl, PA + ".utils.e1");
            if (compat != null) {
                int count = runtime.hookAllMethods(compat, "e", chain -> {
                    boolean result = Boolean.TRUE.equals(chain.proceed());
                    try {
                        Object info = chain.getArgs().size() > 1 ? chain.getArg(1) : null;
                        Object provider = info == null ? null : ModernHookRuntime.getField(info, "provider");
                        String pkg = provider == null ? "" : String.valueOf(
                                ModernHookRuntime.callMethod(provider, "getPackageName"));
                        if (SELF.equals(pkg) && !result) return true;
                    } catch (Throwable ignored) { }
                    return result;
                }).size();
                log("legacy utils.e1 hook installed modern count=" + count);
            }
        } catch (Throwable t) { logErr("legacy utils.e1 hook failed=", t); }
    }

    /** 只读记录添加流程的关键返回值，用来定位按钮无效果发生在哪一级。 */
    private static void installAddFlowDiagnosticsModern(final ModernHookRuntime runtime, ClassLoader cl) {
        try {
            Class<?> vm = findClass(cl, PA + ".picker.business.detail.PickerDetailViewModel");
            if (vm != null) {
                runtime.hookAllMethods(vm, "getDragItemInfo", chain -> {
                    Object result = chain.proceed();
                    try {
                        log("getDragItemInfo pos=" + (chain.getArgs().isEmpty() ? "?" : chain.getArg(0)) + " -> " + result);
                        if (result != null) {
                            Object info = ModernHookRuntime.getField(result, "providerInfo");
                            log("drag providerInfo=" + info + " status=" + ModernHookRuntime.getIntField(result, "status")
                                    + " itemType=" + ModernHookRuntime.getIntField(result, "itemType"));
                        }
                    } catch (Throwable t) { logErr("drag diagnostic=", t); }
                    return result;
                });
                runtime.hookAllMethods(vm, "isWidgetAddable", chain -> {
                    Object original = chain.proceed();
                    boolean result = Boolean.TRUE.equals(original);
                    String pos = chain.getArgs().isEmpty() ? "?" : String.valueOf(chain.getArg(0));
                    // 0.18.7：我们构造的 wrapper isPay/isBought 都是默认 false，PA 的
                    // isWidgetAddable 只在 isPay() 或 (isBought()&&isAuthorityPass()) 时返回 true，
                    // 于是注入组件恒判不可加 → addWidgetOrMaMl result=false → 点了没反应。
                    // 注入态(pickupDetailActive)下本组件是自家免费组件、无付费/授权门槛，
                    // 直接放行；非注入态完全走 PA 原判定，不影响正常组件。
                    if (!result && pickupDetailActive) {
                        log("isWidgetAddable forced true for injected pickup detail pos=" + pos);
                        result = true;
                    } else {
                        log("isWidgetAddable pos=" + pos + " -> " + result);
                    }
                    return result;
                });
                log("add-flow vm diagnostics installed modern");
            }
        } catch (Throwable t) { logErr("add-flow vm diagnostics failed=", t); }
        try {
            Class<?> fragment = findClass(cl, PA + ".picker.business.detail.PickerDetailFragment");
            if (fragment != null) {
                runtime.hookAllMethods(fragment, "clickAddButton", chain -> {
                    log("clickAddButton addToPA=" + chain.getArg(0) + " pos=" + chain.getArg(1));
                    return chain.proceed();
                });
                runtime.hookAllMethods(fragment, "processWidgetAdd", chain -> {
                    try {
                        Object adapter = ModernHookRuntime.getField(chain.getThisObject(), "mVp2Adapter");
                        Object containers = adapter == null ? null
                                : ModernHookRuntime.callMethod(adapter, "getMContentItemView");
                        Object viewPager = ModernHookRuntime.getField(chain.getThisObject(), "mViewPager2");
                        log("processWidgetAdd pos=" + chain.getArg(0) + " viewPager=" + viewPager
                                + " adapter=" + adapter + " containers=" + containers);
                    } catch (Throwable t) { logErr("processWidgetAdd inspect=", t); }
                    Object result = chain.proceed();
                    log("processWidgetAdd returned");
                    // 方案 A：PA 详情页 bind 是异步且有竞态（同代码时好时坏，已实测）。
                    // 延迟检查：若 PA 没把我们的组件 bind 上系统，就用它自己的 host 主动补一次系统 bind。
                    scheduleNegativeBindFallback(chain.getThisObject());
                    return result;
                });
                log("add-flow fragment diagnostics installed modern");
            }
        } catch (Throwable t) { logErr("add-flow fragment diagnostics failed=", t); }
        try {
            Class<?> controller = findClass(cl,
                    PA + ".picker.business.detail.utils.PickerDetailActionController");
            if (controller != null) {
                runtime.hookAllMethods(controller, "addWidgetOrMaMl", chain -> {
                    log("addWidgetOrMaMl invoked item=" + chain.getArg(1));
                    Object result = chain.proceed();
                    log("addWidgetOrMaMl result=" + result);
                    return result;
                });
                log("add-flow controller diagnostics installed modern");
            }
        } catch (Throwable t) { logErr("add-flow controller diagnostics failed=", t); }
        try {
            Class<?> manager = AppWidgetManager.class;
            int count = runtime.hookAllMethods(manager, "bindAppWidgetIdIfAllowed", chain -> {
                Object result = chain.proceed();
                // 方案 A：PA 原生 bind 若成功绑了我们的组件，置位标志，兜底就不必再补。
                try {
                    boolean ok = Boolean.TRUE.equals(result);
                    boolean ours = false;
                    for (Object a : chain.getArgs()) {
                        if (a instanceof android.content.ComponentName && SELF.equals(
                                ((android.content.ComponentName) a).getPackageName())) { ours = true; break; }
                    }
                    if (ok && ours) {
                        paBoundOurNegativeProvider = true;
                        log("SYSBIND our NegativeScreenWidgetProvider bound ok (by PA)");
                    }
                } catch (Throwable t) { logErr("bind detect failed=", t); }
                log("bindAppWidgetIdIfAllowed args=" + chain.getArgs() + " result=" + result);
                return result;
            }).size();
            log("AppWidgetManager bind diagnostic installed modern=" + count);
        } catch (Throwable t) { logErr("bind diagnostic failed=", t); }
    }

    /**
     * 0.18.7：定位「添加到负一屏」最终 bind 前的拒绝点。
     * 字节码链：addWidgetOrMaMl → PickerHomeActivity.addWidget → picker.util.m.j(...)Z，
     * j 的全部 return false 出口（12 Pro: 4484/4534/4621/4738/4828 行）都先调
     * utils.a2.a(int reason, Context) 再 return false —— 这是 PA 添加失败统一上报点，
     * hook 它拿 reason code 即可精确定位拒绝原因，无需逐指令猜、也不必逐层追混淆名打补丁。
     * 另 hook j 总闸返回值、a8.m.a()/b(String)、MIUIWidgetCompat.d 三个分支判据。
     * 全部带 pickupDetailActive 门禁，非注入态不记录，避免噪音。
     */
    private static void installWidgetBindDiagnosticsModern(final ModernHookRuntime runtime, ClassLoader cl) {
        // 1) picker.util.m.j —— 添加链最后一层总闸，返回 false 即 bindAppWidget 未执行
        try {
            Class<?> m = findClass(cl, PA + ".picker.util.m");
            if (m != null) {
                runtime.hookAllMethods(m, "j", chain -> {
                    Object result = chain.proceed();
                    if (pickupDetailActive) {
                        log("bind m.j args=" + chain.getArgs().size() + " -> " + result
                                + " (false=bind 未执行)");
                    }
                    return result;
                });
                log("bind m.j diagnostic installed modern");
            } else log("bind m.j diagnostic failed: class not found");
        } catch (Throwable t) { logErr("bind m.j diagnostic failed=", t); }
        // 2) utils.a2.a(int reason, Context) —— j 所有 false 出口的统一上报点，记录 reason code
        try {
            Class<?> a2 = findClass(cl, PA + ".utils.a2");
            if (a2 != null) {
                runtime.hookAllMethods(a2, "a", chain -> {
                    if (pickupDetailActive) {
                        Object[] args = chain.getArgs().toArray();
                        if (args.length >= 1 && args[0] instanceof Integer) {
                            StringBuilder sb = new StringBuilder("bind REJECT reason=").append(args[0]);
                            for (int i = 1; i < args.length; i++) {
                                sb.append(" arg").append(i).append('=').append(args[i]);
                            }
                            log(sb.toString());
                        }
                    }
                    return chain.proceed();
                });
                log("bind a2 reason reporter installed modern");
            } else log("bind a2 diagnostic failed: class not found");
        } catch (Throwable t) { logErr("bind a2 diagnostic failed=", t); }
        // 3) a8.m.a() / b(String) —— j 内两个分支判据（stack 可用性 / 包名校验）
        try {
            Class<?> am = findClass(cl, "a8.m");
            if (am != null) {
                runtime.hookAllMethods(am, "a", chain -> {
                    Object result = chain.proceed();
                    if (pickupDetailActive) log("bind a8.m.a() -> " + result);
                    return result;
                });
                runtime.hookAllMethods(am, "b", chain -> {
                    Object result = chain.proceed();
                    if (pickupDetailActive) {
                        log("bind a8.m.b(" + (chain.getArgs().isEmpty() ? "?" : chain.getArg(0))
                                + ") -> " + result);
                    }
                    return result;
                });
                log("bind a8.m diagnostics installed modern");
            } else log("bind a8.m diagnostic failed: class not found");
        } catch (Throwable t) { logErr("bind a8.m diagnostic failed=", t); }
        // 4) MIUIWidgetCompat.d(Context, providerInfo) —— status==1 分支判据
        try {
            Class<?> compat = findClass(cl, PA + ".utils.MIUIWidgetCompat");
            if (compat != null) {
                runtime.hookAllMethods(compat, "d", chain -> {
                    Object result = chain.proceed();
                    if (pickupDetailActive) log("bind MIUIWidgetCompat.d -> " + result);
                    return result;
                });
                log("bind MIUIWidgetCompat.d diagnostic installed modern");
            } else log("bind MIUIWidgetCompat.d diagnostic failed: class not found");
        } catch (Throwable t) { logErr("bind MIUIWidgetCompat.d diagnostic failed=", t); }
    }

    /**
     * 0.18.7 方案 A（系统级 bind）可行性取证。
     * 背景：PA Picker 添加链已全过(m.j=true,无 REJECT)，但真正 bind 藏在跨版本漂移的混淆异步块
     * (od.c.b)里追不动。转 A：绕过 PA UI，用 Android 标准 AppWidgetHost/AppWidgetManager 直接 bind。
     * 关键未知量：负一屏宿主用的 AppWidgetHost 的 hostId —— widget id 是 per-host 的，
     * 用错 host 分配的 id 负一屏不认。
     * 取证方式：hook 系统 AppWidgetHost.allocateAppWidgetId / deleteAppWidgetId 与
     * AppWidgetManager.bindAppWidgetIdIfAllowed。**让用户在负一屏手动添加任意一个正常 widget**，
     * 即可抓到真实 hostId + 分配的 appWidgetId + bind 调用参数，作为系统 bind 我们
     * NegativeScreenWidgetProvider 的参数模板。这步只读记录、不改任何行为。
     */
    private static void installSystemBindDiagnostics(final ModernHookRuntime runtime, ClassLoader cl) {
        try {
            runtime.hookAllMethods(android.appwidget.AppWidgetHost.class, "allocateAppWidgetId", chain -> {
                Object r = chain.proceed();
                try {
                    Object hostObj = chain.getThisObject();
                    int hostId = -1;
                    try {
                        Object hid = ModernHookRuntime.callMethod(hostObj, "getHostId");
                        if (hid instanceof Integer) hostId = (Integer) hid;
                    } catch (Throwable ignored) { }
                    // 方案 A：缓存 PA 负一屏宿主自己的 AppWidgetHost，兜底 bind 复用它分配 id，
                    // 保证分配的 appWidgetId 属于负一屏认的那个 host。
                    if (hostObj instanceof android.appwidget.AppWidgetHost) {
                        paNegativeHost = (android.appwidget.AppWidgetHost) hostObj;
                    }
                    log("SYSBIND allocateAppWidgetId host=@" + Integer.toHexString(
                            System.identityHashCode(hostObj)) + " hostId=" + hostId
                            + " -> appWidgetId=" + r + " (host cached)");
                } catch (Throwable t) { logErr("SYSBIND allocate log failed=", t); }
                return r;
            });
            log("SYSBIND AppWidgetHost.allocateAppWidgetId hooked");
        } catch (Throwable t) { logErr("SYSBIND allocate hook failed=", t); }
        try {
            runtime.hookAllMethods(android.appwidget.AppWidgetHost.class, "deleteAppWidgetId", chain -> {
                log("SYSBIND deleteAppWidgetId id="
                        + (chain.getArgs().isEmpty() ? "?" : chain.getArg(0)));
                return chain.proceed();
            });
        } catch (Throwable t) { logErr("SYSBIND delete hook failed=", t); }
        // 负一屏宿主恢复/初始化时会 startListening —— 此时缓存 PA 自己的 AppWidgetHost，
        // 不依赖「添加」时是否 allocate。兜底优先用它（比自建 hostId 更贴近 PA 真实宿主）。
        try {
            runtime.hookAllMethods(android.appwidget.AppWidgetHost.class, "startListening", chain -> {
                try {
                    Object h = chain.getThisObject();
                    if (h instanceof android.appwidget.AppWidgetHost) {
                        paNegativeHost = (android.appwidget.AppWidgetHost) h;
                        log("SYSBIND cached PA AppWidgetHost via startListening");
                    }
                } catch (Throwable ignored) { }
                return chain.proceed();
            });
        } catch (Throwable t) { logErr("SYSBIND startListening hook failed=", t); }
        // AppWidgetManager 是抽象类，bindAppWidgetIdIfAllowed 实现在 Impl，可能 hook 不到；
        // 尽力而为，hook 不到也不影响 hostId 取证（allocate 走 AppWidgetHost 一定命中）。
        try {
            int n = runtime.hookAllMethods(android.appwidget.AppWidgetManager.class,
                    "bindAppWidgetIdIfAllowed", chain -> {
                        Object[] args = chain.getArgs().toArray();
                        StringBuilder sb = new StringBuilder("SYSBIND bindAppWidgetIdIfAllowed");
                        for (int i = 0; i < args.length; i++) {
                            sb.append(" arg").append(i).append('=').append(args[i]);
                        }
                        Object r = chain.proceed();
                        log(sb.append(" -> ").append(r).toString());
                        return r;
                    }).size();
            log("SYSBIND AppWidgetManager.bindAppWidgetIdIfAllowed hooked count=" + n);
        } catch (Throwable t) { logErr("SYSBIND bindAppWidgetIdIfAllowed hook failed=", t); }
        log("SYSBIND system bind diagnostics installed (负一屏手动加任意 widget 触发)");
    }

    /**
     * 0.18.7 治本：PA 详情页「添加到负一屏」的真正 bind 走 od.c Messenger 总线——
     * od.c.b(od.a) → od.c$d(od.a) 把消息分发给已注册的 handler，handler 才真正执行 bind。
     * od.c$d 有三个丢弃出口（messengerTo==-1 / messengerFlag==-1 / handlers.isEmpty()），
     * 任一满足就 return false，消息被丢、bind 不执行。实测竞态即「handler 尚未注册 → queue empty」。
     * 本 hook：定位该分发器（特征：含 CopyOnWriteArraySet 字段 + 1参 boolean 方法，其参数消息类
     * 含 int,int,Object,boolean 字段结构——均不依赖漂移混淆名），在它 return false 时自动延迟重试
     * 投递同一条消息，直到 handler 注册、消息被处理。重试走 PA 自己的 messenger → 完整 bind + stack 登记，
     * 所以能真正上屏（区别于自建 host bind 那种「bind 成功但 PA 列表不知道」的假成功）。
     */
    private static void installMessengerRetryHook(final ModernHookRuntime runtime, ClassLoader cl) {
        Class<?> dispatcher = null;
        java.lang.reflect.Method dMethod = null;
        try {
            for (Class<?> c : PaCompat.obfuscatedClasses(cl)) {
                boolean hasSet;
                try {
                    hasSet = false;
                    for (java.lang.reflect.Field f : c.getDeclaredFields()) {
                        if (f.getType() == java.util.concurrent.CopyOnWriteArraySet.class) { hasSet = true; break; }
                    }
                } catch (Throwable ignored) { continue; } // 个别类引用缺失(如 PubSubTrack)，跳过不中断扫描
                if (!hasSet) continue;
                java.lang.reflect.Method[] methods;
                try { methods = c.getDeclaredMethods(); } catch (Throwable ignored) { continue; }
                for (java.lang.reflect.Method m : methods) {
                    if (m.getReturnType() != boolean.class || m.getParameterTypes().length != 1) continue;
                    Class<?> msgType = m.getParameterTypes()[0];
                    int ints = 0, objs = 0, bools = 0;
                    try {
                        for (java.lang.reflect.Field f : msgType.getDeclaredFields()) {
                            if (f.getType() == int.class) ints++;
                            else if (f.getType() == boolean.class) bools++;
                            else if (!f.getType().isPrimitive()) objs++;
                        }
                    } catch (Throwable ignored) { continue; }
                    if (ints >= 2 && objs >= 1 && bools >= 1) { dispatcher = c; dMethod = m; break; }
                }
                if (dispatcher != null) break;
            }
        } catch (Throwable t) { logErr("messenger dispatcher scan failed=", t); }
        if (dispatcher == null || dMethod == null) {
            log("messenger retry hook failed: dispatcher not found");
            return;
        }
        final java.lang.reflect.Method dm = dMethod;
        runtime.hookAllMethods(dispatcher, dm.getName(), chain -> {
            Object msg = chain.getArg(0);
            Object r = chain.proceed();
            // 【仅测试】强制首次判为丢弃，制造竞态，验证「丢弃→重试→成功」链路。
            // 重试的 dm.invoke 直接反射调原方法、不经本 hook，不受此开关影响，必真实执行。
            if (FORCE_DROP_FOR_TEST && !testDropDone) {
                testDropDone = true;
                log("TEST force-drop 1st post to simulate race, trigger retry");
                scheduleMessengerRetry(chain.getThisObject(), dm, msg);
                return false;
            }
            if (Boolean.FALSE.equals(r)) {
                log("messenger post dropped (handler not ready), schedule retry");
                scheduleMessengerRetry(chain.getThisObject(), dm, msg);
            }
            return r;
        });
        log("messenger retry hook installed on " + dispatcher.getName() + "." + dm.getName());
    }

    /** 消息被丢弃后延迟重试投递，等负一屏 widget handler 注册完成；最多 15 次 x 400ms。 */
    private static void scheduleMessengerRetry(final Object dispatcher,
                                                final java.lang.reflect.Method dm,
                                                final Object msg) {
        final android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
        final int[] tries = {0};
        h.postDelayed(new Runnable() {
            @Override public void run() {
                try {
                    if (tries[0] >= 15) { log("messenger retry give up after 15 tries"); return; }
                    tries[0]++;
                    dm.setAccessible(true);
                    Object res = dm.invoke(dispatcher, msg);
                    if (Boolean.TRUE.equals(res)) {
                        log("messenger retry success on try " + tries[0]);
                        return;
                    }
                    h.postDelayed(this, 400);
                } catch (Throwable t) { logErr("messenger retry failed=", t); }
            }
        }, 400);
    }


    /** 点添加后延迟检查：PA 的详情页 bind 是异步且有竞态，等一会儿看它有没有真 bind 上；
     *  没 bind 就用 PA 自己的 AppWidgetHost 主动补一次系统级 bind，保证上屏。 */
    private static void scheduleNegativeBindFallback(final Object fragment) {
        final android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
        h.postDelayed(new Runnable() {
            @Override public void run() {
                try { performNegativeBindFallback(fragment); }
                catch (Throwable t) { logErr("negative bind fallback failed=", t); }
            }
        }, 1500L);
    }

    /**
     * 0.18.7 方案 A 兜底：不依赖任何 PA 混淆类名，只用 Android 标准 API。
     * 前置：paNegativeHost 必须已从 PA 自己的 allocateAppWidgetId 抓到（同一个 host 分配的
     * appWidgetId 负一屏才认）。若 PA 已 bind（标志位或已有实例）则跳过，避免重复添加。
     */
    private static void performNegativeBindFallback(Object fragment) {
        android.content.Context ctx = null;
        try {
            Object c = ModernHookRuntime.callMethod(fragment, "getContext");
            if (c instanceof android.content.Context) ctx = (android.content.Context) c;
        } catch (Throwable ignored) { }
        if (ctx == null) { log("FALLBACK skip: no context"); return; }
        if (paBoundOurNegativeProvider) { log("FALLBACK skip: PA already bound our provider"); return; }
        android.appwidget.AppWidgetHost host = paNegativeHost;
        if (host == null) {
            // PA 这次连 allocateAppWidgetId 都没调（比 bind 竞态更早的失败），缓存为空。
            // 无条件兜底：自建一个负一屏 hostId 的 AppWidgetHost 来分配 id。只 allocate 不
            // startListening，不会与 PA 已有 host 产生连接冲突。
            try {
                host = new android.appwidget.AppWidgetHost(ctx, NEG_FALLBACK_HOST_ID);
                log("FALLBACK self-created AppWidgetHost hostId=" + NEG_FALLBACK_HOST_ID);
            } catch (Throwable t) {
                logErr("FALLBACK create host failed=", t);
                log("FALLBACK skip: cannot obtain AppWidgetHost");
                return;
            }
        }
        final android.content.ComponentName provider = new android.content.ComponentName(
                SELF, SELF + ".NegativeScreenWidgetProvider");
        android.appwidget.AppWidgetManager mgr = android.appwidget.AppWidgetManager.getInstance(ctx);
        // 注意：不能用 mgr.getAppWidgetIds(provider) 判重 —— 该 API 校验「调用者包==provider 包」，
        // 在 PA 进程(uid 10138)里查我们(uid 10397)的 provider 会抛 SecurityException
        // ("Package com.github.hyperpickup does not belong to 10138")，异常发生在 bind 之前。
        // 判重只用上面的 paBoundOurNegativeProvider 标志位。
        int id = host.allocateAppWidgetId();
        android.os.Bundle opts = new android.os.Bundle();
        opts.putInt("appWidgetMinWidth", 176);
        opts.putInt("appWidgetMaxWidth", 176);
        opts.putInt("appWidgetMinHeight", 176);
        opts.putInt("appWidgetMaxHeight", 176);
        boolean ok = mgr.bindAppWidgetIdIfAllowed(id, android.os.Process.myUserHandle(), provider, opts);
        log("FALLBACK system bind id=" + id + " provider=" + provider + " -> " + ok);
        if (ok) paBoundOurNegativeProvider = true;
    }




    private static Context ctxForVersion() {
        Context c = appCtxVia("currentApplication");
        if (c != null) return c;
        // applicationReady 之前 currentApplication() 返回 null，改走 currentActivityThread().getApplication()
        try {
            Class<?> thread = Class.forName("android.app.ActivityThread");
            Object cur = ModernHookRuntime.callStaticMethod(thread, "currentActivityThread");
            if (cur != null) {
                Object app = ModernHookRuntime.callMethod(cur, "getApplication");
                if (app instanceof Context) return (Context) app;
            }
        } catch (Throwable ignored) { }
        return null;
    }

    private static Context appCtxVia(String staticMethod) {
        try {
            Class<?> thread = Class.forName("android.app.ActivityThread");
            Object app = ModernHookRuntime.callStaticMethod(thread, staticMethod);
            return app instanceof Context ? (Context) app : null;
        } catch (Throwable ignored) { return null; }
    }

    /** 构造一个指向本应用 PickupWidgetProvider 的标准 AppWidget 详情项。 */
    private static Object buildDetailResponse(ClassLoader cl, String unique, int originStyle,
                                              int appWidth, int appHeight) throws Throwable {
        Class<?> widgetClass = findClass(cl,
                PA + ".picker.business.detail.bean.PickerDetailResponseWidget");
        Class<?> responseClass = findClass(cl,
                PA + ".picker.business.detail.bean.PickerDetailResponse");
        if (widgetClass == null || responseClass == null) {
            throw new IllegalStateException("PickerDetailResponse beans not found");
        }
        // 通过本地 APK 资源提供静态预览图，避免详情卡因空 URL 留白。
        // PA 详情页的 Glide loader 支持 android.resource://<package>/drawable/<name>。
        // Glide 负一屏 loader 使用 PA 进程，android.resource 的 authority 必须是宿主包名；
        // 以本模块包名作 authority 会在 PA 进程内解析失败。
        final String previewUrl = previewUrlFor(originStyle);
        final Object widget = newWidget(cl, widgetClass, appWidth, appHeight, previewUrl);
        Class<?> tip = findClass(cl, PA + ".picker.business.detail.bean.PickerDetailTipStr");
        Class<?> supper = findClass(cl, PA + ".picker.business.detail.bean.PickerDetailSupperAppInfo");
        Class<?> maml = findClass(cl, PA + ".picker.business.detail.bean.PickerDetailResponseMaml");
        Class<?> drm = findClass(cl, "miui.drm.DrmManager$DrmResult");

        // 实测版构造器（21 参，originStyle 在第 5 位：1=2x2 2=4x2 4=4x4）。
        Class<?>[] knownSig = {String.class, String.class, int.class, int.class, int.class,
                String.class, String.class, String.class, String.class, int.class,
                String.class, String.class, String.class, String.class, String.class,
                Object.class, Object.class, Object.class, Object.class, Long.class, Object.class};
        java.lang.reflect.Constructor<?> ctor = PaCompat.findConstructor(responseClass, knownSig);
        if (ctor != null) {
            // 0.18.7：第 16 参 installInfo（PickerDetailTipStr）在这版 PA 里是【非空】参数。
            // 之前传 null，被 PickerDetailResponseWrapper 合成构造器的 h.f(p11,"installInfo")
            // 非空校验拦下，抛 NPE → 三档全挂 → 详情页只剩「正在努力适配中」占位。
            // 字节码取证见 .todo.md「0.18.7 续」。jadx 把 installInfo 标 @Nullable 是误标
            // （该版 PA Kotlin metadata 损坏），以运行时 NPE + 字节码 h.f 校验为准。
            Object tipInstance = newTipStr(cl, tip);
            return ctor.newInstance(unique, unique, 1, 0, originStyle,
                    SELF, "", APP_NAME, AppVersion.dotted(ctxForVersion()), AppVersion.code(ctxForVersion()),
                    "", AppVersion.dotted(ctxForVersion()), "", "", "",
                    tipInstance, null, widget, null, null, null);
        }
        // 自适应：挑「参数类型集合包含 widget/tip/supper/maml」且参数最少的构造器，
        // 按“参数类型逐位填充”构造（String 走队列、int 走队列、bean 按类型精确匹配）。
        ctor = PaCompat.findBeanConstructor(responseClass,
                widgetClass, tip, supper, maml);
        if (ctor == null) throw new IllegalStateException("no usable PickerDetailResponse ctor");
        java.util.List<String> sq = java.util.Arrays.asList(
                unique, unique, SELF, "", APP_NAME,
                AppVersion.dotted(ctxForVersion()), "", AppVersion.dotted(ctxForVersion()),
                "", "", "", "");
        java.util.ArrayDeque<Integer> iq = new java.util.ArrayDeque<>(
                java.util.Arrays.asList(1, 0, originStyle, AppVersion.code(ctxForVersion())));
        java.util.Map<Class<?>, Object> typed = new java.util.HashMap<>();
        typed.put(widgetClass, widget);
        java.lang.reflect.Constructor<?> finalCtor = ctor;
        log("response ctor fallback: " + finalCtor.getParameterCount() + " params");
        return ctor.newInstance(PaCompat.buildArgs(ctor, sq, iq, typed));
    }

    /**
     * 拼接「本模块自身版本」后缀，挂到 install 日志上。
     *
     * <p>只打 PA 版本看不出注入的是哪个构建——曾因 diag 里无法区分新旧行代码白测一轮
     * （PA 进程没重启时跑的还是上一版 Hook）。这里补上模块 versionName/versionCode，
     * 以及 ctx 为 null 时的兜底（直接解析 APK）。拿到版本即返回 {@code " · 模块=Vx.y.z(code)"}，
     * 全都拿不到返回空串（不阻塞 install）。
     */
    private static String moduleVersionSuffix(Context ctx, String apkPath) {
        try {
            String name = AppVersion.dotted(ctx);
            int code = AppVersion.code(ctx);
            if (name != null && !name.isEmpty()) {
                return " · 模块=V" + name + "(" + code + ")";
            }
            if (apkPath != null) {
                ApkVersion.Info apk = ApkVersion.parse(apkPath);
                if (apk != null && apk.ok()) {
                    return " · 模块=V" + apk.versionName + "(" + apk.versionCode + ")[APK直读]";
                }
            }
        } catch (Throwable ignored) { }
        return "";
    }

    /**
     * 构造 PickerDetailTipStr（installInfo 字段类型），供 21 参构造器第 16 参使用。
     *
     * <p>实测签名 {@code PickerDetailTipStr(String upgradeInfo, String unInstallInfo)}，
     * 两个参数都是 @NotNull String（字节码 baksmali 确认）。installInfo 在这版 PA 里是非空参数，
     * 传 null 会被非空校验拦下抛 NPE，所以这里反射构造一个非空实例。
     * 找不到两参 String 构造器时返回 null，让调用方回退到原行为（仅损失 installInfo，不致命）。
     */
    private static Object newTipStr(ClassLoader cl, Class<?> tipClass) {
        if (tipClass == null) return null;
        try {
            java.lang.reflect.Constructor<?> ctor = tipClass.getConstructor(String.class, String.class);
            return ctor.newInstance("正在取件码", "正在取件码");
        } catch (Throwable t) {
            logErr("tip str ctor failed: ", t);
            return null;
        }
    }

    /** PickerDetailResponseWidget 构造：实测签名优先，失败按类型序列自适应。 */
    private static Object newWidget(ClassLoader cl, Class<?> widgetClass,
                                    int appWidth, int appHeight, String previewUrl) throws Throwable {
        Class<?>[] sig = {String.class, String.class, String.class, String.class, String.class,
                int.class, int.class, int.class, List.class, int.class, boolean.class,
                android.os.Bundle.class};
        java.lang.reflect.Constructor<?> ctor = PaCompat.findConstructor(widgetClass, sig);
        if (ctor != null) {
            return ctor.newInstance(PROVIDER, APP_NAME, "待取件码", previewUrl, previewUrl,
                    0, appWidth, appHeight, null, 1, true, null);
        }
        ctor = PaCompat.findBeanConstructor(widgetClass, String.class, List.class);
        if (ctor == null) throw new IllegalStateException("no usable PickerDetailResponseWidget ctor");
        java.util.List<String> sq = java.util.Arrays.asList(
                PROVIDER, APP_NAME, "待取件码", previewUrl, previewUrl, "qujianmazhushou");
        java.util.ArrayDeque<Integer> iq = new java.util.ArrayDeque<>(
                java.util.Arrays.asList(0, appWidth, appHeight, 1));
        java.util.Map<Class<?>, Object> typed = new java.util.HashMap<>();
        typed.put(List.class, null);
        typed.put(android.os.Bundle.class, null);
        log("widget ctor fallback: " + ctor.getParameterCount() + " params");
        return ctor.newInstance(PaCompat.buildArgs(ctor, sq, iq, typed));
    }

    /**
     * 构造详情 wrapper，注入三种尺寸（2x2 / 4x2 / 4x4）供用户在负一屏内选择，
     * 并利用 provider 的 resize 属性允许拖动到目标后继续自由缩放。
     */
    private static Object buildDetailWrapper(ClassLoader cl, Object vmInstance,
                                             java.lang.reflect.Field listField) throws Throwable {
        java.util.ArrayList<Object> responses = new java.util.ArrayList<>();
        // originStyle 1 = 2x2, 2 = 4x2, 4 = 4x4；每种 originStyle 对应 PA 的独立布局。
        // appWidgetWidth/Height 用 dp，与 PA 内部 getDragItemInfo 转换的 span 尺寸保持一致。
        // 三个档位的尺寸。
        //
        // 【实测结论：这三档高度对实际占位无效，不要试图靠改数值加行数】
        // 曾经把 4x2 的 appHeight 从 143 改成 226、4x4 从 297 改成 380，
        // 期望让用户选到更多行。实测结果：
        //   预览  → 确实按 226dp 渲染出 3 行（说明这个值只喂给选择器的预览 bean）
        //   实际  → 加进负一屏后仍是 143dp / 2 行
        // 日志证据：WIDGET size: h=143dp w=312dp -> rows=2
        //
        // 原因：appWidth/appHeight 只用于构造 PickerDetailResponseWidget 的预览 bean
        // （见 newWidget 的 appWidth/appHeight 参数），并不是
        // AppWidgetManager 的 OPTION_APPWIDGET_MIN_HEIGHT。
        // 负一屏按自己的格子系统给固定 143dp，与这里写多少无关。
        //
        // 与桌面的区别：桌面会按 provider 的 minHeight 分格子（实测 393dp / 598dp
        // 都能拿到），所以桌面多规格有效；负一屏不行。
        //
        // 结论：负一屏的行数只能靠外框实际高度决定，这里保持原值。
        // 0.18.7：三档逐个构造，任一档在这版 PA 上抛异常只丢那一档，不影响其余。
        // 之前是一条龙，任一档 newInstance 抛 InvocationTargetException → 整个 wrapper 失败
        // → 详情页只剩「正在努力适配中」占位。日志见 pa_raw_1209-204831.log。
        int ok = 0;
        Object[][] specs = {
                {"pickup_widget_2x2", 1, 143, 143},
                {"pickup_widget_4x2", 2, 312, 143},
                {"pickup_widget_4x4", 4, 312, 297},
        };
        for (Object[] spec : specs) {
            try {
                responses.add(buildDetailResponse(cl, (String) spec[0],
                        (Integer) spec[1], (Integer) spec[2], (Integer) spec[3]));
                ok++;
            } catch (Throwable t) {
                logErr("detail response failed " + spec[0] + ": ", t);
            }
        }
        if (ok == 0) {
            throw new IllegalStateException("all PickerDetailResponse sizes failed to build");
        }
        // 0.18.7：构造好 responses 后立刻填进 ViewModel.mDataList。
        // 点「添加到负一屏」→ processWidgetAdd(position) → getDragItemInfo(position)
        // 从 mDataList 按 position 取 → getAddTargetItemInfo 转 ItemInfo。
        // 我们绕过了网络，mDataList 只在构造器里 new 成空列表 → 恒取 null → 点了没反应。
        fillDataList(vmInstance, listField, responses);
        Class<?> wrapperClass = findClass(cl,
                PA + ".picker.business.detail.bean.PickerDetailResponseWrapper");
        if (wrapperClass == null) throw new IllegalStateException("PickerDetailResponseWrapper not found");
        // 0.18.7：不能用 (List) 单参构造器。字节码 baksmali 证实它把除 responses 外的
        // 所有字段（含 appIcon / appName）全填 null 委托给全参构造器；而 PA 的
        // PickerDetailFragment.updateShow() 第一步就是
        //   pickerDetailResponseWrapper.getAppIcon().length() == 0
        // appIcon 为 null → NPE → PA 进程崩溃 → 详情页「闪一下就退」。
        // 崩溃栈：updateShow(PickerDetailFragment.kt:183) ← dataLoadSuccess ← getPickerDetailList。
        // 改用 4 参构造器 (List pickerDetailResponses, String appPackage, String appIcon, String appName)，
        // 喂非空的包名 / 图标 URL / 应用名，让 updateShow 顶部字段读取不再撞 null。
        try {
            java.lang.reflect.Constructor<?> ctor4 = wrapperClass.getConstructor(
                    java.util.List.class, String.class, String.class, String.class);
            String icon = previewUrlFor(1); // 非空即可，updateShow 只判断 length()==0 分流
            return ctor4.newInstance(responses, SELF, icon, APP_NAME);
        } catch (Throwable t4) {
            logErr("detail wrapper 4-arg ctor failed, fallback: ", t4);
        }
        // 兜底：4 参构造器不存在（跨版本签名变了）才退回单参；此时详情页可能仍闪退，
        // 但至少不比旧行为差，且上面的 logErr 会留下线索。
        try {
            return wrapperClass.getConstructor(java.util.List.class).newInstance(responses);
        } catch (Throwable t) {
            logErr("detail wrapper ctor failed: ", t);
            throw t;
        }
    }

    /**
     * 把 responses 填进 ViewModel 的 mDataList（ArrayList，声明 final 但反射可写）。
     * getDragItemInfo(position) 从它按 position 取，空列表会让「添加到负一屏」静默失败。
     * 优先复用已有实例 clear+addAll（保留字段引用，避免别处持有旧引用）；拿不到实例才 set 新列表。
     */
    private static void fillDataList(Object vmInstance, java.lang.reflect.Field listField,
                                     java.util.ArrayList<Object> responses) {
        if (vmInstance == null || listField == null) {
            log("mDataList not filled: instance=" + (vmInstance != null)
                    + " field=" + (listField != null));
            return;
        }
        try {
            listField.setAccessible(true);
            Object existing = listField.get(vmInstance);
            if (existing instanceof java.util.List) {
                java.util.List list = (java.util.List) existing;
                list.clear();
                list.addAll(responses);
                log("mDataList filled in-place n=" + responses.size());
            } else {
                listField.set(vmInstance, new java.util.ArrayList<>(responses));
                log("mDataList replaced n=" + responses.size());
            }
        } catch (Throwable t) {
            logErr("fill mDataList failed: ", t);
        }
    }

    /** findClass 的容错封装：找不到返回 null 而不是抛异常。 */
    private static Class<?> findClass(ClassLoader cl, String name) {
        return ModernHookRuntime.findClassIfExists(name, cl);
    }

    /** Hook 日志双写：logcat（tag=PickupNegative）+ 智能助手私有目录落盘（跨版本反馈用）。 */
    private static void log(String msg) {
        Log.i(TAG, msg);
        appendFile(msg);
    }

    /**
     * 错误日志：展开完整堆栈（含 cause 链），不再只打 {@code t.toString()}。
     *
     * <p>背景：{@code InvocationTargetException} 之类的包装异常，{@code toString()}
     * 只有外层类名，真因（哪个构造器、抛了什么）在 {@link Throwable#getCause()} 里。
     * 之前 catch 里 {@code log("... " + t)} 会把真因吞掉，导致「detail wrapper preset failed」
     * 这类问题只能看到壳、定位不到根因（见 0.18.7 取证 pa_raw_1209-204831.log）。
     * 统一走 {@link Log#getStackTraceString} 拿全栈，logcat 用 WARN 级别便于过滤。
     */
    private static void logErr(String msg, Throwable t) {
        String full = msg + "\n" + Log.getStackTraceString(t);
        Log.w(TAG, full);
        appendFile(full);
    }

    /**
     * 落盘到 PA 私有目录 files/pickup_pa.log（v4.8.0）。
     *
     * <p>logcat 的 main 缓冲只有 2 MiB，PA 业务日志极多，适配排查所需的
     * PaCompat 扫描 / Hook 安装日志很容易被轮转冲掉——App 端「打包负一屏适配日志」
     * 改为优先 root 读取这份落盘文件，不再受 logcat 缓冲限制。
     * 单文件封顶 256 KiB：超限滚动为 pickup_pa.log.old（只保留一代）。
     * 调用早于 Application 创建时（install start）静默跳过。
     */
    private static void appendFile(String msg) {
        try {
            Context ctx = ctxForVersion();
            if (ctx == null) return;
            java.io.File f = new java.io.File(ctx.getFilesDir(), "pickup_pa.log");
            if (f.exists() && f.length() > 256 * 1024) {
                java.io.File old = new java.io.File(ctx.getFilesDir(), "pickup_pa.log.old");
                if (old.exists()) old.delete();
                f.renameTo(old);
            }
            java.text.SimpleDateFormat fmt =
                    new java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.CHINA);
            try (java.io.FileWriter w = new java.io.FileWriter(f, true)) {
                w.append(fmt.format(new java.util.Date())).append(' ')
                        .append(msg).append('\n');
            }
        } catch (Throwable ignored) { }
    }
}
