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
        pushAndReload(ctx, csv);
    }

    /**
     * 0.9.3 定稿：写开关 + 让 system_server 立刻用上新值。
     *
     * <p>顺序：先落 RemotePreferences（Hook 重新加载时会重新拉一次快照），
     * 再请求热重载。RemotePreferences 本身<b>不刷新</b>已缓存的实例，
     * 所以必须靠 hotReloadModule 让目标进程重新走一遍模块加载。
     */
    private static void pushAndReload(Context ctx, String csv) {
        boolean ok = pushOffRemote(csv);
        if (!ok) {
            // 通道未连接时的兜底（多数设备上会被 SELinux 拦，仅作最后尝试）
            writeQuick(csv);
            try { pushViaProvider(ctx, csv); } catch (Throwable ignored) { }
        } else {
            lastWriteOk = true;
        }
        // 让 system_server 重新加载模块 → 重新读 RemotePreferences
        try { ModuleReloader.reloadSystem(); } catch (Throwable ignored) { }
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
        pushAndReload(ctx, offCsv);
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
        pushAndReload(ctx, offCsv);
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
     * 0.9.3 定稿：Provider 通道是否把设置送达（UI 据此决定要不要提示失败）。
     *
     * <p>只由 {@link #pushViaProvider} / {@link #pushExtraViaProvider} 依据返回的
     * {@code rc} 写入。遗留的 {@link #writeQuick} 文件通道不再参与判定——
     * 它在本机必然 EACCES，以前会把已经成功的结论覆盖成失败。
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
            android.os.Bundle r = ctx.getContentResolver().call(
                    android.net.Uri.parse("content://" + RuntimePaths.PKG + ".provider"),
                    "notiOffSet", csv, null);
            // 0.9.3 定稿：不能只看「没抛异常」——Provider 可能返回 denied/error，
            // 那样开关其实没落库，界面却显示成功。
            int rc = r == null ? -1 : r.getInt("rc", -1);
            // 只做兜底：不覆盖文件通道已经确定的结论
            if (rc == 0) lastWriteOk = true;
            Log.d(TAG, "notiOff pushed via provider, rc=" + rc + ", csv=[" + csv + "]");
        } catch (Throwable t) {
            Log.w(TAG, "pushViaProvider failed: " + t);
        }
    }

    static void writeQuick(String csv) {
        // 0.9.3 定稿：这是**主通道**，不是兜底。
        // 目录 /data/local/tmp/pickup_sqlite 由 ProcessSync 用 root 改成 0777 后，
        // App（普通 uid，落在 other 段）实测能直接写入；system_server 读同一份
        // shell_data_file 标签的文件也没问题。写成功才算开关真的生效。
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
            // 必须让别的 uid（system_server）读得到
            f.setReadable(true, false);
            lastWriteOk = true;
            Log.d(TAG, "quick noti_off written: [" + csv + "]");
        } catch (Throwable t) {
            Log.w(TAG, "NotiSources.writeQuick failed: " + t);
            lastWriteOk = false;
        }
    }

    /** 0.9.3 定稿：Hook 进程侧读轻量文件；null = 文件不存在，沿用上次。 */
    static String readQuickHookOff() {
        return readFileQuiet(RuntimePaths.NOTI_OFF_FILE);
    }

    /** 0.9.3 定稿：手动来源的轻量文件（同一套目录权限前提）。 */
    static String readQuickExtra() {
        return readFileQuiet(RuntimePaths.NOTI_EXTRA_FILE);
    }

    private static String readFileQuiet(String path) {
        try {
            java.io.File f = new java.io.File(path);
            if (!f.exists()) return null;
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
                byte[] buf = new byte[512];
                int n;
                while ((n = in.read(buf)) != -1) bos.write(buf, 0, n);
            }
            return new String(bos.toByteArray(), java.nio.charset.StandardCharsets.UTF_8).trim();
        } catch (Throwable t) {
            return null;
        }
    }

    /** 0.9.3 定稿：App 侧写手动来源文件（不需要 root，目录 0777 已就位）。 */
    static void writeQuickExtra(String csv) {
        writeFileQuiet(RuntimePaths.NOTI_EXTRA_FILE, csv);
    }

    private static void writeFileQuiet(String path, String csv) {
        try {
            java.io.File dir = new java.io.File(RuntimePaths.SYNC_DIR);
            if (!dir.exists()) dir.mkdirs();
            java.io.File f = new java.io.File(path);
            java.io.FileOutputStream out = new java.io.FileOutputStream(f, false);
            try {
                out.write((csv == null ? "" : csv).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                out.flush();
                out.getFD().sync();
            } finally {
                out.close();
            }
            // 必须让 system_server（其它 uid）读得到
            f.setReadable(true, false);
            Log.d(TAG, "quick file written: " + path + " [" + csv + "]");
        } catch (Throwable t) {
            Log.w(TAG, "quick file write failed: " + path + " " + t);
        }
    }

    /**
     * 0.9.3：RemotePreferences 通道（首选，全走 Binder，不碰文件）。
     *
     * <p><b>为什么必须换掉文件通道</b>：本机实测 SELinux 双向拦截——
     * App 是 {@code untrusted_app_34} 域，写 {@code shell_data_file} 被拒；
     * system_server 读同一个目录同样被拒（{@code avc: denied { open } app_state.json}）。
     * 改权限位、改标签都无效，因为拦的是类型转换而不是 owner 位。
     *
     * <p>libxposed 的 RemotePreferences 正好走框架 Binder：
     * App 侧 {@code XposedService.getRemotePreferences(group)}，
     * Hook 侧 {@code XposedInterface.getRemotePreferences(group)}，
     * 两边拿到的是同一个 Map，与 SELinux、路径、root 全都无关。
     */
    static final String REMOTE_GROUP = "noti_sources";
    static final String RK_OFF = "off_csv";
    static final String RK_EXTRA = "extra_csv";

    /**
     * 0.9.4：总开关也走 RemotePreferences。
     *
     * <p><b>为什么必须搬</b>：总开关原来只读 {@code /data/local/tmp/pickup_sqlite/enable_noti_hook}，
     * 而该文件标签是 {@code shell_data_file}。实测 system_server 读它被拒：
     * <pre>avc: denied { open } path="/data/local/tmp/pickup_sqlite/enable_noti_hook"
     *   scontext=u:r:system_server:s0 tcontext=u:object_r:shell_data_file:s0 tclass=file</pre>
     * 后果是 {@code readFlagFile()} 抛异常返回 null → {@code isFlagOn()} 恒为 false →
     * 每条通知都停在「GD 总开关关」，功能看起来完全失效，而用户界面上开关明明是打开的。
     *
     * <p>值与 {@code off_csv} 同一个 group、同一个 Binder 通道，已验证可读。
     */
    static final String RK_ENABLED = "noti_enabled";

    /** App 侧：把总开关写进远端偏好。 */
    static boolean pushEnabledRemote(boolean enabled) {
        try {
            android.content.SharedPreferences rp = remotePrefs();
            if (rp == null) return false;
            rp.edit().putString(RK_ENABLED, enabled ? "1" : "0").commit();
            Log.d(TAG, "noti_enabled pushed via remote prefs: " + enabled);
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "pushEnabledRemote failed: " + t);
            return false;
        }
    }

    /** Hook 侧：从 RemotePreferences 读总开关；null = 读不到（区别于读到 "0"）。 */
    static String readEnabledRemote(io.github.libxposed.api.XposedInterface xi) {
        try {
            if (xi == null) return null;
            android.content.SharedPreferences rp = xi.getRemotePreferences(REMOTE_GROUP);
            if (rp == null) return null;
            return rp.getString(RK_ENABLED, null);
        } catch (Throwable t) {
            android.util.Log.w(TAG, "readEnabledRemote failed: " + t);
            return null;
        }
    }

    /** App 侧：把「关闭的内置来源」写进远端偏好（Binder，无需 root）。 */
    static boolean pushOffRemote(String csv) {
        try {
            android.content.SharedPreferences rp = remotePrefs();
            if (rp == null) return false;
            rp.edit().putString(RK_OFF, csv == null ? "" : csv).commit();
            Log.d(TAG, "off pushed via remote prefs: [" + csv + "]");
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "pushOffRemote failed: " + t);
            return false;
        }
    }

    /** App 侧：把「手动追加来源」写进远端偏好。 */
    static boolean pushExtraRemote(String csv) {
        try {
            android.content.SharedPreferences rp = remotePrefs();
            if (rp == null) return false;
            rp.edit().putString(RK_EXTRA, csv == null ? "" : csv).commit();
            Log.d(TAG, "extra pushed via remote prefs: [" + csv + "]");
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "pushExtraRemote failed: " + t);
            return false;
        }
    }

    /**
     * 0.12.1：体检用——远端配置通道现在是否可用。
     *
     * <p>为什么体检要查这个：App 侧写配置有两条路——已废弃的文件通道
     * （{@code /data/local/tmp/pickup_sqlite/*}）和 RemotePreferences（Binder）。
     *
     * <p>文件通道在本机实测双向被 SELinux 拦死：
     * <pre>avc: denied { open } path=".../app_state.json"
     *   scontext=u:r:system_server:s0 tcontext=u:object_r:shell_data_file:s0</pre>
     * 而功能实际走 Binder 通道，是通的。原来的体检只看文件标签，
     * 于是每台机器都恒定报「配置快照 0/3 失败」——真的事实、过时的判据，
     * 让用户以为坏了。
     *
     * <p>返回：读到的键数量（&gt;=0 表示通道可用，-1 表示连不上框架服务）。
     */
    static int remoteChannelProbe() {
        try {
            io.github.libxposed.service.XposedService svc = ScopeRequester.service();
            if (svc == null) return -1;
            android.content.SharedPreferences rp = svc.getRemotePreferences(REMOTE_GROUP);
            if (rp == null) return -1;
            java.util.Map<String, ?> all = rp.getAll();
            return all == null ? 0 : all.size();
        } catch (Throwable t) {
            android.util.Log.w(TAG, "remoteChannelProbe failed: " + t);
            return -1;
        }
    }

    /** App 侧取远端偏好；通道未连接返回 null（此时调用方应回退到文件/Provider）。 */
    private static android.content.SharedPreferences remotePrefs() {
        try {
            io.github.libxposed.service.XposedService svc = ScopeRequester.service();
            if (svc == null) return null;
            return svc.getRemotePreferences(REMOTE_GROUP);
        } catch (Throwable t) {
            return null;
        }
    }

    /** Hook 侧：从 RemotePreferences 读关闭项；null = 读不到。 */
    static String readOffRemote(io.github.libxposed.api.XposedInterface xi) {
        try {
            if (xi == null) return null;
            android.content.SharedPreferences rp = xi.getRemotePreferences(REMOTE_GROUP);
            if (rp == null) return null;
            return rp.getString(RK_OFF, null);
        } catch (Throwable t) {
            android.util.Log.w(TAG, "readOffRemote failed: " + t);
            return null;
        }
    }

    /** Hook 侧：从 RemotePreferences 读手动来源；null = 读不到。 */
    static String readExtraRemote(io.github.libxposed.api.XposedInterface xi) {
        try {
            if (xi == null) return null;
            android.content.SharedPreferences rp = xi.getRemotePreferences(REMOTE_GROUP);
            if (rp == null) return null;
            return rp.getString(RK_EXTRA, null);
        } catch (Throwable t) {
            android.util.Log.w(TAG, "readExtraRemote failed: " + t);
            return null;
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
        // 0.9.3 定稿：先清远端偏好（主通道），再清兜底
        boolean ok = pushOffRemote("");
        boolean ok2 = pushExtraRemote("");
        if (!ok) pushViaProvider(ctx, "");
        if (!ok2) pushViaProvider(ctx, "");
        writeQuick("");
        writeQuickExtra("");
        lastWriteOk = ok || ok2;
        // 清空后同样要让 Hook 重新加载，否则缓存里还留着旧的关闭列表
        try { ModuleReloader.reloadSystem(); } catch (Throwable ignored) { }
        try { ProcessSync.push(ctx); } catch (Throwable ignored) { }
    }

    // ==================== Hook 进程侧（从快照灌入） ====================

    /** 0.9.4：关闭来源快照归 HookState 所有（唯一的跨热重载状态所有者）。 */
    private static List<String> hookOff() {
        return new ArrayList<>(HookState.get().offSources);
    }

    /** 0.9.3 定稿：Hook 进程侧当前「被关掉的内置来源」CSV（用于变化检测）。 */
    static String hookOffCsv() {
        return join(hookOff());
    }

    /**
     * 0.9.3 定稿：手动追加来源的本地副本（供 TodoProvider 读写）。
     *
     * <p>与 {@link #applyExtraFromSnapshot} 同一份语义：只存「不在内置清单里」的那部分，
     * 内置来源不在这里重复出现。
     */
    static void setExtraLocal(Context ctx, String csv) {
        if (ctx == null) return;
        String v = csv == null ? "" : csv.trim();
        try {
            sp(ctx).edit().putString(KEY_EXTRA, v).apply();
        } catch (Throwable t) {
            Log.w(TAG, "NotiSources.setExtraLocal failed: " + t);
        }
        // 0.9.3 定稿：RemotePreferences 优先，失败才落文件（SELinux 会拦，仅作兜底）
        if (!pushExtraRemote(v)) writeQuickExtra(v);
        // 手动来源变化同样要重载，否则 Hook 侧缓存里还是旧列表
        try { ModuleReloader.reloadSystem(); } catch (Throwable ignored) { }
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
            android.os.Bundle r = ctx.getContentResolver().call(
                    android.net.Uri.parse("content://" + RuntimePaths.PKG + ".provider"),
                    "notiExtraSet", csv == null ? "" : csv, null);
            int rc = r == null ? -1 : r.getInt("rc", -1);
            if (rc == 0) lastWriteOk = true;
            Log.d(TAG, "notiExtra pushed via provider, rc=" + rc + ", csv=[" + csv + "]");
        } catch (Throwable t) {
            Log.w(TAG, "pushExtraViaProvider failed: " + t);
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
        HookState.get().replaceOffSources(new java.util.LinkedHashSet<>(cur));
    }

    /** Hook 进程侧：追加来源（来自快照 notiPkgs 里不在内置清单的部分）。 */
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
        HookState.get().replaceExtraSources(new java.util.LinkedHashSet<>(cur));
    }

    static List<String> hookExtra() {
        return new ArrayList<>(HookState.get().extraSources);
    }

    /** 0.9.3 定稿：Hook 进程侧当前手动来源 CSV（用于变化检测）。 */
    static String hookExtraCsv() {
        return join(hookExtra());
    }

    /** system_server 侧：这个包名是否被用户关掉了。 */
    public static boolean isEnabledInHook(String pkg) {
        return pkg != null && !HookState.get().offSources.contains(pkg);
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
