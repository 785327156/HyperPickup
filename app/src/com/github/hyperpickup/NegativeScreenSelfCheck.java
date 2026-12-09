package com.github.hyperpickup;

import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.os.Build;

import java.util.ArrayList;
import java.util.List;

/**
 * 负一屏适配自检（0.12.0）。
 *
 * <h3>为什么要有它</h3>
 * 负一屏添加失败时，用户只能描述「加不上」，而开发者拿不到任何机器事实，
 * 只能靠猜。这一页把「判断问题出在哪一环」所需的全部证据一次性取出来：
 * 用户点一下、导出一份 txt 发过来，就能定位到具体环节。
 *
 * <h3>关键判据：Provider 是否已被负一屏宿主绑定</h3>
 * 这一条能把排查范围直接砍一半：
 * <ul>
 *   <li><b>已绑定</b> → PA 的 Picker 注入链路是通的，问题在展示/数据，不在注入；</li>
 *   <li><b>未绑定</b> → 卡在 PA 的 Picker 列表注入（类名变了 / 构造器签名变了）。</li>
 * </ul>
 * 本机（Xiaomi 17 Ultra · HyperOS 4.0.7）实测为「已绑定」，
 * 即 {@code dumpsys appwidget} 里能看到 host.callbacks + RemoteViews。
 *
 * <h3>不依赖 root 的部分优先</h3>
 * 前 6 项只用公开 API，任何机器都能出结果；只有 dumpsys / 类探测需要 root，
 * 取不到时明确写「需要 root」而不是留空——空结果会被误读成「没有问题」。
 */
final class NegativeScreenSelfCheck {

    private NegativeScreenSelfCheck() { }

    /** 单项检查结果。 */
    static final class Item {
        final String name;
        final boolean ok;
        final String detail;

        Item(String name, boolean ok, String detail) {
            this.name = name;
            this.ok = ok;
            this.detail = detail;
        }

        String line() {
            return (ok ? "[ OK ] " : "[FAIL] ") + name
                    + (detail == null || detail.isEmpty() ? "" : " · " + detail);
        }
    }

