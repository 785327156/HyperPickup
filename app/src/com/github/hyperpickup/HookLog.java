package com.github.hyperpickup;

import android.util.Log;

/**
 * Hook 侧日志 —— <b>永不静默</b>。
 *
 * <h3>为什么要单独一层</h3>
 * 原来诊断日志走 {@code ModernHookRuntime.log()}，它的实现是：
 * <pre>try { api.log(priority, tag, message); } catch (Throwable ignored) { }</pre>
 * 热重载后 {@code api} 可能失效，于是<b>整条日志链静默</b>。
 * 0.9.4 排查时为此白费很久：hook 明明进去了，
 * 6 个诊断探针却一条都没落盘，看起来像「被某道门槛拦掉」，
 * 实际是日志写不出来。
 *
 * <p>教训一句话：<b>诊断代码不能依赖被诊断对象的日志封装。</b>
 *
 * <h3>两条通道的区别</h3>
 * <ul>
 *   <li>{@link #info}/{@link #warn}/{@link #error} → {@code android.util.Log.println}，
 *       直写 <b>logcat</b>。不经过框架转发，任何状态下都能写出来。
 *       <b>注意</b>：这类日志只出现在 logcat，不在 {@code /data/adb/lspd/log/modules_*.log}。</li>
 *   <li>{@code ModernHookRuntime.log(...)} → 走框架，会进 modules 日志，
 *       但可能静默。适合「非诊断」的常规上报。</li>
 * </ul>
 * 排查时两条都要看，只 grep 一边会得出「什么都没发生」的错误结论。
 */
final class HookLog {

    /** 与现有日志过滤保持一致。 */
    static final String TAG = "PICKUPDEBUG";

    /**
     * 详细日志开关。
     *
     * <p>关掉后只保留 error/warn，避免稳态时刷屏。
     * 需要排查时把它置 true 重新热重载即可，不必改代码。
     */
    private static volatile boolean verbose = true;

    static void setVerbose(boolean on) {
        verbose = on;
        info("HookLog verbose=" + on);
    }

    static boolean isVerbose() {
        return verbose;
    }

    static void info(String msg) {
        if (!verbose) return;
        write(Log.INFO, msg, null);
    }

    static void warn(String msg) {
        write(Log.WARN, msg, null);
    }

    static void error(String msg, Throwable t) {
        write(Log.ERROR, msg, t);
    }

    /**
     * 真正落盘的地方。
     *
     * <p>这里的 catch <b>只包住日志调用本身</b>（防止极端情况下 Log 抛异常影响业务），
     * 不做「失败就静默」的处理——失败时退回 {@code System.err}，
     * 至少在被重定向时还能看到。
     */
    private static void write(int priority, String msg, Throwable t) {
        try {
            if (t == null) {
                Log.println(priority, TAG, msg);
            } else {
                Log.println(priority, TAG, msg + " | " + t);
            }
        } catch (Throwable ignored) {
            try { System.err.println(TAG + ": " + msg); } catch (Throwable ignored2) { }
        }
    }

    private HookLog() { }
}
