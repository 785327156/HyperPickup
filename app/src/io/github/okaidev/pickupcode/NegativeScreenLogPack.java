package io.github.okaidev.pickupcode;

import android.content.Context;
import android.os.Build;
import android.os.SystemClock;

/**
 * 负一屏适配日志打包：一键收集跨版本适配排查所需的全部信息，生成 txt 并拉起分享。
 *
 * <p>用途：负一屏 Hook 依赖小米智能助手（com.miui.personalassistant）的内部实现，
 * v4.6.0 起按「方法签名特征」做通用适配；换一个版本若失效，用户在这里一键打包
 * PickupNegative / PICKUPDEBUG 日志 + 智能助手版本信息反馈，开发者据此补候选即可。
 *
 * <p>采集内容：
 * <ol>
 *   <li>模块版本、负一屏实测基线、当前安装的智能助手版本（含 versionCode、是否基线）；</li>
 *   <li>系统信息（机型 / HyperOS 增量版本号）；</li>
 *   <li>root 提取的 PickupNegative 全量日志（PaCompat 扫描数、各 Hook 点成败都在这）；</li>
 *   <li>root 提取的 PICKUPDEBUG 近 400 行（注入进程、链路状态）；</li>
 *   <li>root logcat 取不到时给出 adb 备用命令，不让用户看到「无日志」假结论。</li>
 * </ol>
 */
final class NegativeScreenLogPack {

    private NegativeScreenLogPack() {}

    /** 异步采集并拉起分享；完成 / 失败都回调到主线程 Toast。 */
    static void collectAndShare(final Context ctx) {
        final Context app = ctx.getApplicationContext();
        Toast.show(app, "正在生成负一屏适配日志…（含日志提取，约 5-10 秒）");
        new Thread(() -> {
            try {
                String report = collectReport(app);
                String where = Diagnostics.exportAndShare(app, report);
                Toast.post(app, "日志包已生成：" + where);
            } catch (Throwable t) {
                Toast.post(app, "日志包生成失败：" + t.getMessage());
            }
        }, "pickup-negative-logpack").start();
    }

    static String collectReport(Context ctx) {
        StringBuilder sb = new StringBuilder();
        long start = SystemClock.elapsedRealtime();

        sb.append("===== 取件码助手 · 负一屏适配日志包 =====\n");
        sb.append("生成时间：").append(Formatter.now()).append("\n\n");

        sb.append("---- 版本与适配基线 ----\n");
        sb.append("模块版本：").append(AppVersion.label(ctx))
                .append("（").append(AppVersion.dotted(ctx))
                .append(" / versionCode ").append(AppVersion.code(ctx)).append("）\n");
        sb.append("负一屏实测基线：").append(WidgetPin.PA_TESTED_VERSION_NAME)
                .append("（versionCode ").append(WidgetPin.PA_TESTED_VERSION_CODE)
                .append("，").append(WidgetPin.PA_TESTED_ROM).append("）\n");
        String paName = WidgetPin.paVersionName(ctx);
        long paCode = WidgetPin.paVersionCode(ctx);
        sb.append("当前智能助手：").append(paName == null ? "未安装 / 不可读" : paName)
                .append("（versionCode ").append(paCode).append("）")
                .append(WidgetPin.paVersionTested(ctx) ? " · 已实测基线" : " · 未实测（通用适配已启用）")
                .append("\n");
        sb.append("智能助手是否安装：").append(paName != null ? "是" : "否").append("\n");

        sb.append("---- 系统信息 ----\n");
        String market = sysProp("ro.product.marketname");
        sb.append("机型：").append(market == null || market.trim().isEmpty()
                ? Build.MANUFACTURER + " " + Build.MODEL : market.trim()).append("\n");
        String miuiVer = sysProp("ro.miui.ui.version.name");
        String osFull = sysProp("ro.build.version.incremental");
        sb.append("HyperOS/MIUI 增量：").append(osFull == null || osFull.trim().isEmpty()
                ? (miuiVer == null ? "" : miuiVer) : osFull.trim()).append("\n");
        sb.append("Android：").append(Build.VERSION.RELEASE)
                .append(" (API ").append(Build.VERSION.SDK_INT).append(")\n\n");

        sb.append("---- PickupNegative 日志（root 提取，负一屏适配 Hook 全量）----\n");
        sb.append("（PaCompat 扫描类数、每个 Hook 点的成败都在这里；")
                .append("若下方为空或提示不可用：root 下的 logcat 被 PATH/SELinux 限制，")
                .append("可在电脑上执行 adb logcat -d -s PickupNegative:* 导出后附上）\n");
        sb.append(section("PickupNegative:*", 1200)).append("\n\n");

        sb.append("---- PICKUPDEBUG 日志（root 提取，近 400 行）----\n");
        sb.append("（注入进程清单、短信/通知链路状态在这里）\n");
        sb.append(section("PICKUPDEBUG:*", 400)).append("\n\n");

        sb.append("---- 反馈方式 ----\n");
        sb.append("1. 把整份文件发到 GitHub Issue：")
                .append("https://github.com/785327156/Xiaomi-HyperOs-pickup-code-grabber/issues\n");
        sb.append("2. 若 PickupNegative 段为空：请执行 adb logcat -d -s PickupNegative:* 后把输出附上\n");
        sb.append("3. 生成耗时 ").append(SystemClock.elapsedRealtime() - start).append(" ms\n");
        sb.append("===== 报告结束（内容已脱敏：手机号 / 身份证 / 取件码）=====\n");
        return Diagnostics.sanitize(sb.toString());
    }

