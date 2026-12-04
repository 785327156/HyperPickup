package io.github.okaidev.pickupcode;

import android.content.Context;
import android.util.Log;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 0.3.0 货架排序：把取件码解析成「驿站 → 货架排 → 层 → 编号」的顺序键。
 *
 * <p>不同驿站取件码格式不一样，分三层处理：
 * <ol>
 *   <li>通用模板：按非字母数字切段（{@code 3-2-3024}、{@code A区12}、{@code 3024}、
 *       {@code D3-1024} 都能解析）；数字段比数值、非数字段比字典序；</li>
 *   <li>按驿站记忆：每个驿站最近一次成功解析的段数形态记下来（诊断/后续模板参考），
 *       同一驿站格式稳定，不逐条抖动；</li>
 *   <li>按驿站自定义货架顺序：用户可给某驿站手工指定货架号访问顺序
 *       （如 {@code 1,3,5,2}），有自定义顺序的驿站按它排。</li>
 * </ol>
 *
 * <p>解析失败的码返回 null，调用方沉底按时间排，并照常进「漏抓」记录供上报补模板。
 */
public final class ShelfOrder {

    private static final String TAG = "PICKUPDEBUG";
    private static final String PREFS = "pickup_shelf";
    /** 自定义货架顺序：placeKey → JSON 数组（货架号按访问顺序） */
    private static final String KEY_CUSTOM = "custom_order";
    /** 驿站记忆：placeKey → 最近一次解析成功的段数形态（如 "3"） */
    private static final String KEY_LEARNED = "learned_shape";

    private ShelfOrder() { }

    // ==================== 顺序键 ====================

    /** 解析出的顺序键：段序列，逐段比较。 */
    public static final class Key {
        final String[] segs;

        Key(String[] segs) { this.segs = segs; }

        int cmp(Key o) {
            int n = Math.min(segs.length, o.segs.length);
            for (int i = 0; i < n; i++) {
                int c = cmpSeg(segs[i], o.segs[i]);
                if (c != 0) return c;
            }
            // 前缀相同时段少的在前（3-2 在 3-2-1 前面）
            return Integer.compare(segs.length, o.segs.length);
        }

        static int cmpSeg(String a, String b) {
            boolean na = isNum(a), nb = isNum(b);
            if (na && nb) {
                // 纯数字：位数不同先比位数（避免超长数值溢出），同位数字典序即数值序
                if (a.length() != b.length()) return Integer.compare(a.length(), b.length());
                return a.compareTo(b);
            }
            if (na != nb) return na ? -1 : 1;   // 数字段排在非数字段前面
            return a.compareToIgnoreCase(b);
        }

        static boolean isNum(String s) {
            if (s == null || s.isEmpty() || s.length() > 9) return false;
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                if (c < '0' || c > '9') return false;
            }
            return true;
        }

