package io.github.okaidev.pickupcode;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** AI 辅助分析漏抓短信。只产出待审核候选，不自动入库、不启用规则。 */
public final class AiRuleAssistant {
    private static final String TAG = "PICKUPDEBUG";
    private static final String PREFS = "ai_rule_assistant";
    private static final String K_ENABLED = "enabled";
    private static final String K_ENDPOINT = "endpoint";
    private static final String K_MODEL = "model";
    private static final String K_SECRET = "secret_enc";
    private static final String KEY_ALIAS = "HyperPickupAiRuleKeyV1";
    private static final int MAX_RESPONSE_BYTES = 32768;
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();

    private AiRuleAssistant() { }

    public interface Callback<T> { void onResult(T value, String error); }

    public static final class Analysis {
        public boolean pickup;
        public String code = "";
        public String source = "";
        public String place = "";
        public String codeRegex = "";
        public int codeGroup = 1;
        public String placeRegex = "";
        public int placeGroup = 1;
        public String explanation = "";
    }

    public static boolean isEnabled(Context c) {
        return prefs(c).getBoolean(K_ENABLED, false);
    }

    public static boolean isConfigured(Context c) {
        return !prefs(c).getString(K_ENDPOINT, "").trim().isEmpty()
                && !prefs(c).getString(K_MODEL, "").trim().isEmpty()
                && !prefs(c).getString(K_SECRET, "").trim().isEmpty();
    }

    public static String endpoint(Context c) { return prefs(c).getString(K_ENDPOINT, ""); }
    public static String model(Context c) { return prefs(c).getString(K_MODEL, ""); }

    /** 保存设置；API Key 用 Android Keystore AES-GCM 加密，不写日志/导出。 */
    public static void save(Context c, boolean enabled, String endpoint, String model, String apiKey) throws Exception {
        String url = endpoint == null ? "" : endpoint.trim();
        String mdl = model == null ? "" : model.trim();
        if (!url.isEmpty()) {
            URL parsed;
            try {
                parsed = new URL(url);
            } catch (java.net.MalformedURLException e) {
                throw new IllegalArgumentException(
                        "接口地址格式不对，需要完整的 HTTPS 地址，例如 https://api.example.com/v1/chat/completions");
            }
            if (!"https".equalsIgnoreCase(parsed.getProtocol())
                    || parsed.getUserInfo() != null) {
                throw new IllegalArgumentException("接口地址必须使用 HTTPS，且不能把密钥写进 URL");
            }
        }
        String storedSecret = prefs(c).getString(K_SECRET, "");
        boolean hasKey = apiKey != null && !apiKey.trim().isEmpty();
        if (enabled && (url.isEmpty() || mdl.isEmpty() || (!hasKey && storedSecret.isEmpty()))) {
            throw new IllegalArgumentException("启用前请填写 HTTPS 接口、模型和 API Key");
        }
        SharedPreferences.Editor e = prefs(c).edit()
                .putBoolean(K_ENABLED, enabled)
                .putString(K_ENDPOINT, url)
                .putString(K_MODEL, mdl);
        if (hasKey) {
            e.putString(K_SECRET, encrypt(apiKey.trim()));
        }
        e.apply();
    }

    public static void clear(Context c) {
        prefs(c).edit().clear().apply();
        try {
            KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
            ks.load(null);
            ks.deleteEntry(KEY_ALIAS);
        } catch (Throwable ignored) { }
    }

