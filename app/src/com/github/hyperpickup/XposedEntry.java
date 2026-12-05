package com.github.hyperpickup;

import android.util.Log;

import io.github.libxposed.api.XposedInterface;

import java.lang.reflect.Method;

/** Modern API 102 hook installation helpers for SMS and launcher package targets. */
final class XposedEntry {
    private static final String TAG = "PICKUPDEBUG";

    /**
     * 去重门：每个目标进程独立类加载器加载模块类，静态字段天然按进程隔离。
     * 键 = hook 站点标签；同一进程内第二次 dispatch 走 skip duplicate install，不重复 hook。
     * 背景风险：onSystemServerStarting 与 onPackageReady 可能对同一进程（system_server 的
     * "android"/"system"）各触发一次，S1 不加门会在同进程装两遍，SmsBridge.processArguments
     * 每条短信跑两次导致验证码记录重复落库。
     */
    private static final java.util.Set<String> INSTALLED =
            java.util.Collections.synchronizedSet(new java.util.HashSet<>());

    private static boolean enter(String site) {
        boolean first = INSTALLED.add(site);
        if (!first) Log.i(TAG, "skip duplicate install: " + site);
        return first;
    }
    private static final String[] LAUNCHER_PKGS = {
            "com.miui.home", "com.hihonor.home", "com.android.launcher3",
            "com.google.android.apps.nexuslauncher", "com.coloros.launcher",
            "com.oppo.launcher", "com.bbk.launcher2", "com.sec.android.app.launcher"
    };

    private XposedEntry() { }

    static boolean isLauncherModern(String pkg) {
        for (String value : LAUNCHER_PKGS) if (value.equals(pkg)) return true;
        return false;
    }

    static void hookSmsProviderModern(ModernHookRuntime runtime, ClassLoader cl) {
        if (!enter("S8")) return;
        String[] candidates = {
                "com.android.providers.telephony.SmsProvider",
                "com.android.providers.telephony.MiuiTelephonyProviderImpl"
        };
        for (String name : candidates) {
            Class<?> cls = ModernHookRuntime.findClassIfExists(name, cl);
            if (cls == null) {
                log(runtime, Log.INFO, "S8 class unavailable: " + name);
                continue;
            }
            int count = runtime.hookAllMethods(cls, "insert", chain -> {
                Object[] args = chain.getArgs().toArray();
                Object result = chain.proceed();
                try { SmsBridge.processProviderInsert(args); }
                catch (Throwable t) { log(runtime, Log.ERROR, "S8 err: " + t, t); }
                return result;
            }).size();
            log(runtime, Log.INFO, "S8 modern insert hooks=" + count + " class=" + name);
        }
    }

    static void hookMmsAppModern(ModernHookRuntime runtime, ClassLoader cl) {
        if (!enter("MMS")) return;
        hookArguments(runtime, cl, "com.android.mms.transaction.SmsReceiverService", "onReceive", "S3", true);
        hookArguments(runtime, cl, "com.android.mms.transaction.SmsReceiverService", "handleSmsMessage", "S2", false);
        hookArguments(runtime, cl, "com.android.mms.transaction.SmsReceiverService", "handleSmsReceived", "S7", false);
        hookReceiverModern(runtime, cl, "com.android.mms.transaction.SmsReceiver", "S4", false);
        hookReceiverModern(runtime, cl, "com.android.mms.transaction.PrivilegedSmsReceiver", "S5", false);
        hookReceiverModern(runtime, cl, "com.android.mms.transaction.HighPrivilegedSmsReceiver", "S5H", false);
        hookReceiverModern(runtime, cl, "com.android.mms.transaction.BeidouSmsReceiver", "S6", false);
        hookReceiverModern(runtime, cl, "com.android.mms.receiver.SmsReceiver", "S9", false);
        hookReceiverModern(runtime, cl, "com.android.mms.receiver.SmsDeliverReceiver", "S10", false);
        hookReceiverModern(runtime, cl, "com.oplus.mms.datamodel.SmsReceivedReceiver", "S11", false);
    }

    static void hookHonorMmsModern(ModernHookRuntime runtime, ClassLoader cl) {
        if (!enter("HMMS")) return;
        int count = 0;
        for (int i = 0; i < Honor.MMS_RECEIVER_CANDIDATES.length; i++) {
            if (hookReceiverModern(runtime, cl, Honor.MMS_RECEIVER_CANDIDATES[i], "H" + i, true)) count++;
        }
        for (String name : new String[]{"com.android.mms.transaction.SmsReceiverService",
                "com.hihonor.mms.transaction.SmsReceiverService"}) {
            count += hookArguments(runtime, cl, name, "handleSmsMessage", "H-SVC", false);
        }
        log(runtime, Log.INFO, "HONOR modern mms hooks=" + count);
    }

    static void hookTelephonyModern(ModernHookRuntime runtime, ClassLoader cl, String pkg,
                                    boolean systemServer) {
        // systemServer=true 与 onPackageReady("android"/"system") 是同进程双入口，靠 enter("S1") 去重；
        // com.android.phone 是独立进程，静态字段互不可见，各自正常安装。
        if (!enter("S1")) return;
        String[] candidates = {
                "com.android.internal.telephony.InboundSmsHandler$SmsBroadcastReceiver",
                "com.android.internal.telephony.SmsBroadcastReceiver"
        };
        int count = 0;
        for (String name : candidates) count += hookReceiverModern(runtime, cl, name, "S1", true) ? 1 : 0;
        log(runtime, count == 0 ? Log.WARN : Log.INFO,
                "S1 modern receiver hooks=" + count + " package=" + pkg);
    }

    private static int hookArguments(ModernHookRuntime runtime, ClassLoader cl, String className,
                                     String methodName, String tag, boolean after) {
        Class<?> cls = ModernHookRuntime.findClassIfExists(className, cl);
        if (cls == null) {
            log(runtime, Log.INFO, tag + " class unavailable: " + className);
            return 0;
        }
        int count = runtime.hookAllMethods(cls, methodName, chain -> {
            Object[] args = chain.getArgs().toArray();
            Object receiver = chain.getThisObject();
            if (after) {
                Object result = chain.proceed();
                try { SmsBridge.processArguments(args); }
                catch (Throwable t) { log(runtime, Log.ERROR, tag + " err: " + t, t); }
                return result;
            }
            try { SmsBridge.processArguments(args); }
            catch (Throwable t) { log(runtime, Log.ERROR, tag + " err: " + t, t); }
            return chain.proceed();
        }).size();
        log(runtime, count > 0 ? Log.INFO : Log.WARN,
                tag + " modern hooks=" + count + " class=" + className + " method=" + methodName);
        return count;
    }

    private static boolean hookReceiverModern(ModernHookRuntime runtime, ClassLoader cl,
                                              String className, String tag, boolean quiet) {
        int count = hookArguments(runtime, cl, className, "onReceive", tag, true);
        return count > 0;
    }

    static void log(String message) {
        Log.i(TAG, message);
    }

    static void log(ModernHookRuntime runtime, int priority, String message) {
        if (runtime != null) runtime.log(priority, TAG, message);
        else Log.println(priority, TAG, message);
    }

    static void log(ModernHookRuntime runtime, int priority, String message, Throwable error) {
        if (runtime != null) runtime.log(priority, TAG, message, error);
        else Log.println(priority, TAG, message + " " + error);
    }
}
