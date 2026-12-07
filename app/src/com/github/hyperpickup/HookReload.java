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
            return new String[]{
                    // telephony 的常驻进程不在 com.android.phone 名下，按进程名杀
                    // pidof 一条都没命中时 for 循环空转、退出码仍是 0，
                    // 上层会以为「已经杀掉」，实际 Hook 还留在旧进程里。
                    "set -- $(pidof com.android.phone) $(pidof phone); "
                            + "if [ $# -eq 0 ]; then echo 'telephony 进程当前未运行，无需结束'; exit 0; fi; "
                            + "kill -9 \"$@\"",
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
