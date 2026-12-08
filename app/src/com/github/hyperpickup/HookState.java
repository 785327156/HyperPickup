package com.github.hyperpickup;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Hook 侧全部跨热重载存活的状态 —— <b>唯一所有者</b>。
 *
 * <h3>为什么要这个类</h3>
 * 0.9.4 打通通知链路时连续踩到四个根因，本质上都是同一件事：
 * <b>状态散落在多个静态字段里，热重载后「谁该被重置、谁该被重绑」全靠人记</b>。
 * 最典型的一次：{@code NotiHook.bindRuntimeAfterReload()} 写好了，却<b>从来没人调用</b>，
 * 于是热重载后 Hook 仍握着旧的 {@code XposedInterface}，
 * {@code RemotePreferences} 读到构造时缓存的旧值（恒 {@code "0"}），
 * 表现为「界面开关是开的、系统侧却恒判关闭」。
 *
 * <p>把状态收进一个对象，并提供<b>唯一的</b> {@link #rebind(ModernHookRuntime)}
 * 入口之后，这件事不再依赖记忆：
 * <ul>
 *   <li>改 api → 只能走 rebind</li>
 *   <li>rebind 内一并清掉所有派生缓存（开关、节流戳）</li>
 * </ul>
 *
 * <h3>线程模型</h3>
 * 本类运行在 system_server，{@code enqueueNotificationInternal} 会在<b>多线程</b>上并发调用，
 * 因此：句柄表用 {@link ConcurrentHashMap}，简单值用 {@code volatile}，
 * 集合替换用「整体换引用」而不是原地改（读侧不加锁也能看到一致的快照）。
 *
 * <h3>不要往里加什么</h3>
 * 只放<b>需要跨热重载存活</b>的东西。一次性的局部变量、纯计算结果不要进来，
 * 否则这个类会重新退化成「什么都往里塞」的杂物间，那时它和散落的静态字段没区别。
 */
final class HookState {

    /** 进程内唯一实例。volatile：写一次、多处读。 */
    private static volatile HookState current = new HookState();

    static HookState get() {
        return current;
    }

    /**
     * 热重载完成后，把新 runtime 接管进来。
     *
     * <p>这是<b>唯一</b>允许更新 api 的地方。调用即代表：
     * 「进程里已装的 Hook 即将（或已经）换成新实现，所有派生缓存作废」。
     *
     * @param rt 新的 runtime（持有热重载后的 XposedInterface）
     */
    static synchronized void rebind(ModernHookRuntime rt) {
        HookState s = current;
        s.runtime = rt;
        // 派生缓存全部作废：它们都是从旧 api 读出来的。
        // 少清任何一个，都会出现「改了配置没反应」——
        // 和 0.9.4 那个 flagOn 残留导致的问题一模一样。
        s.enabled = null;
        s.configStamp = Long.MIN_VALUE;
        s.nextRefreshAt = 0L;
        HookLog.info("HookState rebound: api=" + (rt != null && rt.api() != null)
                + " handles=" + s.handles.size());
    }

    // ==================== 认 领 的 状 态 ====================

    /** 当前 runtime（热重载后由 {@link #rebind} 替换）。 */
    private volatile ModernHookRuntime runtime;

    /**
     * 已装 Hook 句柄，key = 类名#方法名/参数数。
     *
     * <p>必须是<b>进程级</b>而不是 runtime 实例级：热重载会 new 一个新的 runtime，
     * 若句柄挂在实例上，新实例的表是空的，{@code replaceAllHooks()} 遍历 0 项直接返回 0
     * （实测日志：{@code 替换 Hook 实例数=0 / 框架侧旧 Hook 数=4}）。
     */
    private final ConcurrentHashMap<String, io.github.libxposed.api.XposedInterface.HookHandle>
            handles = new ConcurrentHashMap<>();

    /** 暴露给 ModernHookRuntime 的句柄表（只读语义：调用方不该换掉它）。 */
    ConcurrentHashMap<String, io.github.libxposed.api.XposedInterface.HookHandle> hookHandles() {
        return handles;
    }

    /** 防止同一进程重复 hook 同一目标类（叠加拦截链会让同一条通知被处理多次）。 */
    volatile Class<?> installedFor;

    /** 总开关缓存；null = 还没读到过。 */
    volatile Boolean enabled;

    /** 上次成功加载配置时的快照 mtime，用于判断要不要重载。 */
    volatile long configStamp = Long.MIN_VALUE;

    /** 下次允许重读配置的时刻（elapsedRealtime），用于节流。 */
    volatile long nextRefreshAt;

    /** 「配置读不到」日志的节流时间戳，避免每 30 秒刷一行。 */
    volatile long lastUnreadableLogAt;

    /** 关闭的内置通知来源（快照，整体替换而非原地改）。 */
    volatile Set<String> offSources = Collections.emptySet();

    /** 用户手动追加的通知来源（快照）。 */
    volatile Set<String> extraSources = Collections.emptySet();

    /**
     * Hook 目标（system / telephony / mms …）的开关状态。
     *
     * <p>0.9.4：从 {@link HookTargets} 迁入。原来是一张并发的 final Map，
     * 靠 {@code ProcessSync} 快照节流填充。热重载后新类看不到旧值，
     * 会在下一个刷新周期前把「已关闭」误判成「全开」——
     * 本轮日志出现过 {@code GD system项关闭} 就是这类判定的痕迹。
     * 收进这里后与其它状态共用同一个生命周期。
     */
    final ConcurrentHashMap<String, Boolean> targetStateOn = new ConcurrentHashMap<>();

    /** Hook 进程侧的自定义目标包名（快照）。 */
    volatile java.util.List<String> targetCustom = java.util.Collections.emptyList();

    /** Hook 目标快照的上次 mtime。 */
    volatile long targetStamp = Long.MIN_VALUE;

    /** Hook 目标下次允许检查的时刻。 */
    volatile long targetNextCheck;

    // ==================== 访 问 器 ====================

    /** 当前 runtime，可能为 null（还没装 hook 时）。 */
    ModernHookRuntime runtime() {
        return runtime;
    }

    /** 是否有可用的框架入口。 */
    boolean hasApi() {
        ModernHookRuntime rt = runtime;
        return rt != null && rt.api() != null;
    }

    /** 用新集合整体替换「关闭的来源」。 */
    void replaceOffSources(Set<String> next) {
        offSources = next == null
                ? Collections.<String>emptySet()
                : Collections.unmodifiableSet(new LinkedHashSet<>(next));
    }

    /** 用新集合整体替换「追加的来源」。 */
    void replaceExtraSources(Set<String> next) {
        extraSources = next == null
                ? Collections.<String>emptySet()
                : Collections.unmodifiableSet(new LinkedHashSet<>(next));
    }

    private HookState() { }
}
