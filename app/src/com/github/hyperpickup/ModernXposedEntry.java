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

    @Override public void onSystemServerStarting(XposedModuleInterface.SystemServerStartingParam param) {
        super.onSystemServerStarting(param);
        if (runtime == null) runtime = new ModernHookRuntime(this);
        runtime.log(Log.INFO, "PICKUPDEBUG", "ModernXposed system_server starting");
        ClassLoader loader = param.getClassLoader();
        try { XposedEntry.hookTelephonyModern(runtime, loader, "android", true); }
        catch (Throwable t) { runtime.log(Log.ERROR, "PICKUPDEBUG", "telephony hook setup failed", t); }
        try { NotiHook.installModern(runtime, loader); }
        catch (Throwable t) { runtime.log(Log.ERROR, "PICKUPDEBUG", "notification hook setup failed", t); }
        try { ModernColorOsProviderWake.install(runtime, loader); }
        catch (Throwable t) { runtime.log(Log.ERROR, "PICKUPDEBUG", "provider wake hook setup failed", t); }
    }

    private static void dispatchPackage(ModernHookRuntime runtime, String pkg, ClassLoader loader,
                                       ApplicationInfo info, boolean firstPackage) {
        runtime.log(Log.INFO, "PICKUPDEBUG", "ModernXposed package ready pkg=" + pkg);
        try {
            if (RuntimePaths.PKG.equals(pkg)) {
                Diagnostics.markInjectedLive();
                writeSelfInjectMarker(info);
                return;
            }
            if ("com.miui.personalassistant".equals(pkg)) {
                ModernNegativeScreenHook.installModern(runtime, loader);
            } else if ("com.android.mms".equals(pkg)) {
                XposedEntry.hookMmsAppModern(runtime, loader);
            } else if (Honor.PKG_MMS.equals(pkg)) {
                XposedEntry.hookHonorMmsModern(runtime, loader);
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
                runtime.log(Log.INFO, "PICKUPDEBUG",
                        "SCOPE-NOT-TARGET: pkg=" + pkg + "（不在 Hook 目标内，大量出现说明作用域勾错）");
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