    public static void analyze(Context context, MissedSmsStore.Sample sample, Callback<Analysis> callback) {
        Context app = context.getApplicationContext();
        IO.execute(() -> {
            Analysis result = null;
            String error = null;
            try {
                result = request(app, sample);
            } catch (Throwable t) {
                error = safeError(t);
            }
            final Analysis r = result;
            final String e = error;
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> callback.onResult(r, e));
        });
    }

    private static Analysis request(Context c, MissedSmsStore.Sample sample) throws Exception {
        if (sample == null || sample.body == null || sample.body.trim().isEmpty())
            throw new IllegalArgumentException("样本正文为空");
        if (!isEnabled(c)) throw new IllegalStateException("AI 补漏识别尚未启用");
        if (!isConfigured(c)) throw new IllegalStateException("请先配置接口地址、模型和 API Key");
        String apiKey = decrypt(prefs(c).getString(K_SECRET, ""));
        String endpoint = endpoint(c).trim();
        String model = model(c).trim();
        JSONObject req = new JSONObject();
        req.put("model", model);
        req.put("temperature", 0);
        JSONArray messages = new JSONArray();
        messages.put(new JSONObject()
                .put("role", "system")
                .put("content", systemPrompt()));
        messages.put(new JSONObject()
                .put("role", "user")
                .put("content", "发送方：" + clip(MissedSmsStore.sanitize(sample.sender), 160)
                        + "\n短信正文：" + clip(MissedSmsStore.sanitize(sample.body), 4000)));
        req.put("messages", messages);

        HttpURLConnection conn = (HttpURLConnection) new URL(endpoint).openConnection();
        try {
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(20000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty("Authorization", "Bearer " + apiKey);
            byte[] payload = req.toString().getBytes(StandardCharsets.UTF_8);
            conn.setFixedLengthStreamingMode(payload.length);
            try (OutputStream out = conn.getOutputStream()) { out.write(payload); }
            int status = conn.getResponseCode();
            InputStream in = status >= 200 && status < 300 ? conn.getInputStream() : conn.getErrorStream();
            String body = readLimited(in, MAX_RESPONSE_BYTES);
            if (status < 200 || status >= 300) {
                // 服务错误正文可能回显请求内容，界面只展示 HTTP 状态码，不回显正文或凭据。
                throw new IllegalStateException("模型服务 HTTP " + status);
            }
            return parseResponse(body);
        } finally {
            conn.disconnect();
            apiKey = "";
        }
    }

    private static String systemPrompt() {
        return "你是取件短信解析器。仅分析用户给出的这一条短信；不可臆造短信中没有的取件码、地点或来源。"
                + "只输出一个 JSON 对象，不要 Markdown，字段："
                + "isPickup(boolean), code(string；多个码用分号连接), source(string), place(string), "
                + "codeRegex(string Java regex，必须有捕获组且尽量带上下文), codeGroup(integer), "
                + "placeRegex(string，未提取到地点时空字符串), placeGroup(integer), explanation(string)。"
                + "若不是明确的快递取件短信或找不到明确取件码，isPickup=false 且 code 为空。"
                + "正则必须匹配用户提供的原文，不要生成危险嵌套量词。";
    }

    private static Analysis parseResponse(String response) throws Exception {
        JSONObject root = new JSONObject(response);
        JSONArray choices = root.optJSONArray("choices");
        if (choices == null || choices.length() == 0) throw new IllegalArgumentException("模型返回缺少 choices");
        String text = choices.getJSONObject(0).getJSONObject("message").optString("content", "").trim();
        if (text.startsWith("```")) {
            int nl = text.indexOf('\n');
            int end = text.lastIndexOf("```");
            if (nl >= 0 && end > nl) text = text.substring(nl + 1, end).trim();
        }
        JSONObject j = new JSONObject(text);
        Analysis a = new Analysis();
        a.pickup = j.optBoolean("isPickup", false);
        Object rawCodes = j.opt("codes");
        a.code = j.optString("code", "").trim();
        if (a.code.isEmpty() && rawCodes instanceof JSONArray) {
            JSONArray codes = (JSONArray) rawCodes;
            StringBuilder joined = new StringBuilder();
            for (int i = 0; i < codes.length(); i++) {
                String code = codes.optString(i, "").trim();
                if (!code.isEmpty()) { if (joined.length() > 0) joined.append(';'); joined.append(code); }
            }
            a.code = joined.toString();
        }
        a.source = clip(j.optString("source", ""), 100);
        a.place = clip(j.optString("place", ""), 160);
        a.codeRegex = clip(j.optString("codeRegex", ""), 300);
        a.codeGroup = Math.max(0, Math.min(20, j.optInt("codeGroup", 1)));
        // 模型漏回正则时，仅按其候选 literal 生成安全的单个捕获组；
        // 编辑器里会把期望码留空，要求用户独立核对，避免 AI 自己验证自己的猜测。
        if (a.codeRegex.isEmpty() && !a.code.isEmpty()) {
            StringBuilder alternatives = new StringBuilder();
            for (String candidate : a.code.split("[;；,，\\s]+")) {
                String token = candidate.trim();
                if (token.isEmpty()) continue;
                if (alternatives.length() > 0) alternatives.append('|');
                alternatives.append(java.util.regex.Pattern.quote(token));
            }
            if (alternatives.length() > 0 && alternatives.length() < 260) {
                a.codeRegex = "(" + alternatives + ")";
                a.codeGroup = 1;
            }
        }
        a.placeRegex = clip(j.optString("placeRegex", ""), 300);
        a.placeGroup = Math.max(0, Math.min(20, j.optInt("placeGroup", 1)));
        a.explanation = clip(j.optString("explanation", ""), 500);
        if (a.code.length() > 240) throw new IllegalArgumentException("模型返回的取件码候选过长");
        return a;
    }

    private static String encrypt(String plain) throws Exception {
        javax.crypto.SecretKey key = getOrCreateKey();
        javax.crypto.Cipher cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(javax.crypto.Cipher.ENCRYPT_MODE, key);
        byte[] encrypted = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
        byte[] iv = cipher.getIV();
        byte[] combined = new byte[iv.length + encrypted.length];
        System.arraycopy(iv, 0, combined, 0, iv.length);
        System.arraycopy(encrypted, 0, combined, iv.length, encrypted.length);
        return Base64.encodeToString(combined, Base64.NO_WRAP);
    }

    private static String decrypt(String encoded) throws Exception {
        if (encoded == null || encoded.isEmpty()) throw new IllegalStateException("API Key 尚未配置");
        byte[] all = Base64.decode(encoded, Base64.NO_WRAP);
        if (all.length <= 12) throw new IllegalStateException("API Key 密文无效，请重新保存配置");
        byte[] iv = java.util.Arrays.copyOfRange(all, 0, 12);
        byte[] cipherText = java.util.Arrays.copyOfRange(all, 12, all.length);
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        javax.crypto.SecretKey key = (javax.crypto.SecretKey) ks.getKey(KEY_ALIAS, null);
        if (key == null) throw new IllegalStateException("本机加密密钥丢失，请重新填写 API Key");
        javax.crypto.Cipher cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(javax.crypto.Cipher.DECRYPT_MODE, key, new javax.crypto.spec.GCMParameterSpec(128, iv));
        return new String(cipher.doFinal(cipherText), StandardCharsets.UTF_8);
    }

    private static javax.crypto.SecretKey getOrCreateKey() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        java.security.Key existing = ks.getKey(KEY_ALIAS, null);
        if (existing instanceof javax.crypto.SecretKey) return (javax.crypto.SecretKey) existing;
        javax.crypto.KeyGenerator generator = javax.crypto.KeyGenerator.getInstance(
                KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build());
        return generator.generateKey();
    }

    private static String readLimited(InputStream in, int max) throws Exception {
        if (in == null) return "";
        try (InputStream stream = in; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[2048];
            int n, total = 0;
            while ((n = stream.read(buffer)) != -1) {
                total += n;
                if (total > max) throw new IllegalArgumentException("模型响应超过大小限制");
                out.write(buffer, 0, n);
            }
            return out.toString("UTF-8");
        }
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
    private static String clip(String s, int n) {
        if (s == null) return "";
        s = s.trim();
        return s.length() <= n ? s : s.substring(0, n);
    }
    private static String safeError(Throwable t) {
        // 不回显异常原文：某些 HTTP 栈会把完整 URL/请求头带进异常文本。
        // 只放行本类自己构造、固定格式的提示，避免第三方异常文本顺带泄漏接口地址。
        String type = t == null ? "未知错误" : t.getClass().getSimpleName();
        if (t instanceof IllegalStateException && t.getMessage() != null) {
            String msg = t.getMessage();
            if (msg.matches("模型服务 HTTP [0-9]{3}")
                    || msg.equals("API Key 尚未配置")
                    || msg.equals("API Key 密文无效，请重新保存配置")
                    || msg.equals("本机加密密钥丢失，请重新填写 API Key")
                    || msg.equals("AI 补漏识别尚未启用")
                    || msg.equals("请先配置接口地址、模型和 API Key")) {
                return clip(msg, 160);
            }
        }
        return "请求失败（" + type + "），请检查接口地址、模型配置与网络";
    }
}
