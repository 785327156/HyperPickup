package io.github.okaidev.pickupcode;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 0.6.0 AI 本机自学习。
 *
 * <p>数据来源只有一种：用户主动确认过的取件记录（例如点「✓ 取件」时那条记录里的
 * 取件码、驿站与对应短信）。学习数据只存本机 SharedPreferences，不上传、不写日志、
 * 不进导出，默认 90 天过期、上限 200 条。
 *
 * <p>生成规则的门槛刻意保守：
 * <ul>
 *   <li>同一驿站至少 3 条<b>互不重复</b>的确认样本；</li>
 *   <li>用样本反推的码型正则必须能命中全部支持样本，且不命中其它驿站的排除样本；</li>
 *   <li>产出的只是<b>停用状态的草稿</b>，仍需用户确认并走 UserRules 的强制自测才能保存。</li>
 * </ul>
 * 模型（若用户配置了 AI）只用于辅助建议，学习统计本身完全离线。
 */
public final class AiLearningStore {

    private static final String TAG = "PICKUPDEBUG";
    private static final String PREFS = "ai_learning";
    private static final String KEY_ENTRIES = "entries";
    private static final int MAX_ENTRIES = 200;
    private static final long EXPIRE_MS = 90L * 24 * 60 * 60 * 1000;
    /** 同一驿站达到该确认次数才考虑生成规则。 */
    public static final int MIN_CONFIRMATIONS = 3;

    private AiLearningStore() { }

    /** 一条用户确认样本。 */
    public static final class Entry {
        public long at;
        public String place = "";
        public String code = "";
        public String sender = "";
        /** 对应短信原文；可能为空（来自通知或无原文的旧记录）。 */
        public String sms = "";
    }

    /** 一条可审核的规则草稿。 */
    public static final class Candidate {
        public String place = "";
        public int support = 0;
        public UserRules.Rule rule;
        public String reason = "";
    }

    // ==================== 记录 ====================

    /**
     * 记录一条用户确认样本。
     *
     * <p>同一 (sender, sms, code) 只计一次，避免同一条短信被多次确认后虚高计数。
     */
    public static synchronized void record(Context ctx, String sender, String sms,
                                          String code, String place) {
        if (ctx == null) return;
        String c = code == null ? "" : code.trim();
        String p = place == null ? "" : place.trim();
        if (c.isEmpty() || p.isEmpty()) return;
        try {
            SharedPreferences sp = prefs(ctx);
            List<Entry> list = load(sp);
            String hash = hashOf(sender, sms, c);
            for (Entry e : list) {
                if (hash.equals(hashOf(e.sender, e.sms, e.code))) {
                    e.at = System.currentTimeMillis();   // 只更新时间，不重复计数
                    save(sp, list);
                    return;
                }
            }
            Entry e = new Entry();
            e.at = System.currentTimeMillis();
            e.place = p;
            e.code = c;
            e.sender = sender == null ? "" : sender.trim();
            e.sms = sms == null ? "" : sms;
            list.add(0, e);
            while (list.size() > MAX_ENTRIES) list.remove(list.size() - 1);
            save(sp, list);
        } catch (Throwable t) {
            Log.w(TAG, "AiLearningStore.record failed: " + t);
        }
    }

    public static synchronized List<Entry> all(Context ctx) {
        if (ctx == null) return new ArrayList<>();
        return load(prefs(ctx));
    }

    public static synchronized int count(Context ctx) {
        return all(ctx).size();
    }

    /** 按驿站统计确认次数（用于界面展示）。 */
    public static Map<String, Integer> countByPlace(Context ctx) {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (Entry e : all(ctx)) {
            Integer n = out.get(e.place);
            out.put(e.place, n == null ? 1 : n + 1);
        }
        return out;
    }

    public static synchronized void remove(Context ctx, String place, String code) {
        if (ctx == null) return;
        try {
            SharedPreferences sp = prefs(ctx);
            List<Entry> list = load(sp);
            List<Entry> keep = new ArrayList<>();
            for (Entry e : list) {
                if (e.place.equals(place) && e.code.equals(code)) continue;
                keep.add(e);
            }
            save(sp, keep);
        } catch (Throwable ignored) { }
    }

    public static synchronized void clear(Context ctx) {
        if (ctx == null) return;
        prefs(ctx).edit().clear().apply();
    }

    // ==================== 生成候选规则 ====================

