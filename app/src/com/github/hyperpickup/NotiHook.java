package com.github.hyperpickup;

import android.app.Notification;
import android.content.Context;
import android.os.Bundle;

import java.util.ArrayList;
import java.util.List;

/**
 * 通知拦截双通道（v2.9.0）：
 *
 * 原理：在 system_server（android 域，已在作用域内）Hook NotificationManagerService 的
 * enqueueNotificationInternal——全系统所有 App 的通知都必经此点，无需"通知使用权"权限，
 * 无保活问题，不受第三方后台冻结影响。
 *
 * 策略：
 *  1) 包名白名单初筛：只处理快递/电商 App 的通知（菜鸟/京东/淘宝/拼多多/丰巢/顺丰等），
 *     杜绝全量扫描的性能与误报面；
 *  2) 文本拼合（title + text + bigText）后喂给 PickupExtractor 动态规则引擎；
 *  3) 提取成功 → 与短信通道共用「码+地点」指纹去重 → 写入待办（与短信双通道无缝合并）；
 *  4) 提取为空但含特征词 → 记入疑似漏抓错题本（与短信同一闭环）；
 *  5) 开关：设置页「通知取件提取」（默认关；开启后 Hook 生效，无需重启）。
 *     开关状态经 /data/local/tmp/pickup_sqlite/enable_noti_hook 标志文件同步
 *     （system_server 读不到模块 SharedPreferences，与冻结免疫直写同一套机制）。
 */
public class NotiHook {

    private static final String TAG = "PICKUPDEBUG";
    /** 开关文件路径统一由 RuntimePaths 提供（App 侧写完会一起 chcon） */
    private static final String FLAG_FILE = RuntimePaths.FLAG_FILE;

    /**
     * 快递/电商通知白名单（v1：主流大厂，按需热扩）
     * v3.1.0：改为 public 常量，供 ProcessSync 同步给系统进程，并支持用户在设置页追加包名。
     */
    public static final String[] BUILTIN_PKGS = {
            "com.cainiao.wireless",     // 菜鸟
            "com.cainiao.guoguo",       // 菜鸟裹裹
            "com.jingdong.app.mall",    // 京东
            "com.taobao.taobao",        // 淘宝
            "com.xunmeng.pinduoduo",    // 拼多多
            "com.sf.cdsibm",            // 顺丰
            "com.fcbox.hiveconsumer",   // 丰巢（v6.2 新增）
            // v4.8：设备互联。小米设备之间会互相中转通知——A 设备收到快递短信，
            // B 设备通过「设备互联」收到同样内容的通知，这里也要读取，
            // 这样 B 设备同样能把取件码写进待办。
            // 非小米设备没有这个包，不影响运行（白名单只按包名匹配，未安装即永不命中）。
            "com.xiaomi.mi_connect_service", // 设备互联
            // v4.0.2 第八轮（来自 PR #14）：抖音电商的取件通知
            "com.ss.android.ugc.aweme"       // 抖音
    };

    /**
     * 包名 → 展示名（供设置页「多平台」弹窗列出支持的应用）
     * v6.1：新增。未收录的包名直接显示包名本身，不会漏。
     */
    /** v13：唯一事实源搬到了无 Xposed 依赖的 {@link AppLabels}，离线测试也能用 */
    public static final java.util.Map<String, String> PKG_LABELS = AppLabels.PKG_LABELS;

    /** 当前生效的通知白名单快照（内置 + 用户追加） */
    public static java.util.List<String> currentPkgs() {
        synchronized (PKG_WHITELIST) {
            return new java.util.ArrayList<>(PKG_WHITELIST);
        }
    }

    /**
     * 运行时白名单 = 内置 + 用户追加。
     * v6.2：改用 LinkedHashSet —— 原 List 在用户重复填同一包名时会累积重复项，
     * 白名单越滚越长（虽不影响匹配结果，但 currentPkgs() 展示会重复）。
     */
    private static final java.util.LinkedHashSet<String> PKG_WHITELIST =
            new java.util.LinkedHashSet<>(java.util.Arrays.asList(BUILTIN_PKGS));

    private static volatile ModernHookRuntime modernRuntime;

