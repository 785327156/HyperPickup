package com.github.hyperpickup;

import android.content.pm.ApplicationInfo;
import android.util.Log;

import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.XposedModuleInterface;

/** Modern Xposed API 102 entry point. */
public final class ModernXposedEntry extends XposedModule {
    private ModernHookRuntime runtime;
    private static int notTargetLogged;

    private static boolean logNotTarget() {
        return notTargetLogged++ < 20;
    }

    @Override public void onModuleLoaded(XposedModuleInterface.ModuleLoadedParam param) {
        super.onModuleLoaded(param);
        runtime = new ModernHookRuntime(this);
        runtime.log(Log.INFO, "PICKUPDEBUG", "ModernXposed module loaded process=" + param.getProcessName());
    }

    @Override public void onPackageReady(XposedModuleInterface.PackageReadyParam param) {
        super.onPackageReady(param);
        if (runtime == null) runtime = new ModernHookRuntime(this);
        dispatchPackage(runtime, param.getPackageName(), param.getClassLoader(),
                param.getApplicationInfo(), param.isFirstPackage());
    }

    /**
     * 0.9.3：允许框架热重载本模块。
     *
     * <p><b>为什么必须实现</b>：不实现时框架会打
     * {@code Class ... refused to be hot reloaded, skipping} 并返回 FAILED。
     * 这是 libxposed 的安全设计——热重载要重新执行模块初始化，模块必须显式同意。
     *
     * <p>我们同意重载的场景：用户在设置页改了通知来源开关，需要 system_server
     * 重新读一次 RemotePreferences（它只在构造时拉快照，不会自己刷新）。
     */
    @Override public boolean onHotReloading(XposedModuleInterface.HotReloadingParam param) {
        Log.i("PICKUPDEBUG", "onHotReloading: 同意热重载");
        return true;   // true = 允许
    }

    /**
     * 0.9.3：热重载完成后的回调。
     *
     * <p>旧 Hook 会被框架自动替换（{@code getOldHookHandles()}），
     * 这里只需把进程内的缓存标记为「需要重建」，让下一次通知处理重新读配置。
     */
    @Override public void onHotReloaded(XposedModuleInterface.HotReloadedParam param) {
        Log.i("PICKUPDEBUG", "onHotReloaded: 重载完成，重建配置");
        if (runtime == null) runtime = new ModernHookRuntime(this);
        try {
            // 让 NotiHook 重新读 RemotePreferences（新实例 → 新快照）
            NotiHook.invalidateConfigCache();
        } catch (Throwable t) {
            Log.w("PICKUPDEBUG", "onHotReloaded 刷新失败: " + t);
        }
    }

    @Override public void onSystemServerStarting(XposedModuleInterface.SystemServerStartingParam param) {
        super.onSystemServerStarting(param);
        if (runtime == null) runtime = new ModernHookRuntime(this);
        runtime.log(Log.INFO, "PICKUPDEBUG", "ModernXposed system_server starting");
        // 0.8.7：开关来自快照文件；读不到就按「全开」执行，保持旧行为。
        try { ProcessSync.loadOnce(); } catch (Throwable ignored) { }
        ClassLoader loader = param.getClassLoader();
        if (!HookTargets.shouldHook("system")) {
            runtime.log(Log.INFO, "PICKUPDEBUG", "system_server hook skipped: 用户已关闭「系统框架」");
            return;
        }
        try { XposedEntry.hookTelephonyModern(runtime, loader, "android", true); }
        catch (Throwable t) { runtime.log(Log.ERROR, "PICKUPDEBUG", "telephony hook setup failed", t); }
        try { NotiHook.installModern(runtime, loader); }
        catch (Throwable t) { runtime.log(Log.ERROR, "PICKUPDEBUG", "notification hook setup failed", t); }
    }

    private static void dispatchPackage(ModernHookRuntime runtime, String pkg, ClassLoader loader,
                                       ApplicationInfo info, boolean firstPackage) {
        runtime.log(Log.INFO, "PICKUPDEBUG", "ModernXposed package ready pkg=" + pkg);
        // 0.8.7：开关随快照下发；读不到就按「全开」执行，保持旧行为。
        if (!RuntimePaths.PKG.equals(pkg)) {
            try { ProcessSync.loadOnce(); } catch (Throwable ignored) { }
        }
        try {
            if (RuntimePaths.PKG.equals(pkg)) {
                Diagnostics.markInjectedLive();
                writeSelfInjectMarker(info);
                return;
            }
            // 0.8.7：用户关掉的目标不装 Hook（需重启对应进程才断开已有 Hook）。
            // 选项 B 的落地点就在这里：开关打开时再往下走任何一条分支，关闭时原地 return，
            // 一个 hookAllMethods / findClassIfExists 都不会执行。
            // canonical 负责把 android 归一成 system，避免 system_server 双入口绕过开关。
            String canon = HookTargets.canonical(pkg);
            boolean wantHook = (canon == null) || HookTargets.shouldHook(canon);
            // gate 恒打一行：线上「关了仍装 Hook」只能靠这行定位（含快照内容，不含用户数据）
            runtime.log(Log.INFO, "PICKUPDEBUG",
                    "gate pkg=" + pkg + " canon=" + canon + " wantHook=" + wantHook
                            + " snap=" + HookTargets.snapshotDebug());
            if (canon != null && !wantHook) {
                runtime.log(Log.INFO, "PICKUPDEBUG",
                        "hook NOT-INSTALLED（用户已关闭）pkg=" + pkg + " target=" + canon);
                return;
            }
            if ("com.miui.personalassistant".equals(pkg)) {
                ModernNegativeScreenHook.installModern(runtime, loader,
                        info == null ? null : info.sourceDir);
            } else if ("com.android.mms".equals(pkg)) {
                XposedEntry.hookMmsAppModern(runtime, loader);
            } else if ("com.android.providers.telephony".equals(pkg)) {
                XposedEntry.hookSmsProviderModern(runtime, loader);
            } else if ("com.android.phone".equals(pkg) || "android".equals(pkg)
                    || "system".equals(pkg)) {
                XposedEntry.hookTelephonyModern(runtime, loader, pkg, firstPackage);
            } else if (XposedEntry.isLauncherModern(pkg)) {
                if (info != null && info.dataDir != null)
                    LauncherProbe.installModern(runtime, loader, info.dataDir, pkg);
                else runtime.log(Log.WARN, "PICKUPDEBUG", "launcher probe skipped: missing ApplicationInfo");
            } else if (logNotTarget()) {
                // 自定义项命中这里说明它没被注入任何链——用户加了包名却「已就绪未触发」就是这句
                runtime.log(Log.INFO, "PICKUPDEBUG",
                        "SCOPE-NOT-TARGET: pkg=" + pkg
                                + "（不是内置目标；自定义项只做作用域注入观测，没有专属 Hook）");
            }
        } catch (Throwable t) {
            runtime.log(Log.ERROR, "PICKUPDEBUG", "modern hook setup failed pkg=" + pkg, t);
        }
    }

    private static void writeSelfInjectMarker(ApplicationInfo info) {
        if (info == null || info.dataDir == null) return;
        try {
            java.io.File files = new java.io.File(info.dataDir, "files");
            if (!files.exists() && !files.mkdirs()) return;
            java.io.File marker = new java.io.File(files, "pickup_injected.flag");
            try (java.io.FileWriter writer = new java.io.FileWriter(marker, false)) {
                writer.write("modern-xposed\n");
            }
        } catch (Throwable ignored) { }
    }
}