    /** 跑完全部检查并返回结构化结果（纯数据，UI 与导出共用）。 */
    static List<Item> run(Context ctx) {
        List<Item> out = new ArrayList<>();
        if (ctx == null) {
            out.add(new Item("上下文", false, "ctx 为空"));
            return out;
        }

        // ---------- 1. 智能助手是否安装 ----------
        String paName = WidgetPin.paVersionName(ctx);
        long paCode = WidgetPin.paVersionCode(ctx);
        out.add(new Item("智能助手（负一屏）",
                paName != null,
                paName == null ? "未安装或不可读" : paName + " (code=" + paCode + ")"));

        // ---------- 2. 系统版本（唯一硬判据） ----------
        //
        // 0.18.3：删掉原来的「版本基线」项（判 PA 版本是否命中实测表）。
        // 判据改为「系统是不是 HyperOS 3 及以上」——不看智能助手版本、不看机型。
        int osCode = DeviceProfile.osVersionCode();
        boolean osOk = osCode < 0 || osCode >= DeviceProfile.MIN_OS_CODE;
        out.add(new Item("系统版本",
                osOk,
                DeviceProfile.osVersionName()
                        + (osCode < 0 ? " · 版本号未识别，按可用处理"
                        : osOk ? " · 满足 HyperOS " + DeviceProfile.MIN_OS_CODE + " 及以上"
                        : " · 低于 HyperOS " + DeviceProfile.MIN_OS_CODE + "，负一屏组件库不可用")));

        // ---------- 3. 机型 / ROM / Android（信息，不参与判定） ----------
        out.add(new Item("机型与系统", true,
                Build.MANUFACTURER + " " + Build.MODEL
                        + " · Android " + Build.VERSION.RELEASE
                        + " (API " + Build.VERSION.SDK_INT + ")"
                        + " · ROM " + safe(DeviceProfile.incremental())
                        + "（信息 · 不参与判定）"));

        // ---------- 4. 自动适配判定 ----------
        try {
            out.add(new Item("自动适配判定", true, DeviceProfile.auto(ctx).label));
        } catch (Throwable t) {
            out.add(new Item("自动适配判定", false, String.valueOf(t)));
        }

        // ---------- 5. 两个 Provider 是否被系统注册 ----------
        boolean deskRegistered = providerRegistered(ctx, PickupWidgetProvider.class);
        boolean negRegistered = providerRegistered(ctx, NegativeScreenWidgetProvider.class);
        out.add(new Item("桌面组件 Provider", deskRegistered,
                deskRegistered ? "已在 AppWidgetManager 注册" : "未注册 · 检查 Manifest"));
        out.add(new Item("负一屏 Provider", negRegistered,
                negRegistered ? "已在 AppWidgetManager 注册" : "未注册 · 检查 Manifest"));

        // ---------- 6. 实例数量 ----------
        //
        // 0.18.2 修：这里原来用 AppWidgetManager.getAppWidgetIds() 数实例，
        // 但那个 API **只返回调用方自己 host 里的实例** ——
        // 桌面（com.miui.home）和负一屏（com.miui.personalassistant）
        // 是别人的 host，我们一个都看不到，所以永远返回 0。
        // 实测：负一屏里明明有 id=187 的实例，这里却报「0 个（尚未添加成功）」。
        //
        // 0.18.3 再修：桌面侧只数 PickupWidgetProvider 也不对 ——
        // 0.18.0 起桌面有 4 个规格的 provider，用户装的多半不是标准款。
        // 本机实测桌面实例是 id=199 DesktopRows3WidgetProvider，
        // 标准款 0 个，于是「桌面已有实例」恒报 0 个。
        // 改为 dumpsys 数 com.miui.home 上全部 4 个 provider。
        DumpCount deskFromDump = countFromDumpsys("com.miui.home", DESKTOP_PROVIDER_NAMES);
        DumpCount negFromDump = countFromDumpsys("com.miui.personalassistant",
                NEGATIVE_PROVIDER_NAMES);

        if (!deskFromDump.readable) {
            // 回落到 App 侧 API：只能看到自己 host 的实例，通常为 0，只当参考。
            out.add(new Item("桌面已有实例", true,
                    "无法确认（读不到 dumpsys appwidget；App 侧仅能看到 "
                            + widgetIds(ctx, PickupWidgetProvider.class) + " 个）"));
        } else {
            out.add(new Item("桌面已有实例", true,
                    deskFromDump.count + " 个"
                            + (deskFromDump.count > 0 ? "（" + deskFromDump.names + "）" : "")));
        }
        if (!negFromDump.readable) {
            // 读不到 dumpsys 时不能说「0 个」——那是把「没法查」说成「没有」。
            out.add(new Item("负一屏已有实例", true,
                    "无法确认（读不到 dumpsys appwidget；App 侧看不到别的 host 的实例）"));
        } else {
            out.add(new Item("负一屏已有实例", negFromDump.count > 0,
                    negFromDump.count > 0
                            ? negFromDump.count + " 个（已成功添加过）"
                            : "0 个（尚未添加成功）"));
        }

        // ---------- 7. 关键判据：是否被宿主绑定 ----------
        // 这条要读 dumpsys，需要 root；取不到时明确说明，不留空。
        BindProbe bind = probeBoundHosts(ctx);
        out.add(new Item("负一屏宿主绑定", bind.ok, bind.detail));

        // ---------- 8. Hook 注入与类探测 ----------
        out.add(new Item("负一屏 Hook 日志", true, hookLogHint(ctx)));

        return out;
    }

    /** 把结果拼成可直接贴进 Issue 的文本。 */
    static String toReport(Context ctx, List<Item> items) {
        StringBuilder sb = new StringBuilder();
        sb.append("===== 负一屏适配自检 =====\n");
        sb.append("时间：").append(new java.text.SimpleDateFormat(
                "yyyy-MM-dd HH:mm:ss", java.util.Locale.CHINA)
                .format(new java.util.Date())).append("\n");
        sb.append("模块：").append(AppVersion.label(ctx))
                .append("（").append(AppVersion.dotted(ctx))
                .append(" / ").append(AppVersion.code(ctx)).append("）\n\n");

        int fail = 0;
        for (Item it : items) {
            sb.append(it.line()).append("\n");
            if (!it.ok) fail++;
        }

        sb.append("\n---- 结论 ----\n");
        sb.append(conclusion(items)).append("\n");
        sb.append("\n失败项：").append(fail).append(" / ").append(items.size()).append("\n");
        return sb.toString();
    }

