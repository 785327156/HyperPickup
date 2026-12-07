package com.github.hyperpickup;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;

/**
 * 通知来源（收哪些 App 的通知）的唯一事实源（0.9.0）。
 *
 * <p><b>为什么单独一个类</b>：0.9.0 之前这 9 个 App 是写死在
 * {@link NotiHook#BUILTIN_PKGS} 里的常量——用户想让某个 App 的通知不被读取，
 * 只能把所有通知提取一起关掉。这里把「内置清单」保留为默认值，
 * 把「用户关掉了哪些」变成可调的本地状态，随 {@link ProcessSync} 的快照下发给
 * system_server（那里读不到 SharedPreferences）。
 *
 * <p><b>与 Hook 目标（HookTargets）的区别</b>：
 * <ul>
 *   <li>HookTargets 决定「往哪些进程注入模块」——改了要重启进程；</li>
 *   <li>NotiSources 决定「读到通知后要不要提取」——改了下一条通知就生效。</li>
 * </ul>
 * 两者不能合并，否则关一个通知来源会连带重启 system_server 才生效。
 */
public final class NotiSources {

    private static final String TAG = "PICKUPDEBUG";
    private static final String PREFS = "noti_sources";
    private static final String KEY_OFF = "off";
    private static final String KEY_REMOVED = "removed";
    /** 0.9.3：最终下发的 CSV（TodoProvider ↔ NotiHook 走它）。 */
    private static final String KEY_CSV = "csv";
    /** 0.9.3 定稿：手动追加来源的 CSV（同一套 Provider 通道下发）。 */
    private static final String KEY_EXTRA = "extra";

    private NotiSources() { }

    /** 内置来源清单（顺序即界面顺序）。 */
    public static List<String> builtin() {
        List<String> out = new ArrayList<>();
        for (String p : NotiHook.BUILTIN_PKGS) out.add(p);
        return out;
    }

    /** 用户关掉的内置来源。 */
    public static List<String> disabled(Context ctx) {
        List<String> out = new ArrayList<>();
        if (ctx == null) return out;
        try {
            String raw = sp(ctx).getString(KEY_OFF, "");
            if (raw == null || raw.trim().isEmpty()) return out;
            for (String p : raw.split("[,，\\s]+")) {
                String t = p.trim();
                if (!t.isEmpty() && !out.contains(t)) out.add(t);
            }
        } catch (Throwable t) {
            Log.w(TAG, "NotiSources.disabled failed: " + t);
        }
        return out;
    }

    public static boolean isEnabled(Context ctx, String pkg) {
        return !disabled(ctx).contains(pkg);
    }

    public static void setEnabled(Context ctx, String pkg, boolean on) {
        if (ctx == null || pkg == null) return;
        List<String> cur = disabled(ctx);
        boolean changed;
        if (on) changed = cur.remove(pkg);
        else if (!cur.contains(pkg)) { cur.add(pkg); changed = true; }
        else changed = false;
        if (!changed) return;
        String csv = join(cur);
        sp(ctx).edit().putString(KEY_OFF, csv).putString(KEY_CSV, csv).apply();
        // 0.9.3：直达 system_server（Provider 通道，不需要 root、不依赖文件）
        pushViaProvider(ctx, csv);
        // 文件写入保留作兜底（多数设备上该路径不可写，失败不影响 Provider 通道）
        writeQuick(csv);
        try { ProcessSync.push(ctx); } catch (Throwable ignored) { }
    }

    /** 0.9.1：把某个内置来源从列表里删掉（等同关闭，但界面不再显示，可恢复）。 */
    public static void remove(Context ctx, String pkg) {
        if (ctx == null || pkg == null) return;
        List<String> off = disabled(ctx);
        if (!off.contains(pkg)) off.add(pkg);
        List<String> gone = removed(ctx);
        if (!gone.contains(pkg)) gone.add(pkg);
        String offCsv = join(off);
        sp(ctx).edit()
                .putString(KEY_OFF, offCsv)
                .putString(KEY_CSV, offCsv)
                .putString(KEY_REMOVED, join(gone))
                .apply();
        pushViaProvider(ctx, offCsv);
        writeQuick(offCsv);
        try { ProcessSync.push(ctx); } catch (Throwable ignored) { }
    }

    /** 0.9.1：把删掉的内置来源恢复回列表（回到「开启」状态）。 */
    public static void restore(Context ctx, String pkg) {
        if (ctx == null || pkg == null) return;
        List<String> gone = removed(ctx);
        if (!gone.remove(pkg)) return;
        List<String> off = disabled(ctx);
        off.remove(pkg);
        String offCsv = join(off);
        sp(ctx).edit()
                .putString(KEY_OFF, offCsv)
                .putString(KEY_CSV, offCsv)
                .putString(KEY_REMOVED, join(gone))
                .apply();
        pushViaProvider(ctx, offCsv);
        writeQuick(offCsv);
        try { ProcessSync.push(ctx); } catch (Throwable ignored) { }
    }