    /** Modern API 102：在 system_server 注册通知管线钩子。 */
    public static void installModern(final ModernHookRuntime runtime, ClassLoader sysCl) {
        modernRuntime = runtime;
        try {
            try {
                ProcessSync.State st = ProcessSync.load();
                PickupExtractor.initForSystemProcess(st != null ? st.rulesJson : null);
                PickupExtractor.loadUserRules(null, UserRules.loadForSystemProcess());
                // 0.9.3 定稿：内置清单必须按用户的开关过滤，否则 system_server 一重启
                // 就把关掉的来源全塞回白名单（要等 30 秒轮询才纠正）。
                // 顺序：先把 App 里的 CSV 拉进来灌进 NotiSources，再据此重建白名单。
                pullNotiOffFromApp();
                NotiSources.applyExtraFromSnapshot(st != null ? st.notiPkgs : null);
                rebuildWhitelistFromSources();
                if (st != null && st.notiPkgs != null && !st.notiPkgs.trim().isEmpty()) {
                    synchronized (PKG_WHITELIST) {
                        for (String p : st.notiPkgs.split("[,，\\s]+")) {
                            String t = p.trim();
                            if (!t.isEmpty()) PKG_WHITELIST.add(t);
                        }
                    }
                }
                logModern(android.util.Log.INFO, "user rules loaded: "
                        + PickupExtractor.userRuleCount() + " / official rules v"
                        + PickupExtractor.getActiveRulesVersion(), null);
            } catch (Throwable t) {
                logModern(android.util.Log.WARN, "load rules skipped: " + t, t);
            }
            Class<?> nms = ModernHookRuntime.findClass(
                    "com.android.server.notification.NotificationManagerService", sysCl);
            int count = runtime.hookAllMethods(nms, "enqueueNotificationInternal", chain -> {
                Object[] args = chain.getArgs().toArray();
                Object result = chain.proceed();
                try { handleEnqueueModern(runtime, chain.getThisObject(), args); }
                catch (Throwable t) { logModern(android.util.Log.ERROR, "NotiHook err: " + t, t); }
                return result;
            }).size();
            logModern(android.util.Log.INFO, "NotiHook installed on NotificationManagerService hooks=" + count, null);
        } catch (Throwable t) {
            logModern(android.util.Log.ERROR, "NotiHook install FAILED: " + t, t);
        }
    }

    private static void logModern(int priority, String message, Throwable error) {
        ModernHookRuntime rt = modernRuntime;
        if (rt != null) rt.log(priority, TAG, message, error);
        else android.util.Log.println(priority, TAG, message);
    }

