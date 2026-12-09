package com.github.hyperpickup;

import android.content.Context;
import android.os.Build;
import android.os.SystemClock;

/**
 * 负一屏适配日志打包：一键收集跨版本适配排查所需的含已完成，生成 txt 并拉起分享。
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

        sb.append("===== HyperPickup · 负一屏适配日志包 =====\n");
        sb.append("生成时间：").append(Formatter.now()).append("\n\n");

        sb.append("---- 版本与系统 ----\n");
        sb.append("模块版本：").append(AppVersion.label(ctx))
                .append("（").append(AppVersion.dotted(ctx))
                .append(" / versionCode ").append(AppVersion.code(ctx)).append("）\n");
        // 0.18.3：删掉「负一屏实测基线 / 与基线一致」两行。
        // 判据改为系统 HyperOS 3 及以上，不再比对智能助手版本与 ROM。
        String romNow = sysProp("ro.build.version.incremental");
        sb.append("系统版本：").append(DeviceProfile.osVersionName())
                .append("（OS code=").append(DeviceProfile.osVersionCode())
                .append(" · 需 HyperOS ").append(DeviceProfile.MIN_OS_CODE).append(" 及以上）\n");
        sb.append("当前机型 ROM：").append(romNow == null || romNow.trim().isEmpty()
                ? "未知" : romNow.trim()).append("（信息 · 不参与判定）\n");
        String paName = WidgetPin.paVersionName(ctx);
        long paCode = WidgetPin.paVersionCode(ctx);
        sb.append("当前智能助手：").append(paName == null ? "未安装 / 不可读" : paName)
                .append("（versionCode ").append(paCode).append("）")
                .append(" · 信息 · 不参与判定")
                .append("\n");
        sb.append("智能助手是否安装：").append(paName != null ? "是" : "否").append("\n");

        // 0.12.0：自检结论放在最前面——它直接回答「卡在哪一环」，
        // 比后面几千行日志更快定位。用户导出后开发者先看这一段即可。
        sb.append("---- 负一屏适配自检（先看这里）----\n");
        try {
            java.util.List<NegativeScreenSelfCheck.Item> items =
                    NegativeScreenSelfCheck.run(ctx);
            for (NegativeScreenSelfCheck.Item it : items) {
                sb.append(it.line()).append("\n");
            }
            sb.append("\n【结论】").append(NegativeScreenSelfCheck.conclusion(items)).append("\n");
        } catch (Throwable t) {
            sb.append("(自检执行失败：").append(t).append(")\n");
        }
        sb.append("\n");

        sb.append("---- 系统信息 ----\n");
        String market = sysProp("ro.product.marketname");
        sb.append("机型：").append(market == null || market.trim().isEmpty()
                ? Build.MANUFACTURER + " " + Build.MODEL : market.trim()).append("\n");
        String miuiVer = sysProp("ro.miui.ui.version.name");
        String osFull = sysProp("ro.build.version.incremental");
        sb.append("HyperOS/MIUI 增量：").append(osFull == null || osFull.trim().isEmpty()
                ? (miuiVer == null ? "" : miuiVer) : osFull.trim()).append("\n");
        sb.append("Android：").append(Build.VERSION.RELEASE)
                .append(" (API ").append(Build.VERSION.SDK_INT).append(")\n");
        // 0.4.0：自动机型适配摘要——反馈时不用再手填机型/版本
        sb.append("自动适配：").append(DeviceProfile.auto(ctx).label).append("\n\n");

        sb.append("---- PickupNegative 日志（root 提取，负一屏适配 Hook 全量）----\n");
        sb.append("（PaCompat 扫描类数、每个 Hook 点的成败都在这里；")
                .append("若下方为空或提示不可用：root 下的 logcat 被 PATH/SELinux 限制，")
                .append("可在电脑上执行 adb logcat -d -s PickupNegative:* 导出后附上）\n");
        sb.append(section("PickupNegative:*", 1200)).append("\n\n");

        sb.append("---- PICKUPDEBUG 日志（root 提取，近 400 行）----\n");
        sb.append("（注入进程清单、短信/通知链路状态在这里）\n");
        sb.append(section("PICKUPDEBUG:*", 400)).append("\n\n");

        // 0.18.7：详情页「闪一下就退」= PA 进程崩溃循环，但上面两段按 tag 过滤，
        // 把 AndroidRuntime 的 FATAL 堆栈全滤掉了，看不到真因。这里单独抓崩溃缓冲。
        sb.append("---- PA 崩溃堆栈（root 提取，AndroidRuntime FATAL）----\n");
        sb.append("（负一屏详情页闪退时真因在这里；若为空说明这段时间 PA 没崩溃）\n");
        sb.append(crashSection()).append("\n\n");

        sb.append("---- 反馈方式 ----\n");
        sb.append("1. 把整份文件发到 GitHub Issue：")
                .append("https://github.com/785327156/HyperPickup/issues\n")
                .append("QQ 群：1025304834\n");
        sb.append("2. 日志为空不代表未打开负一屏，也不能单独证明 Hook 未启动；")
                .append("请勿仅为此重复打开。若仍需定位，请附上电脑执行 adb logcat -d -b all -s PickupNegative:* 的输出\n");
        sb.append("3. 生成耗时 ").append(SystemClock.elapsedRealtime() - start).append(" ms\n");
        sb.append("===== 报告结束（内容已脱敏：手机号 / 身份证 / 取件码）=====\n");
        return Diagnostics.sanitize(sb.toString());
    }

    /**
     * 采集指定 tag 的日志（多数据源按优先级）。
     *
     * <p>v4.8.0 修复（Xiaomi 17 Ultra / HyperOS 4.0.4 实测复现的三个叠加缺陷）：
     * <ol>
     *   <li>原第 ③ 候选 {@code /system/xbin/logcat} 在 Android 8+ 已不存在；</li>
     *   <li>命令用 {@code 2>&1 | tail} 把 shell 报错并进 stdout，而「stdout 非空」被当成
     *       有效日志判定——报错文本 {@code /system/bin/sh: ... inaccessible or not found}
     *       被原样当成日志内容返回；</li>
     *   <li>{@code logcat -d -s} 只读 main 缓冲（2 MiB，PA 业务日志多、轮转快），
     *       负一屏进程启动时的 PaCompat 扫描 / Hook 安装日志早已被冲掉——
     *       即使一切正常段内容也常为空，随即又触发上一条。</li>
     * </ol>
     * 现在的取数顺序：
     * <ol>
     *   <li>Hook 进程落盘文件（负一屏进程写自己私有目录，不受 logcat 缓冲限制）；</li>
     *   <li>{@code logcat -b all -d -s}（全缓冲；stderr 分离，报错不再混进输出）；</li>
     *   <li>老 ROM 的 xbin 路径兜底（报错文本被 {@link #isUsableLog} 过滤）。</li>
     * </ol>
     * 保留 Diagnostics 约定的「2>&1 + 哨兵」形态（报错信息不丢），只在判定层过滤。
     */
    private static String section(String tagSpec, int lines) {
        // ① Hook 进程落盘的持久日志：优先 PA 私有目录，再兜底模块私有目录与 /sdcard
        String[] logFiles = {
                "/data/data/" + WidgetPin.PA_PACKAGE + "/files/pickup_pa.log",
                "/data/data/" + RuntimePaths.PKG + "/files/pickup_pa.log",
                "/sdcard/Android/data/" + RuntimePaths.PKG + "/files/pickup_pa.log",
        };
        for (String file : logFiles) {
            String[] r0 = Diagnostics.suExecPublic(
                    "cat " + file + " 2>/dev/null | tail -n " + lines
                            + "; echo " + Diagnostics.PROBE_MARK, 25);
            if (Diagnostics.suRan(r0) && isUsableLog(Diagnostics.suStdout(r0))) {
                return Diagnostics.suStdout(r0);
            }
        }

        // ② logcat 全缓冲：Android 15/17 上 /system/xbin/logcat 已不存在，
        //    优先 /system/bin 与 PATH 查找，xbin 只作为老 ROM 的最后兜底。
        String[] cmds = {
                "/system/bin/logcat -b all -d -s " + tagSpec,
                "logcat -b all -d -s " + tagSpec,
                "PATH=$PATH:/system/bin:/system/xbin logcat -b all -d -s " + tagSpec,
        };
        String[] first = null;
        for (String cmd : cmds) {
            String[] r = Diagnostics.suExecPublic(
                    cmd + " 2>/dev/null | tail -n " + lines + "; echo " + Diagnostics.PROBE_MARK, 25);
            if (Diagnostics.suRan(r) && isUsableLog(Diagnostics.suStdout(r))) {
                return Diagnostics.suStdout(r);
            }
            if (first == null) first = r;
        }

        // ③ 老 ROM 兜底：xbin 路径（新系统上的报错文本会被 isUsableLog 过滤）
        String[] r3 = Diagnostics.suExecPublic(
                "/system/xbin/logcat -d -s " + tagSpec + " 2>&1 | tail -n " + lines
                        + "; echo " + Diagnostics.PROBE_MARK, 25);
        if (Diagnostics.suRan(r3) && isUsableLog(Diagnostics.suStdout(r3))) {
            return Diagnostics.suStdout(r3);
        }

        if (first != null && Diagnostics.suRan(first)) {
            return "(所有已尝试采集通道均未取得可识别的 " + tagSpec + " 记录；"
                    + "仅凭空日志无法区分 Hook 未启动、作用域/注入问题、日志写入失败或记录已轮转。"
                    + "这不表示用户没有打开负一屏；请结合报告中的版本与其他日志判断)";
        }
        return "(提取失败：root 命令没跑起来 —— " + tail(Diagnostics.suErr(first), 160)
                + "；KernelSU/APatch 请在管理器里把 HyperPickup 加入 root 授权，"
                + "也可在电脑执行 adb logcat -d -b all -s " + tagSpec + ")";
    }

    /**
     * 采集 PA 进程的崩溃堆栈（AndroidRuntime FATAL），专治详情页「闪一下就退」。
     *
     * <p>上面 section 按 tag 过滤（PickupNegative / PICKUPDEBUG），会把 AndroidRuntime
     * 的 FATAL 堆栈全滤掉——而详情页点进去闪退时 PA 进程崩溃的真因恰恰只在 AndroidRuntime
     * 里。这里优先读 crash 专用缓冲（内容少、不被业务日志冲掉），再兜底 AndroidRuntime:E。
     */
    private static String crashSection() {
        String[] crashBuf = {
                "/system/bin/logcat -b crash -d",
                "logcat -b crash -d",
                "PATH=$PATH:/system/bin logcat -b crash -d",
        };
        for (String cmd : crashBuf) {
            String[] r = Diagnostics.suExecPublic(
                    cmd + " 2>/dev/null; echo " + Diagnostics.PROBE_MARK, 25);
            if (Diagnostics.suRan(r) && isUsableLog(Diagnostics.suStdout(r))) {
                // 0.18.7：不能 tail——FATAL EXCEPTION 头部、异常类型、顶部帧、Caused by
                // 全在【每段崩溃的开头】，tail 只会留下 ZygoteInit 等无用尾部帧。
                // 改为按 FATAL EXCEPTION 切块，取最后一段【完整】崩溃。
                return lastFatalBlock(Diagnostics.suStdout(r));
            }
        }
        String[] r2 = Diagnostics.suExecPublic(
                "/system/bin/logcat -d -s AndroidRuntime:E 2>/dev/null | tail -n 400"
                        + "; echo " + Diagnostics.PROBE_MARK, 25);
        if (Diagnostics.suRan(r2) && isUsableLog(Diagnostics.suStdout(r2))) {
            return lastFatalBlock(Diagnostics.suStdout(r2));
        }
        return "(未取到崩溃堆栈：这段时间 PA 可能没有崩溃，或 root logcat 不可用。"
                + "若详情页确实闪退，请在电脑执行 adb logcat -b crash -d 导出后附上)";
    }

    /**
     * 从崩溃日志里取【最后一段完整 FATAL 块】（从 FATAL EXCEPTION 起到下一段之前）。
     *
     * <p>崩溃缓冲可能积了多段旧崩溃；每段的有效信息（异常类型、顶部调用帧、Caused by）
     * 都集中在其 FATAL EXCEPTION 行之后的前几十行，尾部只是 ZygoteInit / RuntimeInit
     * 这类系统启动帧。这里定位最后一个 FATAL EXCEPTION 起点，截到末尾或下一段之前，
     * 上限 120 行足够容纳「头部 + 完整调用栈 + 全部 Caused by / Suppressed」。
     */
    private static String lastFatalBlock(String log) {
        if (log == null) return "";
        String[] lines = log.split("\n");
        int lastStart = -1;
        for (int i = 0; i < lines.length; i++) {
            if (lines[i].contains("FATAL EXCEPTION")) lastStart = i;
        }
        // 没有显式 FATAL 行（如仅 coroutine 取消）时退回整段尾部，至少不丢 Caused by
        int start = lastStart >= 0 ? lastStart : Math.max(0, lines.length - 120);
        StringBuilder sb = new StringBuilder();
        int count = 0;
        for (int i = start; i < lines.length && count < 120; i++, count++) {
            sb.append(lines[i]).append('\n');
        }
        return sb.toString();
    }

    /** 判定一段输出是不是「有效日志」：非空、像 logcat 行，且不是 shell 报错文本。 */
    private static boolean isUsableLog(String out) {
        if (out == null || out.trim().isEmpty()) return false;
        if (out.contains("inaccessible or not found")
                || out.contains("No such file or directory")
                || out.contains("Permission denied")) return false;
        return out.contains("beginning of") || out.contains(": I/") || out.contains(": W/")
                || out.contains(": D/") || out.contains(": E/") || out.contains(": V/");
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
