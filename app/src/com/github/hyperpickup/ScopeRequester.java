package com.github.hyperpickup;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import io.github.libxposed.service.XposedService;
import io.github.libxposed.service.XposedServiceHelper;

/**
 * 0.8.6：用 libxposed service 通道从框架侧补作用域。
 *
 * <p>链路（由 HyperIsland 与 libxposed:service:102.0.0 实证）：
 * 框架进程经 {@code content://com.github.hyperpickup.XposedService} 的
 * {@code call("SendBinder")} 把 {@code IXposedService} 的 IBinder 交给本 App，
 * {@link XposedServiceHelper} 收到后回调 {@code onServiceBind}，之后即可
 * {@code requestScope} / {@code removeScope} / {@code getScope}。
 *
 * <p>边界：
 * <ul>
 *   <li>只在用户主动点「补全作用域」时请求，启动时绝不弹框架授权框；</li>
 *   <li>只补缺失项，不整表覆盖，避免把用户手工去掉的项又加回去；</li>
 *   <li>所有失败都只是提示，不回退成 root 写库等副作用动作；</li>
 *   <li>本类只在 App 进程使用，Hook 进程不得引用。</li>
 * </ul>
 */
final class ScopeRequester {

    private static final String TAG = "HyperPickup";

    /**
     * 0.8.7：需要的作用域不再写死，统一由 {@link HookTargets} 决定——
     * 用户关掉的项不再请求，追加的自定义包名会自动纳入。
     * 内置 6 项与 META-INF/xposed/scope.list 保持一致，仅作为初始静态推荐。
     */

    /** 结果回调，全部回到主线程。 */
    interface Callback {
        /** 通道已连接；approved 为本次真正补上的包名，missing 为补完后仍缺的包名。 */
        void onDone(List<String> approved, List<String> missing);

        /** 失败原因，已是可直接展示的中文。 */
        void onFailed(String reason);

        /** 通道不可用（未安装框架、模块未激活、服务未 bind）。 */
        void onUnavailable(String reason);
    }

    private final Handler main = new Handler(Looper.getMainLooper());

    /**
     * 0.8.6 修：连接状态必须是进程级，不能放在 Activity 持有的实例里。
     * libxposed 的 XposedServiceHelper 只在「已有 listener」时回调、不把服务塞回 cache，
     * 所以 Activity 重建后新建实例会永远拿到 null，界面就显示「通道未连接」——
     * 现象与真断线一模一样，第一版就是这么误判的。
     */
    private static volatile XposedService sService;
    private static volatile boolean sRegistered;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final java.util.List<Runnable> CONNECT_LISTENERS = new java.util.ArrayList<>();

    /** 注册「通道刚连上」的回调（主线程）。Activity 用它把设置页那行文案刷成已连接。 */
    static void addConnectListener(Runnable r) {
        if (r != null && !CONNECT_LISTENERS.contains(r)) CONNECT_LISTENERS.add(r);
    }

    static void removeConnectListener(Runnable r) {
        CONNECT_LISTENERS.remove(r);
    }

    /** 应用 Context：读 Hook 目标开关要用（只读偏好，不持有 Activity）。 */
    private final Context app;

    ScopeRequester(Context context) {
        this.app = context == null ? null : context.getApplicationContext();
    }

    private ScopeRequester() {
        this.app = null;
    }

    /** 0.8.7：需要请求的作用域由用户开关决定，不再写死。 */
    private java.util.List<String> wanted() {
        return HookTargets.scopeWanted(app);
    }

    /** 注册监听。进程内只装一次；后续 new 出来的实例共用同一个服务引用。 */
    synchronized void init() {
        if (sRegistered) return;
        try {
            XposedServiceHelper.registerListener(new XposedServiceHelper.OnServiceListener() {
                @Override
                public void onServiceBind(XposedService svc) {
                    Log.d(TAG, "XposedService bound: " + safeName(svc));
                    sService = svc;
                    MAIN.post(() -> {
                        for (Runnable r : new java.util.ArrayList<>(CONNECT_LISTENERS)) {
                            try { r.run(); } catch (Throwable ignored) { }
                        }
                    });
                }

                @Override
                public void onServiceDied(XposedService svc) {
                    Log.d(TAG, "XposedService died");
                    if (sService == svc) sService = null;
                }
            });
            sRegistered = true;
            Log.d(TAG, "XposedServiceHelper listener registered");
        } catch (Throwable t) {
            Log.w(TAG, "XposedServiceHelper.registerListener failed", t);
        }
    }