    /** 单条通知处理：白名单 → 文本拼合 → 引擎提取 → 指纹去重 → 转发写入 */
    private static void handleEnqueueModern(ModernHookRuntime runtime, Object service, Object[] args) {
        try {
            // 参数形态：enqueueNotificationInternal(String pkg, String opPkg, int uid, ...)
            //
            // v4.0.2 第八轮（来自 PR #14）：原来要求 args.length >= 10。
            // 新系统（Android 16/17）改过参数个数，这个硬门槛会让整条
            // 通知通道<b>静默失效</b>——日志里一个字都没有，表现为「通知取件突然全收不到」。
            // 改成只校验首参是包名字符串；真正的类型判断交给 findNotification，
            // 找不到 Notification 就直接返回，不会误处理别的调用。
            if (args == null || args.length == 0 || !(args[0] instanceof String)) return;
            refreshConfig();
            String pkg = (String) args[0];
            if (pkg == null || !isWhitelisted(pkg)) return;
            // 0.9.0：内置来源被单独关掉时，即便白名单还没刷新也立即跳过
            if (!NotiSources.isEnabledInHook(pkg)) return;
            if (!isFlagOn()) return;
            // 0.8.8：通知链路挂在 system 项上，关掉后已注入的 hook 要短路。
            if (!HookTargets.anyEnabled("system")) return;

            // 取 Notification 对象（倒数第 2/3 个参数位置因版本而异，稳妥做法：全参数扫）
            Notification n = findNotification(args);
            if (n == null) return;

            String text = buildText(n);
            if (text == null || text.isEmpty()) return;
            // v3.0.0：通知通道没有真实发送号码，用「通知:包名」作为匹配依据，
            // 用户若对通知来源做了号码规则，可用包含匹配（如包名片段）覆盖
            // ⚠️ 本方法运行在 system_server 多线程环境，sender 必须显式传参，不可存全局
            String notiSender = "通知:" + pkg;

            // v3.2.0 加固：通知通道不再用 hasFeatureWords 做前置门禁。
            //
            // 原因（Issue 实测）：白名单里的电商 App 通知形态与短信差别很大——
            //   · 「您的包裹已到站，点击查看详情」：有特征词、没有码
            //   · 「取件码 4-3-5120」：有码、可能没有特征词（标题是 App 名）
            //   · 拼多多/淘宝多用 MessagingStyle，正文分散在多条 message 里
            // 前置门禁会把第二类直接拦掉，连错题本都进不去，表现为
            // 「用户明明收到通知，App 却毫无反应」。
            //
            // 现在改为：白名单命中即无条件尝试提取。
            // 安全性不受影响——extract() 内部仍有 Tier0 特征门禁 + 四层判定 +
            // 语义排除（URL/手机号/单号/量词/时间），空结果不会写入任何待办。
            List<String> codes = PickupExtractor.extract(notiSender, text);
            if (codes.isEmpty()) {
                // 提取为空：仅在「含特征词」时才记错题本，避免把纯广告通知也记进去
                if (PickupExtractor.hasFeatureWords(notiSender, text)) {
                    NotiRelay.relayMissed(service, pkg, text);
                }
                return;
            }
            // v4.0.2 第八轮（来自 PR #14）：同一条通知会被同名重载处理两遍，
            // 30 秒内同 (包名, 文本) 只处理一次。持久化去重仍在 TodoWriter 里。
            if (!NotiEventWindow.accept(pkg, text, android.os.SystemClock.elapsedRealtime())) {
                return;
            }
            // 提取成功：转发模块 App（与短信通道共用 TodoWriter.handle 的去重与写入）
            NotiRelay.relayHit(service, pkg, text, codes);
        } catch (Throwable t) {
            // 以前这里是 catch (Throwable ignored){}：
            // system_server 里出错完全不留痕，排查时只能靠猜。现在记一行。
            logModern(android.util.Log.ERROR, "NotiHook handle err: " + t, t);
        }
    }

    private static boolean isWhitelisted(String pkg) {
        synchronized (PKG_WHITELIST) {
            return PKG_WHITELIST.contains(pkg);
        }
    }

    // ==================== 配置热重载（v4.0.2，来自 PR #14） ====================

    private static long nextRefresh;
    private static long configStamp = Long.MIN_VALUE;
    /** 开关文件读到的值（null = 还没成功读过） */
    private static volatile Boolean flagOn = null;
    /** 配置读不到时不要每隔 30 秒刷一行日志 */
    private static long lastUnreadableLogAt;

