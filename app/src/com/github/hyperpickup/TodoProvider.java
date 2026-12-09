package com.github.hyperpickup;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.util.Log;

/**
 * 跨进程事实入口（ContentProvider 唤醒机制）：
 * Hook 进程（短信/电话/system_server）通过 ContentResolver.call 把事件交给模块自身进程，
 * 此处完成：校验调用方 → 提取 → 去重 → 写待办 → 通知。
 *
 * 选择 Provider 而非广播：Provider 调用不受 MIUI 后台冻结/进程冷启动限制。
 *
 * 安全边界（4.0 Stage 0）：
 *  - Provider 必须 exported=true，否则系统进程无法唤醒 App；
 *  - 但 exported=true 不等于任意 App 可调用：onSms/onMissed 只接受系统/电话/短信/
 *    telephony provider/自身 UID；markDone 只接受自身 UID；
 *  - 历史 SmsEventReceiver 广播入口已移除，避免任意 App 发广播伪造短信。
 */
public class TodoProvider extends ContentProvider {

    private static final String TAG = "PICKUPDEBUG";
    private static final String METHOD_ON_SMS = "onSms";
    private static final String METHOD_MARK_DONE = "markDone";
    /**
     * 0.9.3：通知来源开关的双向通道。
     *
     * <p>为什么走 Provider 而不是文件：{@code /data/local/tmp/pickup_sqlite}
     * 在 App 进程的 mount namespace 下不可写（实测 chmod 0771 后仍 EACCES），
     * 所以「App 直接写轻量文件、system_server 读」这条路走不通。
     * 这里用已经 exported 的 TodoProvider 做双向传输：
     * <ul>
     *   <li>{@code notiOffSet}：App → 本进程，写开关（arg = CSV）；</li>
     *   <li>{@code notiOff}：system_server → 本进程，读开关（返回 Bundle["csv"]）。</li>
     * </ul>
     */
    private static final String METHOD_NOTI_OFF_GET = "notiOff";
    private static final String METHOD_NOTI_OFF_SET = "notiOffSet";
    /**
     * 0.9.3 定稿：手动追加来源的同一套双向通道。
     *
     * <p>为什么需要：{@link ProcessSync#setExtraNotiPkgs} 只调 {@code push()}，
     * 而它在 {@code RootShell.isReady()} 为 false 时直接返回——
     * 冷启动后刚加完来源，system_server 侧要等 30 秒轮询 + 快照 mtime 变化才认。
     * 这里让增删也走 Provider，改完立刻可拉取。
     */
    private static final String METHOD_NOTI_EXTRA_GET = "notiExtra";
    private static final String METHOD_NOTI_EXTRA_SET = "notiExtraSet";
    /**
     * 0.15.0：命中记录上报通道。
     *
     * <p>为什么需要：{@link HookHit} 要在被注入的别的进程里记「这条链路真的跑过」，
     * 而那个进程写不进本 App 的私有目录（实测 ENOENT，被 Unix 权限 + SELinux 挡）。
     * 这里让写入方把命中事件通过 Binder 交回来，由本 App 自己落盘。
     * <ul>
     *   <li>{@code hookHit}：extras["hits"] = { pkg -> {at,n,d} } JSON 串。</li>
     * </ul>
     */
    private static final String METHOD_HOOK_HIT = HookHit.METHOD_HOOK_HIT;

    private static final int MAX_BODY_CHARS = 4000;
    private static final int MAX_SENDER_CHARS = 128;
    private static final long MAX_FUTURE_SKEW_MS = 24L * 60L * 60L * 1000L;

