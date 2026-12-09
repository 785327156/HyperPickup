package com.github.hyperpickup;

import android.content.Context;
import android.util.Log;

import java.io.File;

/**
 * 运行期临时文件清扫（0.16.1）。
 *
 * <p><b>为什么需要这个类</b>：{@link TodoWriter} 的 SQL 临时文件本来就在
 * {@code finally} 里删（{@code sqlFile.delete()}），逻辑是对的。
 * 但设备实测 {@code files/} 下仍残留了 3 个 12-05 的 {@code todo_sql_*.sql} ——
 * 它们的 mtime 都在 finally 落地之后，说明根因不是「漏 delete」，
 * 而是**进程被强杀**（force-stop、系统回收、升级替换）时 finally 根本没机会执行。
 *
 * <p>所以对策不是再补 delete（已经补无可补），而是「启动时清扫」：
 * 进程能活着起来，就说明上一轮留下的临时文件已经没人用了，直接删掉。
 *
 * <p><b>只删自己认识的名字</b>：{@code todo_sql_*.sql}。
 * 不碰 {@code rt/}（sqlite3 与依赖库）、不碰 {@code hook_hits.json}、
 * 不碰 {@code rules_active.json}、不碰 {@code widget_backdrop.png}。
 * 单个文件删除失败只记日志，绝不抛异常阻塞启动。
 */
public final class HouseKeeping {

    private static final String TAG = "PICKUPDEBUG";

    /** 待清扫的临时 SQL 文件前缀（与 TodoWriter 的命名保持同步） */
    private static final String TEMP_SQL_PREFIX = "todo_sql_";
    private static final String TEMP_SQL_SUFFIX = ".sql";

    private HouseKeeping() { }

    /**
     * 清扫 files/ 下遗留的临时 SQL 文件。幂等，可重复调用。
     *
     * <p>放在 {@code LauncherActivity.onCreate} 与 {@code TodoProvider.onCreate} 两处，
     * 覆盖「用户点开图标」与「只被短信 Hook 冷启动」两条路径。
     *
     * @return 实际删除的文件数（仅供日志与测试断言用）
     */
    public static int sweepTempSql(Context ctx) {
        if (ctx == null) return 0;
        int removed = 0;
        try {
            File dir = ctx.getFilesDir();
            if (dir == null || !dir.isDirectory()) return 0;
            File[] all = dir.listFiles();
            if (all == null) return 0;
            for (File f : all) {
                if (f == null || !f.isFile()) continue;
                String n = f.getName();
                if (n == null || !n.startsWith(TEMP_SQL_PREFIX) || !n.endsWith(TEMP_SQL_SUFFIX)) {
                    continue;
                }
                try {
                    if (f.delete()) {
                        removed++;
                    } else {
                        Log.w(TAG, "HouseKeeping: delete failed " + n);
                    }
                } catch (Throwable t) {
                    Log.w(TAG, "HouseKeeping: delete err " + n + " -> " + t);
                }
            }
            if (removed > 0) {
                Log.i(TAG, "HouseKeeping: swept " + removed + " stale temp sql file(s)");
            }
        } catch (Throwable t) {
            // 清扫是附加动作，任何异常都不能影响启动
            Log.w(TAG, "HouseKeeping: sweep skipped -> " + t);
        }
        return removed;
    }
}
