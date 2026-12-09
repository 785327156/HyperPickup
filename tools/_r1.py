import io, sys

P = "/workspace/work/Xiaomi-HyperOs-pickup-code-grabber/app/src/com/github/hyperpickup/ChainTestActivity.java"
s = io.open(P, encoding="utf-8").read()
orig = len(s)

def rep(old, new, tag, count=1):
    global s
    c = s.count(old)
    if c != count:
        print("FAIL [%s]: count=%d" % (tag, c)); sys.exit(1)
    s = s.replace(old, new, count)
    print("  ok [%s]" % tag)

# ============================================================
# 1. 判定逻辑：区分「仅存本机」与真正失败
# ============================================================
rep('''        } else if (wrote.isEmpty()) {
            String diag = TodoWriter.getLastWriteDiag();
            if (diag.length() > 160) diag = diag.substring(0, 160) + "…";
            title = "写入未成功";
            msg = "解析出了取件码，但写入这步没通过。\\n\\n可能原因：\\n" + diag
                    + "\\n\\n可回主界面点「规则 → 排查问题向导」按向导定位。"
                    + BLIND_SPOT_NOTE;
        } else {''',
'''        } else if (wrote.isEmpty() && !noTodoTarget) {
            // 只有「确实有系统待办目标」时，wrote 为空才算写入失败。
            //
            // 0.18.0 修：此前没判 noTodoTarget，导致「写入目标 = 仅存本机」的用户
            // 永远看到「写入未成功」+「尚未执行过写库操作（还没有收到取件短信/跑过一键测试）」。
            // 根因是那种模式下 TodoWriter.handle() 走 noTodo 分支：
            //   ok = true（记录已进本地库）、但完全不调用 runSqlForOutput，
            //   所以 lastWriteDiag 永远停在初始值，且 Provider 返回的 result 为空。
            // 结果是「写入其实成功了，界面却报失败，还给了一条答非所问的诊断」。
            String diag = TodoWriter.getLastWriteDiag();
            if (diag.length() > 160) diag = diag.substring(0, 160) + "…";
            title = "写入未成功";
            msg = "解析出了取件码，但写入这步没通过。\\n\\n可能原因：\\n" + diag
                    + "\\n\\n可回主界面点「规则 → 排查问题向导」按向导定位。"
                    + BLIND_SPOT_NOTE;
        } else if (wrote.isEmpty()) {''',
"1 判定逻辑")

# ============================================================
# 2. 新增「仅存本机」的成功分支
# ============================================================
rep('''        } else {
            title = "全链路已跑通";''',
'''        } else if (wrote.isEmpty()) {
            // 仅存本机：写入成功，但没有系统待办，所以 wrote 为空。
            title = "全链路已跑通（仅存本机）";
            msg = "解析：通过　识别：通过　写入：通过　去重：通过　通知：通过\\n\\n"
                    + "这条已记进 App 的「待取」和小组件 —— "
                    + "你的写入目标是「仅存本机」，所以系统待办里不会有它，这是设置的结果，不是失败。\\n\\n"
                    + "想看它落进系统待办？到「设置 → 工具 → 写入目标」勾一个小米笔记待办再测。"
                    + BLIND_SPOT_NOTE;
        } else {
            title = "全链路已跑通";''',
"2 仅存本机成功分支")

# ============================================================
# 3. 前置：算 noTodoTarget
# ============================================================
rep('''        boolean dedupHit = dedup != null && !dedup.trim().isEmpty();''',
'''        boolean dedupHit = dedup != null && !dedup.trim().isEmpty();
        // 0.18.0：有没有勾系统待办目标。为 false 时 wrote 为空属正常（仅存本机）。
        boolean noTodoTarget;
        try {
            noTodoTarget = NotesBackend.todoTargets(this).isEmpty();
        } catch (Throwable t) {
            noTodoTarget = false;
        }''',
"3 noTodoTarget")

io.open(P, "w", encoding="utf-8").write(s)
print("\n完成：%d -> %d" % (orig, len(s)))
