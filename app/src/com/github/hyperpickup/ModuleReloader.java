package com.github.hyperpickup;

import android.util.Log;

import java.util.List;

import io.github.libxposed.service.HookedTarget;
import io.github.libxposed.service.HotReloadResult;
import io.github.libxposed.service.XposedService;

/**
 * 0.9.3：模块热重载（libxposed service 通道，API 102+）。
 *
 * <p><b>为什么需要它</b>：开关改完要让 system_server 侧立刻按新值跑，但本机实测
 * 三条路都断了——文件通道被 SELinux 双向拦（untrusted_app 写不进任何系统共享目录，
 * system_server 也读不了 shell_data_file）；Provider 通道被 framework 的包名校验拦；
 * RemotePreferences 只在<b>构造时</b>拉一次快照，之后读的都是本地缓存，改值感知不到。
 *
 * <p>libxposed 提供的 {@code hotReloadModule} 正好解决这件事：让框架把目标进程里
 * 已注入的模块<b>重新加载一遍</b>，模块的 onPackageReady 会再跑，于是
 * {@code getRemotePreferences()} 会拿到一份新的快照。全程不重启任何进程。
 *
 * <p>实现要点：
 * <ul>
 *   <li>只针对 {@code system} 作用域（通知 Hook 挂在那里）；</li>
 *   <li>回调是异步的，失败要留痕，不能静默；</li>
 *   <li>连续改开关时合并请求，避免把框架打爆。</li>
 * </ul>
 */
final class ModuleReloader {

    private static final String TAG = "PICKUPDEBUG";

    /** 与 Hook 目标里的 system 项一致。 */
    private static final String TARGET_SYSTEM = "system";

    private static long lastReloadAt;
    /** 同一轮里多次改开关只重载一次。 */
    private static final long MIN_INTERVAL_MS = 1500L;

    private ModuleReloader() { }

    /**
     * 请求对 system_server 热重载。
     *
     * @return true = 请求已提交（不代表已经成功，结果在回调里）
     */
    static boolean reloadSystem() {
        long now = android.os.SystemClock.elapsedRealtime();
        if (now - lastReloadAt < MIN_INTERVAL_MS) {
            Log.d(TAG, "reloadSystem skipped (throttled)");
            return false;
        }
        lastReloadAt = now;

        final XposedService svc = ScopeRequester.service();
        if (svc == null) {
            Log.w(TAG, "reloadSystem: service 未连接（LSPosed 未就绪）");
            return false;
        }
        try {
            List<HookedTarget> targets = svc.getRunningTargets();
            if (targets == null || targets.isEmpty()) {
                Log.w(TAG, "reloadSystem: 没有已注入的目标");
                return false;
            }
            boolean submitted = false;
            for (HookedTarget t : targets) {
                if (t == null) continue;
                String name = t.getProcessName();
                int pid = t.getPid();
                // system_server 的进程名在 LSPosed 里就是 "system"
                if (name == null || !TARGET_SYSTEM.equals(name)) continue;
                if (t.getState() == HookedTarget.State.RELOADING) {
                    Log.d(TAG, "reloadSystem: system 正在重载中，跳过（pid=" + pid + "）");
                    continue;
                }
                svc.hotReloadModule(t, null, (target, result) -> {
                    HotReloadResult.Status st = result == null ? null : result.status();
                    String msg = result == null ? "null" : result.message();
                    if (st == HotReloadResult.Status.SUCCEEDED) {
                        Log.i(TAG, "hotReload system 成功: " + msg);
                    } else {
                        // 失败必须留痕：UNSUPPORTED 说明框架不支持，PROCESS_DIED 说明进程没了
                        Log.w(TAG, "hotReload system 失败: status=" + st + " msg=" + msg);
                    }
                });
                submitted = true;
                Log.i(TAG, "hotReload system 已提交 (pid=" + pid + ", state=" + t.getState() + ")");
            }
            if (!submitted) {
                Log.w(TAG, "reloadSystem: 未找到 system 目标（可能 Hook 还没注入）");
            }
            return submitted;
        } catch (Throwable t) {
            // requireApi(102) 不满足或框架不支持时抛在这里
            Log.w(TAG, "reloadSystem failed: " + t);
            return false;
        }
    }
}