import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * AI 响应解析的离线回归（纯 JVM，不联网）。
 *
 * <p>覆盖 {@code AiRuleAssistant.parseResponse}：插码、代码围栏剥离、codes 数组兼容、
 * 漏回正则时的 {@link Pattern#quote} 兜底、字段长度与捕获组钳制、异常响应拒绝。
 * 这里要确认的是：模型返回什么，都不会让草稿变成危险或不可用的规则。
 */
public final class AiDraftParseTest {

    private static int pass;
    private static int fail;

    private static Method parse;
    private static Class<?> analysisCls;

    private static void check(String name, boolean ok, String detail) {
        if (ok) {
            pass++;
        } else {
            fail++;
            System.out.println("FAIL  " + name + (detail == null ? "" : "  -> " + detail));
        }
    }

    public static void main(String[] args) throws Exception {
        Class<?> k = Class.forName("io.github.okaidev.pickupcode.AiRuleAssistant");
        analysisCls = Class.forName("io.github.okaidev.pickupcode.AiRuleAssistant$Analysis");
        parse = k.getDeclaredMethod("parseResponse", String.class);
        parse.setAccessible(true);

        normal();
        codeFence();
        codesArray();
        quotedFallback();
        longInputs();
        groupClamp();
        rejectCases();
        notPickup();

        System.out.println("AiDraftParseTest: PASS=" + pass + " FAIL=" + fail);
        if (fail > 0) System.exit(1);
    }

    // ---------- 构造响应 ----------

    private static String wrap(String content) throws Exception {
        return new org.json.JSONObject()
                .put("choices", new org.json.JSONArray()
                        .put(new org.json.JSONObject()
                                .put("message", new org.json.JSONObject().put("content", content))))
                .toString();
    }

    private static Object parseOf(String content) throws Exception {
        return parse.invoke(null, wrap(content));
    }

    /** 期望解析被拒绝；返回异常消息便于详情输出 */
    private static String rejectOf(String content) {
        try {
            parse.invoke(null, wrap(content));
            return null;
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause();
            return cause == null ? "unknown" : cause.getClass().getSimpleName() + ": " + cause.getMessage();
        } catch (Throwable t) {
            return t.getClass().getSimpleName() + ": " + t.getMessage();
        }
    }

    /** 直接对原始响应调用，绕过 OpenAI 外壳包装 */
    private static String rejectRaw(String raw) {
        try {
            parse.invoke(null, raw);
            return null;
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause();
            return cause == null ? "unknown" : cause.getClass().getSimpleName() + ": " + cause.getMessage();
        } catch (Throwable t) {
            return t.getClass().getSimpleName() + ": " + t.getMessage();
        }
    }

    private static String field(Object a, String name) throws Exception {
        return (String) analysisCls.getField(name).get(a);
    }

    private static int intField(Object a, String name) throws Exception {
        return (int) analysisCls.getField(name).get(a);
    }

    private static boolean boolField(Object a, String name) throws Exception {
        return (boolean) analysisCls.getField(name).get(a);
    }

    // ---------- 用例 ----------

    private static void normal() throws Exception {
        Object a = parseOf("{\"isPickup\":true,\"code\":\"A88123\",\"source\":\"菜鸟\","
                + "\"place\":\"东门驿站\",\"codeRegex\":\"取件码\\\\s*([A-Z]\\\\d{5})\","
                + "\"codeGroup\":1,\"placeRegex\":\"\",\"placeGroup\":1,\"explanation\":\"ok\"}");
        check("取件标记解析", boolField(a, "pickup"), "");
        check("取件码解析", "A88123".equals(field(a, "code")), field(a, "code"));
        check("来源解析", "菜鸟".equals(field(a, "source")), field(a, "source"));
        check("地点解析", "东门驿站".equals(field(a, "place")), field(a, "place"));
        check("正则原样保留",
                "取件码\\s*([A-Z]\\d{5})".equals(field(a, "codeRegex")), field(a, "codeRegex"));
        check("解释字段解析", "ok".equals(field(a, "explanation")), field(a, "explanation"));
    }

    private static void codeFence() throws Exception {
        Object a = parseOf("```json\n{\"isPickup\":true,\"code\":\"1234\"}\n```");
        check("剥离 markdown 围栏", "1234".equals(field(a, "code")), field(a, "code"));

        Object noLang = parseOf("```\n{\"isPickup\":true,\"code\":\"5678\"}\n```");
        check("剥离无语言标记围栏", "5678".equals(field(noLang, "code")), field(noLang, "code"));
    }

    private static void codesArray() throws Exception {
        Object a = parseOf("{\"isPickup\":true,\"code\":\"\",\"codes\":[\"111\",\"222\"]}");
        check("codes 数组合并", "111;222".equals(field(a, "code")), field(a, "code"));

        Object b = parseOf("{\"isPickup\":true,\"code\":\"333\",\"codes\":[\"999\"]}");
        check("code 优先于 codes", "333".equals(field(b, "code")), field(b, "code"));

        Object empty = parseOf("{\"isPickup\":true,\"code\":\"\",\"codes\":[\"\",\" \"]}");
        check("空 codes 不造出分号", field(empty, "code").isEmpty(), field(empty, "code"));
    }

    private static void quotedFallback() throws Exception {
        String sms = "凭 A88-123 到东门驿站取件";
        Object a = parseOf("{\"isPickup\":true,\"code\":\"A88-123\"}");
        String regex = field(a, "codeRegex");
        check("漏回正则时生成兜底正则", regex.startsWith("(") && regex.endsWith(")"), regex);
        check("兜底正则捕获组固定为 1", intField(a, "codeGroup") == 1, "" + intField(a, "codeGroup"));

        Matcher m = Pattern.compile(regex).matcher(sms);
        check("兜底正则能命中原文", m.find(), regex);
        check("兜底正则取到原码", m.groupCount() >= 1 && "A88-123".equals(m.group(1)),
                regex + " / " + (m.groupCount() >= 1 ? m.group(1) : "no-group"));

        Object multi = parseOf("{\"isPickup\":true,\"code\":\"A1;B2\"}");
        String multiRegex = field(multi, "codeRegex");
        check("多码生成交替分支", Pattern.compile(multiRegex).matcher("取 B2").find(), multiRegex);

        // 元字符必须被转义，否则模型给的码会被当正则解释。
        Object meta = parseOf("{\"isPickup\":true,\"code\":\"A(1)\"}");
        String metaRegex = field(meta, "codeRegex");
        Matcher mm = Pattern.compile(metaRegex).matcher("码 A(1)");
        check("元字符被 quote", mm.find() && "A(1)".equals(mm.group(1)),
                metaRegex + " / " + (mm.find(0) ? mm.group(1) : "no-match"));

        // 模型给了正则就不该被兜底覆盖。
        Object given = parseOf("{\"isPickup\":true,\"code\":\"A1\",\"codeRegex\":\"(A\\\\d)\"}");
        check("已有正则不被覆盖", "(A\\d)".equals(field(given, "codeRegex")), field(given, "codeRegex"));
    }

    private static void longInputs() throws Exception {
        // 码总长 219（未超 240），但 quote 后每段 +4，合计超 260：兜底正则不生成，码保留。
        StringBuilder codes = new StringBuilder();
        for (int i = 0; i < 20; i++) {
            if (i > 0) codes.append(';');
            codes.append("ABCDEFGHIJ");
        }
        Object a = parseOf(new org.json.JSONObject()
                .put("isPickup", true).put("code", codes.toString()).toString());
        check("兜底正则超 260 字不生成", field(a, "codeRegex").isEmpty(), field(a, "codeRegex"));
        check("不生成正则时码仍保留", field(a, "code").length() == 219, "" + field(a, "code").length());

        // 码本身超过 240：直接拒绝，避免把异常候选塞进编辑器。
        StringBuilder huge = new StringBuilder();
        for (int i = 0; i < 25; i++) huge.append("ABCDEFGHIJ");
        String rejected = rejectOf(new org.json.JSONObject()
                .put("isPickup", true).put("code", huge.toString()).toString());
        check("超长取件码被拒绝", rejected != null && rejected.contains("过长"), rejected);

        // 字段裁剪：来源 100、地点 160、解释 500。
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < 600; i++) s.append('x');
        Object clipped = parseOf(new org.json.JSONObject()
                .put("isPickup", true).put("code", "A1")
                .put("source", s.toString()).put("place", s.toString())
                .put("explanation", s.toString()).toString());
        check("来源裁到 100", field(clipped, "source").length() == 100, "" + field(clipped, "source").length());
        check("地点裁到 160", field(clipped, "place").length() == 160, "" + field(clipped, "place").length());
        check("解释裁到 500", field(clipped, "explanation").length() == 500,
                "" + field(clipped, "explanation").length());
    }

    private static void groupClamp() throws Exception {
        Object low = parseOf("{\"isPickup\":true,\"code\":\"1\",\"codeRegex\":\"(1)\","
                + "\"codeGroup\":-3,\"placeGroup\":99}");
        check("负捕获组钳到 0", intField(low, "codeGroup") == 0, "" + intField(low, "codeGroup"));
        check("超大捕获组钳到 20", intField(low, "placeGroup") == 20, "" + intField(low, "placeGroup"));

        Object nonInt = parseOf("{\"isPickup\":true,\"code\":\"1\",\"codeGroup\":\"x\"}");
        check("非整数捕获组回落默认 1", intField(nonInt, "codeGroup") == 1,
                "" + intField(nonInt, "codeGroup"));

        Object defaults = parseOf("{\"isPickup\":true,\"code\":\"A1\"}");
        check("缺省捕获组为 1", intField(defaults, "codeGroup") == 1, "" + intField(defaults, "codeGroup"));
    }

    private static void rejectCases() throws Exception {
        String noChoices = rejectRaw("{}");
        check("缺 choices 被拒绝", noChoices != null && noChoices.contains("choices"), noChoices);

        String emptyChoicesArr = rejectRaw("{\"choices\":[]}");
        check("choices 为空被拒绝", emptyChoicesArr != null, emptyChoicesArr);

        String notJson = rejectOf("这不是 JSON");
        check("非 JSON 正文被拒绝", notJson != null, notJson);

        String emptyChoices = rejectOf("");
        check("空正文被拒绝", emptyChoices != null, emptyChoices);

        // choices 存在但 message.content 不是 JSON 对象
        String badBody = rejectOf("[1,2,3]");
        check("数组正文被拒绝", badBody != null, badBody);
    }

    private static void notPickup() throws Exception {
        Object a = parseOf("{\"isPickup\":false,\"code\":\"\"}");
        check("非取件不硬造码", field(a, "code").isEmpty(), field(a, "code"));
        check("非取件标记为 false", !boolField(a, "pickup"), "");

        // 明确说了不是取件但模型仍给了码：解析层保留码，由 UI 用 pickup=false 拦下。
        Object b = parseOf("{\"isPickup\":false,\"code\":\"A1\"}");
        check("pickup=false 时 UI 依据仍为 false", !boolField(b, "pickup"), "");
    }
}
