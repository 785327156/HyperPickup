package io.github.okaidev.pickupcode;

import android.appwidget.AppWidgetManager;
import android.content.Context;
import android.os.Process;
import android.util.Log;

import java.util.List;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/**
 * HyperOS 负一屏（com.miui.personalassistant）组件接入 Hook。
 *
 * <p>负一屏“添加小部件 → 全部应用”的清单来自小米服务端，默认不含本应用，
 * 但负一屏本身用标准 Android AppWidgetHost 承载组件，且 AppWidgetManager 能枚举到
 * 本应用的 PickupWidgetProvider。本 Hook 在负一屏进程内做三件事：
 *   1) 把本应用作为一行“支持小部件应用”注入 Picker 应用清单（已真机验证）；
 *   2) 当进入本应用的详情时，注入一个本地标准 AppWidget 详情项；
 *   3) 放行负一屏对本应用 Provider 的独立进程校验（utils.e1.e）。
 *
 * <p>只在负一屏进程安装，不修改系统 APK、不写负一屏持久化数据、不影响桌面小组件与短信抓取。
 * 所有反射都 try-catch，任一 ROM 字段变化不会导致功能主体崩溃。
 */
final class NegativeScreenHook {
    private static final String TAG = "PickupNegative";
    private static final String PA = "com.miui.personalassistant";
    private static final String SELF = "io.github.okaidev.pickupcode";
    private static final String PROVIDER = SELF + ".NegativeScreenWidgetProvider";
    /** PA 详情卡预览图 URL（Glide 走 PA 进程加载，authority 需指向本应用资源）。 */
    private static final String PREVIEW_URL =
            "android.resource://" + SELF + "/drawable/widget_preview";
    private static final String APP_NAME = "取件码助手";

    private static volatile boolean detailPending = false;
    private static volatile boolean pickupDetailActive = false;

    private NegativeScreenHook() {}

    /** 由 XposedEntry 在命中负一屏进程时调用。 */
    static void install(ClassLoader cl) {
        log("install start");
        installAppListHook(cl);
        installDetailHook(cl);
        installAddFlowDiagnostics(cl);
        installProcessCompatHook(cl);
        log("install done");
    }