    /**
     * 把检查结果翻成一句「问题在哪」。
     *
     * <p>这一步是整页的核心价值：用户不懂这些术语，开发者也不想每次都自己推理。
     */
    static String conclusion(List<Item> items) {
        Boolean paOk = null, negReg = null, bound = null, osOk = null;
        Boolean negHasInstance = null;
        String deskDetail = null;
        for (Item it : items) {
            if ("智能助手（负一屏）".equals(it.name)) paOk = it.ok;
            if ("系统版本".equals(it.name)) osOk = it.ok;
            if ("负一屏 Provider".equals(it.name)) negReg = it.ok;
            if ("负一屏宿主绑定".equals(it.name)) bound = it.ok;
            if ("负一屏已有实例".equals(it.name)) {
                negHasInstance = it.detail != null && it.detail.contains("已成功添加过");
            }
            if ("桌面已有实例".equals(it.name)) deskDetail = it.detail;
        }
        if (Boolean.FALSE.equals(osOk)) {
            return "系统版本低于 HyperOS " + DeviceProfile.MIN_OS_CODE
                    + "：这一代系统没有负一屏组件库，本功能不可用——不是适配问题。";
        }
        if (Boolean.FALSE.equals(paOk)) {
            return "本机没有小米智能助手（负一屏），该功能不可用——不是适配问题。";
        }
        if (Boolean.FALSE.equals(negReg)) {
            return "负一屏 Provider 没注册成功：安装包可能被裁剪，请重装完整 APK。";
        }
        // 有实例就是最硬的证据：适配成功，不必再靠「绑定探针」推断。
        if (Boolean.TRUE.equals(negHasInstance)) {
            return "负一屏适配已成功：负一屏里已经有本组件的实例，宿主也正常持有它。"
                    + (deskDetail == null ? "" : "桌面侧：" + deskDetail + "。")
                    + "若界面上仍看不到内容，问题在「展示」而不是「注入」，"
                    + "请把本报告 + 负一屏截图一起反馈。";
        }
        if (Boolean.TRUE.equals(bound)) {
            return "负一屏宿主已绑定本组件：Picker 注入链路是通的。"
                    + "若界面上仍看不到入口，问题在「展示」而不是「注入」，"
                    + "请把本报告 + 负一屏截图一起反馈。";
        }
        if (Boolean.FALSE.equals(bound)) {
            return "负一屏宿主未绑定本组件：卡在 PA 的 Picker 列表注入环节。"
                    + "请把本报告里的「类探测」段一并反馈，按标 MISS 的项补候选即可。";
        }
        return "未能判定（宿主绑定状态读取失败，通常是未授予 root）。"
                + "请授予 root 后重跑，或手动执行：adb shell dumpsys appwidget | grep -i hyperpickup";
    }

    // ================================================================
    //  底层探测
    // ================================================================

    private static boolean providerRegistered(Context ctx, Class<?> provider) {
        try {
            AppWidgetManager mgr = AppWidgetManager.getInstance(ctx);
            // getInstalledProviders 在部分 ROM 上会抛，用 getAppWidgetIds 的
            // 「不抛异常」作为弱证据；真正的强证据在 probeBoundHosts。
            for (android.appwidget.AppWidgetProviderInfo info : mgr.getInstalledProviders()) {
                if (info != null && info.provider != null
                        && provider.getName().equals(info.provider.getClassName())) {
                    return true;
                }
            }
            return false;
        } catch (Throwable t) {
            return false;
        }
    }

    /** dumpsys 计数结果（包内可见，便于 test/DumpCountTest 离线回归）。 */
    static final class DumpCount {
        final int count;
        final boolean readable;
        final String names;

        DumpCount(int count, boolean readable, String names) {
            this.count = count;
            this.readable = readable;
            this.names = names;
        }
    }

    /**
     * 从 dumpsys appwidget 的 Widgets 段数「某个 host 上挂了几个本组件的实例」。
     *
     * <p>{@code readable=false} 表示 dumpsys 读不到（无 root / 命令失败），
     * 此时 {@code count} 无意义，调用方必须说「无法确认」而不是「0 个」。
     */
    private static DumpCount countFromDumpsys(String hostPkg, String[] providerSimpleNames) {
        String out = dumpsysAppwidget();
        if (out == null) return new DumpCount(0, false, "");
        return countInDump(out, hostPkg, providerSimpleNames);
    }