    /**
     * 每 30 秒按文件 mtime 决定要不要重载「官方规则 / 用户规则 / 通知白名单」，
     * 同时把通知开关的缓存刷新一遍。
     *
     * <p>为什么需要：system_server 只在开机时加载一次配置，用户在设置页
     * 改完规则或加完白名单后，必须重启手机才生效——很容易被当成「功能坏了」。
     * 这里用 mtime 做变更检测，改完最多 30 秒自动生效，不需要重启。
     *
     * <p><b>v4.0.2 第十轮修正</b>：原先只要 mtime 变了就打「config reloaded」，
     * 哪怕 {@code load()} 返回 null（读不到）也照打——日志看着正常、实际用的还是
     * 编译内置规则，排查时会被这条假日志带偏。现在把两种情况分开记，
     * 并且<b>读失败时不更新 stamp</b>，下个周期会重试（比如权限/标签刚被修好）。
     */
    private static synchronized void refreshConfig() {
        long now = android.os.SystemClock.elapsedRealtime();
        if (now < nextRefresh) return;
        nextRefresh = now + 30_000L;

        // ① 开关文件：每 30 秒读一次并缓存。
        //    原来每条通知都开一次文件（system_server 的通知入队线程上），
        //    量大了纯属浪费；而且文件读不到时没有留痕。
        Boolean flag = readFlagFile();
        if (flag != null) flagOn = flag;

        // 0.9.3 定稿：通知来源开关每轮都要拉，且必须排在快照 mtime 判断之前。
        // 原来放在 stamp<=0 的 return 之后，等于「快照文件不存在时开关永远不生效」。
        // 拉到了且开关集合有变化，就地重建白名单——不依赖 /data/local/tmp 的文件。
        boolean sourcesChanged = pullNotiOffFromApp();

        try {
            java.io.File f = new java.io.File(ProcessSync.SYNC_FILE);
            long stamp = f.lastModified();
            if (stamp <= 0L) {
                if (sourcesChanged) rebuildWhitelistFromSources();
                logUnreadable("mtime=0（文件不存在或不可 stat）");
                return;
            }
            if (stamp == configStamp) {
                // 整份快照没变：只按已拉到的开关重建白名单后返回
                rebuildWhitelistFromSources();
                if (sourcesChanged) {
                    logModern(android.util.Log.INFO,
                            "noti sources reloaded (provider pull)", null);
                }
                return;
            }

            ProcessSync.State st = ProcessSync.load();
            if (st == null) {
                // 读不到：保持现有规则不动，也不更新 stamp → 下个周期重试
                logUnreadable("load() 返回 null（SELinux 标签 / 目录权限？）mtime=" + stamp);
                return;
            }
            int rulesLen = st.rulesJson == null ? 0 : st.rulesJson.length();
            PickupExtractor.initForSystemProcess(st.rulesJson);
            PickupExtractor.loadUserRules(null, UserRules.loadForSystemProcess());
            int pkgCount;
            synchronized (PKG_WHITELIST) {
                PKG_WHITELIST.clear();
                // 内置清单里被用户关掉的不再塞回去（开关已由 pullNotiOffFromApp 灌入）
                for (String p : BUILTIN_PKGS) {
                    if (NotiSources.isEnabledInHook(p)) PKG_WHITELIST.add(p);
                }
                if (st.notiPkgs != null) {
                    for (String p : st.notiPkgs.split("[,，\\s]+")) {
                        String t = p.trim();
                        if (!t.isEmpty()) PKG_WHITELIST.add(t);
                    }
                }
                pkgCount = PKG_WHITELIST.size();
            }
            configStamp = stamp;
            logModern(android.util.Log.INFO, "config reloaded (mtime=" + stamp
                    + ", rules=" + rulesLen + "B, pkgs=" + pkgCount + ")", null);
        } catch (Throwable t) {
            logModern(android.util.Log.WARN, "config reload skipped: " + t, t);
        }
    }

    /**
     * 0.9.3：从模块 App 的 TodoProvider 拉通知来源开关。
     *
     * <p>通道：{@code ContentResolver.call(content://pkg.provider, "notiOff", null, null)}
     * → 返回 {@code Bundle["csv"]}。失败（App 未装/Provider 未起）时保留上一次的值。
     *
     * <p><b>0.9.3 定稿</b>：返回值改为「开关集合是否真的变了」。
     * 原来只有 mtime 变化才重建白名单，而这里拉到的 CSV 变化时 mtime 不变
     * （不动快照文件），于是关了开关要等下次快照变化才生效。
     *
     * @return true = 拉到且集合有变化，调用方应重建白名单
     */
    private static boolean pullNotiOffFromApp() {
        // 0.9.3 定稿：先走文件通道。
        // /data/local/tmp/pickup_sqlite 改成 0777 后，App（普通 uid）实测能直接写入；
        // system_server 侧读同一份 shell_data_file 也没问题。这条路比 Provider 可靠：
        // system_server 用 ContentResolver.call 会被 framework 的
        // 「calling package android 不匹配 caller uid」校验拦住（实测必抛 SecurityException）。
        boolean changed = pullNotiFromFile();
        // 文件通道拿不到时再试 Provider（例如某些 ROM 上目录仍不可写）
        if (!changed) changed |= pullNotiFromProvider();
        return changed;
    }

    /** 0.9.3：读 App 写下的 noti_off / noti_extra 文件。 */
    private static boolean pullNotiFromFile() {
        // 0.9.3 定稿：先试 RemotePreferences（Binder 通道，本机唯一可靠的一条）。
        // SELinux 实测双向拦截：App(untrusted_app_34) 写不进 shell_data_file，
        // system_server 也读不了同一目录；文件通道在本机根本不可用。
        boolean changed = pullNotiFromRemote();
        // 远端通道拿不到才退回文件（个别 ROM 上目录标签可能允许）
        if (!changed) changed = pullNotiFromFileOnly();
        return changed;
    }

