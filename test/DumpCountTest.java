package com.github.hyperpickup;

/**
 * 0.18.3：dumpsys appwidget 实例计数的离线回归。
 *
 * <p>为什么需要它：自检里「桌面已有实例 / 负一屏已有实例」两项连续两版误判过——
 * 0.18.2 之前用 {@code AppWidgetManager.getAppWidgetIds()}（只看得到自己 host，恒 0），
 * 0.18.2 只数 {@code PickupWidgetProvider}（用户装的多半是其它规格，本机实测恒 0）。
 * 解析逻辑抽成 {@link NegativeScreenSelfCheck#countInDump} 后，用真机 dump 固定下来。
 *
 * <p>样例取自本机（Xiaomi 17 Ultra · OS4.0.9.0.XPACNXM）实测输出，
 * 含 PA 自家组件、日历、钱包等干扰项。
 */
public final class DumpCountTest {

    private static int pass = 0;
    private static int fail = 0;

    private static final String[] DESKTOP = {
            "PickupWidgetProvider",
            "DesktopRows3WidgetProvider",
            "DesktopRows4WidgetProvider",
            "DesktopRows5WidgetProvider",
    };
    private static final String[] NEGATIVE = {"NegativeScreenWidgetProvider"};

    /** 本机实测 dump 的精简版（保留真实格式与干扰项）。 */
    private static final String DUMP =
            "Providers:\n"
            + "  ProviderId{uid:10397, app:10397, cmp:ComponentInfo{com.github.hyperpickup/com.github.hyperpickup.NegativeScreenWidgetProvider}, profile:UserHandle{0}}\n"
            + "    min=110 max=0 resizeMode=0\n"
            + "Widgets:\n"
            + "  [0] id=199\n"
            + "    host=HostId{user:0, app:10149, hostId:1024, pkg:com.miui.home}\n"
            + "    provider=ProviderId{uid:10397, app:10397, cmp:ComponentInfo{com.github.hyperpickup/com.github.hyperpickup.DesktopRows3WidgetProvider}, profile:UserHandle{0}}\n"
            + "    host.callbacks=com.android.internal.appwidget.IAppWidgetHost$Stub$Proxy@51725df\n"
            + "    views=android.widget.RemoteViews@b9277f5\n"
            + "  [1] id=190\n"
            + "    host=HostId{user:0, app:10143, hostId:2048, pkg:com.miui.personalassistant}\n"
            + "    provider=ProviderId{uid:10143, app:10143, cmp:ComponentInfo{com.miui.personalassistant/com.miui.personalassistant.service.express.widget.ExpressWidgetProvider}, profile:UserHandle{0}}\n"
            + "    host.callbacks=com.android.internal.appwidget.IAppWidgetHost$Stub$Proxy@c40c4f5\n"
            + "  [2] id=187\n"
            + "    host=HostId{user:0, app:10143, hostId:2048, pkg:com.miui.personalassistant}\n"
            + "    provider=ProviderId{uid:10397, app:10397, cmp:ComponentInfo{com.github.hyperpickup/com.github.hyperpickup.NegativeScreenWidgetProvider}, profile:UserHandle{0}}\n"
            + "    host.callbacks=com.android.internal.appwidget.IAppWidgetHost$Stub$Proxy@c40c4f5\n"
            + "    views=android.widget.RemoteViews@a67e98a\n"
            + "  [3] id=3\n"
            + "    host=HostId{user:0, app:10143, hostId:2048, pkg:com.miui.personalassistant}\n"
            + "    provider=ProviderId{uid:10287, app:10287, cmp:ComponentInfo{com.android.calendar/com.android.calendar.widget.NearEventAppWidget}, profile:UserHandle{0}}\n"
            + "Hosts:\n"
            + "  HostId{user:0, app:10149, hostId:1024, pkg:com.miui.home}\n"
            + "  HostId{user:0, app:10143, hostId:2048, pkg:com.miui.personalassistant}\n";

    public static void main(String[] args) {
        // 1. 桌面：本机装的是 DesktopRows3，不是标准款 —— 这正是 0.18.2 误判的场景
        NegativeScreenSelfCheck.DumpCount desk =
                NegativeScreenSelfCheck.countInDump(DUMP, "com.miui.home", DESKTOP);
        check("桌面 DesktopRows3 被计入", desk.readable && desk.count == 1, desk.count + " 个 " + desk.names);
        check("桌面命中的 provider 名正确", "DesktopRows3".equals(desk.names), desk.names);

        // 2. 负一屏：id=187，且不能被 PA 自家的 ExpressWidgetProvider 干扰
        NegativeScreenSelfCheck.DumpCount neg =
                NegativeScreenSelfCheck.countInDump(DUMP, "com.miui.personalassistant", NEGATIVE);
        check("负一屏计入 1 个", neg.readable && neg.count == 1, neg.count + " 个");

        // 3. 反向：只数标准款时必须为 0（证明旧写法确实是 0，不是巧合）
        NegativeScreenSelfCheck.DumpCount std =
                NegativeScreenSelfCheck.countInDump(DUMP, "com.miui.home",
                        new String[]{"PickupWidgetProvider"});
        check("只数标准款 = 0（复现 0.18.2 的误判）", std.count == 0, std.count + " 个");

        // 4. Hosts: 段之后不能再计数（段边界）
        String onlyHosts = "Widgets:\nHosts:\n"
                + "  [0] id=1\n"
                + "    host=HostId{user:0, app:10149, hostId:1024, pkg:com.miui.home}\n"
                + "    provider=ProviderId{uid:10397, cmp:ComponentInfo{com.github.hyperpickup/com.github.hyperpickup.DesktopRows3WidgetProvider}}\n";
        NegativeScreenSelfCheck.DumpCount afterHosts =
                NegativeScreenSelfCheck.countInDump(onlyHosts, "com.miui.home", DESKTOP);
        check("Hosts 段之后不计数", afterHosts.count == 0, afterHosts.count + " 个");

        // 5. 空 dump 不能崩
        NegativeScreenSelfCheck.DumpCount empty =
                NegativeScreenSelfCheck.countInDump("", "com.miui.home", DESKTOP);
        check("空 dump 安全", empty.count == 0, empty.count + " 个");

        // 6. 多实例：两个桌面规格同时存在应计 2
        String two = DUMP.replace("Hosts:",
                "  [9] id=300\n"
                + "    host=HostId{user:0, app:10149, hostId:1024, pkg:com.miui.home}\n"
                + "    provider=ProviderId{uid:10397, cmp:ComponentInfo{com.github.hyperpickup/com.github.hyperpickup.PickupWidgetProvider}}\n"
                + "Hosts:");
        NegativeScreenSelfCheck.DumpCount multi =
                NegativeScreenSelfCheck.countInDump(two, "com.miui.home", DESKTOP);
        check("桌面多规格计 2 个", multi.count == 2, multi.count + " 个 " + multi.names);

        System.out.println("\nDumpCountTest: pass=" + pass + " fail=" + fail);
        if (fail > 0) System.exit(1);
    }

    private static void check(String name, boolean ok, String detail) {
        if (ok) pass++; else fail++;
        System.out.println((ok ? "  ok   " : "  FAIL ") + name + "  -> " + detail);
    }
}