    /** 通道是否已就绪。 */
    boolean isConnected() {
        return sService != null;
    }

    /** 0.9.3 定稿：给同一进程内的其它模块复用的 service 句柄（未连接返回 null）。 */
    static XposedService service() {
        return sService;
    }

    /** 框架信息，未连接时返回 null。 */
    String frameworkDesc() {
        XposedService svc = sService;
        if (svc == null) return null;
        try {
            return safeName(svc) + " · API " + svc.getApiVersion();
        } catch (Throwable t) {
            return "已连接";
        }
    }

    /** 当前框架侧作用域；未连接返回 null。 */
    List<String> currentScope() {
        XposedService svc = sService;
        if (svc == null) return null;
        try {
            List<String> got = svc.getScope();
            return got == null ? new ArrayList<String>() : new ArrayList<>(got);
        } catch (Throwable t) {
            Log.w(TAG, "getScope failed", t);
            return null;
        }
    }

    /** 还缺哪些作用域；未连接返回全部 scopeWanted()。 */
    List<String> missingScope() {
        List<String> cur = currentScope();
        if (cur == null) return new ArrayList<>(wanted());
        List<String> miss = new ArrayList<>();
        for (String p : wanted()) if (!cur.contains(p)) miss.add(p);
        return miss;
    }

    /**
     * 请求补全作用域。已完整时直接回调 onDone(空, 空)。
     *
     * @param cb 结果回调；为 null 时只发起请求不关心结果
     */
    void requestMissing(final Callback cb) {
        final XposedService svc = sService;
        if (svc == null) {
            postFail(cb, "XposedService 通道未连接：确认 LSPosed 已启用本模块并重启过设备", true);
            return;
        }
        final List<String> missing = missingScope();
        if (missing.isEmpty()) {
            postDone(cb, new ArrayList<String>(), new ArrayList<String>());
            return;
        }
        try {
            svc.requestScope(missing, new XposedService.OnScopeEventListener() {
                @Override
                public void onScopeRequestApproved(List<String> approved) {
                    List<String> applied = approved == null ? missing : new ArrayList<>(approved);
                    Log.d(TAG, "scope approved: " + applied);
                    postDone(cb, applied, remainingAfter(applied));
                }

                @Override
                public void onScopeRequestFailed(String message) {
                    Log.w(TAG, "scope request failed: " + message);
                    postFail(cb, friendly(message), false);
                }
            });
        } catch (Throwable t) {
            Log.w(TAG, "requestScope threw", t);
            postFail(cb, "请求作用域失败：" + t.getClass().getSimpleName(), false);
        }
    }

    /** 移除指定作用域（仅供调试/回滚使用，UI 不主动调用）。 */
    void removeScope(List<String> pkgs) {
        XposedService svc = sService;
        if (svc == null || pkgs == null || pkgs.isEmpty()) return;
        try {
            svc.removeScope(new ArrayList<>(pkgs));
        } catch (Throwable t) {
            Log.w(TAG, "removeScope failed", t);
        }
    }

    // ---------- 内部 ----------

    private List<String> remainingAfter(List<String> approved) {
        List<String> left = new ArrayList<>(wanted());
        List<String> cur = currentScope();
        if (cur == null) cur = new ArrayList<>();
        cur.addAll(approved);
        left.removeAll(cur);
        return left;
    }

    private void postDone(final Callback cb, final List<String> approved, final List<String> missing) {
        if (cb == null) return;
        main.post(() -> cb.onDone(approved, missing));
    }

    private void postFail(final Callback cb, final String reason, final boolean unavailable) {
        if (cb == null) return;
        main.post(() -> {
            if (unavailable) cb.onUnavailable(reason);
            else cb.onFailed(reason);
        });
    }

    private static String friendly(String raw) {
        if (raw == null || raw.trim().isEmpty()) return "框架拒绝了作用域请求";
        String m = raw.trim();
        if (m.length() > 160) m = m.substring(0, 160) + "…";
        return "框架拒绝了作用域请求：" + m;
    }

    private static String safeName(XposedService svc) {
        try {
            String n = svc.getFrameworkName();
            if (n != null && !n.trim().isEmpty()) return n.trim();
        } catch (Throwable ignored) {
        }
        return "Xposed 框架";
    }
}
