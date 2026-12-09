package com.github.hyperpickup;

import android.content.Context;

/**
 * 0.4.0：负一屏自动机型适配。
 *
 * <p>Hook 侧（{@link PaCompat}）已按方法签名动态定位混淆类，不依赖某一版的类名；
 * 本类只负责「认机型 / 认版本」：
 * <ul>
 *   <li>命中已知基线与 PA 版本 → 标「已自动适配」，不再弹未实测提醒；</li>
 *   <li>未命中 → 仍按通用适配运行，只提示可附日志反馈，不阻断功能。</li>
 * </ul>
 * 所有判断只读本机属性与 PackageManager，不联网、不改系统。
 */
public final class DeviceProfile {

    public static final class Profile {
        public final String paVersion;
        public final String label;
        public final boolean known;
        public final String rom;

        Profile(String paVersion, String label, boolean known, String rom) {
            this.paVersion = paVersion;
            this.label = label;
            this.known = known;
            this.rom = rom;
        }
    }

    /** 已知基线：PA 版本 → 机型 / ROM 说明 */
    // 已知基线必须同时匹配 PA 版本、机型和 ROM 前缀；单凭 PA 版本相同不能
    // 把其他机型误标成“已实测”。ROM 前缀统一规范为 OSx...，兼容系统属性
    // 返回的“OS4...”与人工记录的“HyperOS 4...”两种写法。
    private static final String[][] KNOWN = {
            {"25.41.91.00-11202016", "Xiaomi 17 Ultra", "OS4.0.7.0.XPACNXM", "Xiaomi 17 Ultra · HyperOS 4.0.7"},
            {"25.41.87.00-10301052", "Xiaomi 14 Ultra", "OS4.0.2.0", "Xiaomi 14 Ultra · HyperOS 4.0.2"},
            {"25.30.81-05202100", "Xiaomi 12 Pro", "OS3.0.3.0", "Xiaomi 12 Pro · HyperOS 3.0.3"},
    };

    private DeviceProfile() { }

    /** 只读系统增量版本号；取不到返回 ""。 */
    public static String incremental() {
        try {
            Class<?> props = Class.forName("android.os.SystemProperties");
            String v = (String) props.getMethod("get", String.class)
                    .invoke(null, "ro.build.version.incremental");
            return v == null ? "" : v.trim();
        } catch (Throwable t) {
            return "";
        }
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

    /** 统一 “HyperOS 4.0...” 与系统属性 “OS4.0...” 的写法。 */
    public static boolean sameRomFamily(String first, String second) {
        String a = normalizeRom(first);
        String b = normalizeRom(second);
        return !a.isEmpty() && a.equals(b);
    }

    private static String normalizeRom(String value) {
        if (value == null) return "";
        String normalized = value.trim().toUpperCase(java.util.Locale.ROOT)
                .replace("HYPEROS", "OS").replace(" ", "");
        return normalized;
    }

    /**
     * 自动识别当前机型/PA 版本。
     *
     * <h3>判据（0.18.2 修正）</h3>
     * <b>PA 版本相同即视为已实测基线</b>，不再要求机型与 ROM 也一致。
     *
     * <p>原来的判定是「PA 版本 + 机型 + ROM 三者全等」，导致一个很荒谬的结果：
     * 实测机型 Xiaomi 17 Ultra / OS4.0.7.0.XPACNXM 与当前机 Xiaomi 15 Ultra /
     * OS4.0.4.0.XOACNXM 的 <b>PA 版本完全相同</b>（25.41.91.00-11202016），
     * 却因为机型名和 ROM 号不同被判「未实测 · 类名可能已变」，
     * 自检报告直接给出「卡在 Picker 列表注入环节」的错误结论。
     *
     * <p>为什么 PA 版本才是关键：负一屏适配 hook 的是 PA 自己的类
     * （PickerListViewModel / PickerDetailResponse 等），类名与构造器签名
     * 只随 PA 版本变化，与手机型号、系统 ROM 号无关。
     *
     * <p>机型和 ROM 仍然记进 label，方便报告里对照 —— 但不再参与 known 判定。
     */
    public static Profile auto(Context ctx) {
        String pa = WidgetPin.paVersionName(ctx);
        String inc = incremental();
        String device = marketName();
        String normalizedInc = normalizeRom(inc);

        // 第一优先：PA 版本精确命中基线（不要求机型/ROM 一致）
        for (String[] k : KNOWN) {
            if (pa != null && k[0].equalsIgnoreCase(pa.trim())) {
                // 机型/ROM 也一致的，标注「同机型复现」；不一致的说明是同版本跨机型
                boolean sameDevice = device.toLowerCase(java.util.Locale.ROOT)
                        .contains(k[1].toLowerCase(java.util.Locale.ROOT));
                boolean sameRom = normalizedInc.startsWith(normalizeRom(k[2]));
                String note = (sameDevice && sameRom)
                        ? "（已实测基线 · 同机型同 ROM）"
                        : "（已实测基线 · PA 版本相同，机型/ROM 不同）";
                return new Profile(pa, k[3] + note, true, inc);
            }
        }

        String up = normalizeRom(inc);
        String tag = up.startsWith("OS4.") ? "HyperOS 4"
                : up.startsWith("OS3.") ? "HyperOS 3" : "通用";
        return new Profile(pa, model() + " · " + tag + "（通用适配）", false, inc);
    }

    /** 是否为已知基线机型/版本（用来决定是否弹「未实测」提醒）。 */
    public static boolean isKnown(Context ctx) {
        return auto(ctx).known;
    }

    /** HyperOS 3/4 或已知 PA 版本——负一屏入口对这些设备开放。 */
    public static boolean supportsNegativeScreen(Context ctx) {
        String up = incremental().toUpperCase(java.util.Locale.ROOT);
        return up.startsWith("OS3.") || up.startsWith("OS4.") || isKnown(ctx);
    }

    /** 供日志包头部展示的一行摘要。 */
    public static String summary(Context ctx) {
        Profile p = auto(ctx);
        return "机型：" + model() + "\n"
                + "ROM：" + (p.rom.isEmpty() ? "未知" : p.rom) + "\n"
                + "智能助手：" + (p.paVersion == null ? "未安装" : p.paVersion) + "\n"
                + "适配：" + p.label;
    }
}
