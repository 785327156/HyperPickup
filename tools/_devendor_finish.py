#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""HyperPickup 去厂商化补丁：删除 Honor/ColorOS/SystemDirectWriter/ArchiveClassProbe
的全部引用。每个替换断言恰好命中一次，否则中止且不写该文件。"""
import io, sys

def apply(path, pairs, ranges=None):
    with io.open(path, encoding='utf-8') as f:
        t = f.read()
    orig = t
    for i, (old, new) in enumerate(pairs):
        n = t.count(old)
        if n != 1:
            raise SystemExit(f"FAIL {path} pair#{i}: count={n}\n---\n{old[:160]}")
        t = t.replace(old, new)
    for i, (start, end) in enumerate(ranges or []):
        a = t.find(start)
        if a < 0 or t.count(start) != 1:
            raise SystemExit(f"FAIL {path} range#{i}: start not unique\n{start[:120]}")
        b = t.find(end, a)
        if b < 0:
            raise SystemExit(f"FAIL {path} range#{i}: end not found after start\n{end[:120]}")
        t = t[:a] + t[b:]
    if t != orig:
        with io.open(path, 'w', encoding='utf-8') as f:
            f.write(t)
        print(f"OK {path}: {len(pairs)} pairs, {len(ranges or [])} ranges")
    else:
        print(f"SKIP {path} (no change)")

S = 'app/src/com/github/hyperpickup/'
R = 'app/resources/META-INF/xposed/'

# ---------------- NotesBackend ----------------
apply(S+'NotesBackend.java', [
(r'''/**
 * 取件码写入后端（v2.7.0 多 ROM 支持，来自社区 ColorOS 适配的上游整合）：
 * 不同 ROM 的「待办」落在完全不同的 App 与私有库里，本类集中管理目标选择与各库的 SQL 模板：
 *
 *  - xiaomi       小米 HyperOS/MIUI：小米笔记 com.miui.notes → todo.db 的 todo 表，
 *                 置顶 = custom_sort_id = MAX+0x100000，标记完成 = is_finish=1。
 *  - coloros_todo ColorOS 16：日历「待办」存系统 CalendarProvider 的 tasks.db Tasks 表
 *                 （/data/data/com.android.providers.calendar/databases/tasks.db），
 *                 content=待办文本；完成 = 写 finish_time（completed 列不使用）。
 *                 注意 ColorOS 16 便签的待办已整体迁移至日历，便签 todo 表为遗留空表不可用；
 *                 官方任务接口 content://com.oplus.task 需平台签名权限，第三方无法调用 → 走 root 直写。
 *  - coloros_note ColorOS 便签置顶笔记（nearme_note.db rich_notes，top_time 置顶），
 *                 需要「便签笔记」而非「日历待办」时手动选用。
 *
 * 后端选择优先级：
 *  1) 用户手动指定（设置页「写入目标」→ SharedPreferences backend_override，模块 App 进程可读）；
 *  2) 自动识别（小米 ROM / 已装小米笔记 → xiaomi；否则 coloros_todo）。
 *  Hook 所在系统进程拿不到模块 SharedPreferences，兜底直写按 ROM 属性自动判定（propsBackend）。
 *
 * 真机侦察 2026-09（一加 9 Pro / ColorOS 16，docs/16-coloros-adaptation.md）：
 *  - tasks.db 字段约定取自日历 App 手动创建的样本：无提醒待办 sort_time≈create_time，
 *    mutators=com.coloros.calendar，create_package=com.coloros.calendar_&lt;ver&gt;_&lt;hash&gt;，timezone=UTC，
 *    完成只写 finish_time（completed 恒为 0）。
 *
 * 本类所有 SQL/路径构建均按「后端字符串」分派（*Of 系列），支持无 Context 调用——
 * 供 SystemDirectWriter（Hook 所在系统进程）在模块 App 被冻结时直写兜底。
 */''',
r'''/**
 * 取件码写入后端（本模块只适配小米 HyperOS / MIUI）：
 * 目标库是小米笔记 com.miui.notes → todo.db 的 todo 表，
 * 置顶 = custom_sort_id = MAX+0x100000，标记完成 = is_finish=1。
 *
 * 后端选择优先级：
 *  1) 用户手动指定（设置页「写入目标」→ SharedPreferences backend_override，模块 App 进程可读）；
 *  2) 默认 xiaomi。
 *
 * 本类所有 SQL/路径构建均按「后端字符串」分派（*Of 系列），支持无 Context 调用——
 * 供 Hook 所在系统进程读取配置快照。
 */'''),
(r'''    public static final String PKG_XIAOMI = "com.miui.notes";
    public static final String PKG_COLOROS_NOTE = "com.coloros.note";
    public static final String PKG_COLOROS_CALENDAR = "com.coloros.calendar";

    public static final String BACKEND_XIAOMI = "xiaomi";
    public static final String BACKEND_COLOROS_TODO = "coloros_todo";
    public static final String BACKEND_COLOROS_NOTE = "coloros_note";

    /**
     * 荣耀 MagicOS 的日历待办（v4.1.0）。
     *
     * <p><b>只登记「日历待办」一个后端</b>：荣耀的备忘录待办已经迁进日历
     * （与 ColorOS 16 同一个产品决策），而备忘录私有库的表结构没有真机样本，
     * 硬塞一个后端只会让用户在便签里找不到东西。等有样本再加，不提前占位。
     *
     * <p>这个后端的写入不走本类的 SQL 模板——它必须经 {@link HonorWriter}：
     * 先试 CalendarProvider，失败再按实际表结构拼 SQL。
     */
    public static final String BACKEND_HONOR_TODO = "honor_todo";
''',
r'''    public static final String PKG_XIAOMI = "com.miui.notes";

    public static final String BACKEND_XIAOMI = "xiaomi";
'''),
(r'''    /** 本机默认的待办后端（不看用户选择） */
    public static String systemDefaultTodo() {
        if (isMiuiRom()) return BACKEND_XIAOMI;
        if (Honor.isHonor()) return BACKEND_HONOR_TODO;
        return BACKEND_COLOROS_TODO;
    }''',
r'''    /** 本机默认的待办后端（不看用户选择） */
    public static String systemDefaultTodo() {
        return BACKEND_XIAOMI;
    }'''),
(r'''     * <p>用来向用户解释「系统待办为什么值得开着」：它写进的是系统级的库，
     * 会跟着这个账号同步到同账号的其他设备；而 App 内部的记录只在本机。
     * 小米是小米账号，ColorOS 是 OPPO 账号（HeyTap 云服务）。
     */
    public static String cloudAccountName() {
        if (isMiuiRom()) return "小米账号";
        if (Honor.isHonor()) return "荣耀账号";
        return "OPPO 账号";
    }''',
r'''     * 用来向用户解释「系统待办为什么值得开着」：它写进的是系统级的库，
     * 会跟着这个账号同步到同账号的其他设备；而 App 内部的记录只在本机。
     */
    public static String cloudAccountName() {
        return "小米账号";
    }'''),
(r'''     * 本机可选的「待办类」目标（不含小组件）。
     *
     * <p>小米只有小米笔记待办；ColorOS 有两个——日历待办与便签笔记。
     * 两个是各自独立的 SQLite 库、独立的 SQL，<b>可以同时写</b>，
     * 所以这里允许都勾上（要不要都写由用户决定）。
     */
    public static java.util.List<String> availableTodoTargets() {
        java.util.List<String> l = new java.util.ArrayList<>();
        if (isMiuiRom()) {
            l.add(BACKEND_XIAOMI);
        } else if (Honor.isHonor()) {
            l.add(BACKEND_HONOR_TODO);
        } else {
            l.add(BACKEND_COLOROS_TODO);
            l.add(BACKEND_COLOROS_NOTE);
        }
        return l;
    }''',
r'''     * 本机可选的「待办类」目标（不含小组件）。
     */
    public static java.util.List<String> availableTodoTargets() {
        java.util.List<String> l = new java.util.ArrayList<>();
        l.add(BACKEND_XIAOMI);
        return l;
    }'''),
(r'''            } else if (BACKEND_XIAOMI.equals(old) || BACKEND_COLOROS_TODO.equals(old)
                    || BACKEND_COLOROS_NOTE.equals(old) || BACKEND_HONOR_TODO.equals(old)) {''',
r'''            } else if (BACKEND_XIAOMI.equals(old)) {'''),
(r'''    /**
     * 无 Context 的后端判定（Hook 所在系统进程用）：纯 ROM 属性推断。
     * 小米 ROM → xiaomi；其余（ColorOS/OPPO 系）→ coloros_todo。
     */
    public static String propsBackend() {
        if (isMiuiRom()) return BACKEND_XIAOMI;
        if (Honor.isHonor()) return BACKEND_HONOR_TODO;
        return BACKEND_COLOROS_TODO;
    }''',
r'''    /**
     * 无 Context 的后端判定（Hook 所在系统进程用）。
     */
    public static String propsBackend() {
        return BACKEND_XIAOMI;
    }'''),
(r'''        if (BACKEND_WIDGET_ONLY.equals(b)) return RuntimePaths.PKG;   // 旧值：只写小组件时回本 App
        if (BACKEND_HONOR_TODO.equals(b)) return Honor.PKG_CALENDAR;
        if (BACKEND_COLOROS_NOTE.equals(b)) return PKG_COLOROS_NOTE;
        if (b != null && b.startsWith("coloros")) return PKG_COLOROS_CALENDAR;
        return PKG_XIAOMI;''',
r'''        if (BACKEND_WIDGET_ONLY.equals(b)) return RuntimePaths.PKG;   // 旧值：只写小组件时回本 App
        return PKG_XIAOMI;'''),
(r'''    public static String dbPathOf(String b) {
        if (BACKEND_HONOR_TODO.equals(b)) {
            // 真机侦察：荣耀的待办在独立的 task.db（calendar.db 是日历事件库）
            return Honor.DB_TASK;
        }
        if (BACKEND_COLOROS_NOTE.equals(b)) {
            return "/data/user/0/" + PKG_COLOROS_NOTE + "/databases/nearme_note.db";
        }
        if (BACKEND_COLOROS_TODO.equals(b)) {
            return "/data/user/0/com.android.providers.calendar/databases/tasks.db";
        }
        return "/data/user/0/" + PKG_XIAOMI + "/databases/todo.db";
    }''',
r'''    public static String dbPathOf(String b) {
        return "/data/user/0/" + PKG_XIAOMI + "/databases/todo.db";
    }'''),
(r'''    /** 写入前的自愈 chmod（su 子进程 DAC 特权补齐）。ColorOS 下以 root 直写无需放开 */''',
r'''    /** 写入前的自愈 chmod（su 子进程 DAC 特权补齐） */'''),
(r'''    /** 新增一条置顶待办/笔记。title 仅 coloros_note 用（列表标题），其余后端忽略 */
    public static String insertSql(Context ctx, String content, String title) {
        return insertSqlOf(detect(ctx), content, title);
    }

    public static String insertSqlOf(String b, String content, String title) {
        requireHonorWriter(b, "新增待办 SQL");
        String esc = TodoWriter.sqlEscapePub(content);
        String now = "(strftime('%s','now')*1000)";
        if (BACKEND_COLOROS_NOTE.equals(b)) {
            String t = TodoWriter.sqlEscapePub(title);
            String raw = TodoWriter.sqlEscapePub(
                    "<head><meta name=\"feature_list\" content=\"\"></head><div>" + content + "<br></div>");
            return "INSERT INTO rich_notes (local_id, global_id, text, raw_text, html_text, folder_id,"
                    + " timestamp, create_time, update_time, top_time, recycle_time, alarm_time, state, deleted,"
                    + " skin_id, skin_id_pre, recycle_time_pre, alarm_time_pre, extra, version, is_local, is_preset,"
                    + " from_package, web_notes, sysVersion, encrypted, encrypted_pre, encryptSysVersion,"
                    + " attachment_extra, summary_title, summary_content, summary_phone_name, summary_phone_number,"
                    + " summary_attachment, summary_attachment_size, summary_speech_flag, summary_speech_type,"
                    + " summary_show_icon, summary_note_type_flag, is_cover_paint_not_char_count, is_summary_edit,"
                    + " is_paint_pic, summary_version, all_attachment_file_name, attachment_lrc,"
                    + " sys_protocol_version, file_download_time)\nVALUES ("
                    + UUID_SQL + ", " + UUID_SQL + ", '" + esc + "', '" + raw + "', '',"
                    + " '00000000_0000_0000_0000_000000000000',"
                    + " " + now + ", " + now + ", " + now + ", " + now + ", 0, 0, 0, 0,"
                    + " 'color_skin_white', 'color_skin_white', 0, 0,"
                    + " '{\"encryptStatus\":-1,\"featureList\":[],\"moveOutFromPaintFolder\":0,\"pageResults\":[]}',"
                    + " 0, 1, 0, NULL, NULL, NULL, 0, 0, NULL, '[]',"
                    + " '" + t + "', '" + esc + "', '', '', '[]', 0, 0, 0, 0, 0, 0, 0, 0, 3, '', '', 0, 0);\n";
        }
        if (BACKEND_COLOROS_TODO.equals(b)) {
            // 日历待办：字段约定来自日历 App 亲手建的两条样本（无提醒快捷待办）
            return "INSERT INTO Tasks (local_id, global_id, local_global_id, dirty, content, allDay, star,"
                    + " mutators, create_package, create_time, update_time, sort_time, color, timezone,"
                    + " sys_version, force_reminder, canPartiallyUpdate, deleted)\nVALUES ("
                    + UUID_SQL + ", " + UUID_SQL + ", " + UUID_SQL + ", 1,"
                    + " '" + esc + "', 1, 0,"
                    + " 'com.coloros.calendar',"
                    + " 'com.coloros.calendar_10325_7e18a2f30df7f24934d856fca0ba721bc94c728898f30cccbbab398606c921ac',"
                    + " " + now + ", " + now + ", " + now + ", 2, 'UTC', 1, 0, 0, 0);\n";
        }
        return "INSERT INTO todo (content''',
r'''    /** 新增一条置顶待办 */
    public static String insertSql(Context ctx, String content, String title) {
        return insertSqlOf(detect(ctx), content, title);
    }

    public static String insertSqlOf(String b, String content, String title) {
        String esc = TodoWriter.sqlEscapePub(content);
        String now = "(strftime('%s','now')*1000)";
        return "INSERT INTO todo (content'''),
(r'''    public static String markDoneSqlOf(String b, String code) {
        requireHonorWriter(b, "标记完成 SQL");
        String pat = likeOf(code);
        if (BACKEND_COLOROS_NOTE.equals(b)) {
            return "UPDATE rich_notes SET text = text || '（已取件）',"
                    + " summary_content = summary_content || '（已取件）',"
                    + " top_time = 0, update_time = strftime('%s','now')*1000"
                    + " WHERE deleted = 0 AND text" + pat
                    + " AND text NOT LIKE '%已取件%';\n";
        }
        if (BACKEND_COLOROS_TODO.equals(b)) {
            return "UPDATE Tasks SET finish_time = strftime('%s','now')*1000,"
                    + " update_time = strftime('%s','now')*1000"
                    + " WHERE deleted = 0 AND finish_time IS NULL AND content" + pat + ";\n";
        }
        return "UPDATE todo SET is_finish=1''',
r'''    public static String markDoneSqlOf(String b, String code) {
        String pat = likeOf(code);
        return "UPDATE todo SET is_finish=1'''),
(r'''    public static String existsSqlOf(String b, String code) {
        requireHonorWriter(b, "去重查询");
        String pat = likeOf(code);
        if (BACKEND_COLOROS_TODO.equals(b)) {
            return "SELECT COUNT(*) FROM Tasks WHERE deleted=0 AND finish_time IS NULL"
                    + " AND content" + pat + ";";
        }
        if (BACKEND_COLOROS_NOTE.equals(b)) {
            return "SELECT COUNT(*) FROM rich_notes WHERE deleted=0 AND text" + pat
                    + " AND text NOT LIKE '%已取件%';";
        }
        return "SELECT COUNT(*) FROM todo WHERE is_finish=0 AND content" + pat + ";";
    }''',
r'''    public static String existsSqlOf(String b, String code) {
        String pat = likeOf(code);
        return "SELECT COUNT(*) FROM todo WHERE is_finish=0 AND content" + pat + ";";
    }'''),
(r'''    public static String selectContentSqlOf(String b, String code) {
        requireHonorWriter(b, "读取待办内容 SQL");
        String pat = likeOf(code);
        if (BACKEND_COLOROS_NOTE.equals(b)) {
            return "SELECT text FROM rich_notes WHERE deleted=0 AND text LIKE '取件码 %'"
                    + " AND text" + pat + " AND text NOT LIKE '%已取件%' LIMIT 1;";
        }
        if (BACKEND_COLOROS_TODO.equals(b)) {
            return "SELECT content FROM Tasks WHERE deleted=0 AND finish_time IS NULL"
                    + " AND content LIKE '取件码 %' AND content" + pat + " LIMIT 1;";
        }
        return "SELECT content FROM todo WHERE is_finish=0 AND content LIKE '取件码 %'"''',
r'''    public static String selectContentSqlOf(String b, String code) {
        String pat = likeOf(code);
        return "SELECT content FROM todo WHERE is_finish=0 AND content LIKE '取件码 %'"'''),
(r'''    public static String fillContentSqlOf(String b, String code, String newContent) {
        requireHonorWriter(b, "补写待办内容 SQL");
        String pat = likeOf(code);
        String esc = TodoWriter.sqlEscapePub(newContent);
        if (BACKEND_COLOROS_NOTE.equals(b)) {
            return "UPDATE rich_notes SET text='" + esc + "', summary_content='" + esc + "',"
                    + " update_time=strftime('%s','now')*1000"
                    + " WHERE deleted=0 AND text LIKE '取件码 %' AND text" + pat
                    + " AND text NOT LIKE '%已取件%';\n";
        }
        if (BACKEND_COLOROS_TODO.equals(b)) {
            return "UPDATE Tasks SET content='" + esc + "', update_time=strftime('%s','now')*1000"
                    + " WHERE deleted=0 AND finish_time IS NULL AND content LIKE '取件码 %'"
                    + " AND content" + pat + ";\n";
        }
        return "UPDATE todo SET content=''',
r'''    public static String fillContentSqlOf(String b, String code, String newContent) {
        String pat = likeOf(code);
        String esc = TodoWriter.sqlEscapePub(newContent);
        return "UPDATE todo SET content='''),
(r'''    public static String countProbeSqlOf(String b) {
        if (BACKEND_HONOR_TODO.equals(b)) {
            // 荣耀的表名不固定（Tasks / task / todo…），通用 count 探针给不出准确条数。
            // 体检里荣耀走 Diagnostics.checkHonorDb 单独探测，这里只是给「不该走到」的调用方
            // 一个不会误伤数据的只读语句。
            return "SELECT COUNT(*) FROM sqlite_master WHERE type='table';";
        }
        if (BACKEND_COLOROS_NOTE.equals(b)) return "SELECT COUNT(*) FROM rich_notes;";
        if (BACKEND_COLOROS_TODO.equals(b)) return "SELECT COUNT(*) FROM Tasks;";
        return "SELECT COUNT(*) FROM todo;";
    }''',
r'''    public static String countProbeSqlOf(String b) {
        return "SELECT COUNT(*) FROM todo;";
    }'''),
(r'''    /**
     * 荣耀后端的 SQL 必须由 {@link HonorWriter} 现场生成（它要先读表结构）。
     *
     * <p>这里刻意抛异常而不是返回空串：空串在 sqlite 里等价于「什么都没做但退出码 0」，
     * 会被上层当成写入成功——那正是最难查的一类故障（去重指纹已落盘、待办却不存在）。
     * 抛出来至少能在日志里一眼看到调用链。
     */
    private static void requireHonorWriter(String b, String what) {
        if (BACKEND_HONOR_TODO.equals(b)) {
            throw new IllegalStateException(
                    "honor_todo 的" + what + "必须经 HonorWriter 生成（需要先读表结构），"
                            + "不能走 NotesBackend 的静态模板");
        }
    }

    /** 体检文案用：目标 App 的通俗名 */
    public static String targetAppName(Context ctx) { return targetAppNameOf(detect(ctx)); }

    public static String targetAppNameOf(String b) {
        if (BACKEND_HONOR_TODO.equals(b)) {
            return "荣耀日历待办（" + Honor.PKG_CALENDAR_PROVIDER + "）";
        }
        if (BACKEND_COLOROS_NOTE.equals(b)) return "ColorOS 便签";
        if (BACKEND_COLOROS_TODO.equals(b)) return "日历待办（com.android.providers.calendar）";
        return "小米笔记";
    }

    /** SQL 内联 UUID v4（SQLite 表达式） */
    private static final String UUID_SQL =
            "lower(hex(randomblob(4))) || '-' || lower(hex(randomblob(2))) || '-4' ||"
                    + " substr(lower(hex(randomblob(2))),2) || '-' ||"
                    + " substr('89ab', abs(random()) % 4 + 1, 1) || substr(lower(hex(randomblob(2))),2) || '-' ||"
                    + " lower(hex(randomblob(6)))";

    private static boolean isMiuiRom() {
        try {
            Class<?> sp = Class.forName("android.os.SystemProperties");
            String miui = (String) sp.getMethod("get", String.class).invoke(null, "ro.miui.ui.version.name");
            String miOs = (String) sp.getMethod("get", String.class).invoke(null, "ro.mi.os.version.name");
            return (miui != null && !miui.isEmpty()) || (miOs != null && !miOs.isEmpty());
        } catch (Throwable t) {
            return false;
        }
    }
}''',
r'''    /** 体检文案用：目标 App 的通俗名 */
    public static String targetAppName(Context ctx) { return targetAppNameOf(detect(ctx)); }

    public static String targetAppNameOf(String b) {
        return "小米笔记";
    }
}'''),
])

# ---------------- TodoWriter ----------------
apply(S+'TodoWriter.java', [
(r''' * v2.7.0：目标库由 NotesBackend 决定（小米笔记 todo.db / ColorOS 日历 tasks.db / ColorOS 便签
 * nearme_note.db），置顶与完成算法随后端自动切换（多 ROM 支持）。''',
r''' * v2.7.0：目标库由 NotesBackend 决定（小米笔记 todo.db），置顶与完成算法随之切换。'''),
(r'''                if (NotesBackend.BACKEND_HONOR_TODO.equals(t)) {
                    if (HonorWriter.existsAlive(ctx, t, code)) return true;
                } else {
                    String out = runSqlForOutput(ctx, t, NotesBackend.existsSqlOf(t, code));
                    if (out != null && out.trim().matches("\\d+") && !out.trim().equals("0")) return true;
                }''',
r'''                String out = runSqlForOutput(ctx, t, NotesBackend.existsSqlOf(t, code));
                if (out != null && out.trim().matches("\\d+") && !out.trim().equals("0")) return true;'''),
(r'''     * 正常新取件码完全不经过这条路径。荣耀侧走 Provider 查询（不需要 su），
     * 其他 ROM 回落到原来那条只读 count 探针。''',
r'''     * 正常新取件码完全不经过这条路径。'''),
(r'''                if (NotesBackend.BACKEND_HONOR_TODO.equals(t)) {
                    // 荣耀走 Provider：HonorWriter 按实际表结构现场拼，不用这里的通用 SQL
                    HonorWriter.fillBlank(ctx, t, code, source, place);
                    continue;
                }
''', ''),
(r'''        String backend = NotesBackend.detect(ctx);
        if (NotesBackend.BACKEND_HONOR_TODO.equals(backend)) {
            return HonorWriter.write(ctx, backend, content, title);
        }
        String sql = ".timeout 5000\n" + NotesBackend.insertSql(ctx, content, title);''',
r'''        String backend = NotesBackend.detect(ctx);
        String sql = ".timeout 5000\n" + NotesBackend.insertSql(ctx, content, title);'''),
(r'''                // v4.1.0：荣耀后端的 SQL 要按实际表结构现场拼，不能取静态模板
                if (NotesBackend.BACKEND_HONOR_TODO.equals(t)) {
                    if (HonorWriter.markDone(ctx, t, code)) ok++;
                    continue;
                }
''', ''),
(r'''        // v4.1.0：荣耀侧先走 CalendarProvider、失败再按表结构直写，逻辑在 HonorWriter 里
        if (NotesBackend.BACKEND_HONOR_TODO.equals(backend)) {
            boolean ok = HonorWriter.write(ctx, backend, content, title);
            if (ok) lastWriteDiag = "OK（荣耀）" + HonorWriter.getLastDiag();
            else lastWriteDiag = "荣耀写入失败：" + HonorWriter.getLastDiag();
            return ok;
        }
''', ''),
(r'''     * （小米 todo 堆栈置顶 / ColorOS Tasks 直插 / ColorOS rich_notes top_time 置顶）''',
r'''     * （小米 todo 堆栈置顶）'''),
(r'''     * <p>多选之后不能只改一个库：用户勾了两个（ColorOS 日历 + 便签），
     * 只把日历标完成、便签还留着，会留下一条永远清不掉的旧待办。''',
r'''     * <p>多选之后不能只改一个库：只把一个目标标完成、另一个还留着，
     * 会留下一条永远清不掉的旧待办。'''),
])

# ---------------- SmsBridge ----------------
apply(S+'SmsBridge.java', [
(r'''        // Provider 调用失败时直接进入本地 su 直写兜底（默认关闭，见 SystemDirectWriter）。''',
r'''        // Provider 调用失败只记录日志，不降级（广播与直写兜底均已移除）。'''),
(r'''        } catch (Throwable t) {
            XposedEntry.log("EVENT provider dispatch err: " + t);
        }

        // v2.7.0：模块 App 转发失败（被 ColorOS 冻结 / 进程不可唤醒）→ 本进程内 su 直写兜底
        //（默认关闭；需在设置页开启并给系统进程授权 root，见 SystemDirectWriter）
        SystemDirectWriter.fallback(ctx, sender, body);
    }''',
r'''        } catch (Throwable t) {
            XposedEntry.log("EVENT provider dispatch err: " + t);
        }
    }'''),
])

# ---------------- Diagnostics ----------------
apply(S+'Diagnostics.java', [
(r'''            out.add(checkConfigLabels());                   // v4.0.2 第十轮：SELinux 标签
            // v4.0.3：只在 ColorOS / OPPO 系上加这一项。
            // 别的系统根本没有这个门禁类，给所有人显示只会多一条无关的红字。
            if (ColorOs.isColorOs()) {
                out.add(checkColorOsWake());
            }''',
r'''            out.add(checkConfigLabels());                   // v4.0.2 第十轮：SELinux 标签'''),
(r'''        String db = NotesBackend.dbPath(ctx);
        String backend = NotesBackend.detect(ctx);
        // v4.1.0：荣耀有 task.db / calendar.db 两个候选库，表名也不固定，
        // 通用分支的「一个路径 + 一个表名」模型套不上，单独一条探测。
        if (NotesBackend.BACKEND_HONOR_TODO.equals(backend)) {
            return checkHonorDb(ctx, backend);
        }
        String table = NotesBackend.BACKEND_COLOROS_TODO.equals(backend) ? "Tasks"
                : NotesBackend.BACKEND_COLOROS_NOTE.equals(backend) ? "rich_notes" : "todo";''',
r'''        String db = NotesBackend.dbPath(ctx);
        String backend = NotesBackend.detect(ctx);
        String table = "todo";'''),
(r'''        // v2.7.0：多 ROM 支持——ColorOS 版本与当前写入后端一并写入报告
        String oplus = prop("ro.build.version.oplusRom");
        if (oplus != null && !oplus.isEmpty()) sb.append("ColorOS: ").append(oplus).append("\n");
        // v4.1.0：荣耀（MagicOS）——版本号取自 ro.build.version.magic，老机型回落 EMUI
        if (Honor.isHonor()) {
            sb.append("荣耀: ").append(Honor.describe()).append("\n");
            sb.append("荣耀待办库: ").append(Honor.dbHint()).append("\n");
        }
        sb.append("写入后端: ")''',
r'''        sb.append("写入后端: ")'''),
(r'''            putIf(dev, "colorOs", prop("ro.build.version.oplusRom"));
            putIf(dev, "magicOs", Honor.isHonor() ? Honor.magicVersion() : "");
''', ''),
], ranges=[
(r'''    /**
     * ColorOS 的 Provider 唤醒门禁（v4.0.3，仅 ColorOS 显示）。''',
r'''    /** 从 ls -Z 的输出里取第一个标签，供提示用 */'''),
(r'''    /**
     * 荣耀专属体检项（v4.1.0）：把两个候选库的真实表/列写进报告。''',
r'''    /** 扫一遍常见的待办库路径（只读）。'''),
])

# ---------------- LauncherActivity ----------------
apply(S+'LauncherActivity.java', [
(r'''    private static final String KEY_SYS_DIRECT = "sys_direct_write";
''', ''),
(r'''    private UiKit.Switch notiSw, sdwSw, netSw, pickupNotifySw;''',
r'''    private UiKit.Switch notiSw, netSw, pickupNotifySw;'''),
(r'''    private LinearLayout sdwRow;
''', ''),
(r'''        // v4.1.0：荣耀侧优先用 CalendarProvider 写待办（这条路不需要 root），
        // 首次打开时问一次日历权限。用户拒绝也不影响后续的 root 直写路径，
        // 所以这里不拦、不提示、不重复弹。
        if (NotesBackend.BACKEND_HONOR_TODO.equals(NotesBackend.detect(this))) {
            Honor.requestCalendarPermission(this, 1002);
        }

''', ''),
(r'''        if (Honor.PKG_MMS.equals(pkg)) return "信息（荣耀）";
''', ''),
(r'''        if ("com.hihonor.home".equals(pkg)) return "系统桌面（荣耀）";
''', ''),
(r'''        if (NotesBackend.PKG_COLOROS_NOTE.equals(pkg)) return "ColorOS 便签";
''', ''),
(r'''     *   <li><b>系统待办</b>——小米笔记待办；ColorOS 是日历待办与便签（两个独立的库）</li>''',
r'''     *   <li><b>系统待办</b>——小米笔记待办</li>'''),
(r'''    private String todoLabel(String backend) {
        if (NotesBackend.BACKEND_XIAOMI.equals(backend)) return "小米笔记 待办";
        if (NotesBackend.BACKEND_HONOR_TODO.equals(backend)) return "荣耀日历 待办";
        if (NotesBackend.BACKEND_COLOROS_NOTE.equals(backend)) return "ColorOS 便签 笔记";
        return "ColorOS 日历 待办";
    }

    private String todoSub(String backend) {
        if (NotesBackend.BACKEND_XIAOMI.equals(backend)) return "写进小米笔记的待办列表";
        if (NotesBackend.BACKEND_HONOR_TODO.equals(backend)) return "写进日历的「待办」（MagicOS 默认，无需 root）";
        if (NotesBackend.BACKEND_COLOROS_NOTE.equals(backend)) return "在便签里建一条置顶笔记";
        return "写进日历的「待办」（ColorOS 16 默认）";
    }''',
r'''    private String todoLabel(String backend) {
        return "小米笔记 待办";
    }

    private String todoSub(String backend) {
        return "写进小米笔记的待办列表";
    }'''),
(r'''    private String shortName(String backend) {
        if (NotesBackend.BACKEND_XIAOMI.equals(backend)) return "小米笔记待办";
        if (NotesBackend.BACKEND_HONOR_TODO.equals(backend)) return "日历待办";
        if (NotesBackend.BACKEND_COLOROS_NOTE.equals(backend)) return "便签";
        return "日历待办";
    }''',
r'''    private String shortName(String backend) {
        return "小米笔记待办";
    }'''),
(r'''        if (NotesBackend.BACKEND_HONOR_TODO.equals(NotesBackend.detect(this))) {
            addSetupDivider(content);
            addSetupAction(content, R.drawable.ic_notebook, "日历权限",
                    "荣耀日历待办需要日历访问权限",
                    () -> Honor.requestCalendarPermission(this, 1002));
        }
''', ''),
], ranges=[
(r'''        // v4.3：「写入行为」分组在普通设备上是空的''',
r'''        // v4.5：「外观与更新」'''),
(r'''    private void onSdwToggle(boolean next) {''',
r'''    /**
     * 落点配置（v4.0.3 第二轮：待办 + 软件内部记录）。'''),
])

# ---------------- Repair ----------------
apply(S+'Repair.java', [
(r'''        String[] cands = Honor.isHonor()
                ? new String[]{Honor.PKG_MMS, "com.android.mms", "com.coloros.mms", "com.oplus.mms"}
                : new String[]{"com.android.mms", "com.coloros.mms", "com.oplus.mms", Honor.PKG_MMS};''',
r'''        String[] cands = new String[]{"com.android.mms"};'''),
])

# ---------------- CallerPolicy ----------------
apply(S+'CallerPolicy.java', [
(r'''     * 不同 ROM 的短信/电话实现包名不同，这里覆盖 AOSP、MIUI/HyperOS、ColorOS。
     */
    private static final Set<String> TRUSTED_SMS_PACKAGES = new HashSet<>(Arrays.asList(
            "com.android.mms",
            "com.miui.mms",
            "com.oplus.mms",
            "com.coloros.mms",
            "com.hihonor.mms",      // v4.1.0：荣耀「信息」（独立后的包名）
            "com.huawei.mms",       // 同源 EMUI 机型，一并放行
            "com.android.phone",
            "com.android.providers.telephony"
    ));''',
r'''     * 不同 ROM 的短信/电话实现包名不同，这里覆盖 AOSP、MIUI/HyperOS。
     */
    private static final Set<String> TRUSTED_SMS_PACKAGES = new HashSet<>(Arrays.asList(
            "com.android.mms",
            "com.miui.mms",
            "com.android.phone",
            "com.android.providers.telephony"
    ));'''),
])

# ---------------- XposedEntry ----------------
apply(S+'XposedEntry.java', [
(r'''            "com.miui.home", "com.hihonor.home", "com.android.launcher3",
            "com.google.android.apps.nexuslauncher", "com.coloros.launcher",
            "com.oppo.launcher", "com.bbk.launcher2", "com.sec.android.app.launcher"''',
r'''            "com.miui.home", "com.android.launcher3"'''),
(r'''        hookReceiverModern(runtime, cl, "com.oplus.mms.datamodel.SmsReceivedReceiver", "S11", false);
''', ''),
(r'''    static void hookHonorMmsModern(ModernHookRuntime runtime, ClassLoader cl) {
        if (!enter("HMMS")) return;
        int count = 0;
        for (int i = 0; i < Honor.MMS_RECEIVER_CANDIDATES.length; i++) {
            if (hookReceiverModern(runtime, cl, Honor.MMS_RECEIVER_CANDIDATES[i], "H" + i, true)) count++;
        }
        for (String name : new String[]{"com.android.mms.transaction.SmsReceiverService",
                "com.hihonor.mms.transaction.SmsReceiverService"}) {
            count += hookArguments(runtime, cl, name, "handleSmsMessage", "H-SVC", false);
        }
        log(runtime, Log.INFO, "HONOR modern mms hooks=" + count);
    }

''', ''),
])

# ---------------- ModernXposedEntry ----------------
apply(S+'ModernXposedEntry.java', [
(r'''        try { ModernColorOsProviderWake.install(runtime, loader); }
        catch (Throwable t) { runtime.log(Log.ERROR, "PICKUPDEBUG", "provider wake hook setup failed", t); }
''', ''),
(r'''            } else if (Honor.PKG_MMS.equals(pkg)) {
                XposedEntry.hookHonorMmsModern(runtime, loader);
''', ''),
])

# ---------------- WidgetA11yService / WidgetPlacement ----------------
apply(S+'WidgetA11yService.java', [
(r'''                "com.miui.home", "com.hihonor.home", "com.android.launcher3",
                "com.google.android.apps.nexuslauncher", "com.coloros.launcher",
                "com.oppo.launcher", "com.bbk.launcher2", "com.sec.android.app.launcher"}) {''',
r'''                "com.miui.home", "com.android.launcher3"}) {'''),
])
apply(S+'WidgetPlacement.java', [
(r'''            "com.miui.home",                        // 小米 / HyperOS
            "com.hihonor.home",                     // 荣耀
            "com.android.launcher3",                // AOSP
            "com.google.android.apps.nexuslauncher",// Pixel
            "com.coloros.launcher",                 // ColorOS
            "com.oppo.launcher",
            "com.bbk.launcher2",                    // vivo
            "com.sec.android.app.launcher"          // 三星''',
r'''            "com.miui.home",                        // 小米 / HyperOS
            "com.android.launcher3"                 // AOSP 通用回落'''),
])

# ---------------- ProcessSync ----------------
apply(S+'ProcessSync.java', [
(r''' * 本模块有三条写入通道跑在**不同的进程**里：
 *   1. 短信通道   —— 模块 App 进程（TodoProvider）
 *   2. 通知通道   —— system_server（NotiHook）
 *   3. 冻结兜底   —— com.android.providers.telephony（SystemDirectWriter）''',
r''' * 本模块有两条配置消费通道跑在**不同的进程**里：
 *   1. 短信通道   —— 模块 App 进程（TodoProvider）
 *   2. 通知通道   —— system_server（NotiHook）'''),
(r''' * （与 UserRules.syncToSystemProcess、SystemDirectWriter 开关标志同一套），''',
r''' * （与 UserRules.syncToSystemProcess 开关标志同一套），'''),
(r'''        /**
         * v3.1.0：写入目标后端。
         * 此前漏了这个字段，冻结兜底通道只能用 NotesBackend.propsBackend() 按 ROM 属性猜后端——
         * 用户手动把写入目标改成与 ROM 推断不同的那个（如 ColorOS 上选「ColorOS 便签」）时，
         * 主通道写 nearme_note.db、兜底通道却写 tasks.db，数据分裂在两个 App 里。
         * 空 = 让兜底通道按原逻辑推断。
         */
        public String backend = "";
        /**
         * v4.0.3：多选之后的待办目标，逗号分隔（可能 0~2 个）。
         *
         * <p>为什么不能只留 {@link #backend}：ColorOS 上用户可以同时勾「日历待办」
         * 和「便签笔记」，兜底通道只写一个就会漏掉另一个。
         * 空串 = 没有任何待办目标（详见 {@link #noTodo}）。
         */
        public String backends = "";
        /**
         * v4.0.3 第二轮：用户把系统待办全关了，只留「软件内部记录」。
         *
         * <p><b>必须有这个独立标记</b>：{@code backends} 空串既可能是
         * 「用户一个待办都没勾」，也可能是「老版本快照里没有这个字段」。
         * 只看空串会让兜底通道把前者当成后者，回落到 ROM 推断目标，
         * 于是用户明明关掉了待办，冻结兜底却在偷偷往里写。
         */
        public boolean noTodo;
''', ''),
(r'''            o.put("notiPkgs", notiPkgsOf(ctx));
            // v3.1.0：写入目标也进快照，保证主通道与冻结兜底通道写同一个库
            o.put("backend", sp.getString("backend_override", ""));
            // v4.0.3：多选目标（0~N 个）。空串表示「只写小组件」。
            StringBuilder bs = new StringBuilder();
            boolean noTodo = false;
            if (ctx != null) {
                for (String t : NotesBackend.todoTargets(ctx)) {
                    if (bs.length() > 0) bs.append(',');
                    bs.append(t);
                }
                noTodo = bs.length() == 0;
            }
            o.put("backends", bs.toString());
            // 空串有两种含义，必须单独标出来（见 State.noTodo 的说明）
            o.put("noTodo", noTodo);
            return o.toString();''',
r'''            o.put("notiPkgs", notiPkgsOf(ctx));
            return o.toString();'''),
(r'''            st.notiPkgs = o.optString("notiPkgs", "");
            st.backend = o.optString("backend", "");
            st.backends = o.optString("backends", "");
            st.noTodo = o.optBoolean("noTodo", false);''',
r'''            st.notiPkgs = o.optString("notiPkgs", "");'''),
])

# ---------------- 注释级清理 ----------------
apply(S+'PickupExtractor.java', [
(r'''系统进程（NotiHook / SystemDirectWriter）''', r'''系统进程（NotiHook）'''),
])
apply(S+'TodoProvider.java', [
(r'''本地库只在 App 进程使用，Hook/SystemDirectWriter 不引用 Room。''',
r'''本地库只在 App 进程使用，Hook 不引用 Room。'''),
])
apply(S+'UserRules.java', [
(r'''    /** 系统进程可读的同步副本（与 SystemDirectWriter 的标志文件同一模式）''',
r'''    /** 系统进程可读的同步副本（与开关标志文件同一模式）'''),
(r'''     * 与 SystemDirectWriter 开关标志同一套机制——已验证在真机上可靠工作''',
r'''     * 与开关标志文件同一套机制——已验证在真机上可靠工作'''),
(r'''    /** 系统进程侧加载（SystemDirectWriter / 通知 Hook 冷启动时调用） */''',
r'''    /** 系统进程侧加载（通知 Hook 冷启动时调用） */'''),
])
apply(S+'Notifier.java', [
(r''' * （v2.7.0：小米笔记 / ColorOS 日历 / ColorOS 便签，由 NotesBackend 当前后端决定）。''',
r''' * （v2.7.0：小米笔记待办，由 NotesBackend 决定）。'''),
])
apply(S+'NotiHook.java', [
(r'''            // 新系统（Android 16/17、ColorOS 17）改过参数个数，这个硬门槛会让整条''',
r'''            // 新系统（Android 16/17）改过参数个数，这个硬门槛会让整条'''),
])

# ---------------- Manifest / scope ----------------
apply('app/AndroidManifest.xml', [
(r'''    <!-- v4.2.1：取件提醒已移除，随之撤销 RECEIVE_BOOT_COMPLETED 与 SCHEDULE_EXACT_ALARM 两个权限 -->
    <!--
      v4.1.0：荣耀（MagicOS）侧写待办走 CalendarProvider，需要日历读写权限。
      授予后整条写入链路不碰 root；未授予则回落 su sqlite3 直写，
      所以这两个权限是「少一次 su」的优化，不是硬前提。
    -->
    <uses-permission android:name="android.permission.READ_CALENDAR" />
    <uses-permission android:name="android.permission.WRITE_CALENDAR" />

    <!-- v2.7.0：包可见性声明（Android 11+），保证后端探测能准确找到各 ROM 的目标 App -->
    <queries>
        <package android:name="com.coloros.note" />
        <package android:name="com.miui.notes" />''',
r'''    <!-- v4.2.1：取件提醒已移除，随之撤销 RECEIVE_BOOT_COMPLETED 与 SCHEDULE_EXACT_ALARM 两个权限 -->

    <!-- v2.7.0：包可见性声明（Android 11+），保证后端探测能准确找到目标 App -->
    <queries>
        <package android:name="com.miui.notes" />'''),
(r'''        <!-- v4.1.0：荣耀侧的目标 App（日历待办写入、信息抓取、备忘录诊断） -->
        <package android:name="com.hihonor.calendar" />
        <package android:name="com.hihonor.mms" />
        <package android:name="com.hihonor.notepad" />

''', ''),
])
apply(R+'scope.list', [
(r'''# 不含小米笔记 / ColorOS 便签：写待办走 root 直写它们的库，模块从不 Hook 这两个 App。
system
com.android.phone
com.miui.home
com.miui.personalassistant
com.android.mms
com.hihonor.mms
com.android.providers.telephony''',
r'''# 不含小米笔记：写待办走 root 直写它的库，模块从不 Hook 小米笔记。
system
com.android.phone
com.miui.home
com.miui.personalassistant
com.android.mms
com.android.providers.telephony'''),
])
apply('app/resources/../..//assets_placeholder', [], ranges=None) if False else None
print("ALL PATCHES APPLIED")