    /**
     * 0.8.9：Provider.call 的写库/通知不在 Binder 线程上跑。
     *
     * <p>单线程足够：短信本来就是串行的，而且 TodoWriter 内部还有去重与锁；
     * 线程名便于 logcat / ANR trace 定位。
     */
    private static final java.util.concurrent.ExecutorService BACKGROUND =
            java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "pickup-provider");
                t.setPriority(Thread.NORM_PRIORITY - 1);
                return t;
            });

    @Override
    public void onLowMemory() {
        // 0.9.0（P1-3）：进程被回收前把命中计数落盘，别让「最近一次命中」丢。
        HookHit.flushNow();
        super.onLowMemory();
    }

    @Override
    public boolean onCreate() {
        // v3.0.0 架构修复：Provider 是模块进程被短信 Hook 唤起的冷启动入口，
        // 此处必须初始化规则引擎——否则用户从未手动打开 App 时，
        // 热更新 rules.json 与用户自定义规则都不会生效（会静默回落到编译内置规则）
        try {
            PickupExtractor.init(getContext());
        } catch (Throwable t) {
            Log.w(TAG, "Provider init rules skipped: " + t);
        }
        // 0.16.1：短信 Hook 冷启动时也清扫一遍临时 SQL
        //（这条路径下用户根本没点开图标，LauncherActivity 不会执行）
        try {
            HouseKeeping.sweepTempSql(getContext());
        } catch (Throwable t) {
            Log.w(TAG, "Provider sweep skipped: " + t);
        }
        return true;
    }

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        final Context ctx = getContext();
        final int callingUid = Binder.getCallingUid();

        if (METHOD_MARK_DONE.equals(method)) {
            // 标记已取件只能由模块自身发起（通知动作/链路测试都在 App 进程）。
            // 旧实现允许任意 App 通过 Provider 传一个合法码把用户待办标记完成。
            if (!CallerPolicy.isSelf(callingUid)) {
                return denied(ctx, callingUid, method);
            }
            if (arg == null || arg.trim().isEmpty()) {
                return error("empty_code");
            }
            String code = arg.trim();
            boolean valid = code.length() <= 20
                    && code.indexOf('-') > 0
                    && code.matches("[A-Za-z0-9-]+");
            if (!valid) {
                Log.w(TAG, "MARK_DONE(call) 拒绝非法入参: " + code);
                return error("invalid_code");
            }
            if (ctx == null) {
                return error("no_context");
            }
            // v4.0.3：写入目标可多选，标记已取也要覆盖所有勾选的库
            int okCount = TodoWriter.markDoneAll(ctx, code);
            int rc = okCount > 0 ? 0 : -1;
            Log.i(TAG, "MARK_DONE(call): code=" + code + " rc=" + rc
                    + " targets=" + okCount);
            Bundle r = new Bundle();
            r.putInt("rc", rc);
            return r;
        }

        if (METHOD_NOTI_OFF_SET.equals(method)) {
            // 只允许本进程写（UI 在自己的 Activity 里调）
            if (!CallerPolicy.isSelf(callingUid)) {
                return denied(ctx, callingUid, method);
            }
            if (ctx == null) return error("no_context");
            String csv = arg == null ? "" : arg.trim();
            NotiSources.setCsvLocal(ctx, csv);
            Bundle rb = new Bundle();
            rb.putInt("rc", 0);
            rb.putString("csv", csv);
            Log.i(TAG, "NOTI_OFF_SET: len=" + csv.length());
            return rb;
        }

        if (METHOD_HOOK_HIT.equals(method)) {
            // 0.15.0：命中记录上报。
            // 调用方是被注入的别的进程（负一屏 uid 10143、电话/短信存储 uid 1001）
            // 以及 system_server（uid 1000），本 App 自己也会走这里做自检。
            // 权限沿用短信白名单：这些正是会写命中记录的那几个进程，
            // 不会因为多开一个入口就扩大攻击面（内容只有时间戳与计数）。
            if (!CallerPolicy.isTrustedHitReporter(ctx, callingUid)) {
                return denied(ctx, callingUid, method);
            }
            if (ctx == null) return error("no_context");
            String hits = extras == null ? null : extras.getString("hits");
            if (hits == null || hits.trim().isEmpty()) return error("empty_hits");
            // 只接受小载荷：命中记录是几个包名 × 几十字节，
            // 超过 8KB 说明调用方异常，直接拒绝而不是写盘。
            if (hits.length() > 8192) {
                Log.w(TAG, "HOOK_HIT: payload too large len=" + hits.length());
                return error("hits_too_large");
            }
            int n = HookHit.applyReported(ctx, hits);
            Bundle hb = new Bundle();
            hb.putInt("rc", n > 0 ? 0 : -1);
            hb.putInt("applied", n);
            if (n <= 0) hb.putString("error", "no_valid_entry");
            Log.i(TAG, "HOOK_HIT: applied=" + n + " from " + CallerPolicy.describe(ctx, callingUid));
            return hb;
        }

        if (METHOD_NOTI_OFF_GET.equals(method)) {
            // system_server / 短信进程来拉
            if (!CallerPolicy.isTrustedSmsUid(ctx, callingUid)) {
                return denied(ctx, callingUid, method);
            }
            if (ctx == null) return error("no_context");
            Bundle rb = new Bundle();
            rb.putInt("rc", 0);
            rb.putString("csv", NotiSources.getCsvLocal(ctx));
            return rb;
        }

        if (METHOD_NOTI_EXTRA_SET.equals(method)) {
            // 同 notiOffSet：只允许本进程写
            if (!CallerPolicy.isSelf(callingUid)) {
                return denied(ctx, callingUid, method);
            }
            if (ctx == null) return error("no_context");
            String csv = arg == null ? "" : arg.trim();
            NotiSources.setExtraLocal(ctx, csv);
            Bundle rb = new Bundle();
            rb.putInt("rc", 0);
            rb.putString("csv", csv);
            Log.i(TAG, "NOTI_EXTRA_SET: len=" + csv.length());
            return rb;
        }

        if (METHOD_NOTI_EXTRA_GET.equals(method)) {
            if (!CallerPolicy.isTrustedSmsUid(ctx, callingUid)) {
                return denied(ctx, callingUid, method);
            }
            if (ctx == null) return error("no_context");
            Bundle rb = new Bundle();
            rb.putInt("rc", 0);
            rb.putString("csv", NotiSources.getExtraLocal(ctx));
            return rb;
        }

        if (METHOD_ON_SMS.equals(method)) {
            if (!CallerPolicy.isTrustedSmsUid(ctx, callingUid)) {
                return denied(ctx, callingUid, method);
            }
            if (extras == null || ctx == null) {
                return error("empty_extras");
            }

            String sender = extras.getString("sender");
            String body = extras.getString("body");
            long ts = extras.getLong("ts", System.currentTimeMillis());
            boolean miss = extras.getBoolean("miss", false);

            if (body == null || body.trim().isEmpty()) {
                Log.i(TAG, "PROVIDER-CALL: 空正文，跳过");
                return error("empty_body");
            }
            if (body.length() > MAX_BODY_CHARS) {
                // 只记录长度，不打印正文；避免日志/诊断泄露。
                Log.w(TAG, "PROVIDER-CALL: body too long len=" + body.length());
                return error("body_too_long");
            }
            if (sender != null && sender.length() > MAX_SENDER_CHARS) {
                sender = sender.substring(0, MAX_SENDER_CHARS);
            }
            long now = System.currentTimeMillis();
            if (ts <= 0 || ts > now + MAX_FUTURE_SKEW_MS) {
                ts = now;
            }

            // 漏抓样本：通知通道在模块 App 进程记录（有 Context），不需要再走广播。
            if (miss) {
                try {
                    MissedSmsStore.record(ctx, sender == null ? "" : sender, body);
                    Log.i(TAG, "PROVIDER-CALL: missed sample recorded");
                } catch (Throwable t) {
                    Log.w(TAG, "PROVIDER-CALL: missed sample failed: " + t);
                }
                Bundle r = new Bundle();
                r.putInt("rc", 0);
                return r;
            }

            Log.i(TAG, "PROVIDER-CALL: sender=" + sender + " ts=" + ts);

            // 0.8.9：先回执、再干活。
            //
            // 原实现整条链同步跑在 Binder 线程上：提取 → Room → TodoWriter.handleDetailed
            // → runSqlForOutput → RootShell.execResult（最长 20s）。而 SmsBridge 已经先
            // RECENT.add(fingerprint) 才发起 call，一旦这里超时（Binder 默认 10s），
            // 那条短信既没写进去、也不会再重试 —— 永久丢失。
            //
            // 现在：立刻返回 rc=0（表示「已受理」），真正的写库/通知丢到后台线程，
            // 失败只记日志与错题本，不再阻塞短信广播线程。
            final String fSender = sender;
            final String fBody = body;
            final boolean fTest = extras.getBoolean("test", false);
            final android.content.Context fCtx = ctx;
            try {
                BACKGROUND.execute(() -> {
                    try {
                        handleSmsAsync(fCtx, fSender, fBody, fTest);
                    } catch (Throwable t) {
                        Log.w(TAG, "PROVIDER-CALL async failed: " + t);
                    }
                });
            } catch (Throwable t) {
                Log.w(TAG, "PROVIDER-CALL enqueue failed, run inline: " + t);
                handleSmsAsync(ctx, sender, body, extras.getBoolean("test", false));
            }
            Bundle ok = new Bundle();
            ok.putInt("rc", 0);
            ok.putString("status", "accepted");
            return ok;
        }
        return null;
    }

    /** 0.8.9：Provider.call 的后台执行体（原同步逻辑整体搬进来）。 */
    private void handleSmsAsync(android.content.Context ctx, String sender, String body, boolean test) {
            // v3.0.0：发送方以显式参数传入（避免并发时号码与短信错配）
            // v2.8.0：预检放宽为「含快递特征词」——提取与漏抓错题本判定都在 handle 内完成
            if (!PickupExtractor.hasFeatureWords(sender, body)) {
                Log.i(TAG, "PROVIDER-CALL: 非取件短信，跳过");
                return;
            }

            // 4.0 Stage 2：先落本地取件库，再走系统待办写穿。
            // 本地库只在 App 进程使用，Hook/SystemDirectWriter 不引用 Room。
            boolean blacklisted = TodoWriter.isBlacklisted(ctx, body);
            java.util.List<String> parsed = blacklisted
                    ? java.util.Collections.emptyList()
                    : PickupExtractor.extract(sender, body);
            // v4.0.3 第二轮：「软件内部记录」关掉时不往 Room 落数据。
            // 用户在那个开关上表达的是「不要 App 帮我记」，此时还偷存一份就是撒谎；
            // 系统待办的写入与通知不受影响，那条链路照常。
            final boolean localOn = NotesBackend.localSelected(ctx);
            PickupRepository.IngestResult local = null;
            if (localOn && !blacklisted && !parsed.isEmpty()) {
                try {
                    local = PickupRepository.get(ctx).ingest(
                            sender, body, parsed,
                            TodoWriter.resolveSource(sender, body),
                            TodoWriter.extractPlace(sender, body),
                            test);   // 0.8.9：改用方法参数，extras 只存在于 call() 里
                } catch (Throwable t) {
                    Log.w(TAG, "LOCAL DB ingest failed: " + t);
                }
            }

            // v4.0.2 第八轮（来自 PR #14）：用「这条事件自己的结果」判断，
            // 不再读进程级的 lastWriteDiag / lastDedupHits——
            // 两条短信并发时那份全局状态会被后一条覆盖，导致误报/漏报。
            TodoWriter.HandleResult outcome = TodoWriter.handleDetailed(ctx, sender, body);
            java.util.List<String> wrote = outcome.written;
            boolean localNew = local != null && local.hasNew();
            if (!wrote.isEmpty()) {
                Log.i(TAG, "PROVIDER-CALL: "
                        + ("local_only".equals(outcome.status) ? "仅记入内部记录 " : "已写入待办 ")
                        + wrote);
                Notifier.notifyCodes(ctx, wrote, null);
            } else if (localNew) {
                // 系统待办已存在（或写入失败），但本地库首次记录：仍然提醒，
                // 因为本地取件库是 4.0 的事实源。
                Log.i(TAG, "PROVIDER-CALL: 本地首次记录 " + parsed);
                Notifier.notifyCodes(ctx, parsed, null);
            } else if (outcome.failedCount > 0 && !blacklisted) {
                String diag = outcome.diagnostic;
                Log.e(TAG, "PROVIDER-CALL: 提取到取件码但写入失败: " + diag);
                Notifier.notifyWriteFailed(ctx,
                        diag == null || diag.trim().isEmpty() ? "原因未知" : diag);
            } else if (outcome.dedupCount > 0) {
                Log.i(TAG, "PROVIDER-CALL: 全部命中去重 n=" + outcome.dedupCount);
            }
            Log.i(TAG, "PROVIDER-CALL: status=" + outcome.status
                    + " codes=" + outcome.codeCount + " written=" + wrote.size()
                    + " dedup=" + outcome.dedupCount + " failed=" + outcome.failedCount);
    }

    private Bundle denied(Context ctx, int uid, String method) {
        Log.w(TAG, "IPC denied: method=" + method + " " + CallerPolicy.describe(ctx, uid));
        Bundle b = new Bundle();
        b.putInt("rc", -3);
        b.putString("error", "unauthorized");
        return b;
    }

    private Bundle error(String reason) {
        Bundle b = new Bundle();
        b.putInt("rc", -2);
        b.putString("error", reason == null ? "unknown" : reason);
        return b;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] args, String sortOrder) {
        return null;
    }

    @Override
    public String getType(Uri uri) {
        return null;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] args) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] args) {
        return 0;
    }
}
