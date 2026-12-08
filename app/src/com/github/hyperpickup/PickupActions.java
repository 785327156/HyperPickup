package com.github.hyperpickup;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

/**
 * 取件动作统一入口：本地库 + 系统待办一起更新。
 * 避免「列表/小组件标记已取件，但小米笔记里还是未完成」的状态分裂。
 */
public final class PickupActions {

    private static final String TAG = "PICKUPDEBUG";

    private PickupActions() {
    }

    public interface Callback {
        void onResult(int localChanged, int backendRc);
    }

    public static void markDone(Context context, PickupRecord record, Callback callback) {
        markDone(context, record, callback, false);
    }

    /**
     * 标记已取件。
     *
     * @param animateWidget true 时小组件带「补位动画」刷新——
     *        从小组件上操作时，下面的内容要往上顶；App 内操作则不需要。
     */
    public static void markDone(Context context, PickupRecord record, Callback callback,
                                boolean animateWidget) {
        if (record == null) {
            callback.onResult(0, -1);
            return;
        }
        final Context app = context.getApplicationContext();
        new Thread(() -> {
            int local = PickupRepository.get(app).markDoneAndRemoveSync(record.id);
            int backend = record.isTest != 0 ? 0 : markBackend(app, record.code);
            // 0.6.0：取件成功即视为一次「用户确认」，作为本机自学习样本。
            // 测试记录不入库；地点或码缺失时 AiLearningStore 会自行忽略。
            if (local > 0 && record.isTest == 0) {
                try {
                    String sms = RawSources.fullText(record.rawSources);
                    AiLearningStore.record(app, record.source, sms, record.code, record.place);
                } catch (Throwable ignored) { }
            }
            new Handler(Looper.getMainLooper()).post(() -> {
                if (local > 0) {
                    // 小组件刷新放在这里：仓库层不再自动刷，
                    // 否则会先出一版没有动画的内容，把补位动画顶掉。
                    try {
                        PickupWidgetProvider.refresh(app, animateWidget);
                    } catch (Throwable ignored) { }
                }
                callback.onResult(local, backend);
            });
        }, "pickup-mark-done").start();
    }

    public static void markDoneByCode(Context context, String code, Callback callback) {
        final Context app = context.getApplicationContext();
        new Thread(() -> {
            java.util.List<PickupRecord> matches = PickupRepository.get(app).findPendingByCodeAllSync(code);
            int local;
            int backend;
            if (matches == null || matches.isEmpty()) {
                local = -1;
                backend = -1;
            } else if (matches.size() != 1) {
                local = -2;
                backend = -1;
            } else {
                PickupRecord selected = matches.get(0);
                local = PickupRepository.get(app).markDoneAndRemoveSync(selected.id);
                backend = local > 0 && selected.isTest == 0 ? markBackend(app, code) : 0;
            }
            final int localResult = local;
            final int backendResult = backend;
            new Handler(Looper.getMainLooper()).post(() -> callback.onResult(localResult, backendResult));
        }, "pickup-mark-done-code").start();
    }

    public static void retryBackend(Context context, String code, java.util.function.Consumer<Integer> callback) {
        final Context app = context.getApplicationContext();
        new Thread(() -> {
            int rc = markBackend(app, code);
            new Handler(Looper.getMainLooper()).post(() -> {
                if (callback != null) callback.accept(rc);
            });
        }, "pickup-backend-retry").start();
    }

    private static int markBackend(Context context, String code) {
        try {
            // 0.11.1：用户没勾任何系统待办（只留「软件内部记录」）时，
            // 这不是失败，而是「无需同步」——返回 0 让调用方走成功分支。
            //
            // 原实现只有 `ok > 0 ? 0 : -1`，把「循环 0 次」和「写了没成功」
            // 混成同一个 -1，于是关掉系统待办后每点一次取件都报
            // 「系统待办同步失败」，列表页还会弹一个必然失败的重试提示。
            if (NotesBackend.todoTargets(context).isEmpty()) return 0;
            // v4.0.3：所有勾选的待办目标都要标完成（可能不止一个）
            int ok = TodoWriter.markDoneAll(context, code);
            return ok > 0 ? 0 : -1;
        } catch (Throwable t) {
            Log.w(TAG, "mark backend failed: " + t);
            return -1;
        }
    }
}
