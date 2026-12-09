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
                + (ctx == null ? " [无Context·APK直读]" : ""));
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
        try { installPreviewScaleHookModern(runtime, cl); }
        catch (Throwable t) { runtime.log(Log.ERROR, TAG, "preview scale setup failed", t); }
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
            } catch (Throwable t) { log("app list fallback hook failed " + method + ": " + t); }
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
        } catch (Throwable t) { log("app row failed: " + t); }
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
                    Object wrapper = buildDetailWrapper(cl);
                    if (wrapper != null) {
                        dataField.set(chain.getThisObject(), wrapper);
                        detailPending = false;
                        pickupDetailActive = true;
                        log("detail wrapper preset -> success fast path (modern)");
                    }
                }
            } catch (Throwable t) { log("detail wrapper preset failed: " + t); }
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
                        } catch (Throwable t) { log("modern drag gate failed=" + t); }
                        return original;
                    });
                } catch (Throwable t) { log("modern drag gate hook failed: " + method + ": " + t); }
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
        } catch (Throwable t) { log("framework getReceiverInfo hook failed=" + t); }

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
        } catch (Throwable t) { log("compat signature hook failed=" + t); }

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
        } catch (Throwable t) { log("legacy utils.e1 hook failed=" + t); }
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
                    } catch (Throwable t) { log("drag diagnostic=" + t); }
                    return result;
                });
                runtime.hookAllMethods(vm, "isWidgetAddable", chain -> {
                    Object result = chain.proceed();
                    log("isWidgetAddable pos=" + (chain.getArgs().isEmpty() ? "?" : chain.getArg(0)) + " -> " + result);
                    return result;
                });
                log("add-flow vm diagnostics installed modern");
            }
        } catch (Throwable t) { log("add-flow vm diagnostics failed=" + t); }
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
                    } catch (Throwable t) { log("processWidgetAdd inspect=" + t); }
                    Object result = chain.proceed();
                    log("processWidgetAdd returned");
                    return result;
                });
                log("add-flow fragment diagnostics installed modern");
            }
        } catch (Throwable t) { log("add-flow fragment diagnostics failed=" + t); }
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
        } catch (Throwable t) { log("add-flow controller diagnostics failed=" + t); }
        try {
            Class<?> manager = AppWidgetManager.class;
            int count = runtime.hookAllMethods(manager, "bindAppWidgetIdIfAllowed", chain -> {
                log("bindAppWidgetIdIfAllowed args=" + chain.getArgs());
                Object result = chain.proceed();
                log("bindAppWidgetIdIfAllowed result=" + result);
                return result;
            }).size();
            log("AppWidgetManager bind diagnostic installed modern=" + count);
        } catch (Throwable t) { log("bind diagnostic failed=" + t); }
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
            return ctor.newInstance(unique, unique, 1, 0, originStyle,
                    SELF, "", APP_NAME, AppVersion.dotted(ctxForVersion()), AppVersion.code(ctxForVersion()),
                    "", AppVersion.dotted(ctxForVersion()), "", "", "",
                    null, null, widget, null, null, null);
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
    private static Object buildDetailWrapper(ClassLoader cl) throws Throwable {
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
        responses.add(buildDetailResponse(cl, "pickup_widget_2x2", 1, 143, 143));
        responses.add(buildDetailResponse(cl, "pickup_widget_4x2", 2, 312, 143));
        responses.add(buildDetailResponse(cl, "pickup_widget_4x4", 4, 312, 297));
        Class<?> wrapperClass = findClass(cl,
                PA + ".picker.business.detail.bean.PickerDetailResponseWrapper");
        if (wrapperClass == null) throw new IllegalStateException("PickerDetailResponseWrapper not found");
        // 优先用最短构造 (List)，其余字段由 ROM 内部默认值补齐
        try {
            return wrapperClass.getConstructor(java.util.List.class).newInstance(responses);
        } catch (Throwable ignore) {
            return wrapperClass.getConstructor().newInstance();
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
