import io, sys

P = "/workspace/work/Xiaomi-HyperOs-pickup-code-grabber/app/src/com/github/hyperpickup/WidgetPrefs.java"
s = io.open(P, encoding="utf-8").read()
orig = len(s)

def rep(old, new, tag, count=1):
    global s
    c = s.count(old)
    if c != count:
        print("FAIL [%s]: count=%d" % (tag, c)); sys.exit(1)
    s = s.replace(old, new, count)
    print("  ok [%s]" % tag)

# 1. 常量 + key
rep('''    private static final String KEY_SHOW_MODE = "show_mode";''',
'''    private static final String KEY_SHOW_MODE = "show_mode";

    /**
     * 0.18.0：用户指定的显示行数；0 = 跟随组件格子高度（默认）。
     *
     * <h3>为什么需要这个</h3>
     * HyperOS 桌面与负一屏都不按 {@code minHeight} 分配格子，只给固定尺寸
     * （实测负一屏 143dp、桌面 188dp，min==max 区间退化）。
     * 多注册 provider 想「让用户选大一点的组件」已经验证无效
     * —— 系统把多个 provider 映射到同一尺寸，外观完全一样。
     *
     * <h3>这个开关能做什么、不能做什么</h3>
     * <b>不能</b>改组件在桌面上的外框大小 —— Android 没有这种 API，
     * 占几个格子完全由桌面决定，App 只能读 {@code OPTION_APPWIDGET_MIN_HEIGHT}。
     * <b>能</b>在固定的外框里塞更多行：把行高压到 {@code (可用高度/行数)}，
     * 代价是字变小。行高有下限 {@link #ROW_DP_MIN}，压不下去就少显示一行。
     */
    private static final String KEY_ROWS = "widget_rows";
    /** 可选的固定行数档位（0 = 自动）。 */
    public static final int[] ROW_OPTIONS = {0, 2, 3, 4, 5, 6, 8};
    /** 压缩行高时的下限：再低字就看不清了。 */
    public static final int ROW_DP_MIN = 26;''',
"1 KEY_ROWS + ROW_OPTIONS")

# 2. 读写方法（插在 showPlace 之后）
rep('''    /** 是否显示取件地点（默认显示）。 */''',
'''    /** 0.18.0：用户指定的行数；0 = 跟随格子高度。 */
    public static int rowsMode(Context ctx) {
        int v = prefs(ctx).getInt(KEY_ROWS, 0);
        for (int opt : ROW_OPTIONS) if (opt == v) return v;
        return 0;
    }

    public static void setRowsMode(Context ctx, int rows) {
        int v = 0;
        for (int opt : ROW_OPTIONS) if (opt == rows) v = opt;
        prefs(ctx).edit().putInt(KEY_ROWS, v).apply();
    }

    /** 行数选项的显示文案。 */
    public static String rowsLabel(int rows) {
        return rows <= 0 ? "自动（跟随组件大小）" : rows + " 行";
    }

    /** 是否显示取件地点（默认显示）。 */''',
"2 rowsMode 读写")

io.open(P, "w", encoding="utf-8").write(s)
print("\n完成：%d -> %d" % (orig, len(s)))
