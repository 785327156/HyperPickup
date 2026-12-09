package com.github.hyperpickup;

import android.content.Context;

/**
 * 系统环境识别（原「负一屏自动机型适配」）。
 *
 * <h3>判据（0.18.3 重写）</h3>
 * <b>只看系统是不是 HyperOS 3 及以上，不看智能助手版本、不看手机型号、不看 ROM 号。</b>
 *
 * <p>为什么砍掉原来那套：v4.6.0 起负一屏 Hook 已改为按「方法签名特征」动态定位混淆类，
 * 本来就不依赖某一版的类名；再拿「PA 版本 + 机型 + ROM 三条全等」当门槛，
 * 只会在换机型/换小版本时制造一堆「未实测 · 类名可能已变」的假警报
 * （0.18.2 已因此误判过一次，报告直接给出「卡在 Picker 注入」的错误结论）。
 *
 * <p>真正的硬门槛只有一条：HyperOS 3 以下没有负一屏组件库这套机制，装了也用不了。
 *
 * <p>所有判断只读本机系统属性与 PackageManager，不联网、不改系统。
 */
public final class DeviceProfile {

    /** 负一屏组件库可用的最低 HyperOS 大版本号。 */
    public static final int MIN_OS_CODE = 3;

    public static final class Profile {
        /** 智能助手版本名；仅作信息展示，不参与判定。 */
        public final String paVersion;
        public final String label;
        /** 系统是否满足 HyperOS 3 及以上（唯一判据）。 */
        public final boolean known;
        public final String rom;
        /** HyperOS 大版本号；识别不出来时为 -1。 */
        public final int osCode;

        Profile(String paVersion, String label, boolean known, String rom, int osCode) {
            this.paVersion = paVersion;
            this.label = label;
            this.known = known;
            this.rom = rom;
            this.osCode = osCode;
        }
    }

    private DeviceProfile() { }

    /** 只读系统增量版本号；取不到返回 ""。 */
    public static String incremental() {
        String v = systemProperty("ro.build.version.incremental");
        return v.isEmpty() ? systemProperty("ro.mi.os.version.incremental") : v;
    }

    /** 设备型号；取不到返回 "未知机型"。 */
    public static String model() {
        String m = android.os.Build.MODEL;
        return m == null || m.trim().isEmpty() ? "未知机型" : m.trim();
    }

    private static String marketName() {
        String value = systemProperty("ro.product.marketname");
        return value.isEmpty() ? model() : value;
    }

    private static String systemProperty(String key) {
        try {
            Class<?> props = Class.forName("android.os.SystemProperties");
            String value = (String) props.getMethod("get", String.class).invoke(null, key);
            return value == null ? "" : value.trim();
        } catch (Throwable ignored) {
            return "";
        }
    }

    /**
     * HyperOS 大版本号（3 / 4 / …）；识别不出来返回 -1。
     *
     * <p>取数顺序按可靠度：{@code ro.mi.os.version.code}（整数，最准）→
     * {@code ro.mi.os.version.name}（如 {@code OS4.0}）→
     * {@code ro.build.version.incremental} 前缀 {@code OS3.} / {@code OS4.}。
     */
    public static int osVersionCode() {
        String code = systemProperty("ro.mi.os.version.code");
        int n = parseIntOr(code, -1);
        if (n > 0) return n;

        String name = systemProperty("ro.mi.os.version.name");
        n = leadingIntAfterOs(name);
        if (n > 0) return n;

        return leadingIntAfterOs(incremental());
    }

    /** 从 {@code OS4.0} / {@code OS4.0.9.0.XPACNXM} / {@code HyperOS 3.0.3} 里取大版本号。 */
    private static int leadingIntAfterOs(String raw) {
        if (raw == null) return -1;
        String s = raw.trim().toUpperCase(java.util.Locale.ROOT).replace("HYPEROS", "OS").replace(" ", "");
        if (!s.startsWith("OS")) return -1;
        int i = 2;
        int start = i;
        while (i < s.length() && Character.isDigit(s.charAt(i))) i++;
        if (i == start) return -1;
        return parseIntOr(s.substring(start, i), -1);
    }

    private static int parseIntOr(String s, int fallback) {
        if (s == null || s.trim().isEmpty()) return fallback;
        try {
            return Integer.parseInt(s.trim());
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    /** 系统版本的人类可读串，如 {@code HyperOS 4.0.9}；识别不出来返回 "未知"。 */
    public static String osVersionName() {
        String name = systemProperty("ro.mi.os.version.name");
        if (!name.isEmpty()) return "HyperOS " + name.replaceFirst("(?i)^OS", "");
        String inc = incremental();
        return inc.isEmpty() ? "未知" : inc;
    }

    /**
     * 识别当前系统环境。
     *
     * <p>判据只有一条：{@link #osVersionCode()} &gt;= {@link #MIN_OS_CODE}。
     * 智能助手版本与机型只进 label 供对照，不参与 known。
     */
    public static Profile auto(Context ctx) {
        String pa = WidgetPin.paVersionName(ctx);
        String inc = incremental();
        String device = marketName();
        int code = osVersionCode();
        boolean ok = code >= MIN_OS_CODE;

        String tag;
        if (code > 0) {
            tag = "HyperOS " + code;
        } else {
            // 连版本号都读不到时，不硬判「不支持」——HyperOS 3 以下本来就没有负一屏入口，
            // 能进到这里说明系统确实有这套机制，按可用处理，并在 label 里说明未识别。
            tag = "HyperOS（版本未识别）";
            ok = true;
        }

        String note = ok ? "（系统支持）" : "（系统版本过低 · 需 HyperOS 3 及以上）";
        return new Profile(pa, device + " · " + tag + note, ok, inc, code);
    }

    /** 系统是否满足 HyperOS 3 及以上（唯一判据，替代原来的「已实测基线」）。 */
    public static boolean isKnown(Context ctx) {
        return auto(ctx).known;
    }

    /** 负一屏入口是否对该设备开放。 */
    public static boolean supportsNegativeScreen(Context ctx) {
        return isKnown(ctx);
    }

    /** 供日志包头部展示的摘要。 */
    public static String summary(Context ctx) {
        Profile p = auto(ctx);
        return "机型：" + model() + "\n"
                + "ROM：" + (p.rom.isEmpty() ? "未知" : p.rom) + "\n"
                + "系统：" + osVersionName() + "\n"
                + "智能助手：" + (p.paVersion == null ? "未安装" : p.paVersion) + "\n"
                + "适配：" + p.label;
    }
}
