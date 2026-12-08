package com.github.hyperpickup;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.widget.Toast;

/**
 * 通知动作的受控入口（4.0 Stage 0）。
 *
 * 旧实现把 "copy" / "done" 两个 extra 直接交给 exported 的 LauncherActivity：
 * 任意 App 都能 startActivity 并传 done=<code>，触发 root SQL 把用户待办标记完成。
 *
 * 现在：
 *  - 本 Activity exported=false，只能由本 App 的 PendingIntent 启动；
 *  - copy（v4.5.0 起只打开，不再写剪贴板）：点通知只是打开目标待办 App 看码；
 *  - done：校验码形 → 后台执行标记 → 提示结果 → 打开目标 App；
 *  - LauncherActivity 不再读取这两个 extra。
 */
public class NotificationActionActivity extends Activity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Intent intent = getIntent();
        if (intent == null) {
            finish();
            return;
        }
        String copy = intent.getStringExtra("copy");
        if (copy != null && !copy.trim().isEmpty()) {
            openTargetAndFinish(copy.trim());
            return;
        }
        String done = intent.getStringExtra("done");
        if (done != null && !done.trim().isEmpty()) {
            handleDone(done.trim());
            return;
        }
        finish();
    }

    /**
     * 点通知本体：只打开目标待办 App，**不再复制到剪贴板**。
     *
     * <p>v4.5.0（用户要求「去除点击取件码后复制取件码的功能」）：
     * 通知弹出来就改剪贴板，很容易把用户正在输入的内容冲掉；
     * 需要复制时，到 App 的包裹档案里用「复制」按钮。
     */
    /**
     * 0.9.0（P2-2）：这个方法名叫 copy，但 0.7.0 起就不再写剪贴板了，
     * 只负责「打开目标应用并结束自己」。名字留着会让后来维护的人误以为
     * 通知点击会隐式复制取件码（那正是被用户否掉的行为）。
     */
    private void openTargetAndFinish(String codes) {
        openTarget();
        finish();
    }

    private void handleDone(String code) {
        boolean valid = code.length() <= 20
                && code.indexOf('-') > 0
                && code.matches("[A-Za-z0-9-]+");
        if (!valid) {
            Toast.makeText(this, "无效的取件码", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        PickupActions.markDoneByCode(this, code, (localChanged, backendRc) -> {
            String msg;
            if (localChanged == -2) {
                msg = "发现多个同码包裹记录，请进入助手选择具体记录";
            } else if (localChanged < 0 && backendRc != 0) {
                msg = "标记失败";
            } else if (localChanged == 0) {
                msg = "已标记取件，但助手内记录未能移除：" + code;
            } else if (backendRc == 0) {
                msg = "已取件，取件码已从助手移除：" + code;
            } else {
                msg = "取件码已从助手移除，系统待办同步失败";
            }
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
            // 0.11.1：只留「软件内部记录」时没有待办可同步，不该再弹重试。
            // （现在 markBackend 对「无目标」返回 0，这里本就进不来；条件是双保险，
            //  防止将来有人把返回值改回去又忘了这里。）
            if (localChanged > 0 && backendRc != 0 && hasSystemTodo()) {
                new AlertDialog.Builder(this)
                        .setTitle("系统待办尚未同步")
                        .setMessage("取件码已从助手移除；可重试同步系统待办。")
                        .setPositiveButton("重试", (d, w) -> PickupActions.retryBackend(
                                this, code, rc -> Toast.makeText(this,
                                        rc == 0 ? "系统待办已同步" : "仍未同步，请稍后重试",
                                        Toast.LENGTH_LONG).show()))
                        .setNegativeButton("稍后", null)
                        .show();
            }
            if (localChanged == -2) {
                new AlertDialog.Builder(this)
                        .setTitle("有多个同码记录")
                        .setMessage("请打开HyperPickup，在列表中选择要标记的具体记录。")
                        .setPositiveButton("打开助手", (d, w) -> openTarget())
                        .setNegativeButton("稍后", null)
                        .setOnDismissListener(d -> finish())
                        .show();
            } else {
                // 0.11.1：只有真的配了系统待办才跳过去。
                // 只留「软件内部记录」时，backendRc 现在也是 0（无需同步），
                // 但根本没有待办 App 可看，跳过去只会打开本 App 自己。
                if (backendRc == 0 && hasSystemTodo()) openTarget();
                finish();
            }
        });
    }

    /** 是否配了系统待办（只留内部记录时为 false）。 */
    private boolean hasSystemTodo() {
        try {
            return !NotesBackend.todoTargets(this).isEmpty();
        } catch (Throwable t) {
            return false;
        }
    }

    private void openTarget() {
        try {
            // 0.11.1：targetPkg() 在没配待办时返回本 App 包名，
            // 直接跳会变成「自己打开自己」，这里挡掉。
            String pkg = NotesBackend.targetPkg(this);
            if (getPackageName().equals(pkg)) return;
            Intent notes = getPackageManager().getLaunchIntentForPackage(pkg);
            if (notes != null) {
                notes.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(notes);
            }
        } catch (Throwable ignored) {
        }
    }
}