        String first() { return segs.length > 0 ? segs[0] : ""; }
    }

    // ==================== 解析 ====================

    /**
     * 通用解析：按「非字母数字」切段。
     * {@code 3-2-3024} → [3,2,3024]；{@code A区12} → [A区,12]（中文并入前段）；
     * {@code D3-1024} → [D3,1024]；{@code 3024} → [3024]。
     */
    public static Key parse(String code) {
        if (code == null) return null;
        List<String> segs = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean hasDigit = false;
        for (int i = 0; i < code.length(); i++) {
            char c = code.charAt(i);
            boolean alnum = (c >= '0' && c <= '9') || (c >= 'A' && c <= 'Z')
                    || (c >= 'a' && c <= 'z') || c > 127;   // 中文等并入段内
            if (alnum) {
                if (c >= '0' && c <= '9') hasDigit = true;
                cur.append(c);
            } else if (cur.length() > 0) {
                segs.add(cur.toString());
                cur.setLength(0);
            }
        }
        if (cur.length() > 0) segs.add(cur.toString());
        // 没有任何数字的自由文本不算货架键
        if (segs.isEmpty() || !hasDigit) return null;
        return new Key(segs.toArray(new String[0]));
    }

    // ==================== 驿站记忆 / 自定义顺序 ====================

    /**
     * 驿站分组键：完整地点文字统一空白；识别不出（空 / — / 未知）返回 null，
     * 调用方决定沉底方式。
     */
    public static String stationKey(String place) {
        if (place == null) return null;
        StringBuilder sb = new StringBuilder();
        boolean pendingSpace = false;
        for (int i = 0; i < place.length(); i++) {
            char c = place.charAt(i);
            if (Character.isWhitespace(c) || c == 0x3000) {
                pendingSpace = true;
            } else {
                if (pendingSpace && sb.length() > 0) sb.append(' ');
                pendingSpace = false;
                sb.append(c);
            }
        }
        String s = sb.toString();
        if (s.isEmpty() || "—".equals(s) || "-".equals(s)
                || "未知".equals(s) || "unknown".equalsIgnoreCase(s)) return null;
        return s;
    }

    /** 读取某驿站的自定义货架访问顺序；没有返回 null。 */
    public static List<String> customOrder(Context c, String placeKey) {
        try {
            String json = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getString(KEY_CUSTOM, null);
            if (json == null) return null;
            JSONObject o = new JSONObject(json);
            if (!o.has(placeKey)) return null;
            org.json.JSONArray arr = o.getJSONArray(placeKey);
            List<String> out = new ArrayList<>();
            for (int i = 0; i < arr.length(); i++) out.add(String.valueOf(arr.get(i)).trim());
            return out.isEmpty() ? null : out;
        } catch (Throwable t) {
            return null;
        }
    }

    /** 保存某驿站的自定义货架顺序（空/null 清除，恢复默认）。 */
    public static void setCustomOrder(Context c, String placeKey, List<String> order) {
        try {
            android.content.SharedPreferences sp =
                    c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            JSONObject o = new JSONObject(sp.getString(KEY_CUSTOM, "{}"));
            if (order == null || order.isEmpty()) {
                o.remove(placeKey);
            } else {
                org.json.JSONArray arr = new org.json.JSONArray();
                for (String s : order) if (s != null && !s.trim().isEmpty()) arr.put(s.trim());
                if (arr.length() == 0) o.remove(placeKey); else o.put(placeKey, arr);
            }
            sp.edit().putString(KEY_CUSTOM, o.toString()).apply();
        } catch (Throwable t) {
            Log.w(TAG, "setCustomOrder failed: " + t);
        }
    }

    /** 记录驿站最近一次解析成功的段数形态（驿站记忆，供诊断与后续模板参考）。 */
    public static void learnShape(Context c, String placeKey, Key key) {
        if (placeKey == null || key == null) return;
        try {
            android.content.SharedPreferences sp =
                    c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            JSONObject o = new JSONObject(sp.getString(KEY_LEARNED, "{}"));
            String shape = String.valueOf(key.segs.length);
            if (shape.equals(o.optString(placeKey))) return;
            o.put(placeKey, shape);
            sp.edit().putString(KEY_LEARNED, o.toString()).apply();
        } catch (Throwable ignored) { }
    }

    /** 读某驿站的记忆形态（诊断展示用），没有返回 ""。 */
    public static String learnedShape(Context c, String placeKey) {
        try {
            return new JSONObject(c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getString(KEY_LEARNED, "{}")).optString(placeKey, "");
        } catch (Throwable t) {
            return "";
        }
    }

    // ==================== 帮手（缓存自定义顺序，避免逐条读 prefs） ====================

    /** 一次列表渲染共用一个 Helper：启动时载入自定义顺序，比较时直接查内存。 */
    public static final class Helper {
        private final Map<String, Map<String, Integer>> custom = new LinkedHashMap<>();
        private final Context ctx;

        public Helper(Context c) {
            ctx = c.getApplicationContext();
            try {
                String json = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                        .getString(KEY_CUSTOM, null);
                if (json != null) {
                    JSONObject o = new JSONObject(json);
                    Iterator<String> it = o.keys();
                    while (it.hasNext()) {
                        String place = it.next();
                        org.json.JSONArray arr = o.getJSONArray(place);
                        Map<String, Integer> m = new LinkedHashMap<>();
                        for (int i = 0; i < arr.length(); i++) {
                            String s = String.valueOf(arr.get(i)).trim();
                            if (!m.containsKey(s)) m.put(s, i);
                        }
                        if (!m.isEmpty()) custom.put(place, m);
                    }
                }
            } catch (Throwable t) {
                Log.w(TAG, "ShelfOrder load custom failed: " + t);
            }
        }

        /** 解析 + 套用驿站自定义货架顺序；失败返回 null（调用方沉底）。 */
        public Key key(String placeKey, PickupRecord r) {
            Key k = parse(r == null ? null : r.code);
            if (k != null) learnShape(ctx, placeKey, k);
            if (k == null) return null;
            Map<String, Integer> order = custom.get(placeKey);
            if (order == null) return k;
            // 自定义顺序：货架（第一段）命中 → 以访问位次为主键，其余段次之
            Integer idx = order.get(k.first());
            int primary = idx != null ? idx : order.size() + naturalLead(k.first());
            return new Key(new String[]{pad(primary), join(k.segs)});
        }

        /** 组内比较器：货架序升序，解析失败沉底按时间倒排。 */
        public Comparator<PickupRecord> comparator(String placeKey) {
            return (a, b) -> {
                Key ka = key(placeKey, a), kb = key(placeKey, b);
                if (ka == null && kb == null) {
                    return Long.compare(b.receivedAt, a.receivedAt);
                }
                if (ka == null) return 1;
                if (kb == null) return -1;
                int c = ka.cmp(kb);
                return c != 0 ? c : Long.compare(b.receivedAt, a.receivedAt);
            };
        }

        /**
         * 全局比较器：先按驿站名分组聚拢，同驿站内按货架序；
         * 识别不出地点的记录沉底，组内仍按货架序。
         */
        public Comparator<PickupRecord> fullComparator() {
            return (a, b) -> {
                String pa = stationKey(a == null ? null : a.place);
                String pb = stationKey(b == null ? null : b.place);
                if (pa == null && pb == null) {
                    return comparator("").compare(a, b);
                }
                if (pa == null) return 1;
                if (pb == null) return -1;
                int c = pa.compareTo(pb);
                if (c != 0) return c;
                return comparator(pa).compare(a, b);
            };
        }

        private static int naturalLead(String first) {
            // 未列入自定义顺序的货架统一排在自定义货架之后，组内按完整码字典序稳定
            return 0;
        }

        private static String pad(int n) {
            return String.format(java.util.Locale.ROOT, "%010d", n);
        }

        private static String join(String[] segs) {
            StringBuilder sb = new StringBuilder();
            for (String s : segs) { if (sb.length() > 0) sb.append('-'); sb.append(s); }
            return sb.toString();
        }
    }
}