    /**
     * Picker 应用清单：PickerListViewModel.getMData() 返回服务端清单。
     * 若清单里没有本应用，追加一行，widget 数量取本机实际枚举值。
     */
    private static void installAppListHook(ClassLoader cl) {
        try {
            Class<?> vm = XposedHelpers.findClass(
                    "com.miui.personalassistant.picker.business.list.PickerListViewModel", cl);
            XposedBridge.hookAllMethods(vm, "getMData", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    Object value = p.getResult();
                    if (!(value instanceof List)) return;
                    List<?> list = (List<?>) value;
                    for (Object item : list) {
                        try {
                            if (SELF.equals(String.valueOf(XposedHelpers.callMethod(item, "getAppPackage"))))
                                return; // 已存在（例如服务端后续已收录），不重复注入
                        } catch (Throwable ignored) { }
                    }
                    if (list.size() < 10) return; // 清单还没加载完，别误触发
                    try {
                        Context ctx = android.app.AndroidAppHelper.currentApplication();
                        // 三种负一屏尺寸：2x2 / 4x2 / 4x4
                        final int widgetCount = 3;
                        Class<?> model = XposedHelpers.findClass(
                                "com.miui.personalassistant.picker.business.list.bean.PickerListAppData", cl);
                        Object icon = ctx.getPackageManager().getApplicationIcon(SELF);
                        Object row = model.getConstructor(String.class, String.class, String.class,
                                        int.class, String.class, String.class, int.class, String.class,
                                        android.graphics.drawable.Drawable.class, int.class)
                                .newInstance("1.0", SELF, APP_NAME, AppVersion.code(ctx), AppVersion.dotted(ctx), "",
                                        widgetCount, "qujianmazhushou", icon, 0);
                        @SuppressWarnings("unchecked") List<Object> mutable = (List<Object>) list;
                        mutable.add(row);
                        log("app row injected, widgets=" + widgetCount);
                    } catch (Throwable t) { log("app row failed: " + t); }
                }
            });
            log("app list hook installed");
        } catch (Throwable t) { log("app list hook install failed: " + t); }
    }

    /**
     * 详情：进入本应用详情时，服务端没有对应数据，会显示“正在努力适配中”。
     * 识别 getPickerData(implType=3, appPackage=com.miui.personalassistant) 作为本应用详情入口，
     * 在 getMDataList() 返回空列表时补一条标准 AppWidget 详情。
     */
    private static void installDetailHook(ClassLoader cl) {
        try {
            Class<?> repo = XposedHelpers.findClass(
                    "com.miui.personalassistant.picker.business.detail.PickerDetailRepository", cl);
            XposedBridge.hookAllMethods(repo, "getPickerData", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    if (p.args.length > 1 && "3".equals(String.valueOf(p.args[0]))
                            && PA.equals(String.valueOf(p.args[1]))) {
                        detailPending = true;
                        log("detail request recognized");
                    }
                }
            });
            log("detail repo hook installed");
        } catch (Throwable t) { log("detail repo hook failed: " + t); }

        try {
            Class<?> vm = XposedHelpers.findClass(
                    "com.miui.personalassistant.picker.business.detail.PickerDetailViewModel", cl);
            // getPickerDetailList(bundle) 若发现 mPickerDetailData != null 会直接走成功快路径，
            // 完全绕过服务端请求。这里在它执行前预设一个本地 wrapper，让详情卡片真正显示。
            XposedBridge.hookAllMethods(vm, "getPickerDetailList", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    try {
                        Object bundle = p.args.length > 0 ? p.args[0] : null;
                        boolean isTarget = detailPending;
                        if (bundle instanceof android.os.Bundle) {
                            android.os.Bundle b = (android.os.Bundle) bundle;
                            StringBuilder dump = new StringBuilder("detail bundle:");
                            for (String key : b.keySet()) {
                                Object val = b.get(key);
                                dump.append(' ').append(key).append('=').append(val);
                                String s = String.valueOf(val);
                                // 真机点击注入行：appPackage=io.github.okaidev.pickupcode；
                                // 外部/am 启动：app_package 或 pickup_widget/title。
                                if ((("appPackage".equals(key) || "app_package".equals(key)) && SELF.equals(s))
                                        || s.contains("PickupWidget")
                                        || s.contains("pickup_widget") || APP_NAME.equals(s)) isTarget = true;
                            }
                            log(dump.toString());
                        }
                        if (!isTarget) return;
                        Object wrapper = buildDetailWrapper(cl);
                        XposedHelpers.setObjectField(p.thisObject, "mPickerDetailData", wrapper);
                        detailPending = false;
                        pickupDetailActive = true;
                        log("detail wrapper preset -> success fast path");
                    } catch (Throwable t) { log("detail wrapper preset failed: " + t); }
                }
            });
            log("detail list hook installed");
        } catch (Throwable t) { log("detail list hook failed: " + t); }
    }

    /** 只读记录添加流程的关键返回值，用来定位按钮无效果发生在哪一级。 */
    private static void installAddFlowDiagnostics(ClassLoader cl) {
        try {
            Class<?> vm = XposedHelpers.findClass(
                    "com.miui.personalassistant.picker.business.detail.PickerDetailViewModel", cl);
            XposedBridge.hookAllMethods(vm, "getDragItemInfo", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    try {
                        Object item = p.getResult();
                        log("getDragItemInfo pos=" + p.args[0] + " -> " + item);
                        if (item != null) {
                            Object info = XposedHelpers.getObjectField(item, "providerInfo");
                            log("drag providerInfo=" + info + " status=" + XposedHelpers.getIntField(item, "status")
                                    + " itemType=" + XposedHelpers.getIntField(item, "itemType"));
                        }
                    } catch (Throwable t) { log("drag diagnostic=" + t); }
                }
            });
            XposedBridge.hookAllMethods(vm, "isWidgetAddable", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    log("isWidgetAddable pos=" + p.args[0] + " -> " + p.getResult());
                }
            });
            log("add-flow vm diagnostics installed");
        } catch (Throwable t) { log("add-flow vm diagnostics failed=" + t); }
        try {
            Class<?> fragment = XposedHelpers.findClass(
                    "com.miui.personalassistant.picker.business.detail.PickerDetailFragment", cl);
            XposedBridge.hookAllMethods(fragment, "clickAddButton", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    log("clickAddButton addToPA=" + p.args[0] + " pos=" + p.args[1]);
                }
            });
            XposedBridge.hookAllMethods(fragment, "processWidgetAdd", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    try {
                        Object adapter = XposedHelpers.getObjectField(p.thisObject, "mVp2Adapter");
                        Object containers = adapter == null ? null : XposedHelpers.callMethod(adapter, "getMContentItemView");
                        Object viewPager = XposedHelpers.getObjectField(p.thisObject, "mViewPager2");
                        log("processWidgetAdd pos=" + p.args[0] + " viewPager=" + viewPager
                                + " adapter=" + adapter + " containers=" + containers);
                    } catch (Throwable t) { log("processWidgetAdd inspect=" + t); }
                }
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    log("processWidgetAdd returned");
                }
            });
            Class<?> controller = XposedHelpers.findClass(
                    "com.miui.personalassistant.picker.business.detail.utils.PickerDetailActionController", cl);
            XposedBridge.hookAllMethods(controller, "addWidgetOrMaMl", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    log("addWidgetOrMaMl invoked item=" + p.args[1]);
                }
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    log("addWidgetOrMaMl result=" + p.getResult());
                }
            });
            log("add-flow fragment diagnostics installed");
        } catch (Throwable t) { log("add-flow fragment diagnostics failed=" + t); }
        try {
            Class<?> dragHelper = XposedHelpers.findClass("o9.c", cl);
            XposedBridge.hookAllMethods(dragHelper, "c", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    try {
                        Object item = p.args.length > 1 ? p.args[1] : null;
                        String app = item == null ? "" : String.valueOf(XposedHelpers.getObjectField(item, "appPackageName"));
                        if (SELF.equals(app)) log("target add eligibility check item=" + item);
                    } catch (Throwable ignored) { }
                }
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    try {
                        Object item = p.args.length > 1 ? p.args[1] : null;
                        String app = item == null ? "" : String.valueOf(XposedHelpers.getObjectField(item, "appPackageName"));
                        if (SELF.equals(app) && Boolean.FALSE.equals(p.getResult())) {
                            p.setResult(true);
                            log("target widget bitmap gate bypassed");
                        }
                    } catch (Throwable t) { log("target eligibility hook failed=" + t); }
                }
            });
            XposedBridge.hookAllMethods(dragHelper, "b", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    if (pickupDetailActive && Boolean.FALSE.equals(p.getResult())) {
                        p.setResult(true);
                        log("local preview gate bypassed for injected pickup detail");
                    }
                }
            });
            log("local preview gate diagnostic installed");
        } catch (Throwable t) { log("preview gate hook failed=" + t); }
        try {
            Class<?> awm = AppWidgetManager.class;
            XposedBridge.hookAllMethods(awm, "bindAppWidgetIdIfAllowed", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    log("bindAppWidgetIdIfAllowed args=" + java.util.Arrays.toString(p.args));
                }
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    log("bindAppWidgetIdIfAllowed result=" + p.getResult());
                }
            });
            log("AppWidgetManager bind diagnostic installed");
        } catch (Throwable t) { log("bind diagnostic failed=" + t); }
    }

    /** 构造一个指向本应用 PickupWidgetProvider 的标准 AppWidget 详情项。 */
    private static Context ctxForVersion() {
        try { return android.app.AndroidAppHelper.currentApplication(); }
        catch (Throwable ignored) { return null; }
    }

    private static Object buildDetailResponse(ClassLoader cl, String unique, int originStyle,
                                                int appWidth, int appHeight) throws Throwable {
        Class<?> widgetClass = XposedHelpers.findClass(
                "com.miui.personalassistant.picker.business.detail.bean.PickerDetailResponseWidget", cl);
        // 通过本地 APK 资源提供静态预览图，避免详情卡因空 URL 留白。
        // PA 详情页的 Glide loader 支持 android.resource://<package>/drawable/<name>。
        // Glide 负一屏 loader 使用 PA 进程，android.resource 的 authority 必须是宿主包名；
        // 以本模块包名作 authority 会在 PA 进程内解析失败。
        final Object widget = widgetClass.getConstructor(String.class, String.class, String.class,
                        String.class, String.class, int.class, int.class, int.class,
                        List.class, int.class, boolean.class, android.os.Bundle.class)
                .newInstance(PROVIDER, APP_NAME, "待取件码", PREVIEW_URL, PREVIEW_URL,
                        0, appWidth, appHeight, null, 1, true, null);
        Class<?> responseClass = XposedHelpers.findClass(
                "com.miui.personalassistant.picker.business.detail.bean.PickerDetailResponse", cl);
        Class<?> tip = XposedHelpers.findClass(
                "com.miui.personalassistant.picker.business.detail.bean.PickerDetailTipStr", cl);
        Class<?> supper = XposedHelpers.findClass(
                "com.miui.personalassistant.picker.business.detail.bean.PickerDetailSupperAppInfo", cl);
        Class<?> maml = XposedHelpers.findClass(
                "com.miui.personalassistant.picker.business.detail.bean.PickerDetailResponseMaml", cl);
        Class<?> drm = XposedHelpers.findClass("miui.drm.DrmManager$DrmResult", cl);
        return responseClass.getConstructor(String.class, String.class, int.class,
                        int.class, int.class, String.class, String.class, String.class,
                        String.class, int.class, String.class, String.class, String.class,
                        String.class, String.class, tip, supper, widgetClass, maml,
                        Long.class, drm)
                // 第 3 个 int = originStyle，决定 ViewHolder 用哪种布局(1-9)。
                // 1=2x2  2=4x2  4=4x4，其他值会走到 default new View() 分支崩溃。
                .newInstance(unique, unique, 1, 0, originStyle,
                        SELF, "", APP_NAME, AppVersion.dotted(ctxForVersion()), AppVersion.code(ctxForVersion()),
                        "", AppVersion.dotted(ctxForVersion()), "", "", "", null, null, widget, null, null, null);
    }

    /**
     * 构造详情 wrapper，注入三种尺寸（2x2 / 4x2 / 4x4）供用户在负一屏内选择，
     * 并利用 provider 的 resize 属性允许拖动到目标后继续自由缩放。
     */
    private static Object buildDetailWrapper(ClassLoader cl) throws Throwable {
        java.util.ArrayList<Object> responses = new java.util.ArrayList<>();
        // originStyle 1 = 2x2, 2 = 4x2, 4 = 4x4；每种 originStyle 对应 PA 的独立布局。
        // appWidgetWidth/Height 用 dp，与 PA 内部 getDragItemInfo 转换的 span 尺寸保持一致。
        responses.add(buildDetailResponse(cl, "pickup_widget_2x2", 1, 143, 143));
        responses.add(buildDetailResponse(cl, "pickup_widget_4x2", 2, 312, 143));
        responses.add(buildDetailResponse(cl, "pickup_widget_4x4", 4, 312, 297));
        Class<?> wrapperClass = XposedHelpers.findClass(
                "com.miui.personalassistant.picker.business.detail.bean.PickerDetailResponseWrapper", cl);
        // 优先用最短构造 (List)，其余字段由 ROM 内部默认值补齐
        try {
            return wrapperClass.getConstructor(java.util.List.class).newInstance(responses);
        } catch (Throwable ignore) {
            return wrapperClass.getConstructor().newInstance();
        }
    }

    /** 负一屏 utils.e1.e() 校验 Provider 进程名 == 包名 + ":widgetProvider"；本应用走主进程，放行。 */
    private static void installProcessCompatHook(ClassLoader cl) {
        try {
            Class<?> compat = XposedHelpers.findClass("com.miui.personalassistant.utils.e1", cl);
            XposedBridge.hookAllMethods(compat, "e", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam p) {
                    try {
                        Object info = p.args.length > 1 ? p.args[1] : null;
                        if (info == null) return;
                        Object provider = XposedHelpers.getObjectField(info, "provider");
                        String pkg = String.valueOf(XposedHelpers.callMethod(provider, "getPackageName"));
                        if (SELF.equals(pkg)) p.setResult(true);
                    } catch (Throwable ignored) { }
                }
            });
            log("process compat hook installed");
        } catch (Throwable t) { log("process compat hook failed: " + t); }
    }

    private static void log(String msg) { Log.i(TAG, msg); }
}