    /** 0.9.3：从 RemotePreferences 读（Hook 侧用 XposedInterface）。 */
    private static boolean pullNotiFromRemote() {
        ModernHookRuntime rt = modernRuntime;
        if (rt == null) return false;
        boolean changed = false;
        try {
            io.github.libxposed.api.XposedInterface api = rt.api();
            if (api == null) {
                logModern(android.util.Log.WARN, "noti pull(remote): api null", null);
                return false;
            }
            String off = NotiSources.readOffRemote(api);
            if (off != null) {
                String before = NotiSources.hookOffCsv();
                NotiSources.applyFromSnapshot(off);
                changed |= !before.equals(NotiSources.hookOffCsv());
            }
            String extra = NotiSources.readExtraRemote(api);
            logModern(android.util.Log.INFO, "noti pull(remote): off=[" + off + "] extra=[" + extra + "]", null);
            if (extra != null) {
                String before = NotiSources.hookExtraCsv();
                NotiSources.applyExtraFromSnapshot(extra);
                changed |= !before.equals(NotiSources.hookExtraCsv());
            }
        } catch (Throwable t) {
            logModern(android.util.Log.WARN, "noti pull(remote) failed: " + t, null);
        }
        return changed;
    }

    /** 0.9.3：文件兜底（SELinux 允许的设备上才有效）。 */
    private static boolean pullNotiFromFileOnly() {
        boolean changed = false;
        String off = NotiSources.readQuickHookOff();
        if (off != null) {
            String before = NotiSources.hookOffCsv();
            NotiSources.applyFromSnapshot(off);
            changed |= !before.equals(NotiSources.hookOffCsv());
        }
        String extra = NotiSources.readQuickExtra();
        if (extra != null) {
            String before = NotiSources.hookExtraCsv();
            NotiSources.applyExtraFromSnapshot(extra);
            changed |= !before.equals(NotiSources.hookExtraCsv());
        }
        return changed;
    }

    /** 0.9.3：Provider 兜底通道（framework 包名校验可能拦，失败只记一行）。 */
    private static boolean pullNotiFromProvider() {
        boolean changed = false;
        try {
            android.content.Context ctx = appContext();
            if (ctx == null) return false;
            // 0.9.3 定稿：不能用 ctx.getContentResolver().call(...)。
            // system_server 里 ContentResolver 默认把调用包名报成 "android"，
            // framework 会拿它和真实 UID（1000）比对并抛
            // SecurityException: Given calling package android does not match caller's uid。
            // 走 ContentProviderClient 才能落到 TodoProvider 自己的 UID 校验上（1000 已放行）。
            android.content.ContentProviderClient client =
                    ctx.getContentResolver().acquireContentProviderClient(
                            android.net.Uri.parse("content://" + RuntimePaths.PKG + ".provider"));
            if (client == null) {
                logModern(android.util.Log.WARN, "noti pull: provider client null", null);
                return false;
            }
            try {
                // 4 参重载签名：call(String method, String arg, String callingPkg, Bundle extras)。
                // callingPkg 显式传模块包名，避免 framework 用 "android" 比对 UID 1000 抛 SecurityException。
                android.os.Bundle r = client.call("notiOff", null, RuntimePaths.PKG, null);
                if (r != null && r.getInt("rc", -1) == 0) {
                    String csv = r.getString("csv", null);
                    if (csv != null) {
                        String before = NotiSources.hookOffCsv();
                        NotiSources.applyFromSnapshot(csv);
                        changed |= !before.equals(NotiSources.hookOffCsv());
                    }
                }
                // 0.9.3 定稿：手动追加来源也在这条通道上，一起拉。
                // 否则 setExtraNotiPkgs 只调 push()，RootShell 没就绪时根本不落盘，
                // 用户加完来源要等重启才有效。
                android.os.Bundle re = client.call("notiExtra", null, RuntimePaths.PKG, null);
                if (re != null && re.getInt("rc", -1) == 0) {
                    String csv = re.getString("csv", null);
                    if (csv != null) {
                        String before = NotiSources.hookExtraCsv();
                        NotiSources.applyExtraFromSnapshot(csv);
                        changed |= !before.equals(NotiSources.hookExtraCsv());
                    }
                }
            } finally {
                try { client.release(); } catch (Throwable ignored) { }
            }
        } catch (Throwable t) {
            // 拉不到就沿用上次集合，不打断通知处理；
            // 0.9.3 定稿：但要留痕，否则「开关不生效」无从查起。
            logModern(android.util.Log.WARN, "noti pull failed: " + t, null);
        }
        return changed;
    }

