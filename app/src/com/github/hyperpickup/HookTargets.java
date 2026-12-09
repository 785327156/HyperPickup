package com.github.hyperpickup;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Hook 目标的唯一事实源（0.8.7）。
 *
 * <p><b>为什么要有这个类</b>：0.8.6 之前「哪些 App 算 Hook 目标」散在四处，
 * 且口径不一致——
 * <ul>
 *   <li>{@code ModernXposedEntry.dispatchPackage()} 里是一串 if/else 硬编码包名；
 *   <li>{@link Repair#scopeRequired} 里另有一份必需作用域清单（桌面、负一屏都不算必需）；
 *   <li>{@link Diagnostics} 又按自己的判断核对作用域与注入；
 *   <li>{@link ScopeRequester} 里还有第三份写死的 6 项。
 * </ul>
 * 结果是用户关了某项也不知道关的是哪一层，界面上的「生效 / 未生效」还各说各话。
 *
 * <p><b>现在的规则</b>：
 * <ol>
 *   <li>内置 6 项目标只在这里定义一次，其余地方一律从这里取；
 *   <li>用户可以逐项开关（关闭 = 不装 Hook、不请求作用域、不校验它）；
 *   <li>用户可以追加自定义包名，追加项落地为 {@value #KIND_CUSTOM} 目标，
 *       默认只参与「作用域请求 + 注入校验」，不会凭空装不存在的 Hook；
 *   <li>Hook 进程（system_server / 短信 / 负一屏等）读不到 SharedPreferences，
 *       所以配置随 {@link ProcessSync} 的快照一起下发，见 {@link #targetsForHook()}。
 * </ol>
 *
 * <p><b>依赖关系</b>：短信 App、短信存储都依赖电话进程里的监听，
 * 关掉「电话/短信监听」时它们会一起停用，并在设置页标灰。
 */
public final class HookTargets {

    private static final String TAG = "PICKUPDEBUG";
    private static final String PREFS = "hook_targets";

    /** 目标类型：决定 dispatchPackage 装哪套 Hook。 */
    static final String KIND_FRAMEWORK = "framework";   // system_server 里的电话/短信/通知监听
    static final String KIND_PHONE = "phone";           // 电话进程
    static final String KIND_SMS_APP = "sms_app";       // 短信 App
    static final String KIND_SMS_PROVIDER = "sms_provider"; // 短信存储
    static final String KIND_LAUNCHER = "launcher";     // 桌面（读组件真实像素，仅供参考）
    static final String KIND_NEGATIVE = "negative";     // 负一屏（组件接入）
    static final String KIND_CUSTOM = "custom";         // 用户追加的包名

    /** 一个 Hook 目标。 */
    public static final class Target {
        public final String pkg;
        public final String kind;
        public final String name;
        public final String desc;
        /** 关键功能：关闭会直接影响取件链路。 */
        public final boolean essential;
        /** 依赖的包名（被依赖项关闭时本项一起停用）。 */
        public final String dependsOn;

        Target(String pkg, String kind, String name, String desc, boolean essential, String dependsOn) {
            this.pkg = pkg;
            this.kind = kind;
            this.name = name;
            this.desc = desc;
            this.essential = essential;
            this.dependsOn = dependsOn;
        }

        @Override public String toString() {
            return pkg + "(" + kind + ")";
        }
    }

    /** 内置清单：顺序即设置页展示顺序。 */
    private static final Target[] BUILTIN = new Target[]{
            new Target("system", KIND_FRAMEWORK, "系统框架",
                    "短信监听与通知提取都在这里，关掉等于完全停用", true, null),
            new Target("com.android.phone", KIND_PHONE, "电话（Telephony）",
                    "短信到达的主通道之一", true, null),
            new Target("com.android.mms", KIND_SMS_APP, "短信 App",
                    "发送短信后同步；关掉后仅剩系统框架一路", false, "system"),
            new Target("com.android.providers.telephony", KIND_SMS_PROVIDER, "短信存储",
                    "短信库兜底通道；关掉后冻结场景可能漏抓", false, "system"),
            new Target("com.miui.personalassistant", KIND_NEGATIVE, "负一屏（智能助手）",
                    "让负一屏可以添加本模块组件", false, null),
            // 0.18.5：「系统桌面」已从内置清单移除，不再出现在作用域推荐里。
            //
            // 为什么删：本机实测 LSPosed 不向 com.miui.home 加载本模块 ——
            // 模块日志里出现的进程只有 system / com.android.phone / com.android.mms /
            // com.miui.personalassistant 四个，com.miui.home 一次都没有；
            // 桌面私有目录的 pickup_widget_rect.txt 与 App 侧的 a11y_widget_rect.txt
            // 都不存在，说明探针和无障碍替代通道都没有产出。
            //
            // 它唯一的作用是「读组件真实像素矩形让预览 1:1」，取不到时本来就会
            // 退回「格子 = 屏幕宽 ÷ 列数」换算（误差 1~2px）。既然从来取不到，
            // 留在推荐清单里只会让用户以为必须勾、勾了又没效果。
            //
            // 代码路径保留：XposedEntry.isLauncherModern() / LauncherProbe /
            // WidgetA11yService 都没动。若以后某个 ROM 上桌面注入能生效，
            // 用户仍可通过「自定义 Hook 目标」手动加 com.miui.home。
    };

    private HookTargets() { }

    // ==================== 读取（App 进程用自己的 SharedPreferences） ====================

    /** 内置清单（不可变，拷贝返回防止调用方改到） */
    public static List<Target> builtin() {
        List<Target> list = new ArrayList<>();
        for (Target t : BUILTIN) list.add(t);
        return list;
    }

    public static Target builtinOf(String pkg) {
        for (Target t : BUILTIN) if (t.pkg.equals(pkg)) return t;
        return null;
    }

    /** 用户追加的包名（可能为空） */
    public static List<String> custom(Context ctx) {
        List<String> out = new ArrayList<>();
        if (ctx == null) return out;
        try {
            String raw = sp(ctx).getString("custom", "");
            if (raw == null || raw.trim().isEmpty()) return out;
            for (String p : raw.split("[,，\\s]+")) {
                String t = p.trim();
                if (t.isEmpty() || out.contains(t)) continue;
                out.add(t);
            }
        } catch (Throwable t) {
            Log.w(TAG, "HookTargets.custom failed: " + t);
        }
        return out;
    }

    /** 全部已知目标 = 内置 + 用户追加 */
    public static List<Target> all(Context ctx) {
        List<Target> list = builtin();
        for (String p : custom(ctx)) {
            if (builtinOf(p) != null) continue;   // 与内置重复的不再追加
            list.add(new Target(p, KIND_CUSTOM, p, "自定义包名", false, null));
        }
        return list;
    }

    // ==================== 开关 ====================

    /** 是否启用（未设置过 = 内置项默认开、自定义项默认开）。 */
    public static boolean isEnabled(Context ctx, String pkg) {
        if (ctx == null) return true;
        try {
            return sp(ctx).getBoolean("on." + pkg, true);
        } catch (Throwable t) {
            return true;
        }
    }

    /**
     * 设开关。关闭「系统框架」时一并关掉依赖它的短信 App / 短信存储，
     * 否则会出现「依赖项开着、上游关了」的半死状态。
     */
    public static void setEnabled(Context ctx, String pkg, boolean on) {
        if (ctx == null || pkg == null) return;
        SharedPreferences sp = sp(ctx);
        SharedPreferences.Editor e = sp.edit();
        e.putBoolean("on." + pkg, on);
        for (Target t : BUILTIN) {
            if (t.dependsOn == null || !t.dependsOn.equals(pkg)) continue;
            if (!on) {
                if (isEnabled(ctx, t.pkg)) {
                    e.putBoolean("on." + t.pkg, false);
                    // 记下「是被上游连带关的」，开回上游时只恢复这些，
                    // 不碰用户自己主动关掉的项。
                    e.putBoolean("autooff." + t.pkg, true);
                }
            } else if (sp.getBoolean("autooff." + t.pkg, false)) {
                e.putBoolean("on." + t.pkg, true);
                e.remove("autooff." + t.pkg);
            }
        }
        e.apply();
    }

    /** 追加一个自定义包名；返回 false 表示格式不合法或已存在。 */
    public static boolean addCustom(Context ctx, String pkg) {
        if (ctx == null || pkg == null) return false;
        String p = pkg.trim();
        if (!isValidPackageName(p)) return false;
        if (builtinOf(p) != null) return false;
        List<String> cur = custom(ctx);
        if (cur.contains(p)) return false;
        cur.add(p);
        sp(ctx).edit().putString("custom", join(cur, ",")).apply();
        return true;
    }

    public static boolean removeCustom(Context ctx, String pkg) {
        if (ctx == null || pkg == null) return false;
        List<String> cur = custom(ctx);
        if (!cur.remove(pkg.trim())) return false;
        SharedPreferences.Editor e = sp(ctx).edit().putString("custom", join(cur, ","));
        e.remove("on." + pkg.trim());
        e.apply();
        return true;
    }

    /** 恢复默认：清掉全部开关与自定义项。 */
    public static void resetDefaults(Context ctx) {
        if (ctx == null) return;
        sp(ctx).edit().clear().apply();
    }

    /**
     * 「改了但要重启才算数」标记。开关写进快照只影响下一次注入，
     * 已装好的 Hook 不会自己卸掉，所以 UI 必须能说清「现在还没生效」。
     */
    public static void setNeedsReboot(Context ctx, boolean on) {
        if (ctx == null) return;
        sp(ctx).edit().putBoolean("needs_reboot", on).apply();
    }

    public static boolean needsReboot(Context ctx) {
        if (ctx == null) return false;
        try {
            return sp(ctx).getBoolean("needs_reboot", false);
        } catch (Throwable t) {
            return false;
        }
    }

    /** 包名合法性：两段以上、每段字母数字下划线、不能以数字开头。 */
    public static boolean isValidPackageName(String pkg) {
        if (pkg == null) return false;
        String p = pkg.trim();
        if (p.isEmpty() || p.length() > 200) return false;
        if (!p.matches("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")) return false;
        if (p.equals(RuntimePaths.PKG)) return false;
        return !FORBIDDEN.contains(p);
    }

    /**
     * 已知会反噬的包名（按系统角色判，不按品牌列黑名单）。
     *
     * <p>App 侧自己并不直接给这些进程喂数据（都走 process sync + NotiRelay + AppWidget host），
     * 但它们一旦被勾进作用域并在下一次开机注入，Xposed 链和远端补全链就会指向自己/系统 UI，
     * 形成一个闭环：补全 → 弹窗 → 更好的补全，写错一条规则就会持续触发。
     * 因此允许填，但落到自定义项上必须显式标出代价。
     */
    public static final Set<String> FORBIDDEN;
    static {
        Set<String> s = new LinkedHashSet<>();
        s.add("android");                         // system_server 本体：在框架里再调 sendTextMessage/写入通知
        s.add("system");
        s.add("com.android.systemui");            // 通知/悬浮窗宿主
        s.add("com.android.shell");
        s.add("com.android.settings");
        FORBIDDEN = java.util.Collections.unmodifiableSet(s);
    }

    /** 对用户的自定义项判定：能不能加、加了会不会反噬、装没装。 */
    static final class Verdict {
        static final int OK = 0;
        static final int BAD_FORMAT = 1;
        static final int SELF = 2;
        static final int FORBIDDEN = 3;
        static final int DUPLICATE = 4;
        static final int NOT_INSTALLED = 5;
        static final int LIMIT = 6;

        static String message(int code, String pkg) {
            switch (code) {
                case BAD_FORMAT: return "包名格式不对：至少要两段，如 com.example.app";
                case SELF:        return "不能把本模块自己加进作用域（本进程不需要注入）";
                case FORBIDDEN:   return pkg + " 是系统框架/系统 UI，注入它之后补全链会指回自己："
                        + "识别到码 → 写入 → 再触发识别。手动确认后才加。";
                case DUPLICATE:   return "已在列表里";
                case NOT_INSTALLED: return pkg + " 这台机器上没装：加了也不会有任何效果";
                case LIMIT:       return "自定义项已到上限 " + MAX_CUSTOM;
                default:          return "";
            }
        }
    }

    public static final int MAX_CUSTOM = 32;

    /**
     * 选项 C / D 的交集实现：任意包名都接受，但只做格式校验；已安装与否只是提示，
     * 不当阻塞。刻意分成 step1（格式）与 step2（落地）两步，UI 才能在
     * NOT_INSTALLED / FORBIDDEN 上停下来要一次确认。
     */
    public static int precheck(Context ctx, String pkg) {
        if (pkg == null) return Verdict.BAD_FORMAT;
        String p = pkg.trim();
        if (p.equals(RuntimePaths.PKG)) return Verdict.SELF;
        if (!isValidPackageName(p)) return Verdict.BAD_FORMAT;
        if (builtinOf(p) != null || custom(ctx).contains(p)) return Verdict.DUPLICATE;
        if (custom(ctx).size() >= MAX_CUSTOM) return Verdict.LIMIT;
        if (FORBIDDEN.contains(p)) return Verdict.FORBIDDEN;
        if (!Installed.has(ctx, p)) return Verdict.NOT_INSTALLED;
        return Verdict.OK;
    }

    /** 已安装应用清单，按名称排序，给「选应用」用（选项 D 的数据源）。 */
    public static List<Target> installedTargets(Context ctx) {
        List<Target> out = new ArrayList<>();
        if (ctx == null) return out;
        try {
            android.content.pm.PackageManager pm = ctx.getPackageManager();
            java.util.List<android.content.pm.ApplicationInfo> apps =
                    pm.getInstalledApplications(0);
            java.util.TreeMap<String, Target> byLabel = new java.util.TreeMap<>();
            for (android.content.pm.ApplicationInfo ai : apps) {
                String p = ai.packageName;
                if (p == null || p.equals(RuntimePaths.PKG)) continue;
                if (builtinOf(p) != null) continue;
                if (!isValidPackageName(p)) continue;   // 单段/非法包名不进列表
                if (FORBIDDEN.contains(p)) continue;    // 系统框架/系统 UI 不进列表：
                                                        // 列出来也必然被 precheck 拒，选了只会看到一句报错
                CharSequence label = ai.loadLabel(pm);
                String name = label == null ? p : label.toString();
                byLabel.put(name + "\u0000" + p, new Target(p, KIND_CUSTOM, name, p, false, null));
            }
            out.addAll(byLabel.values());
        } catch (Throwable t) {
            Log.w(TAG, "HookTargets.installedTargets failed: " + t);
        }
        return out;
    }

    // ==================== 派生视图：作用域 / 生效判定 ====================

    /** 当前需要请求与校验的作用域（只含启用项；内置项即使不装也按包名请求，自定义项看是否装）。 */
    public static List<String> scopeWanted(Context ctx) {
        List<String> out = new ArrayList<>();
        for (Target t : all(ctx)) {
            if (!isEnabled(ctx, t.pkg)) continue;
            if (KIND_CUSTOM.equals(t.kind) && !Installed.has(ctx, t.pkg)) continue;
            if (!out.contains(t.pkg)) out.add(t.pkg);
        }
        return out;
    }

    /** 必需子集（决定「缺项」是否算阻塞；自定义项与增强项不算）。 */
    public static List<String> scopeEssential(Context ctx) {
        List<String> out = new ArrayList<>();
        for (Target t : BUILTIN) {
            if (!t.essential) continue;
            if (!isEnabled(ctx, t.pkg)) continue;
            out.add(t.pkg);
        }
        return out;
    }

    /** 是否还需要注入某个进程（Hook 进程里也调用这个：不依赖 Context）。 */
    public static boolean shouldHook(String pkg) {
        Target t = builtinOf(pkg);
        if (t == null) {
            // 自定义目标：没追加过 → 一律跳过；追加过则与内置项同规则看快照开关。
            // 旧写法直接 return hookCustom.contains(pkg)，把 on.<pkg>=false 整个丢掉，
            // 于是「关掉一个自定义包名」在 Hook 进程侧等于没关。
            if (!st().targetCustom.contains(pkg)) return false;
        }
        Boolean v = st().targetStateOn.get(pkg);
        return v == null || v;   // 快照里没有 = 默认开启
    }

    /**
     * 运行时热刷新（0.8.8）：注入与否只能靠重启进程改变，但「这一项还要不要处理」
     * 可以按快照 mtime 每 30 秒刷新一次——与 {@link NotiHook} 那套 config 热重载同一机制。
     * 于是用户改完开关不必重启手机，短信／通知／负一屏最多 30 秒后按新开关走。
     */
    public static void refreshIfChanged() {
        long now = android.os.SystemClock.elapsedRealtime();
        if (now < st().targetNextCheck) return;
        st().targetNextCheck = now + 30_000L;
        try {
            java.io.File main = new java.io.File(RuntimePaths.SYNC_FILE);
            java.io.File quick = new java.io.File(RuntimePaths.HOOK_OFF_FILE);
            long stamp = Math.max(main.lastModified(), quick.lastModified());
            // 0.9.3 定稿：两个文件都不存在时 stamp<=0 直接返回，会让开关永久不刷新；
            // 快照缺失时上层的 load() 自己会回退内置默认值，这里不该短路。
            if (stamp <= 0L) {
                if (!st().targetStateOn.isEmpty()) return;   // 已经灌过一次就保持
                ProcessSync.load();
                return;
            }
            if (stamp == st().targetStamp) return;
            String csv = readQuickHookOff();
            if (csv != null) {
                // 只需要开关：跳过整份快照的 Base64 解码
                applyDisabledCsvOnly(csv);
            } else {
                ProcessSync.load();
            }
            st().targetStamp = stamp;
            Log.i(TAG, "hook targets reloaded (mtime=" + stamp + ")");
        } catch (Throwable t) {
            Log.w(TAG, "hook targets reload failed: " + t);
        }
    }

    /** 0.8.9：只按 CSV 重算 stateOn（不碰 custom 列表）。 */
    static void applyDisabledCsvOnly(String disabledCsv) {
        st().targetStateOn.clear();
        for (Target t : BUILTIN) st().targetStateOn.put(t.pkg, true);
        if (disabledCsv != null && !disabledCsv.trim().isEmpty()) {
            for (String p : disabledCsv.split("[,，\\s]+")) {
                String t = p.trim();
                if (!t.isEmpty()) st().targetStateOn.put(t, false);
            }
        }
    }

    /** 任一项开着就返回 true：给「这条链路还要不要处理」用，不依赖注入时机。 */
    public static boolean anyEnabled(String... pkgs) {
        if (pkgs == null || pkgs.length == 0) return true;
        for (String p : pkgs) {
            String c = canonical(p);
            if (shouldHook(c == null ? p : c)) return true;
        }
        return false;
    }

    /**
     * 快照存在但读不出来时的保守态：一律不处理。
     *
     * <p>旧行为是「读不到就全开」——用户明确关掉的项会在异常路径下被静默打开，
     * 失效方向反了。首次安装（文件不存在）不走这里，仍是全开。
     */
    static void failClosed() {
        st().targetStateOn.clear();
        for (Target t : BUILTIN) st().targetStateOn.put(t.pkg, false);
        st().targetCustom = java.util.Collections.emptyList();
        Log.w(TAG, "HookTargets FAIL-CLOSED: 快照不可解析，全部按关闭处理");
    }

    /** Hook 进程侧：把这个包名归一成内置目标名（android → system），未知返回 null。 */
    static String canonical(String pkg) {
        if ("android".equals(pkg)) return "system";
        if (builtinOf(pkg) != null) return pkg;
        if (st().targetCustom.contains(pkg)) return pkg;
        return null;
    }

    // ==================== Hook 进程侧状态（从 ProcessSync 快照灌入） ====================

    // 0.9.4：目标开关状态、自定义目标、快照节流戳全部迁到 HookState。
    // 原来它们是散落的静态字段，热重载后新类看不到旧值，
    // 会在下个刷新周期前把「已关闭」误判成「全开」。
    private static HookState st() {
        return HookState.get();
    }

    /**
     * 0.8.9：读 {@link RuntimePaths#HOOK_OFF_FILE}（一行 CSV）。
     *
     * @return null = 文件不存在（沿用快照里的 hookOff）；"" = 全部开启
     */
    static String readQuickHookOff() {
        try {
            java.io.File f = new java.io.File(RuntimePaths.HOOK_OFF_FILE);
            if (!f.exists()) return null;
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
                byte[] buf = new byte[512];
                int n;
                while ((n = in.read(buf)) != -1) bos.write(buf, 0, n);
            }
            return new String(bos.toByteArray(), StandardCharsets.UTF_8).trim();
        } catch (Throwable t) {
            return null;
        }
    }

    /** 0.9.2：上一次轻量写入是否成功（UI 据此提示补目录权限）。 */
    private static volatile boolean lastQuickOk = true;

    public static boolean lastQuickOk() {
        return lastQuickOk;
    }

    /** 0.8.9：App 进程侧写这个文件（不需要 root）。 */
    public static void writeQuickHookOff(String csv) {
        lastQuickOk = false;
        try {
            java.io.File dir = new java.io.File(RuntimePaths.SYNC_DIR);
            if (!dir.exists()) dir.mkdirs();
            java.io.File f = new java.io.File(RuntimePaths.HOOK_OFF_FILE);
            java.io.FileOutputStream out = new java.io.FileOutputStream(f, false);
            try {
                out.write((csv == null ? "" : csv).getBytes(StandardCharsets.UTF_8));
                out.flush();
                out.getFD().sync();
            } finally {
                out.close();
            }
            f.setReadable(true, false);
            lastQuickOk = true;
            Log.d(TAG, "quick hook_off written: " + csv);
        } catch (Throwable t) {
            Log.w(TAG, "writeQuickHookOff failed: " + t);
        }
    }

    /** Hook 进程启动时调用一次，把快照里的开关灌进来。 */
    static void applyFromSnapshot(String disabledCsv, String customCsv) {
        // 每次快照都是全量语义：先清掉上一份（含已删除的自定义项），
        // 只对 BUILTIN 置 true 而不 clear，会把上一轮的 false 残留下来。
        st().targetStateOn.clear();
        for (Target t : BUILTIN) st().targetStateOn.put(t.pkg, true);
        // 0.8.9：轻量文件优先——它不带 root 依赖，刚改完开关就能生效
        String quick = readQuickHookOff();
        if (quick != null) disabledCsv = quick;
        if (disabledCsv != null && !disabledCsv.trim().isEmpty()) {
            for (String p : disabledCsv.split("[,，\\s]+")) {
                String t = p.trim();
                if (!t.isEmpty()) st().targetStateOn.put(t, false);
            }
        }
        List<String> cur = new ArrayList<>();
        if (customCsv != null && !customCsv.trim().isEmpty()) {
            for (String p : customCsv.split("[,，\\s]+")) {
                String t = p.trim();
                if (!t.isEmpty() && !cur.contains(t)) cur.add(t);
            }
        }
        st().targetCustom = cur;
        Log.d(TAG, "HookTargets snapshot applied disabled=" + disabledCsv + " custom=" + customCsv);
    }

    /** Hook 进程侧：当前被关闭的包名，逗号分隔（用于写进快照与诊断）。 */
    public static String disabledCsv(Context ctx) {
        StringBuilder sb = new StringBuilder();
        for (Target t : all(ctx)) {
            if (isEnabled(ctx, t.pkg)) continue;
            if (sb.length() > 0) sb.append(",");
            sb.append(t.pkg);
        }
        return sb.toString();
    }

    // ==================== 工具 ====================

    private static SharedPreferences sp(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static String join(List<String> list, String sep) {
        StringBuilder sb = new StringBuilder();
        for (String s : list) {
            if (sb.length() > 0) sb.append(sep);
            sb.append(s);
        }
        return sb.toString();
    }

    /** 诊断：Hook 进程侧当前开关快照（仅日志用，不包含任何用户数据）。 */
    static String snapshotDebug() {
        StringBuilder sb = new StringBuilder("stateOn={");
        boolean first = true;
        for (java.util.Map.Entry<String, Boolean> e : st().targetStateOn.entrySet()) {
            if (!first) sb.append(',');
            sb.append(e.getKey()).append('=').append(e.getValue());
            first = false;
        }
        sb.append("} custom=").append(st().targetCustom);
        return sb.toString();
    }

    /**
     * SELinux 探针：列出 hook 进程实际能读到的候选快照位置。
     *
     * <p>0.8.8 实测：短信进程（{@code com.android.mms}，priv_app 域）读
     * {@code system_data_file} 标签的 {@code pickup_sqlite/app_state.json} 会抛
     * {@code FileNotFoundException}，而 {@code /data/local/tmp} 根下
     * {@code shell_data_file} 标签的文件可读。这就是「关了短信 App 却仍在抓」的根因，
     * {@code ProcessSync.readableConfigCommand} 已改用 shell_data_file。
     * 保留本方法以便日后排查同类 SELinux 问题（正常路径不调用）。
     */
    static String probeReadable() {
        String[] paths = {
                "/data/local/tmp/pickup_sqlite/app_state.json",
                "/data/local/tmp/hp_a.json",   // shell_data_file
                "/data/local/tmp/hp_b.json",   // mlstrustedsubject
                "/data/local/tmp/hp_c.json",   // unlabeled
        };
        StringBuilder sb = new StringBuilder();
        for (String p : paths) {
            try {
                java.io.File f = new java.io.File(p);
                if (!f.exists()) { sb.append(p).append("=missing; "); continue; }
                java.io.FileInputStream in = new java.io.FileInputStream(f);
                int n = in.read(new byte[32]);
                in.close();
                sb.append(p.substring(p.lastIndexOf('/') + 1)).append("=ok(").append(n).append("); ");
            } catch (Throwable t) {
                sb.append(p.substring(p.lastIndexOf('/') + 1))
                  .append("=ERR:").append(t.getClass().getSimpleName()).append("; ");
            }
        }
        return sb.toString();
    }

    /** 极简的「这个包装了没」工具（Hook 进程里也安全）。 */
    static final class Installed {
        private Installed() { }

        static boolean has(Context ctx, String pkg) {
            if (ctx == null) return false;
            try {
                ctx.getPackageManager().getPackageInfo(pkg, 0);
                return true;
            } catch (Throwable t) {
                return false;
            }
        }
    }
}