    /** 0.9.1：被删掉的内置来源。 */
    public static List<String> removed(Context ctx) {
        List<String> out = new ArrayList<>();
        if (ctx == null) return out;
        try {
            String raw = sp(ctx).getString(KEY_REMOVED, "");
            if (raw == null || raw.trim().isEmpty()) return out;
            for (String p : raw.split("[,，\\s]+")) {
                String t = p.trim();
                if (!t.isEmpty() && !out.contains(t)) out.add(t);
            }
        } catch (Throwable t) {
            Log.w(TAG, "NotiSources.removed failed: " + t);
        }
        return out;
    }

    /**
     * 0.9.1：把 CSV 同时写到轻量文件（建设备可读权限，不需要 root）。
     *
     * <p>0.9.2：失败不再静默。目录归 root 755 时这里必然 EACCES，
     * 此前日志只有一行 writeQuick failed，界面上完全看不出来——用户会以为开关坏了。
     * 现在失败会置 {@link #lastWriteOk}，UI 据此提示去跑一次体检补目录权限。
     */
    static volatile boolean lastWriteOk = true;

    /**
     * 0.9.3：整份 CSV 落 SharedPreferences（供 TodoProvider 读写）。
     *
     * <p>与 {@link #disabled}/{@link #removed} 并存：那两个键面向 UI（集合语义），
     * 这里存的是**最终要下发给 Hook 进程的 CSV**，避免每次拉取都重新拼装。
     */
    static void setCsvLocal(Context ctx, String csv) {
        if (ctx == null) return;
        try {
            sp(ctx).edit().putString(KEY_CSV, csv == null ? "" : csv).apply();
        } catch (Throwable t) {
            Log.w(TAG, "NotiSources.setCsvLocal failed: " + t);
        }
    }

    static String getCsvLocal(Context ctx) {
        if (ctx == null) return "";
        try {
            SharedPreferences p = sp(ctx);
            // 0.9.3 定稿：老版本升级上来时 KEY_CSV 还不存在（0.9.0 只写 KEY_OFF），
            // 直接返回 "" 会把用户已经关掉的来源一次性冲成全开。
            // 以 KEY_OFF 为准重建一次并回填。
            String v = p.getString(KEY_CSV, null);
            if (v != null) return v;
            String csv = disabledCsv(ctx);
            p.edit().putString(KEY_CSV, csv).apply();
            return csv;
        } catch (Throwable t) {
            Log.w(TAG, "NotiSources.getCsvLocal failed: " + t);
        }
        return "";
    }

    /**
     * 0.9.3：把开关直接推到 TodoProvider（本进程写入，供 system_server 之后拉取）。
     */
    static void pushViaProvider(Context ctx, String csv) {
        if (ctx == null) return;
        try {
            ctx.getContentResolver().call(
                    android.net.Uri.parse("content://" + RuntimePaths.PKG + ".provider"),
                    "notiOffSet", csv, null);
            lastWriteOk = true;   // Provider 通道成功即视为「开关已生效」
            Log.d(TAG, "notiOff pushed via provider, csv=[" + csv + "]");
        } catch (Throwable t) {
            Log.w(TAG, "pushViaProvider failed: " + t);
            lastWriteOk = false;
        }
    }

