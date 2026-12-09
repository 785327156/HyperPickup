import io, sys

P = "/workspace/work/Xiaomi-HyperOs-pickup-code-grabber/app/src/com/github/hyperpickup/PickupWidgetProvider.java"
s = io.open(P, encoding="utf-8").read()
orig = len(s)

def rep(old, new, tag, count=1):
    global s
    c = s.count(old)
    if c != count:
        print("FAIL [%s]: count=%d" % (tag, c)); sys.exit(1)
    s = s.replace(old, new, count)
    print("  ok [%s]" % tag)

# 1. doRefresh 桌面分支：收集全部桌面规格
rep('''                    if (negative) {
                        ids = collectNegativeIds(app, manager);
                    } else {
                        ids = manager.getAppWidgetIds(
                                new ComponentName(app, PickupWidgetProvider.class));
                    }''',
'''                    if (negative) {
                        ids = collectNegativeIds(app, manager);
                    } else {
                        ids = collectDesktopIds(app, manager);
                    }''',
"1 doRefresh 桌面分支")

# 2. 新增 collectDesktopIds
rep('''    /**
     * 0.18.0：收集全部负一屏档位的 widget id。''',
'''    /**
     * 0.18.0：收集全部桌面规格的 widget id。
     *
     * <p>HyperOS 桌面不读 {@code minResize/maxResize}，只按 provider 的
     * {@code minHeight} 给固定格子，所以「让用户能选大一点」只能靠多注册
     * provider（{@code DesktopRows3/4/5WidgetProvider}）。
     * 刷新时必须把它们全部收集，否则新规格永远停在旧内容上。
     */
    private static int[] collectDesktopIds(Context app, AppWidgetManager manager) {
        java.util.List<Integer> all = new java.util.ArrayList<>();
        Class<?>[] classes = {
                PickupWidgetProvider.class,
                DesktopRows3WidgetProvider.class,
                DesktopRows4WidgetProvider.class,
                DesktopRows5WidgetProvider.class,
        };
        for (Class<?> c : classes) {
            try {
                for (int id : manager.getAppWidgetIds(new ComponentName(app, c))) {
                    all.add(id);
                }
            } catch (Throwable t) {
                Log.w(TAG, "desktop ids failed for " + c.getSimpleName() + ": " + t);
            }
        }
        int[] out = new int[all.size()];
        for (int i = 0; i < out.length; i++) out[i] = all.get(i);
        return out;
    }

    /**
     * 0.18.0：收集全部负一屏档位的 widget id。''',
"2 collectDesktopIds")

io.open(P, "w", encoding="utf-8").write(s)
print("\n完成：%d -> %d" % (orig, len(s)))