    /**
     * 按驿站汇总确认样本，生成候选规则草稿。
     *
     * <p>草稿的 {@code rule} 处于停用状态，testCases 为已确认样本；
     * 调用方必须再走 {@link UserRules#verify} 才能保存。
     */
    public static List<Candidate> candidates(Context ctx) {
        List<Candidate> out = new ArrayList<>();
        List<Entry> entries = all(ctx);
        if (entries.isEmpty()) return out;

        Map<String, List<Entry>> byPlace = new LinkedHashMap<>();
        for (Entry e : entries) {
            List<Entry> bucket = byPlace.get(e.place);
            if (bucket == null) { bucket = new ArrayList<>(); byPlace.put(e.place, bucket); }
            bucket.add(e);
        }

        for (Map.Entry<String, List<Entry>> group : byPlace.entrySet()) {
            String place = group.getKey();
            List<Entry> support = group.getValue();
            // 只统计带原文的样本：没有原文无法生成可自测的正则
            List<Entry> usable = new ArrayList<>();
            Set<String> distinctCodes = new LinkedHashSet<>();
            for (Entry e : support) {
                if (e.sms == null || e.sms.trim().isEmpty()) continue;
                usable.add(e);
                distinctCodes.add(e.code);
            }
            if (usable.size() < MIN_CONFIRMATIONS || distinctCodes.size() < MIN_CONFIRMATIONS) continue;

            String regex = deriveRegex(usable);
            if (regex == null) continue;

            UserRules.Rule r = new UserRules.Rule();
            r.name = "学习 · " + place;
            r.enabled = false;
            r.senderMode = UserRules.MODE_ANY;
            r.senderValue = "";
            r.codeRegex = regex;
            r.codeGroup = 1;
            r.place = place;
            r.testCases = new ArrayList<>();
            for (Entry e : usable) {
                r.testCases.add(new UserRules.TestCase(e.sms, e.code));
            }
            // 强制用现有校验链验证：正则安全、捕获组、样本全通过
            String quick = UserRules.quickValidate(r);
            if (quick != null) continue;
            UserRules.VerifyResult vr = UserRules.verify(r);
            if (!vr.ok) continue;
            // 排除检验：不应命中其它驿站的样本
            if (hitsOtherPlaces(r, usable, entries)) continue;

            Candidate c = new Candidate();
            c.place = place;
            c.support = usable.size();
            c.rule = r;
            c.reason = "基于 " + usable.size() + " 条确认样本，码型 " + regex;
            out.add(c);
        }
        return out;
    }

    /** 用样本反推码型：保留分隔符结构，数字段→\d{1,6}，字母段→[A-Za-z]{1,2}。 */
    private static String deriveRegex(List<Entry> samples) {
        String shape = null;
        for (Entry e : samples) {
            String s = shapeOf(e.code);
            if (s == null) return null;      // 含非码型字符，放弃自动推导
            if (shape == null) shape = s;
            else if (!shape.equals(s)) return null;   // 同驿站码型不统一，交给用户手写
        }
        if (shape == null) return null;
        return "(" + shape + ")";
    }

    /** 把一个取件码变成码型模板；返回 null 表示不是可推导的码型。 */
    static String shapeOf(String code) {
        if (code == null || code.trim().isEmpty() || code.length() > 40) return null;
        StringBuilder sb = new StringBuilder();
        int i = 0;
        String s = code.trim();
        while (i < s.length()) {
            char ch = s.charAt(i);
            if (ch >= '0' && ch <= '9') {
                int j = i;
                while (j < s.length() && s.charAt(j) >= '0' && s.charAt(j) <= '9') j++;
                sb.append("\\d{").append(j - i).append('}');
                i = j;
            } else if ((ch >= 'A' && ch <= 'Z') || (ch >= 'a' && ch <= 'z')) {
                int j = i;
                while (j < s.length() && Character.isLetter(s.charAt(j))
                        && s.charAt(j) < 128) j++;
                sb.append("[A-Za-z]{").append(j - i).append('}');
                i = j;
            } else if (ch == '-' || ch == '_') {
                sb.append('-');
                i++;
            } else {
                return null;
            }
        }
        return sb.length() == 0 ? null : sb.toString();
    }

    /** 用其它驿站的样本做排除检验：命中即视为过度泛化，放弃该候选。 */
    private static boolean hitsOtherPlaces(UserRules.Rule r, List<Entry> support, List<Entry> all) {
        Set<String> supportSms = new LinkedHashSet<>();
        for (Entry e : support) supportSms.add(e.sms);
        try {
            if (UserRules.compileRule(r) != null) return true;
            for (Entry e : all) {
                if (e.sms == null || e.sms.trim().isEmpty()) continue;
                if (supportSms.contains(e.sms)) continue;
                List<String> got = UserRules.matchCodes(r, e.sms);
                if (!got.isEmpty()) return true;
            }
        } catch (Throwable t) {
            return true;
        }
        return false;
    }

    // ==================== 存储 ====================

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static List<Entry> load(SharedPreferences sp) {
        List<Entry> list = new ArrayList<>();
        String raw = sp.getString(KEY_ENTRIES, null);
        if (raw == null || raw.trim().isEmpty()) return list;
        try {
            JSONArray arr = new JSONArray(raw);
            long now = System.currentTimeMillis();
            boolean dropped = false;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                long at = o.optLong("at");
                if (at > 0 && now - at > EXPIRE_MS) { dropped = true; continue; }
                Entry e = new Entry();
                e.at = at;
                e.place = o.optString("place", "");
                e.code = o.optString("code", "");
                e.sender = o.optString("sender", "");
                e.sms = o.optString("sms", "");
                if (!e.code.isEmpty() && !e.place.isEmpty()) list.add(e);
            }
            if (dropped) save(sp, list);
        } catch (Throwable ignored) { }
        return list;
    }

    private static void save(SharedPreferences sp, List<Entry> list) {
        try {
            JSONArray arr = new JSONArray();
            for (Entry e : list) {
                JSONObject o = new JSONObject();
                o.put("at", e.at);
                o.put("place", e.place);
                o.put("code", e.code);
                o.put("sender", e.sender);
                o.put("sms", e.sms);
                arr.put(o);
            }
            sp.edit().putString(KEY_ENTRIES, arr.toString()).apply();
        } catch (Throwable ignored) { }
    }

    private static String hashOf(String sender, String sms, String code) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(((sender == null ? "" : sender) + "\u0000"
                    + (sms == null ? "" : sms) + "\u0000" + code)
                    .getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (Throwable t) {
            return (sender + "|" + sms + "|" + code);
        }
    }
}
