package io.github.okaidev.pickupcode;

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
    private static final String[][] KNOWN = {
            {"25.41.91.00-11202016", "Xiaomi 17 Ultra · HyperOS 4.0.7"},
            {"25.41.87.00-10301052", "Xiaomi 14 Ultra · HyperOS 4.0.2"},
            {"25.30.81-05202100", "Xiaomi 12 Pro · HyperOS 3.0.3"},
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

    /**
     * 自动识别当前机型/PA 版本。
     *
     * <p>先按 PA 版本精确匹配基线；没匹配上时只要 ROM 是 HyperOS 3/4（OS3./OS4.）
     * 也视为通用自动适配可用，只是未实测。
     */
    public static Profile auto(Context ctx) {
        String pa = WidgetPin.paVersionName(ctx);
        String inc = incremental();
        for (String[] k : KNOWN) {
            if (pa != null && k[0].equalsIgnoreCase(pa.trim())) {
                return new Profile(pa, k[1] + "（已自动适配）", true, inc);
            }
        }
        String up = inc.toUpperCase(java.util.Locale.ROOT);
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
