package com.github.hyperpickup;

import android.content.Context;
import android.util.Log;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 「这条链路最近一次真的命中」的只读记录（0.8.7）。
 *
 * <p>为什么要单独记：作用域勾了、进程注入了，只说明「装了枪」，
 * 不代表「打过子弹」。用户问「到底生不生效」时，唯一不含推测的证据是
 * 这条链路终究有没有实际跑过一次。所以每个关键目标在真的处理过东西时
 * 写一行时间戳 + 计数，设置页直接显示「3 分钟前 · 累计 12 次」。
 *
 * <p>边界：
 * <ul>
 *   <li>只存时间与次数，<b>不存任何短信正文、取件码、发送方</b>；
 *   <li>写在应用私有目录（{@code files/hook_hits.json}），随卸载删除；
 *   <li>Hook 进程写、App 进程读，都只是本地小文件，不涉及 root。
 * </ul>
 */
final class HookHit {

    private static final String TAG = "PICKUPDEBUG";
    private static final String FILE = "hook_hits.json";

    private HookHit() { }

    /**
     * 未落盘的增量：pkg → { 最近时间, 增量次数, 说明 }。
     *
     * <p>短信/通知是高频道，每命中一次就 read+write 整个 JSON 是写放大
     * （provider 进程与 system_server 都要写同一个文件）。改成内存累计、
     * 最多 30 秒落一次盘；读取方先看内存再看文件，不会读到过期值。
     */
    private static final java.util.Map<String, Object[]> PENDING =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static volatile long lastFlush;

    /** 记一次命中。pkg 为目标包名，detail 为可选的人话说明（不含隐私）。 */
    static void record(String pkg, String detail) {
        if (pkg == null || pkg.isEmpty()) return;
        long now = System.currentTimeMillis();
        Object[] slot = PENDING.get(pkg);
        if (slot == null) {
            slot = new Object[]{ now, 0, "" };
            PENDING.put(pkg, slot);
        }
        synchronized (slot) {
            slot[0] = now;
            slot[1] = ((Integer) slot[1]) + 1;
            if (detail != null && !detail.isEmpty()) slot[2] = detail;
        }
        // 0.9.0（P1-3）：30s 太宽——进程被杀时最后 30 秒的计数直接丢，
        // 而「最近一次命中」正是设置页用来说「已生效」的依据。
        // 改成 2 秒合并一次：写入量仍然极低（短信/通知本来就不密集），
        // 但被杀时最多丢 2 秒。
        if (now - lastFlush >= 2_000L) {
            lastFlush = now;
            flush();
        }
    }

    /** 0.9.0（P1-3）：进程要退出前主动落盘一次（Provider.onLowMemory / 手动调用）。 */
    static void flushNow() {
        try { flush(); } catch (Throwable ignored) { }
    }

    /** 把内存增量合并进文件；失败保留增量，下次再试。 */
    private static synchronized void flush() {
        if (PENDING.isEmpty()) return;
        try {
            File f = new File(RuntimePaths.RT_HOME, FILE);
            JSONObject o = read(f);
            for (java.util.Map.Entry<String, Object[]> e : PENDING.entrySet()) {
                Object[] slot = e.getValue();
                int delta;
                long at;
                String d;
                synchronized (slot) {
                    delta = (Integer) slot[1];
                    at = (Long) slot[0];
                    d = (String) slot[2];
                    slot[1] = 0;
                }
                if (delta <= 0) continue;
                JSONObject item = o.optJSONObject(e.getKey());
                if (item == null) item = new JSONObject();
                item.put("at", at);
                item.put("n", item.optInt("n", 0) + delta);
                if (d != null && !d.isEmpty()) item.put("d", d);
                o.put(e.getKey(), item);
            }
            write(f, o);
        } catch (Throwable t) {
            Log.w(TAG, "HookHit.flush failed", t);
        }
    }

    /** 最近一次命中时间；0 = 没有记录。 */
    static long lastAt(Context ctx, String pkg) {
        try {
            Object[] slot = PENDING.get(pkg);
            if (slot != null) {
                synchronized (slot) {
                    if (((Integer) slot[1]) > 0) return (Long) slot[0];
                }
            }
            JSONObject o = read(file(ctx));
            JSONObject item = o.optJSONObject(pkg);
            return item == null ? 0L : item.optLong("at", 0L);
        } catch (Throwable t) {
            return 0L;
        }
    }

    /** 累计命中次数。 */
    static int count(Context ctx, String pkg) {
        try {
            JSONObject o = read(file(ctx));
            JSONObject item = o.optJSONObject(pkg);
            return item == null ? 0 : item.optInt("n", 0);
        } catch (Throwable t) {
            return 0;
        }
    }

    /** 命中的附带说明（不含隐私）。 */
    static String detail(Context ctx, String pkg) {
        try {
            JSONObject o = read(file(ctx));
            JSONObject item = o.optJSONObject(pkg);
            return item == null ? "" : item.optString("d", "");
        } catch (Throwable t) {
            return "";
        }
    }

    /** "3 分钟前" 这类人话；0 返回空串。 */
    static String ago(long at) {
        if (at <= 0) return "";
        long d = System.currentTimeMillis() - at;
        if (d < 0) d = 0;
        if (d < 60_000L) return "刚刚";
        if (d < 3600_000L) return (d / 60_000L) + " 分钟前";
        if (d < 86400_000L) return (d / 3600_000L) + " 小时前";
        if (d < 30L * 86400_000L) return (d / 86400_000L) + " 天前";
        return new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(new Date(at));
    }

    private static File file(Context ctx) {
        if (ctx != null) return new File(ctx.getFilesDir(), FILE);
        File d = new File(RuntimePaths.RT_HOME);
        if (!d.exists()) d.mkdirs();
        return new File(d, FILE);
    }

    private static JSONObject read(File f) {
        try {
            if (f == null || !f.exists() || f.length() == 0) return new JSONObject();
            InputStream in = new FileInputStream(f);
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            in.close();
            return new JSONObject(new String(bos.toByteArray(), StandardCharsets.UTF_8));
        } catch (Throwable t) {
            return new JSONObject();
        }
    }

    private static void write(File f, JSONObject o) {
        try {
            File dir = f.getParentFile();
            if (dir != null && !dir.exists()) dir.mkdirs();
            FileOutputStream out = new FileOutputStream(f);
            out.write(o.toString().getBytes(StandardCharsets.UTF_8));
            out.close();
        } catch (Throwable t) {
            Log.w(TAG, "HookHit.write failed", t);
        }
    }
}