    /** root 提取指定 tag 的 logcat（多路径尝试，与 Diagnostics 的 PICKUPDEBUG 提取同一套路）。 */
    private static String section(String tagSpec, int lines) {
        String[] tries = {
                "/system/bin/logcat -d -s " + tagSpec,
                "PATH=$PATH:/system/bin logcat -d -s " + tagSpec,
                "/system/xbin/logcat -d -s " + tagSpec,
        };
        String[] ok = null;
        for (String t : tries) {
            String[] r = Diagnostics.suExecPublic(t + " 2>&1 | tail -n " + lines
                    + "; echo " + Diagnostics.PROBE_MARK, 25);
            if (Diagnostics.suRan(r) && !Diagnostics.suStdout(r).isEmpty()) return Diagnostics.suStdout(r);
            if (ok == null) ok = r;
        }
        if (ok == null || !Diagnostics.suRan(ok)) {
            return "(提取失败：root 命令没跑起来 —— " + tail(Diagnostics.suErr(ok), 160) + ")";
        }
        return "(无 " + tagSpec + " 日志——负一屏进程可能还没启动过；先打开一次负一屏/组件库再重新打包)";
    }

    /** SystemProperties 是 SDK 隐藏类，反射读取（同 WidgetPin 的写法）。 */
    private static String sysProp(String key) {
        try {
            Class<?> props = Class.forName("android.os.SystemProperties");
            return (String) props.getMethod("get", String.class).invoke(null, key);
        } catch (Throwable t) {
            return null;
        }
    }

    private static String tail(String s, int n) {
        if (s == null) return "";
        s = s.trim();
        return s.length() <= n ? s : s.substring(s.length() - n);
    }

    /** 小工具：文本时间戳 + 主线程 Toast。 */
    private static final class Formatter {
        static String now() {
            return new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.CHINA)
                    .format(new java.util.Date());
        }
    }

    private static final class Toast {
        static void show(Context app, String msg) { post(app, msg); }
        static void post(final Context app, final String msg) {
            android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
            h.post(() -> android.widget.Toast.makeText(app, msg, android.widget.Toast.LENGTH_LONG).show());
        }
    }
}