    /** 0.9.3 定稿：只按当前开关集合重建白名单（不重读整份快照）。 */
    private static void rebuildWhitelistFromSources() {
        synchronized (PKG_WHITELIST) {
            PKG_WHITELIST.clear();
            for (String p : BUILTIN_PKGS) {
                if (NotiSources.isEnabledInHook(p)) PKG_WHITELIST.add(p);
            }
            for (String p : NotiSources.hookExtra()) PKG_WHITELIST.add(p);
        }
    }

    /**
     * system_server 里取一个能用的 Context。
     *
     * <p><b>0.9.3 定稿</b>：原来只试 {@code ActivityThread.currentApplication()}，
     * 而它在 system_server 里通常返回 null（那是「应用进程」的概念），
     * Provider 通道会整段失效且无声无息。
     *
     * <p><b>注意</b>：不要用 {@code ActivityThread.systemMain()}——它会<b>新建</b>
     * 一个 system 主线程实例，在已有的 system_server 进程里是昂贵且危险的。
     * 正确做法是反射取当前线程已有的 {@code sCurrentActivityThread}，
     * 再拿它的 system context。
     */
    private static android.content.Context appContext() {
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            Object app = at.getMethod("currentApplication").invoke(null);
            if (app instanceof android.content.Context) return (android.content.Context) app;
        } catch (Throwable ignored) { }
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            java.lang.reflect.Field f = at.getDeclaredField("sCurrentActivityThread");
            f.setAccessible(true);
            Object sys = f.get(null);
            if (sys != null) {
                for (String name : new String[]{"getSystemContext", "getSystemUiContext"}) {
                    try {
                        java.lang.reflect.Method m = at.getMethod(name);
                        Object c = m.invoke(sys);
                        if (c instanceof android.content.Context) return (android.content.Context) c;
                    } catch (Throwable ignored) { }
                }
            }
        } catch (Throwable ignored) { }
        // 兜底：SystemServiceRegistry 里缓存的 SYSTEM_SERVER context（各 ROM 都有）
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            Object sys = at.getMethod("systemMain").invoke(null);
            if (sys != null) {
                Object c = at.getMethod("getSystemContext").invoke(sys);
                if (c instanceof android.content.Context) return (android.content.Context) c;
            }
        } catch (Throwable ignored) { }
        return null;
    }

    /** 读不到配置时节流记一行——要有痕迹，但不能刷屏 */
    private static void logUnreadable(String why) {
        long now = android.os.SystemClock.elapsedRealtime();
        if (now - lastUnreadableLogAt < 5 * 60_000L) return;
        lastUnreadableLogAt = now;
        logModern(android.util.Log.WARN, "config NOT readable -> " + why, null);
    }

    /** 直读开关文件；读不到返回 null（区别于「读到 0」） */
    private static Boolean readFlagFile() {
        try {
            java.io.File f = new java.io.File(FLAG_FILE);
            if (!f.exists()) return Boolean.FALSE;
            java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader(f));
            String line = r.readLine();
            r.close();
            return line != null && line.trim().equals("1");
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 标志文件开关（默认关；设置页经 su 写入 1/0 同步）。
     *
     * <p>优先用 {@link #refreshConfig()} 每 30 秒刷新的缓存值；
     * 还没读到过（开机后第一条通知）才直读一次。
     */
    private static boolean isFlagOn() {
        Boolean cached = flagOn;
        if (cached != null) return cached;
        Boolean v = readFlagFile();
        if (v != null) flagOn = v;
        return v != null && v;
    }

    /** 在参数数组里找 Notification 对象 */
    private static Notification findNotification(Object[] args) {
        for (Object a : args) {
            if (a instanceof Notification) return (Notification) a;
        }
        return null;
    }

    /**
     * 通知文本：交给 {@link NotificationText}（只取公开字段 + 长度上限）。
     *
     * <p>v4.0.2 第八轮（来自 PR #14）：原来在这里自己拼 extras，
     * 没有长度上限，也没有防御 OEM 自定义 extras 的异常结构。
     * 这段代码跑在 system_server，一次异常就是系统进程崩溃。
     */
    private static String buildText(Notification n) {
        return NotificationText.build(n);
    }
}
