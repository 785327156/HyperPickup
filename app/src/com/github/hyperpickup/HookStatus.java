package com.github.hyperpickup;

import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;

/**
 * 逐项「是否真的生效」判定（0.8.7）。
 *
 * <p>以前只有一句笼统的「模块已激活」，用户分不清是「作用域没勾」「进程没注入」还是
 * 「Hook 装了但一次都没命中」。这里把每一项目标拆成三段独立证据，分别标注：
 * <ol>
 *   <li><b>作用域</b>：LSPosed 配置库里本模块的作用域是否含该包名；
 *   <li><b>注入</b>：LSPosed 日志里是否出现过该进程的注入记录（或本模块标记）；
 *   <li><b>命中</b>：本模块自己写下的最近一次该链路命中记录（短信解析 / 通知提取 / 组件绑定）。
 * </ol>
 * 三段都齐 → {@link State#EFFECTIVE}；只缺命中 → {@link State#ARMED}（已就绪未触发）；
 * 缺作用域或注入 → {@link State#NOT_EFFECTIVE}；用户关了 → {@link State#DISABLED}。
 *
 * <p>所有判定都是只读：不写 LSPosed 库、不改用户配置。
 */
final class HookStatus {

    private static final String TAG = "PICKUPDEBUG";

    enum State { EFFECTIVE, ARMED, NOT_EFFECTIVE, DISABLED }

    static final class Item {
        final HookTargets.Target target;
        boolean enabled;
        boolean scopeOk;
        boolean injected;
        long lastHitAt;     // 0 = 无记录
        String hitDetail = "";

        Item(HookTargets.Target t) { this.target = t; }

        State state() {
            if (!enabled) return State.DISABLED;
            if (!scopeOk || !injected) return State.NOT_EFFECTIVE;
            return lastHitAt > 0 ? State.EFFECTIVE : State.ARMED;
        }

        String label() {
            switch (state()) {
                case EFFECTIVE: return "已生效";
                case ARMED: return "已就绪 · 未触发过";
                case DISABLED: return "已关闭";
                default: return "未生效";
            }
        }

        String sub() {
            StringBuilder sb = new StringBuilder(label());
            if (state() == State.DISABLED) return sb.toString();
            sb.append(" · 作用域").append(scopeOk ? "✓" : "✗")
                    .append(" · 注入").append(injected ? "✓" : "✗");
            if (lastHitAt > 0) sb.append(" · ").append(HookHit.ago(lastHitAt));
            // 0.9.0（B3）：原来只给符号，用户看不出「注入✗」是什么意思。
            // 按缺失的那一段给出下一步动作，而不是让用户去猜。
            String hint = hint();
            if (!hint.isEmpty()) sb.append("\n").append(hint);
            return sb.toString();
        }

        /** 0.9.0：把「为什么没生效」翻成一句可执行的话。 */
        private String hint() {
            if (!scopeOk && !injected) {
                return "作用域没勾 + 进程还没注入：点上方「补全作用域」，然后重启该应用";
            }
            if (!scopeOk) {
                return "作用域没勾：点上方「补全作用域」，勾好后重启该应用";
            }
            if (!injected) {
                if (target != null && (HookTargets.KIND_SMS_APP.equals(target.kind)
                        || HookTargets.KIND_SMS_PROVIDER.equals(target.kind)
                        || HookTargets.KIND_LAUNCHER.equals(target.kind))) {
                    return "进程当前没在跑，打开一次对应应用就会注入";
                }
                return "进程当前没在跑，或重启手机后还没被拉起";
            }
            return "";
        }
    }

    private HookStatus() { }

    /**
     * 采集全部目标的当前状态。
     *
     * @param ctx      App 进程的 Context（可为 null，此时只看注入与命中）
     * @param injected 已注入进程集合；null 表示拿不到注入证据
     * @param scope    框架侧作用域集合；null 表示拿不到作用域证据
     */
    static List<Item> collect(android.content.Context ctx, List<String> injected, List<String> scope) {
        List<Item> out = new ArrayList<>();
        for (HookTargets.Target t : HookTargets.all(ctx)) {
            Item it = new Item(t);
            it.enabled = HookTargets.isEnabled(ctx, t.pkg);
            it.scopeOk = scope == null || scope.contains(t.pkg);
            it.injected = injected != null && hitInjected(injected, t);
            long at = HookHit.lastAt(ctx, t.pkg);
            it.lastHitAt = at;
            if (at > 0) {
                it.hitDetail = "";
            } else if (HookHit.lastReportError() != null && !HookHit.lastReportError().isEmpty()) {
                // 0.15.0：上报通道真出过错时如实说明，别让用户以为「没生效」。
                it.hitDetail = "命中记录上报失败：" + HookHit.lastReportError();
            } else {
                it.hitDetail = "还没记录到这条链路的实际命中";
            }
            out.add(it);
        }
        return out;
    }

    /** 汇总一句话：给设置页标题用。 */
    static String summary(List<Item> items) {
        int on = 0, eff = 0, armed = 0, broken = 0;
        for (Item it : items) {
            if (it.state() == State.DISABLED) continue;
            on++;
            if (it.state() == State.EFFECTIVE) eff++;
            else if (it.state() == State.ARMED) armed++;
            else broken++;
        }
        if (on == 0) return "全部已关闭";
        // 0.9.0（B4）：把三类状态用「词」说清楚，而不是「已就绪 / 待触发 / 未生效」三套说法。
        String s = on + " 项开启";
        if (eff > 0) s += " · " + eff + " 项已生效";
        if (armed > 0) s += " · " + armed + " 项已就绪（等第一条短信/通知触发）";
        if (broken > 0) s += " · " + broken + " 项未生效（见下方逐项说明）";
        return s;
    }

    /**
     * 注入证据匹配：system_server 在 LSPosed 里可能记作 android / system，
     * 两者等价；其余按包名精确匹配。
     */
    private static boolean hitInjected(List<String> injected, HookTargets.Target t) {
        for (String p : injected) {
            if (p == null) continue;
            if (t.pkg.equals(p)) return true;
            if (HookTargets.KIND_FRAMEWORK.equals(t.kind)
                    && ("android".equals(p) || "system".equals(p))) return true;
        }
        return false;
    }
}
