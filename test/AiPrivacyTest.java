import io.github.okaidev.pickupcode.MissedSmsStore;

import java.lang.reflect.Method;

/**
 * AI 出站隐私边界离线测试（纯 JVM）。
 *
 * <p>只覆盖不依赖 Android 运行时的两处关键逻辑：
 * <ul>
 *   <li>{@link MissedSmsStore#sanitize(String)} —— 外发前脱敏的实际边界；</li>
 *   <li>{@code AiRuleAssistant.safeError} —— 错误提示是否会把接口地址带回界面。</li>
 * </ul>
 * 运行方式见 test/README.md「AI 隐私边界」小节。
 */
public final class AiPrivacyTest {

    private static int pass;
    private static int fail;

    private static void check(String name, boolean ok, String detail) {
        if (ok) {
            pass++;
        } else {
            fail++;
            System.out.println("FAIL  " + name + (detail == null ? "" : "  -> " + detail));
        }
    }

    public static void main(String[] args) throws Exception {
        sanitizeCases();
        safeErrorCases();
        System.out.println("AiPrivacyTest: PASS=" + pass + " FAIL=" + fail);
        if (fail > 0) System.exit(1);
    }

    private static void sanitizeCases() {
        check("手机号掩码成 3+4+4",
                "138****5678".equals(MissedSmsStore.sanitize("13812345678")),
                MissedSmsStore.sanitize("13812345678"));

        check("句中出现手机号也掩码",
                MissedSmsStore.sanitize("联系 13812345678 取件")
                        .indexOf("13812345678") < 0,
                MissedSmsStore.sanitize("联系 13812345678 取件"));

        check("同一句多个手机号全部掩码",
                !MissedSmsStore.sanitize("13812345678 与 13998765432")
                        .matches(".*1[3-9]\\d{9}.*"),
                MissedSmsStore.sanitize("13812345678 与 13998765432"));

        check("http 链接替换为占位符",
                MissedSmsStore.sanitize("详见 https://example.com/a?b=1 取件")
                        .contains("[链接]"),
                MissedSmsStore.sanitize("详见 https://example.com/a?b=1 取件"));

        check("链接原文不再出现",
                MissedSmsStore.sanitize("详见 https://example.com/a").indexOf("example.com") < 0,
                MissedSmsStore.sanitize("详见 https://example.com/a"));

        // 已知边界：这些字段目前不脱敏，防止以后误以为已覆盖。
        check("已知边界：姓名不脱敏",
                MissedSmsStore.sanitize("张三 取件码 A88123").contains("张三"),
                MissedSmsStore.sanitize("张三 取件码 A88123"));
        check("已知边界：11 位纯数字订单号不掩码",
                MissedSmsStore.sanitize("订单 12345678901").contains("12345678901"),
                MissedSmsStore.sanitize("订单 12345678901"));
        check("已知边界：取件码本身不脱敏",
                MissedSmsStore.sanitize("凭 267961 取件").contains("267961"),
                MissedSmsStore.sanitize("凭 267961 取件"));

        check("null 安全", "".equals(MissedSmsStore.sanitize(null)), "");
        check("空串安全", "".equals(MissedSmsStore.sanitize("")), "");

        // 掩码必须幂等，避免二次发送时被继续改写。
        String once = MissedSmsStore.sanitize("联系 13812345678");
        check("重复脱敏结果稳定", once.equals(MissedSmsStore.sanitize(once)), once);
    }

    private static void safeErrorCases() throws Exception {
        Method m = Class.forName("io.github.okaidev.pickupcode.AiRuleAssistant")
                .getDeclaredMethod("safeError", Throwable.class);
        m.setAccessible(true);

        String http = (String) m.invoke(null, new IllegalStateException("模型服务 HTTP 401"));
        check("自家状态码提示原样保留", "模型服务 HTTP 401".equals(http), http);

        String noKey = (String) m.invoke(null, new IllegalStateException("API Key 尚未配置"));
        check("缺 Key 提示原样保留", "API Key 尚未配置".equals(noKey), noKey);

        String notEnabled = (String) m.invoke(null, new IllegalStateException("AI 补漏识别尚未启用"));
        check("未启用提示原样保留", "AI 补漏识别尚未启用".equals(notEnabled), notEnabled);

        // 关键：第三方异常文本里带 URL 的，一律泛化，不把接口地址显示到界面。
        String thirdParty = (String) m.invoke(null,
                new IllegalStateException("Failed reading HTTP response for "
                        + "https://api.example.com/v1/chat/completions"));
        check("第三方含 URL 文本不回显", thirdParty.indexOf("example.com") < 0, thirdParty);

        String io = (String) m.invoke(null, new java.io.IOException("GET https://x.y failed"));
        check("IOException 泛化且带类型",
                io.indexOf("x.y") < 0 && io.contains("IOException"), io);

        String unknown = (String) m.invoke(null, new Object[]{null});
        check("null 异常不崩且泛化", unknown.startsWith("请求失败"), unknown);
    }
}
