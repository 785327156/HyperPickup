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
 * <p><b>0.15.0：写入口从「私有目录文件」改成「Provider Binder」</b>
 *
 * <p>旧实现直接写 {@code /data/data/<pkg>/files/hook_hits.json}，但写这条记录的进程
 * 是<b>被注入的别的 App</b>（负一屏 uid 10143、电话 uid 1001、短信存储 uid 1001）。
 * 那个目录是 {@code drwx------ u0_a397} + {@code app_data_file:s0:c141,c257,...}，
 * 跨应用访问被 Unix 权限与 SELinux 双重挡住，真机实测抛：
 * <pre>FileNotFoundException: /data/data/com.github.hyperpickup/files/hook_hits.json:
 *   open failed: ENOENT (No such file or directory)</pre>
 * 后果是「Hook 目标」页里负一屏永远显示「未触发过」，用户以为没生效。
 *
 * <p>现在：写入方通过 {@code ContentResolver.call} 把命中事件交给本 App 进程
 * （{@link TodoProvider} 的 {@code hookHit} 方法），由本 App 自己落盘。
 * 这与短信链路用的是同一套 Binder 通道，不碰文件权限、不依赖 root。
 * 只有本 App 进程自己才直接写文件，省一次 Binder 往返。
 *
 * <p>边界：
 * <ul>
 *   <li>只存时间与次数，<b>不存任何短信正文、取件码、发送方</b>；
 *   <li>写在应用私有目录（{@code files/hook_hits.json}），随卸载删除；
 *   <li>Provider 侧只接受可信 uid（{@link CallerPolicy#isTrustedSmsUid}）与本 App 自身。
 * </ul>
 */
final class HookHit {

    private static final String TAG = "PICKUPDEBUG";
    private static final String FILE = "hook_hits.json";

    /** 上报用的 Provider 方法名（TodoProvider 侧同名分派）。 */
    static final String METHOD_HOOK_HIT = "hookHit";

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

    /** 最近一次跨进程上报失败的原因（仅用于诊断展示，空串 = 正常）。 */
    private static volatile String lastReportError = "";

    /** 重试节流：同时只排一个 Runnable，避免高频命中时堆积。 */
    private static final java.util.concurrent.atomic.AtomicBoolean RETRY_POSTED =
            new java.util.concurrent.atomic.AtomicBoolean(false);
    private static final java.util.concurrent.atomic.AtomicInteger RETRY_COUNT =
            new java.util.concurrent.atomic.AtomicInteger(0);
    private static final long RETRY_DELAY_MS = 3_000L;
    private static final int RETRY_MAX = 10;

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
            if (flush()) lastFlush = now;
            else scheduleRetry();
        }
    }

    /**
     * 延迟重试一次落盘。
     *
     * <p><b>为什么必须有</b>：负一屏的 Hook 在 {@code packageReady} 阶段安装，
     * 那时宿主的 Application 还没创建，{@code ActivityThread.currentApplication()}
     * 返回 null，拿不到 Context 就没法走 Binder 上报。而 {@code record()} 在
     * 安装时只调用一次，不重试的话这条命中就永远留在内存里，文件始终不生成
     * ——真机实测就是这样：日志无报错、文件却不存在。
     *
     * <p>用宿主主线程的 Handler 延时重试，最多 {@value #RETRY_MAX} 次；
     * 拿到 Context 就立刻停。不改动宿主的任何行为，只多一个短命 Runnable。
     */
    private static void scheduleRetry() {
        if (RETRY_POSTED.getAndSet(true)) return;
        try {
            android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
            h.postDelayed(new Runnable() {
                @Override public void run() {
                    RETRY_POSTED.set(false);
                    if (PENDING.isEmpty()) return;
                    if (appContext() == null) {
                        if (RETRY_COUNT.incrementAndGet() < RETRY_MAX) {
                            scheduleRetry();
                        } else {
                            lastReportError = "拿不到 Context（宿主 Application 未就绪）";
                            Log.w(TAG, "HookHit retry exhausted: no context");
                        }
                        return;
                    }
                    RETRY_COUNT.set(0);
                    if (flush()) lastFlush = System.currentTimeMillis();
                }
            }, RETRY_DELAY_MS);
        } catch (Throwable t) {
            RETRY_POSTED.set(false);
            Log.w(TAG, "HookHit.scheduleRetry failed: " + t);
        }
    }

    /** 0.9.0（P1-3）：进程要退出前主动落盘一次（Provider.onLowMemory / 手动调用）。 */
    static void flushNow() {
        try { flush(); } catch (Throwable ignored) { }
    }

    /** 最近一次跨进程上报失败的原因（空串 = 正常）。 */
    static String lastReportError() {
        return lastReportError;
    }

    /**
     * 把内存增量交给「能写私有目录的那一方」。
     *
     * <p>分两种情况：
     * <ul>
     *   <li><b>本 App 进程</b>：直接合并进文件，没有 Binder 开销；</li>
     *   <li><b>被注入的其它进程</b>：走 {@code ContentResolver.call} 交给 Provider，
     *       由 Provider（跑在本 App 进程里）落盘。</li>
     * </ul>
     *
     * <p>失败保留增量，下次再试——不因为一次 Binder 失败就把命中记录丢掉。
     *
     * @return true = 增量已经交出去了（或本来就没有增量）；false = 拿不到 Context，
     *         需要调用方稍后重试
     */
    private static synchronized boolean flush() {
        if (PENDING.isEmpty()) return true;
        try {
            Context ctx = appContext();
            if (ctx == null) {
                // 拿不到任何 Context（宿主 Application 还没创建）：保持增量，
                // 由 scheduleRetry() 稍后重试。不写私有目录——那条路在别的进程里
                // 必然失败，只会刷日志。
                return false;
            }
            if (isSelfUid(ctx)) {
                mergeIntoFile(ctx);
            } else {
                reportViaProvider(ctx);
            }
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "HookHit.flush failed", t);
            return true;
        }
    }

    /**
     * 本进程 uid 是否就是本 App 的 uid。
     *
     * <p><b>不能用 ctx.getApplicationInfo().uid 判断</b>：在别的进程里
     * {@code appContext()} 反射拿到的是<b>宿主自己</b>的 Application，
     * 它的 uid 就是宿主的 uid，两者恒等，会误判成「本进程 = 本 App」，
     * 于是又去写私有目录（必然失败，且会写到宿主自己的 files 下）。
     * 实测就是这样把负一屏的命中记录写丢了。
     *
     * <p>正确做法：用 PackageManager 查<b>本模块包名</b>对应的 uid，再和当前进程比。
     * PackageManager 是系统服务，用宿主的 Context 也能查任意包。
     */
    private static boolean isSelfUid(Context ctx) {
        if (ctx == null) return false;
        try {
            int selfUid = ctx.getPackageManager().getPackageUid(RuntimePaths.PKG, 0);
            return android.os.Process.myUid() == selfUid;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * 取一个可用的 Context。
     *
     * <p>被注入的进程里没有本 App 的 Context，但可以反射拿宿主进程的
     * {@code ActivityThread.currentApplication()}——短信链路已经在用同一招
     * （见 {@code SmsBridge.obtainContext()}）。这里不缓存，因为 PA 进程的
     * Application 可能晚于 Hook 安装完成才创建。
     */
    private static Context appContext() {
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            java.lang.reflect.Method m = at.getMethod("currentApplication");
            Object app = m.invoke(null);
            if (app instanceof Context) return (Context) app;
        } catch (Throwable ignored) { }
        return null;
    }

    /** 本 App 进程内：把内存增量合并进私有文件。 */
    private static void mergeIntoFile(Context ctx) {
        java.util.Map<String, Object[]> snapshot = drain();
        if (snapshot.isEmpty()) return;
        try {
            File f = new File(ctx.getFilesDir(), FILE);
            JSONObject o = read(f);
            applyInto(o, snapshot);
            write(f, o);
        } catch (Throwable t) {
            Log.w(TAG, "HookHit.mergeIntoFile failed", t);
        }
    }

    /** 其它进程：通过 Provider Binder 上报，由 App 进程落盘。 */
    private static void reportViaProvider(Context ctx) {
        java.util.Map<String, Object[]> snapshot = drain();
        if (snapshot.isEmpty()) return;
        try {
            JSONObject payload = new JSONObject();
            applyInto(payload, snapshot);
            android.os.Bundle extras = new android.os.Bundle();
            extras.putString("hits", payload.toString());
            android.os.Bundle r = ctx.getContentResolver().call(
                    android.net.Uri.parse("content://" + RuntimePaths.PKG + ".provider"),
                    METHOD_HOOK_HIT, null, extras);
            int rc = r == null ? -1 : r.getInt("rc", -1);
            if (rc == 0) {
                lastReportError = "";
            } else {
                // 上报被拒或失败：把增量放回去，下次再试。
                restore(snapshot);
                lastReportError = r == null ? "no_result" : r.getString("error", "rc=" + rc);
                Log.w(TAG, "HookHit.reportViaProvider rejected: " + lastReportError);
            }
        } catch (Throwable t) {
            restore(snapshot);
            lastReportError = String.valueOf(t);
            Log.w(TAG, "HookHit.reportViaProvider failed", t);
        }
    }

    /** 把增量搬出来并清零计数（调用方负责在失败时放回）。 */
    private static java.util.Map<String, Object[]> drain() {
        java.util.Map<String, Object[]> out = new java.util.HashMap<>();
        for (java.util.Map.Entry<String, Object[]> e : PENDING.entrySet()) {
            Object[] slot = e.getValue();
            int delta;
            long at;
            String d;
            synchronized (slot) {
                delta = (Integer) slot[1];
                at = (Long) slot[0];
                d = (String) slot[2];
                if (delta <= 0) continue;
                slot[1] = 0;
            }
            out.put(e.getKey(), new Object[]{ at, delta, d });
        }
        return out;
    }

    /** 上报失败时把增量放回去，避免丢计数。 */
    private static void restore(java.util.Map<String, Object[]> snapshot) {
        for (java.util.Map.Entry<String, Object[]> e : snapshot.entrySet()) {
            Object[] slot = PENDING.get(e.getKey());
            if (slot == null) {
                PENDING.put(e.getKey(), e.getValue());
                continue;
            }
            Object[] v = e.getValue();
            synchronized (slot) {
                slot[1] = ((Integer) slot[1]) + (Integer) v[1];
                if ((Long) v[0] > (Long) slot[0]) slot[0] = v[0];
                if (v[2] != null && !((String) v[2]).isEmpty()) slot[2] = v[2];
            }
        }
    }

    /** 把 { pkg -> {at, n, d} } 合并进目标 JSON。 */
    private static void applyInto(JSONObject o, java.util.Map<String, Object[]> snapshot) {
        for (java.util.Map.Entry<String, Object[]> e : snapshot.entrySet()) {
            Object[] v = e.getValue();
            int delta = (Integer) v[1];
            if (delta <= 0) continue;
            long at = (Long) v[0];
            String d = (String) v[2];
            try {
                JSONObject item = o.optJSONObject(e.getKey());
                if (item == null) item = new JSONObject();
                item.put("at", at);
                item.put("n", item.optInt("n", 0) + delta);
                if (d != null && !d.isEmpty()) item.put("d", d);
                o.put(e.getKey(), item);
            } catch (Throwable ignored) { }
        }
    }

    /**
     * 供 {@link TodoProvider} 调用：把跨进程上报上来的命中落盘。
     *
     * @param hitsJson { pkg -> {at, n, d} } 形式
     * @return 写入的条目数；0 表示没有有效内容
     */
    static int applyReported(Context ctx, String hitsJson) {
        if (ctx == null || hitsJson == null || hitsJson.trim().isEmpty()) return 0;
        try {
            JSONObject incoming = new JSONObject(hitsJson);
            File f = new File(ctx.getFilesDir(), FILE);
            JSONObject o = read(f);
            int n = 0;
            java.util.Iterator<String> keys = incoming.keys();
            while (keys.hasNext()) {
                String pkg = keys.next();
                JSONObject src = incoming.optJSONObject(pkg);
                if (src == null) continue;
                int delta = src.optInt("n", 0);
                if (delta <= 0) continue;
                long at = src.optLong("at", System.currentTimeMillis());
                String d = src.optString("d", "");
                JSONObject item = o.optJSONObject(pkg);
                if (item == null) item = new JSONObject();
                item.put("at", at);
                item.put("n", item.optInt("n", 0) + delta);
                if (d != null && !d.isEmpty()) item.put("d", d);
                o.put(pkg, item);
                n++;
            }
            if (n > 0) write(f, o);
            return n;
        } catch (Throwable t) {
            Log.w(TAG, "HookHit.applyReported failed: " + t);
            return 0;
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
