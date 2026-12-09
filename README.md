<div align="center">

# HyperPickup

**取件码助手 · 派生版**

**取件短信一到，取件码就躺在你手边。**

[![License](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE)
[![Release](https://img.shields.io/github/v/release/785327156/Xiaomi-HyperOs-pickup-code-grabber?style=flat-square)](https://github.com/785327156/HyperPickup/releases)
[![Android](https://img.shields.io/badge/Android-9.0%2B-3ddc84?style=flat-square&logo=android)](#环境要求)

一个跑在 **LSPosed** 上的取件码聚合模块：从短信和 App 通知里认出取件码，
存进本地库，顺手同步到系统待办，并给桌面和负一屏各一个小部件（两处外观可分别调）。

取件码原本散在驿站短信、快递柜通知、电商 App 的推送里，格式还各不相同；
取件时翻半天，过期了才发现。这个模块把它们收拢到一处——**收到就记下，要用时一眼看到**。

</div>

<p align="center">
  <img src="docs/screenshots/home.png" width="23%" />
  <img src="docs/screenshots/records.png" width="23%" />
  <img src="docs/screenshots/simple.png" width="23%" />
  <img src="docs/screenshots/settings.png" width="23%" />
</p>
<p align="center">
  <img src="docs/screenshots/widget.png" width="52%" />
</p>
<p align="center"><sub>首页 · 取件记录 · 简洁模式 · 设置 · 桌面小组件</sub></p>

<div align="center">

🐙 [派生版源码仓库](https://github.com/785327156/HyperPickup) · 🐛 [问题反馈](https://github.com/785327156/HyperPickup/issues) · ⬆️ [上游原版](https://github.com/O-kai/Xiaomi-HyperOs-pickup-code-grabber)

</div>

---

## 它到底解决什么

取件短信散在驿站、快递柜、电商平台各自的通道里，格式五花八门（`12-3-4567`、`A88123`……），
翻找费劲，过期了才发现。这个模块做三件事：

1. **认出来** —— 短信，以及菜鸟 / 丰巢 / 京东 / 淘宝 / 抖音等 App 的通知，都能提取取件码；
2. **存下来** —— 落进本地库（Room），带状态、地点、时间，能搜索、能筛选、能导出；
3. **放到眼前** —— 首页一眼看到、桌面小组件常驻、需要时同步进系统待办。

> 取件信息默认只在本机处理。除检查更新外，只有你主动启用并确认分析时，才会把所选漏抓短信的脱敏内容发送到你配置的 AI 服务；详见[隐私与安全](#隐私与安全)。

---

## 源码来源

本项目是 **[@O-kai](https://github.com/O-kai) 原作** 的派生版本，不是原创：

- 上游仓库：[`O-kai/Xiaomi-HyperOs-pickup-code-grabber`](https://github.com/O-kai/Xiaomi-HyperOs-pickup-code-grabber)（MIT，作者欧锴）
- 本派生仓库：[`785327156/HyperPickup`](https://github.com/785327156/HyperPickup)。派生起点为上游提交 `7dcd390`（4.3.0）；之后的派生版改动见 [`CHANGELOG.md`](CHANGELOG.md) 与 Git 提交历史。
- 上游作者主页：[`github.com/O-kai`](https://github.com/O-kai)
- 派生版作者：[`github.com/785327156`](https://github.com/785327156)（应用内署名「帅气的欧巴」）

派生版与上游的差异、以及每个版本的改动，逐条记录在 [`CHANGELOG.md`](CHANGELOG.md)；
本派生版未改动上游的许可与署名，MIT 许可与原致谢完整保留（见下方「致谢」）。

## 环境要求

| 项目 | 要求 |
|---|---|
| 系统 | HyperOS / MIUI、ColorOS 16（一加 / OPPO / realme），或荣耀 MagicOS 7+；Android 9 及以上 |
| Root | Magisk 或 KernelSU（需要 `su`；写入系统待办依赖 root。荣耀侧给日历权限后可不 root 写入） |
| 框架 | LSPosed 或兼容实现（Vector 等） |
| 负一屏组件 | 需安装小米智能助手（`com.miui.personalassistant`）。v4.6.0 起按运行时特征做跨版本通用适配，不要求特定智能助手版本；实测基线为 `25.41.91.00-11202016`（HyperOS 4.0.7.0.XPACNXM），其它版本未实测，设置页会标出「已实测 / 未实测 · 通用适配已启用」。桌面小组件不受此限制 |
| 作用域 | 必勾 4 项：**系统框架**（LSPosed 2.x 叫「系统框架 / system」，旧版叫「Android 系统 / android」，两者等价，勾一个即可）、**电话**、**短信**（小米/一加是 `com.android.mms`，荣耀是 `com.hihonor.mms`）、**电话和短信存储**（`com.android.providers.telephony`）。可选加强项：**系统桌面**（读组件在桌面上的真实像素矩形，预览 1:1；不勾则按格子换算，误差 1~2px）；**负一屏**（`com.miui.personalassistant`，4.4.0 起用于把「取件码助手」注入负一屏组件库，不勾则无法添加到负一屏，桌面组件不受影响）；「小米笔记」和重复的「Android 系统」不再推荐勾选（勾着也不影响） |

> ⚠️ 作用域里的**框架那一项**（新版叫「系统框架」、旧版叫「Android 系统」）最容易被漏掉——
> 漏勾它，模块会显示已激活却什么都抓不到。勾完必须**重启手机**。

---

## 安装

1. 从 [Releases](https://github.com/785327156/HyperPickup/releases) 下载 APK 安装；
2. 打开 **LSPosed** → 模块 → 启用「取件码助手」；
3. 进「作用域」，勾上表那 4 项必勾（最常漏的是「系统框架」）；要加负一屏组件再勾上「负一屏」；
4. **重启手机**；
5. 打开 App → 进入「设置 → 工具 → 开始配置」，从配置清单直达 LSPosed、Root 管理器和系统权限设置；完成后可在同处运行诊断。

`sqlite3` 会由 App 自己部署到应用私有目录——**不需要手动推文件、不需要 Termux**。
写入目标默认按系统自动选（小米笔记 / ColorOS 日历待办 / 荣耀日历待办），可在「设置 → 工具 → 写入目标」调整。

---

## 用起来是什么样

**首页** —— 只显示包裹记录，点 ✓ 标记已取（点码不再自动复制，复制请到「取件记录」里用「复制」按钮）。标记后取件码会从助手本地记录和小组件移除，原短信保留；若系统待办同步失败会明确提示，可重试同步。取件记录列表提供 5 秒撤销，误触可恢复本地记录。配置、权限、体检与诊断入口统一位于「设置」。

**取件记录** —— 全部 / 待取 / 已取三种筛选 + 搜索。超过一天没取的标「滞留 N 天」，
超过七天写「滞留 7 天以上」——只是提醒；不会因滞留自动移除待取码。

**桌面与负一屏小组件** —— 每行固定高度、一行一条，内容少时留白。设置 → 小组件负责「显示什么、显示几条」；样式统一在「设置 → 小组件 → 外观」里调，桌面和负一屏各自独立：可选磨砂、玻璃、液态三种皮肤，并调整字号、文字与底色、透明度、高光和圆角，支持即时预览。效果由 RemoteViews 兼容的渐变、半透明、描边与圆角实现，不使用壁纸实时模糊；较旧 Android 版本会降级为纯色透明背景。
桌面小组件原有「显示取件码」「显示地点」「显示内容」仍在原外观设置中，关闭取件码时只显示件数。

> 负一屏卡片走的是小米智能助手的内部实现，版本更新可能使其失效。v4.6.0 起按运行时
> 特征做跨版本通用适配；实测基线为 `com.miui.personalassistant` **25.41.91.00-11202016**
> （HyperOS 4.0.7.0.XPACNXM）。其它版本未实测：设置页会显示当前安装版本并标注；
> **适配不上时点「打包负一屏适配日志」**，把生成的 txt 附到 GitHub Issue 即可，
> 不需要自己抓 logcat。

**简洁模式** —— 首页只显示包裹记录；右上角「设置」可进入软件设置。进阶模式另提供短信、规则与设置分区；两种模式共用数据，可随时切换。

**设置** —— 分「工具」「偏好」「关于」三组；「工具 → 开始配置」提供按需操作清单，可直接打开 LSPosed、已安装的 Root 管理器及系统通知权限页；「配置清单」页把每项权限标成 ✓/✗，点对应项直接跳去配置；外观里可选界面材质（磨砂 / 玻璃 / 液态）与自定义背景图。工具里有规则库检查、写入目标、链路测试、AI 补漏识别、AI 本机学习和体检与诊断；偏好里有视图模式、小组件、外观、通知、包裹状态与更新开关；关于里有版本、源码仓库、漏抓记录、作者主页、酷安主页、反馈、打赏和清理。

**规则页** —— 提供「自定义规则」与「黑名单」；前者管理用户规则，后者编辑黑名单关键词。官方规则库的检查和强制覆盖在「设置 → 工具」。

**写入目标有两处，默认都开。**

| 目标 | 表现 |
|---|---|
| 系统待办 | 小米笔记待办；ColorOS 是日历待办与便签（两个独立的库，可同时写）；荣耀是日历「待办」（MagicOS 走 CalendarProvider，给日历权限后无需 root） |
| 软件内部记录 | 首页顶部「待取件」；桌面小组件读的也是它 |

桌面小组件不是第三个目标——它没有自己的记录库，只展示「软件内部记录」。关闭内部记录时，需确认当前版本对既有记录的处理；重新启用后，组件展示取决于本地记录是否仍保留。组件的添加与管理入口位于「设置 → 小组件」。

启用目标及关闭时的数据处理规则以当前版本「写入目标」界面的说明为准；选项只显示当前系统可用的目标。

---

## 它是怎么工作的

```
短信 ──┐
       ├─► LSPosed Hook（system_server / 电话进程）
通知 ──┘        │  提取取件码
                ▼
        Provider（唯一的跨进程入口）
                │
                ▼
        本地库 Room（事实源）──► 首页 / 记录页 / 桌面小组件
                │
                └─► root 直写系统待办（可关）
```

几个刻意的设计：

- **只留 Provider 一个跨进程入口。** 早期用导出的广播，任何 App 都能伪造一条取件短信；
  那个入口已经删掉了。
- **root 只调一次。** 用常驻的 `su -M -c sh` 通道，之后所有写入走它的 stdin——
  Magisk 的授权弹窗不会每抓一条就响一次，**打开 App 本身完全不碰 su**。
- **sqlite3 装在应用私有目录**，卸载时随应用数据一起删除，不会在系统里留 1.5MB 的二进制。

---

## 常见问题

**收到了短信，但首页没反应**
点状态卡 → 点击体检。多数是作用域漏了「Android 系统」，或者装完没重启。

**通知抓不到**
进「短信」页的「通知取件提取」确认开关已开启、对应 App 在白名单里。菜鸟、菜鸟裹裹、京东、淘宝、拼多多、
顺丰、丰巢、抖音默认都在；不在列表里的 App 可以从已安装应用里自己加。

**提示写入失败**
写入系统待办需要 root。看体检里「root 授权」「待办库访问」两项的说明；
也可以在首页关闭「系统待办」同步，只用软件内部记录（取件码照常显示，只是不写进笔记/日历）。

**桌面小组件显示错乱**
长按移除后重新添加一次。桌面不会重建已存在组件的视图树，布局结构变过就得重加。
设置 → 小组件 →「小组件自检」可以先确认组件本身有没有问题。

**升级后要不要重启？**
通常需要。抓取逻辑运行在系统进程，LSPosed 在进程启动时注入；升级后的提示可通过首页版本号手动查看版本轨迹。

**ColorOS 能用吗？**
写入侧（日历待办 / 便签）从 v2.7.0 起就支持，社区在 ColorOS 16 / 一加 9 Pro 上端到端验证过。
4.0.3 又补了三处 ColorOS 专属适配（短信 Hook 类名、冻结后的 Provider 唤醒放行、配置 SELinux 标签），
但这三处**维护者没有实机验证过**。体检里会多一项「ColorOS 唤醒」告诉你适配目标还在不在——
用 ColorOS 的话欢迎带日志反馈，我按你的日志调。

**荣耀能用吗？**
4.1.0 起支持：短信抓取走 AOSP 的 `SmsProvider`（与 ROM 无关），
待办写入目标是**日历 → 待办**，先试 CalendarProvider（给日历权限就不需要 root），
不行再按真实表结构 `su sqlite3` 直写 `calendar.db`。
作用域里勾的是 `com.hihonor.mms`，不是 `com.android.mms`——荣耀这代机器上后者不存在。
已在荣耀 MagicOS 11（Android 17）真机上端到端跑通：短信 → 提取 → 写入
`task.db` 的 `Tasks` 表 → 日历「待办」与桌面小组件实时刷新。
写入优先走荣耀自己的待办 Provider（`com.android.calendar.task`，只要日历权限，**不需要 root**），
它不可用时才回落 `su` 直写；直写会按真实表结构自适应，并在写完后补发变更通知。
体检里有一项「荣耀待办库」，会把真实列名打出来。
详见 [`docs/18-honor-adaptation.md`](docs/18-honor-adaptation.md)。

---

## 隐私与安全

- 短信识别、记录与本机学习默认在本地处理；不配置 AI 服务时，不会为 AI 分析发送短信内容。
- **可选 AI 补漏分析会联网**：需用户自行填写 HTTPS 接口、模型与 API Key，启用后还必须逐条选择漏抓样本并确认发送。发送前在本机对手机号与链接进行掩码；发送内容包括处理后的短信正文和发送方，接收方是用户配置的 AI 服务。其它个人信息不保证都能自动识别脱敏，请先检查确认预览。AI 服务可能按其自身政策处理收到的内容。
- 「更新」开关控制定期自动检查 GitHub Release 与规则更新；关闭后停止自动检查，但仍可手动检查。AI 分析使用独立配置，自动更新关闭不会自动关闭 AI 请求。模块没有自建 AI 服务器。
- AI 本机学习样本保存在本机应用私有存储，默认不上传；可在「设置 → 工具 → AI 本机学习」查看或清除。
- 应用私有数据通常受 Android 沙箱保护；root、系统进程注入或设备备份/取证能力可能访问这些数据，不应将“其他 App 读不到”理解为对设备所有者或 root 的隔离保证。
- Android Manifest 声明的权限及用途以当前 APK/清单为准；网络权限用于检查更新及用户主动发起的 AI 请求，通知和开机恢复能力仅在对应功能启用时使用。
- **写进系统待办之后，那份内容归系统待办 App 管。** 它的账号同步（小米 / OPPO）
  与我们无关：模块只把一条待办写进本地库，传不传到别的设备取决于系统那边有没有
  登录账号、开没开同步；同步过程不经过本模块，也拿不到模块里的任何东西。
- 系统进程协作可能使用应用私有目录之外的运行文件；具体路径与清理方式以当前版本「设置 → 关于 → 清理」及诊断结果为准。卸载前可使用该入口清理模块创建的外部文件。

---

## 已知限制

- **需要 root**。没有 root 时，Hook 抓取与系统待办写入能力可能不可用；具体可用范围取决于设备、LSPosed 作用域和写入目标权限。
- **抓取依赖 LSPosed**，模块更新后通常需重启手机才使 Hook 变更生效；更新提示可从首页版本号手动查看版本轨迹。
- **HyperOS 会忽略 `requestPinAppWidget`**，「重新添加小组件」不一定能自动弹出添加框，
  需要手动长按桌面添加。
- **软件内部记录只在本机。** 要跨设备看就开着「系统待办」：写进去的那条是
  系统待办 App 的数据，它有自己的账号同步，同账号的平板、另一台手机也能收到。
  **同步这一步在系统那边完成，本模块不参与、也不联网。**
- **ColorOS 16 的 4.0 新适配路径**（`ColorOsProviderWake`、配置文件的 SELinux 标签、
  日历待办与便签双库同时写）维护者没有实机验证，用 ColorOS 的话欢迎带日志反馈。
- **荣耀 MagicOS 的写入路径**（`honor_todo`）：已在 MagicOS 11（Android 17）实测，
  覆盖 Provider 写入、`su` 直写兜底、已取件、重复短信重发四条路径。
  更早的 MagicOS 版本（7/8/9）结构可能有差异，靠运行时的表结构自适应兜住；
  真遇到不认识的结构，体检里的「荣耀待办库」会列出真实列名，带它反馈即可适配。

---

## 版本与更新

当前 Android 应用 ID：`com.github.hyperpickup`。此前包名为 `io.github.okaidev.pickupcode`，Android 会将其作为独立应用安装；旧版应用数据不会自动迁移。Java namespace 与源码类包名也已统一为 `com.github.hyperpickup`。

当前源码版本 **V0.17.0**（`versionCode 634`）；GitHub Release 已发布至 0.17.0。提取规则集版本以应用内「规则」页及仓库 `rules/rules.json` 为准。

> 版本线说明（v4.8.0 后）：HyperPickup 起用 0.x.y 版本线——`0.0.1` 起步，
> 小修按 `0.0.1 → 0.0.2` 递增，大改动（功能/重构/主题）进位到 `0.1.x`、`0.2.x`；
> `versionCode` 沿用旧 4.x 线继续单调递增（490 起），只管升级判定。

```
版本名与 `versionCode` 独立维护，不按固定位置推导版本含义；`versionCode` 只需单调递增。上方 `4.x` 仅为历史版本示例。
```

<details>
<summary><b>一点小历史（点开看）</b></summary>

<br>

这个项目从 v12 一路长到现在，中间推翻过两次大方向：

- **v1 ~ v16**：想靠「通知监听 + 手写 Xposed stub」搞定。模块在 LSPosed 里显示已激活，
  但 `handleLoadPackage` 从来没被调用过——方向本身就是错的；
- **v2 重构**：按 LSPosed 的规范重写，才第一次真正抓到短信；
- **v3.x**：把取件码写进小米笔记待办，能用了，但「拿别人家的待办库当事实源」一直很别扭；
- **v4.0**：重写——本地库成为事实源，写待办降级为「同步出去的一个副本」；
  界面改成 Java 自绘，不用 Compose（Hook 侧不能让 AndroidX 进 system_server）。

**所有阶段性提交都保留着，没有 squash。** 想知道当时为什么那么改，
`git log` 里每个 commit 的正文都写了原因——包括后来被推翻的决定。
被推翻的分析文档也没删，收在 [`docs/legacy/`](docs/legacy/README.md)，读之前建议先看那份说明。

</details>

---

## 从源码构建

```bash
# 派生版
git clone https://github.com/785327156/HyperPickup.git
cd HyperPickup
# 上游原版：git clone https://github.com/O-kai/Xiaomi-HyperOs-pickup-code-grabber.git
./gradlew assembleDebug
# 产物：app/build/outputs/apk/debug/app-debug.apk
```

需要 JDK 17 + Android SDK（compileSdk 34）。正式包由维护者用生产 keystore 签名后发布，
CI 只产出 debug 包。改完规则可以跑 `bash tools/run_all_tests.sh`（14 套、511 项断言）。

---

## 文档

| 文档 | 内容 |
|---|---|
| [`docs/ARCHITECTURE-4.0.md`](docs/ARCHITECTURE-4.0.md) | 4.0 架构：进程拓扑、链路、数据模型（接手开发先读这份） |
| [`docs/14-hooks.md`](docs/14-hooks.md) | Hook 点清单与捕获链路 |
| [`docs/20-rule-maintenance.md`](docs/20-rule-maintenance.md) | **改提取规则前必读**：单源结构、判定分层、语义排类目、语料规范 |
| [`docs/19-portability.md`](docs/19-portability.md) | 路径可移植性：不写死任何机器路径，SDK 位置统一从 `TestPaths` 取 |
| [`docs/WIDGET-HYPEROS-2026-10-30.md`](docs/WIDGET-HYPEROS-2026-10-30.md) | 桌面小组件的坑（资源 ID / dp 缩放 / RemoteViews 白名单） |
| [`docs/DECISIONS.md`](docs/DECISIONS.md) | 决策记录：为什么这么选，以及哪些决定被推翻了 |
| [`docs/HISTORY.md`](docs/HISTORY.md) | 完整演进史 |
| [`docs/legacy/`](docs/legacy/README.md) | 4.0 之前的分析文档（不维护，可能误导，慎入） |
| [`CHANGELOG.md`](CHANGELOG.md) | 每个版本改了什么 |

---

## 致谢

- [@ByteJuno](https://github.com/ByteJuno) —— ColorOS 一条线基本是他在推：通知通道在
  ColorOS 17 / Android 16 上的参数校验、冻结后的 Provider 唤醒放行、短信 Hook 类名适配、CI 修复
  （4.0.3 已逐条移植，见 [`docs/PR-REVIEW-2026-11-05.md`](docs/PR-REVIEW-2026-11-05.md)）；
  4.0.4 又带来两笔：ColorOS 唤醒体检改读 DEX 类定义（原先在真机上必然误报）、
  设置开关的触摸与无障碍交互（`ACTION_MOVE` 一抖就点不动）。每份 PR 都带真机证据和测试。
- [@wangzhen9331](https://github.com/wangzhen9331) —— 桌面小组件的社区改版
  （[仓库](https://github.com/wangzhen9331/xiaomi-hyperos-pickup-code-grabber)）。
  行数自适应与「立即刷 + 补刷」的刷新时序参考了它的做法；实现与数据口径仍以本项目为准。
- [@Seven2023Six](https://github.com/Seven2023Six) —— 界面重构提案与讨论，其中不少判断被 4.0 的 UI 采纳。
- [@VWV2005](https://github.com/VWV2005) —— 早期 ColorOS 16 适配（写入侧），v2.7.0 起整合进本仓库。
- 以及所有提过 issue、贴过日志的人——这个模块的很多修复都是从一行日志开始的。

---

## 许可

[MIT](LICENSE)。仅供个人学习与自用，请自行评估 root 与 Hook 带来的风险。
