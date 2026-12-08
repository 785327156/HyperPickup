package com.github.hyperpickup;

import java.util.List;

/**
 * 通知通道提取回归 —— 0.9.4 新增。
 *
 * <h3>为什么专门为「通知」再写一组</h3>
 * 现有的 {@code FullReg} / {@code TierExclusionTest} 用的是短信 sender（手机号）语料，
 * 但通知通道有一条<b>完全不同的文本拼合路径</b>：
 * <ul>
 *   <li>sender 是 {@code "通知:" + 包名}，不是手机号，号码类规则全部不适用</li>
 *   <li>正文来自 {@link NotificationText#build}：title + text + bigText 拼合，
 *       各家的排版差异极大（拼多多/淘宝用 MessagingStyle，正文分散在多条 message）</li>
 *   <li>标题常常就是 App 名（「京东快递」），特征词在标题、码在正文，或反过来</li>
 * </ul>
 *
 * <p>0.9.4 打通链路时，真机验证只能证明「某一条通知能提出来」，
 * 换一条文案就要重新上机。这组测试把这个回路搬到离线：
 * <b>提取逻辑永远不需要真机验证</b>。
 *
 * <h3>用例来源</h3>
 * 前半部分是 0.9.4 真机实测通过的原文（已确认能提取），用作「不许回退」的锁；
 * 后半部分是电商通知里常见的<b>反例</b>——广告、物流进度、验证码，
 * 它们必须提取为空，否则用户会被灌一堆假待办。
 *
 * <p>注意：这里的期望值是<b>当前引擎的实际正确行为</b>，不是理想行为。
 * 若某条改判了，先确认是引擎改进还是回退，再决定改用例还是改代码。
 */
public class ExtractRegressionTest {

    private static int pass = 0;
    private static int fail = 0;

    private static final String NOTI_SENDER = "通知:com.xiaomi.mi_connect_service";

    /** 期望提取到指定码。 */
    private static void expectCode(String label, String body, String want) {
        List<String> got = PickupExtractor.extract(NOTI_SENDER, body);
        String g = got.isEmpty() ? "(空)" : String.join(";", got);
        if (g.equals(want)) {
            pass++;
            System.out.println("  ok   " + label + " -> " + g);
        } else {
            fail++;
            System.out.println("  FAIL " + label);
            System.out.println("       期望=" + want + "  实际=" + g);
        }
    }

    /** 期望提取为空（反例）。 */
    private static void expectEmpty(String label, String body) {
        List<String> got = PickupExtractor.extract(NOTI_SENDER, body);
        if (got.isEmpty()) {
            pass++;
            System.out.println("  ok   " + label + " -> (空)");
        } else {
            fail++;
            System.out.println("  FAIL " + label);
            System.out.println("       期望=(空)  实际=" + String.join(";", got));
        }
    }

    public static void main(String[] args) {
        // 引擎在 system_server 里的初始化路径：无快照时用内置规则。
        PickupExtractor.initForSystemProcess(null);

        System.out.println("---- 正例：真机验证过的原文（不许回退）----");
        // 这几条是 0.9.4 端到端实测通过的文案，逐字保留。
        expectCode("分号+驿站",
                "您的包裹已到幸福路驿站，取件码 8-2-3456，请及时领取", "8-2-3456");
        expectCode("三段码",
                "您的包裹已到幸福路驿站，取件码 3-9-7788，请及时领取", "3-9-7788");
        expectCode("e2e 实测",
                "您的包裹已到幸福路驿站，取件码 6-6-4321，请及时领取", "6-6-4321");
        expectCode("前缀京东",
                "京东快递取件码 6-7-8901 幸福路驿站", "6-7-8901");
        expectCode("方括号品牌",
                "【京东快递】您的包裹已到幸福路菜鸟驿站，取件码 5-6-7890", "5-6-7890");
        expectCode("极简",
                "取件码 4-5-6789", "4-5-6789");
        expectCode("请及时取件",
                "包裹已到幸福路驿站，取件码 2-3-4567，请及时取件", "2-3-4567");

        System.out.println("---- 正例：标题与正文分离（通知常见排版）----");
        // 通知里特征词常在标题、码在正文，拼合后必须仍能识别。
        expectCode("标题带特征",
                "取件通知\n您的包裹已到达，取件码 1-2-3456，请尽快领取", "1-2-3456");
        expectCode("菜鸟风格",
                "菜鸟驿站\n您的包裹已到站，取件码 2-4-6801", "2-4-6801");
        expectCode("丰巢风格",
                "丰巢智能柜\n快递已入柜，取件码 3-1-2345，请及时取件", "3-1-2345");

        System.out.println("---- 反例：广告/营销（必须提不出码）----");
        expectEmpty("纯广告", "双十一狂欢，全场五折，速来抢购！");
        expectEmpty("满减", "满 300 减 50，点击领取优惠券");
        expectEmpty("品牌促销", "【京东】限时秒杀，好物低至 9.9 元");

        System.out.println("---- 反例：物流进度（无取件码）----");
        expectEmpty("运输中", "您的包裹已从北京分拨中心发出，正在运输中");
        expectEmpty("派送中", "快递员正在为您派送，请保持电话畅通");
        expectEmpty("已签收", "您的包裹已签收，感谢使用");

        System.out.println("---- 反例：验证码/订单号（不得当成取件码）----");
        expectEmpty("验证码", "您的验证码是 123456，5 分钟内有效");
        expectEmpty("订单号", "订单号 2025120812345678 已发货");
        expectEmpty("金额", "取件码服务费 500 元，请在线支付");
        expectEmpty("尾号", "银行卡尾号 5678 的订单已支付");

        System.out.println("---- 反例：柜门/格口编号（形似取件码）----");
        expectEmpty("柜门号", "请到 3 号柜 284 号格口取件");

        System.out.println("---- 一致性：同一文案换个 sender 结果必须一致 ----");
        // 通知通道用「通知:包名」做 sender，短信通道用手机号。
        // 两者共用同一套规则集，结果不应因为 sender 不同而漂移。
        String body = "您的包裹已到幸福路驿站，取件码 8-2-3456，请及时领取";
        List<String> viaNoti = PickupExtractor.extract(NOTI_SENDER, body);
        List<String> viaSms = PickupExtractor.extract("106900000000", body);
        if (viaNoti.equals(viaSms)) {
            pass++;
            System.out.println("  ok   双通道一致 -> " + viaNoti);
        } else {
            fail++;
            System.out.println("  FAIL 双通道不一致");
            System.out.println("       通知=" + viaNoti + "  短信=" + viaSms);
        }

        System.out.println("---- 剪贴板粘贴场景（0.10.2）----");
        // 粘贴进来的通常是整条短信：带【】品牌、前后寒暄、甚至掺着验证码，
        // 要能从中稳定取出取件码。这组锁住「粘贴识别」与「自动识别」同源。
        expectCode("整条菜鸟短信",
                "【菜鸟驿站】您的包裹已到幸福小区南门菜鸟驿站，取件码 8-2-3456，请及时领取", "8-2-3456");
        expectCode("带验证码干扰",
                "【快递】取件码 5-1-2345，本条短信验证码 889900", "5-1-2345");
        expectEmpty("粘贴纯广告", "【某店】双十一大促，全场五折，快来抢购");

        System.out.println("");
        System.out.println("ExtractRegressionTest: pass=" + pass + " fail=" + fail);
        if (fail > 0) {
            System.out.println("FAIL");
            System.exit(1);
        }
        System.out.println("PASS");
    }
}
