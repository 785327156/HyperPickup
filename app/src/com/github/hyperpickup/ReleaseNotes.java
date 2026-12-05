package com.github.hyperpickup;

/**
 * 版本轨迹的唯一数据源（v4.2.0 起）。
 *
 * <p>用户明确要求：**不显示历史版本、不出现上下滑动**。所以这里只保留当前版本，
 * 内容压到一屏；历史版本的来龙去脉写在 CHANGELOG.md 里，不在弹窗里堆叠。
 *
 * <p>发版时只改三处：
 * <ol>
 *   <li>{@link #CURRENT_CODE} / {@link #CURRENT_VERSION}；</li>
 *   <li>{@link #HIGHLIGHTS} —— 只写关键改动，不关键的合并成最后一句；</li>
 *   <li>version.properties 的两个字段（独立写，不推导）。</li>
 * </ol>
 *
 * <h3>持续迭代的维护规则（2026-11-27 用户明确要求）</h3>
 * 版本轨迹不是发版前突击写的一次性文档，而是**开发过程中持续累积**的产出：
 * <ol>
 *   <li><b>边做边记</b>：每完成一个用户可感知的改动，就往 {@link #HIGHLIGHTS} 加一条，
 *       不用等发版。这样手机上随时装机，点开版本号就能看到当前版本走到哪了；</li>
 *   <li><b>一条一个价值</b>：写「用户能感知什么」，不写「改了哪个类/哪个正则」；
 *       技术细节进 CHANGELOG.md，弹窗只放结论；</li>
 *   <li><b>控制条数</b>：最多五条 —— 多了要滚动，用户明确说不要滚动。
 *       超出时把同类项合并，最后一条「小地方」兜住零散改进并留白；</li>
 *   <li><b>顺序按价值</b>：最大的更新放第一条，不按改代码的时间排；</li>
 *   <li><b>收尾排版</b>：发版前统一润色用词，但内容在开发过程中就已经齐了，
 *       不是到最后一刻才补。</li>
 * </ol>
 */
final class ReleaseNotes {

    /** 与 version.properties 的 VERSION_CODE 一致 */
    static final int CURRENT_CODE = 528;
    /** 与 version.properties 的 VERSION_NAME 一致（界面统一带 V 前缀） */
    static final String CURRENT_VERSION = "V0.8.1";

    static final String REPO_URL = "https://github.com/785327156/Xiaomi-HyperOs-pickup-code-grabber";

    /**
     * 本版是否改了 system_server / 短信 Provider 等系统进程代码、**必须重启才生效**。
     *
     * <p>决定「建议重启」卡的分级提醒行为：
     * <ul>
     *   <li>true（关键升级）：用户点掉叉叉后，下次冷启动仍会提醒——属于「重要性高、
     *       值得多次提醒」的场景，直到用户真的重启；</li>
     *   <li>false（一般升级）：点掉叉叉后不再显示，尊重用户的主动关闭。</li>
     * </ul>
     * 4.4.0 只改小组件渲染、外观偏好与本地包裹档案，未动 system_server / 短信 Provider，
     * 故为 false（点掉叉叉后不再重复提醒）。以后发版只改这一个字段，不用动提醒逻辑。
     */
    static final boolean NEEDS_REBOOT = false;

    /**
     * 每条 = { 关键标题, 说明 }。标题单独放大加粗，说明保持正文。
     *
     * <p>当前版本要点（随开发进度持续追加，发版前统一排版；HyperPickup 起用 0.x.y 版本线）：
     * <ol>
     *   <li>玻璃预设 —— 玻璃工坊六套一键预设；预览不再遮挡；</li>
     *   <li>长按存相册 —— 打赏页二维码长按直接进相册；</li>
     *   <li>更名 HyperPickup —— App / 仓库更名，主题改 iOS 液态玻璃；</li>
     *   <li>界面精简 —— 中枢页首屏只留偏好；</li>
     *   <li>日志修复 + 打包 —— Hook 日志落盘，适配日志一键导出；</li>
     *   <li>机型适配 —— root 路径补全、负一屏入口三级回退；</li>
     *   <li>点码不复制 —— 桌面组件 / 速览 / 通知不再隐式写剪贴板；</li>
     *   <li>负一屏组件 —— HyperOS 4 负一屏可添加本模块组件；</li>
     *   <li>双端外观独立 —— 桌面与负一屏参数分开存；</li>
     *   <li>液态玻璃 —— 静态渐变近似，不做实时模糊；</li>
     *   <li>取件即清理 —— 只移除助手本地记录，短信保留；</li>
     *   <li>待办可重试 —— 同步失败单独提示并可重试。</li>
     * </ol>
     * 只写用户能感知的价值与功能，不写「闪一下」「弹回桌面」这类开发过程描述。
     * 「版本轨迹」「反馈入口」不列为更新要点（反馈按钮是弹窗常驻入口，另算）。
     */
    static final String[][] HIGHLIGHTS = {
            { "负一屏设备适配", "已实测基线按机型、ROM 与智能助手版本共同识别；其他 HyperOS 设备仍走通用适配" },
            { "诊断日志说明", "日志采集为空时不再误判为未打开负一屏，并明确提示可能的采集原因" },
            { "新的应用包名", "应用 ID 改为 com.github.hyperpickup；旧包名安装与数据仍保留，需按新应用首次安装使用" },
            { "跨进程链路同步", "通知、组件、系统进程 Hook、ContentProvider 与快捷方式已统一使用新应用 ID" },
            { "包名统一", "Android applicationId、Java namespace、源码类包名与组件类路径统一为 com.github.hyperpickup" },
    };

    private ReleaseNotes() { }
}