    static void writeQuick(String csv) {
        lastWriteOk = false;
        try {
            java.io.File dir = new java.io.File(RuntimePaths.SYNC_DIR);
            if (!dir.exists()) dir.mkdirs();
            java.io.File f = new java.io.File(RuntimePaths.NOTI_OFF_FILE);
            java.io.FileOutputStream out = new java.io.FileOutputStream(f, false);
            try {
                out.write((csv == null ? "" : csv).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                out.flush();
                out.getFD().sync();
            } finally {
                out.close();
            }
            f.setReadable(true, false);
            lastWriteOk = true;
            Log.d(TAG, "quick noti_off written: [" + csv + "]");
        } catch (Throwable t) {
            Log.w(TAG, "NotiSources.writeQuick failed: " + t);
        }
    }

    private static String join(List<String> list) {
        StringBuilder sb = new StringBuilder();
        for (String p : list) {
            if (sb.length() > 0) sb.append(',');
            sb.append(p);
        }
        return sb.toString();
    }

    /** 全部恢复默认（一个都不关）。 */
    public static void resetAll(Context ctx) {
        if (ctx == null) return;
        sp(ctx).edit().clear().apply();
        // 0.9.3：清空 CSV 并直达 system_server
        pushViaProvider(ctx, "");
        // 0.9.1：清空两个轻量文件，system_server 侧立刻回到全开
        writeQuick("");
        try { ProcessSync.push(ctx); } catch (Throwable ignored) { }
    }

    // ==================== Hook 进程侧（从快照灌入） ====================

    private static volatile List<String> hookOff = new ArrayList<>();

    /** 0.9.3 定稿：Hook 进程侧当前「被关掉的内置来源」CSV（用于变化检测）。 */
    static String hookOffCsv() {
        return join(hookOff);
    }

    /**
     * 0.9.3 定稿：手动追加来源的本地副本（供 TodoProvider 读写）。
     *
     * <p>与 {@link #applyExtraFromSnapshot} 同一份语义：只存「不在内置清单里」的那部分，
     * 内置来源不在这里重复出现。
     */
    static void setExtraLocal(Context ctx, String csv) {
        if (ctx == null) return;
        try {
            sp(ctx).edit().putString(KEY_EXTRA, csv == null ? "" : csv.trim()).apply();
        } catch (Throwable t) {
            Log.w(TAG, "NotiSources.setExtraLocal failed: " + t);
        }
    }

    static String getExtraLocal(Context ctx) {
        if (ctx == null) return "";
        try {
            String v = sp(ctx).getString(KEY_EXTRA, null);
            if (v != null) return v;
        } catch (Throwable t) {
            Log.w(TAG, "NotiSources.getExtraLocal failed: " + t);
        }
        // 0.9.3 定稿：老版本升级上来时 KEY_EXTRA 还不存在，回退到 ProcessSync 里的原始键，
        // 否则 system_server 会以为「一个手动来源都没有」，用户之前加的会全部失效。
        // 注意 ProcessSync 的 prefs 名是 "dedup"，别在这里硬编码猜，直接调它的公开 getter。
        try {
            String legacy = ProcessSync.getExtraNotiPkgs(ctx);
            String csv = legacy == null ? "" : legacy.trim();
            if (!csv.isEmpty()) {
                sp(ctx).edit().putString(KEY_EXTRA, csv).apply();
            }
            return csv;
        } catch (Throwable t) {
            return "";
        }
    }

    /** 0.9.3 定稿：UI 侧把手动来源推给 system_server（不依赖 root / 快照文件）。 */
    static void pushExtraViaProvider(Context ctx, String csv) {
        if (ctx == null) return;
        try {
            ctx.getContentResolver().call(
                    android.net.Uri.parse("content://" + RuntimePaths.PKG + ".provider"),
                    "notiExtraSet", csv == null ? "" : csv, null);
            lastWriteOk = true;
        } catch (Throwable t) {
            Log.w(TAG, "pushExtraViaProvider failed: " + t);
            lastWriteOk = false;
        }
    }

    static void applyFromSnapshot(String csv) {
        List<String> cur = new ArrayList<>();
        if (csv != null && !csv.trim().isEmpty()) {
            for (String p : csv.split("[,，\\s]+")) {
                String t = p.trim();
                if (!t.isEmpty() && !cur.contains(t)) cur.add(t);
            }
        }
        hookOff = cur;
    }

    /** Hook 进程侧：追加来源（来自快照 notiPkgs 里不在内置清单的部分）。 */
    private static volatile List<String> hookExtra = new ArrayList<>();

    static void applyExtraFromSnapshot(String notiPkgs) {
        List<String> cur = new ArrayList<>();
        if (notiPkgs != null && !notiPkgs.trim().isEmpty()) {
            for (String p : notiPkgs.split("[,，\\s]+")) {
                String t = p.trim();
                if (t.isEmpty()) continue;
                boolean builtin = false;
                for (String b : NotiHook.BUILTIN_PKGS) if (b.equals(t)) { builtin = true; break; }
                if (!builtin && !cur.contains(t)) cur.add(t);
            }
        }
        hookExtra = cur;
    }

    static List<String> hookExtra() {
        return new ArrayList<>(hookExtra);
    }

    /** 0.9.3 定稿：Hook 进程侧当前手动来源 CSV（用于变化检测）。 */
    static String hookExtraCsv() {
        return join(hookExtra);
    }

    /** system_server 侧：这个包名是否被用户关掉了。 */
    public static boolean isEnabledInHook(String pkg) {
        return pkg != null && !hookOff.contains(pkg);
    }

    /** App 侧：给快照用的 CSV。 */
    public static String disabledCsv(Context ctx) {
        StringBuilder sb = new StringBuilder();
        for (String p : disabled(ctx)) {
            if (sb.length() > 0) sb.append(',');
            sb.append(p);
        }
        return sb.toString();
    }

    private static SharedPreferences sp(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