    /**
     * 纯解析：在 dumpsys 文本里数实例。抽出来是为了能离线用真机 dump 做回归
     * （见 {@code test/DumpCountTest.java}），不依赖 root。
     */
    static DumpCount countInDump(String dump, String hostPkg, String[] providerSimpleNames) {
        int count = 0;
        StringBuilder hits = new StringBuilder();
        String[] lines = dump.split("\n");
        boolean inWidgets = false;
        boolean hostMatch = false;
        for (String line : lines) {
            String t = line.trim();
            if (t.startsWith("Widgets:")) { inWidgets = true; continue; }
            if (t.startsWith("Hosts:")) { inWidgets = false; continue; }
            if (!inWidgets) continue;

            // 每个实例块：host=HostId{... pkg:xxx} 然后 provider=ProviderId{... cmp:...}
            if (t.contains("host=HostId{")) {
                hostMatch = t.contains("pkg:" + hostPkg);
            } else if (t.contains("provider=ProviderId{") && hostMatch) {
                for (String p : providerSimpleNames) {
                    if (t.contains(p)) {
                        count++;
                        if (hits.indexOf(p) < 0) {
                            if (hits.length() > 0) hits.append(" / ");
                            hits.append(p.replace("WidgetProvider", ""));
                        }
                        break;
                    }
                }
                hostMatch = false;   // 一个块只算一次
            }
        }
        return new DumpCount(count, true, hits.toString());
    }

    /** 桌面全部规格的 provider 简单名（0.18.0 起有 4 个）。 */
    private static final String[] DESKTOP_PROVIDER_NAMES = {
            "PickupWidgetProvider",
            "DesktopRows3WidgetProvider",
            "DesktopRows4WidgetProvider",
            "DesktopRows5WidgetProvider",
    };

    /** 负一屏 provider 简单名。 */
    private static final String[] NEGATIVE_PROVIDER_NAMES = {
            "NegativeScreenWidgetProvider",
    };

    private static int widgetIds(Context ctx, Class<?> provider) {
        try {
            int[] ids = AppWidgetManager.getInstance(ctx)
                    .getAppWidgetIds(new ComponentName(ctx, provider));
            return ids == null ? 0 : ids.length;
        } catch (Throwable t) {
            return 0;
        }
    }

    private static final class BindProbe {
        final boolean ok;
        final String detail;

        BindProbe(boolean ok, String detail) {
            this.ok = ok;
            this.detail = detail;
        }
    }

    /**
     * 关键判据：负一屏宿主有没有真的把这个组件绑上去。
     *
     * <p>读 {@code dumpsys appwidget}，找 NegativeScreenWidgetProvider 后面是否跟着
     * {@code host.callbacks=} 与 {@code views=RemoteViews}。有 = 绑定成功。
     *
     * <p>需要 root：普通 App 没有 dumpsys 权限。取不到时返回「需 root」，
     * 而不是返回 false——否则会被误判成「注入失败」。
     */
    private static BindProbe probeBoundHosts(Context ctx) {
        String out = dumpsysAppwidget();
        if (out == null) {
            return new BindProbe(false, "需 root（未能读取 dumpsys appwidget）");
        }
        // 关键：dumpsys appwidget 里同一个 Provider 会出现两次以上——
        //   ① 「Providers:」注册表段（只有 min/max/resizeMode，没有绑定信息）
        //   ② 「appWidgetIds / 实例段」（带 host.callbacks + views）
        // 本机实测：① 在第 356 行，② 在第 1078 行，相隔 700+ 行。
        // 所以不能「遇到第一个就判」，必须扫全部出现位置，任一命中绑定即算已绑定。
        String[] lines = out.split("\n");
        boolean sawProvider = false;
        for (int i = 0; i < lines.length; i++) {
            if (!lines[i].contains("NegativeScreenWidgetProvider")) continue;
            sawProvider = true;
            // 该行往后 6 行内找 host.callbacks（实例段里紧跟着 provider= 那行）
            for (int j = i; j < Math.min(i + 6, lines.length); j++) {
                if (lines[j].contains("host.callbacks")) {
                    return new BindProbe(true,
                            "已绑定（dumpsys 实例段可见 host.callbacks + RemoteViews）");
                }
            }
        }
        if (!sawProvider) {
            return new BindProbe(false, "dumpsys 里没找到 NegativeScreenWidgetProvider");
        }
        return new BindProbe(false, "未绑定（Provider 已注册，但没有任何宿主持有实例）");
    }

