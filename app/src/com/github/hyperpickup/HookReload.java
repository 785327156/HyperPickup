package com.github.hyperpickup;

import android.content.Context;

/**
 * 选项 B 的收尾：Hook 只在 onPackageReady / onSystemServerStarting 那一刻装，
 * 改完开关必须让对应进程重新走一遍注入流程，否则「已关闭」只是写进了快照，
 * 已有 Hook 还在内存里继续跑（这正是 0.8.7 只做了「不提醒」一半的原因）。
 *
 * <p>全部走 root，失败不抛：这些进程杀掉之后系统会自己拉回来，
 * system_server 与 zygote 不在列表里——杀它们的代价是整机重启后 HYPEROS 桌面要重新初始化，
 * 交由用户手动重启承担。
 */
final class HookReload {

    private HookReload() { }

    /** pkg → 需要结束的进程/动作 */
    static String[] commands(String pkg) {
        if ("system".equals(pkg) || "android".equals(pkg)) {
            // 系统框架：只能重启，不接受进程内热重装
            return null;
        }
        if ("com.android.phone".equals(pkg)) {
            // 实测（0.8.8）：单次 kill 后 LSPosed 不会补一次 onPackageReady，
            // 于是 phone 进程重启后 S1/S8 永久丢失（本次审计里 pid 22045 就是这种状态）。
            // 做法：两次 kill（间隔 3 秒），第二次强制让重启后的进程再走一轮注入；
            // 仍不行就交给「重启手机」这条兜底，至少语义上不再假装成功。
            return new String[]{
                    "killp() { set -- $(pidof com.android.phone) $(pidof phone); "
                            + "[ $# -gt 0 ] && kill -9 \"$@\"; return 0; }; "
                            + "p0=$(pidof com.android.phone); "
                            + "if [ -z \"$p0\" ]; then echo 'telephony 进程当前未运行，无需结束'; exit 0; fi; "
                            + "killp; sleep 3; killp; sleep 3; "
                            + "echo \"phone pid: $p0 -> $(pidof com.android.phone)\"",
            };
        }
        if ("com.android.mms".equals(pkg)
                || "com.android.providers.telephony".equals(pkg)
                || "com.miui.personalassistant".equals(pkg)
                || "com.miui.home".equals(pkg)) {
            // 普通应用：force-stop 干净且能保证下次 onPackageReady 重来
            return new String[]{"am force-stop " + pkg};
        }
        // 自定义包名：只需把它踢出进程，用户下次打开时会重新注入
        return new String[]{"am force-stop " + pkg};
    }

    /**
     * @return 给 UI 的一句话；null 表示本项只能靠重启
     */
    static String reload(Context ctx, String pkg) {
        String[] cmds = commands(pkg);
        if (cmds == null) {
            HookTargets.setNeedsReboot(ctx, true);
            return "系统框架的 Hook 变更需要重启手机才生效（已记下待重启标记）";
        }
        StringBuilder failed = new StringBuilder();
        for (String c : cmds) {
            RootShell.Result r = RootShell.execResult(c, 8000);
            if (r == null || !r.ok()) {
                if (failed.length() > 0) failed.append("; ");
                failed.append(c);
            }
        }
        if (failed.length() > 0) {
            HookTargets.setNeedsReboot(ctx, true);
            return "自动结束进程失败，需要重启手机后生效";
        }
        // 走到这里说明重启动作都成功：待重启标记只由本方法清除。
        // 调用方若再无条件 setNeedsReboot(false)，会把「系统框架改了还没重启」一起抹掉。
        HookTargets.setNeedsReboot(ctx, false);
        return "已结束该进程，重新打开它即按新开关注入（已关闭的不会装 Hook）";
    }
}