    /**
     * 读 {@code dumpsys appwidget}，只取 {@code Widgets:} 到 {@code Hosts:} 之间的实例段。
     *
     * <p><b>0.18.3 修（这次误判的根因）</b>：原来直接取全文，而本机
     * {@code dumpsys appwidget} 输出约 200 KB —— 正好撞上
     * {@link Diagnostics} 里 {@code DRAIN_MAX_CHARS = 200_000} 的读取上限，
     * 结尾的 {@code __PICKUP_PROBE_END__} 哨兵被截掉，
     * {@code suRan()} 因此判定「su 没跑起来」→ 返回 null →
     * 「桌面已有实例 / 负一屏已有实例 / 宿主绑定」三项全部降级成「无法确认」。
     *
     * <p>现在在 shell 侧就用 sed 截出实例段（本机实测约 2 KB），
     * 哨兵必然落在上限之内。取不到时仍返回 null，但那就是真的取不到。
     */
    private static String dumpsysAppwidget() {
        try {
            String[] r = Diagnostics.suExecPublic(
                    "dumpsys appwidget 2>/dev/null | sed -n '/^Widgets:/,/^Hosts:/p'; echo "
                            + Diagnostics.PROBE_MARK, 25);
            if (!Diagnostics.suRan(r)) return null;
            String s = Diagnostics.suStdout(r);
            if (s == null || s.trim().isEmpty()) return null;
            if (s.contains("Permission denied") || s.contains("inaccessible")) return null;
            return s;
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 负一屏 Hook 落盘日志的实际状态。
     *
     * <p><b>0.18.3 修</b>：原来只做 {@code new File(...).exists()}，而那个路径是
     * PA 的私有目录 {@code /data/data/com.miui.personalassistant/files/}，
     * 权限 {@code drwx------ u0_a143} —— 本 App（u0_a397）连目录都进不去，
     * {@code exists()} 恒为 false，于是永远报「尚无落盘日志（还没进过负一屏）」，
     * 而实际该文件有 146 KB、完整记录着适配过程。
     *
     * <p>改为走 su 读 {@code ls -l}：拿到大小与时间才算确认，读不到就说「无法确认」。
     */
    private static String hookLogHint(Context ctx) {
        String path = "/data/data/" + WidgetPin.PA_PACKAGE + "/files/pickup_pa.log";
        try {
            String[] r = Diagnostics.suExecPublic(
                    "ls -l " + path + " 2>&1; echo " + Diagnostics.PROBE_MARK, 12);
            if (Diagnostics.suRan(r)) {
                String s = Diagnostics.suStdout(r);
                if (s != null && !s.isEmpty() && !s.contains("No such file")) {
                    long size = parseLsSize(s);
                    if (size > 0) {
                        return "已落盘 · " + humanSize(size) + "（导出的适配日志包会带上）";
                    }
                    return "已落盘 · 大小未能解析（" + tailOneLine(s) + "）";
                }
                if (s != null && s.contains("No such file")) {
                    return "尚无落盘日志（还没进过负一屏）· 打开一次负一屏再导出";
                }
            }
        } catch (Throwable ignored) { }
        return "无法确认（读不到 PA 私有目录，通常是没有 root）";
    }

    /** 从 {@code ls -l} 行里取字节数（第 5 列）。 */
    private static long parseLsSize(String lsLine) {
        for (String line : lsLine.split("\n")) {
            String[] f = line.trim().split("\\s+");
            if (f.length >= 5) {
                try {
                    return Long.parseLong(f[4]);
                } catch (Throwable ignored) { }
            }
        }
        return -1;
    }

    private static String humanSize(long bytes) {
        if (bytes >= 1024 * 1024) {
            return String.format(java.util.Locale.ROOT, "%.1f MB", bytes / 1048576.0);
        }
        if (bytes >= 1024) {
            return String.format(java.util.Locale.ROOT, "%.1f KB", bytes / 1024.0);
        }
        return bytes + " 字节";
    }

    private static String tailOneLine(String s) {
        String one = s.replace("\n", " ").trim();
        return one.length() <= 60 ? one : one.substring(0, 60) + "…";
    }

    private static String safe(String s) {
        return s == null || s.trim().isEmpty() ? "未知" : s.trim();
    }
}
