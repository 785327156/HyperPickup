# 更新日志（Changelog）

## 0.19.0 — 2026-12-10 — 作者主页链接修正

界面里「作者主页」的 GitHub 链接此前误指向 `github.com/oi`，本版统一更正为派生版
仓库真实账号 `github.com/785327156`。共 4 处：`AUTHOR_URL` 常量、进阶模式「关于」
作者主页行副标题、简洁模式作者主页行副标题、`showAuthorLinks()` 选择器文案。

纯文案/链接修正，无逻辑改动。同批补记 0.18.6 / 0.18.8 / 0.18.9 三版说明（见下）。

## 0.18.9 — 2026-12-10 — 桌面快捷方式权限引导

**「桌面快捷方式」权限：配置清单新增检查项 + 部署到桌面加明确提示。**

该权限（`MIUIOP 10017`）是 MIUI 私有权限，关着时点「部署到桌面」会**静默无响应**，
用户不知道组件为什么加不上。这版把这件事讲明白。

- 「配置清单」新增「桌面快捷方式权限」检查项：未确认显示 ✗、点一下直达权限页，
  去过后标记 ✓ 已确认
- **诚实说明**：该权限第三方没有任何公开接口能读到真实开/关状态（不在 AppOps 公开表、
  不是标准 runtime 权限），所以检查项状态是「你是否已确认去过权限页」，**不是权限真实开关**
- 「部署到桌面」引导弹窗开头加提示：权限未开启会导致系统吞掉创建请求

## 0.18.8 — 2026-12-10 — 负一屏「点添加时好时坏」竞态治本

反编译 12 Pro 智能助理 25.30.81 定位根因：详情页点添加后真正 bind 走 od.c Messenger
总线，`od.c$d` 有 3 个丢弃出口，其中 `handlers.isEmpty()` 即**竞态**——负一屏 widget
handler 尚未注册完成时点添加，消息被丢、bind 不执行。同代码时好时坏，纯注册时序差异。

治本（`ModernNegativeScreenHook.installMessengerRetryHook`）：

- 按结构特征定位 messenger 分发器（**不依赖跨版本漂移的混淆名**）
- 消息被丢（return false）时自动延迟重投同一条消息（15 次 × 400ms），直到 handler
  注册、消息被处理 → 走 PA 完整 bind + stack 登记 → 真上屏
- 一并修掉两个前置断点：`mDataList` 从未填充、`isWidgetAddable` 恒 false

中途试过「自建 AppWidgetHost 直接 bind」兜底，**否掉**：系统层 bind 成功但 PA 自己的
stack 列表不知道该 id，很可能 bind 成功却不上屏，治标不治本。

## 0.18.6 — 2026-12-09 — 修首启点模式按钮无反应/白屏

修复首次启动时点模式切换按钮无反应、界面白屏的问题：主线程等待 RootShell 锁
超时放宽到 20s，避免初始化未完成就响应用户操作。

## 0.18.5 — 2026-12-09 — 「系统桌面」移出作用域推荐

合并 0.18.4 / 0.18.5 两个提交，只做一件事：把「系统桌面」（`com.miui.home`）
从 LSPosed 作用域推荐里拿掉。

### 为什么

这个作用域的唯一用途是读组件在桌面上的真实像素矩形、让预览 1:1。但实测从未生效：

| 检查项 | 结果 |
|---|---|
| LSPosed 里是否勾选 | 勾着（`stateOn` 里 `com.miui.home=true`） |
| 模块日志是否有该进程 | **一次都没有**（只有 system / phone / mms / personalassistant） |
| 桌面私有目录的探针输出 | **不存在** |
| 无障碍替代通道的输出 | **不存在** |

代码里为此另写过一条无障碍通道（`WidgetA11yService`），类注释本身就写着
「LSPosed 在本机（HyperOS + LSPosed 2.2.1）不向 `com.miui.home` 加载模块」
—— 这条路当年就是为绕开桌面注入失败才写的，现在同样没有产出。

取不到时预览本来就会退回「格子 = 屏幕宽 ÷ 列数」换算，误差 1~2px。
既然从来没取到过，留在推荐清单里只会让人以为必须勾、勾了又没效果。

### 改了什么

- `HookTargets` 内置目标 6 项 → 5 项，移除 `com.miui.home`
- 不再向 LSPosed 请求该作用域、不再算进「配置清单」的缺项校验、
  设置页「Hook 目标」不再显示这一行
- **代码路径保留**：`isLauncherModern()` / `LauncherProbe` / `WidgetA11yService`
  均未改动。若某 ROM 上桌面注入能生效，仍可用「自定义 Hook 目标」手动加回

### 实测

「Hook 目标」弹窗从 6 行变 5 行，副标题从「6 项开启」变「5 项开启」：

```
系统框架          已就绪 · 未触发过
电话（Telephony）  已生效 · 2 小时前
短信 App          已就绪 · 未触发过
短信存储          已生效 · 2 小时前
负一屏（智能助手）  已生效 · 2 小时前
```

### 升级后需要手动做一件事

App 不再推荐它，但 LSPosed 里**已勾上的旧项不会自动消失**（那个勾在 LSPosed
自己的配置库里）。请去 **LSPosed → 模块 → 取件码助手 → 作用域** 取消「系统桌面」。
取消后不需要重启。

### 顺带：README 作用域说明重写

原来写「必勾 4 项」，与代码语义对不上 —— `HookTargets` 里 `essential=true`
的只有「系统框架」和「电话」两项，而决定「缺项是否阻塞」的正是 `essential`。
现在按实测证据分三级（必需 2 / 建议 2 / 可选 1），逐项写清它实际负责什么：

| 勾选项 | 包名 | 等级 | 实际作用 |
|---|---|---|---|
| 系统框架 | `system` | 必需 | 通知提取（`NMS.enqueueNotificationInternal`）+ 短信广播 `S1` |
| 电话 | `com.android.phone` | 必需 | `InboundSmsHandler$SmsBroadcastReceiver`，与系统框架互为兜底 |
| 短信 | `com.android.mms` | 建议 | `S4`/`S5H`/`S6` Receiver |
| 电话和短信存储 | `com.android.providers.telephony` | 建议 | `SmsProvider.insert` 入库兜底 |
| 负一屏 | `com.miui.personalassistant` | 可选 | 负一屏组件库能列出本模块 |

---

## 0.18.4 — 2026-12-09 — 「系统桌面」描述如实标注

仅文案改动。`HookTargets` 里桌面项的说明从「读取组件在桌面上的真实像素，
仅供预览参考」改为「仅供预览参考；本机实测注入未生效，勾了也取不到数据，建议不勾」。

**踩坑记录**：用 `build_apk.sh --symbol "中文字符串"` 校验 dex 会误报 FAIL ——
脚本注释里早就写着「dex 里是 MUTF-8，`strings` 抓不到」，这次还是踩了。
校验中文文案只能解包 dex 按 UTF-8 字节直接比对。

---

## 0.18.3 — 2026-12-09 — 自检只看系统版本，不再比对智能助手版本与机型

### 判据变了

负一屏能不能用，**只看系统是不是 HyperOS 3 及以上**。
不再检查智能助手版本，也不再看手机型号和 ROM 号。

原来的门槛是「PA 版本 + 机型 + ROM 三条全等才算已实测」，换机型或换个小版本就报
「未实测 · 类名可能已变」，0.18.2 里甚至因此直接给出「卡在 Picker 列表注入环节」的错误结论
——而实际上组件早就加成功了。

v4.6.0 起负一屏 Hook 就是按方法签名动态定位混淆类的，本来不依赖某一版的类名，
那套版本比对只剩制造假警报的作用。

### 自检三处修正

| 项 | 改前 | 改后 |
|---|---|---|
| 版本基线 | 判 PA 版本是否命中实测表 | **整项删除**，改为「系统版本」判 HyperOS ≥ 3 |
| 桌面已有实例 | 只数标准款 provider → 恒报 0 个 | 数全部 4 个规格（本机实际是 `DesktopRows3`） |
| 负一屏 Hook 日志 | 只判文件存在，且用 App 身份读 PA 私有目录（必然读不到）→ 恒报「尚无落盘日志」 | 走 su 读实际大小（本机 143.2 KB） |

### 一个隐藏很久的根因

`dumpsys appwidget` 全文约 200 KB，正好撞上 `DRAIN_MAX_CHARS = 200_000` 的读取上限，
结尾的哨兵行被截掉，于是判成「su 没跑起来」——桌面实例、负一屏实例、宿主绑定三项
全部降级成「无法确认」。现在在 shell 侧就用 sed 只截实例段（约 2 KB），
哨兵必然落在上限内。

### 实测结果

```
[ OK ] 系统版本 · HyperOS 4.0 · 满足 HyperOS 3 及以上
[ OK ] 桌面已有实例 · 1 个（DesktopRows3）
[ OK ] 负一屏已有实例 · 1 个（已成功添加过）
[ OK ] 负一屏宿主绑定 · 已绑定
[ OK ] 负一屏 Hook 日志 · 已落盘 · 143.2 KB
【结论】负一屏适配已成功：负一屏里已经有本组件的实例，宿主也正常持有它。
```

### 界面

- 「部署到负一屏」不再弹「智能助手版本 X 未实测」，只在系统版本过低时说明原因
- 小组件页说明改为「当前智能助手 X · HyperOS 3 及以上通用适配」
- 适配日志包删掉「实测基线 / 与基线一致」两行，机型与 ROM 标注「信息 · 不参与判定」

### 回归

新增 `test/DumpCountTest.java`（7 例，含专门复现 0.18.2 误判的反向用例），
离线回归从 7 组扩到 **8 组全部通过**。

---
## 0.18.2 — 2026-12-09 — 负一屏自检三处误判：适配其实一直是成功的

用户提供的诊断报告称「负一屏宿主未绑定、卡在 Picker 列表注入环节、类名可能已变」。
实测推翻了这个结论。

**证据一：类名一个都没变。** 解包 PA v25.41.91.00-11202016 的 3 个 dex，
`PickerListViewModel` / `PickerListAppData` / `PickerDetailFragment` / `PickerDetailViewModel` /
`PickerDetailRepository` / `PickerDetailResponse(W|Wrapper)` / `PickerItemContainer` /
`PickerHomeActivity` 全部存在，无一缺失。

**证据二：Hook 装成功了。** 模块日志 `PaCompat scanned classes: 3200` → `install done`。

**证据三：组件添加成功。** PA 自己的 `pickup_pa.log` 记着
`bindAppWidgetIdIfAllowed result=true`、`addWidgetOrMaMl result=true`；
`dumpsys` 里 id=187 就是负一屏上的 `NegativeScreenWidgetProvider` 实例。

所以真正的问题是自检自己算错了，三处：

1. **「负一屏已有实例 0 个」** —— 用 `AppWidgetManager.getAppWidgetIds()` 数实例，
   但那个 API 只返回调用方自己 host 里的实例。桌面和负一屏是别人的 host，
   一个都看不到，所以永远返回 0。改为读 `dumpsys appwidget` 的 Widgets 段，
   按 host 包名 + provider 名匹配；读不到时明确说「无法确认」，
   不再把「没法查」说成「没有」。
2. **「版本基线 未实测」** —— KNOWN 表要求 PA 版本 + 机型 + ROM 三者全等。
   实测机型与当前机 PA 版本完全相同（25.41.91.00-11202016）却判未实测。
   改为 PA 版本相同即视为已实测基线（0.18.3 进一步改为只看系统版本）。
3. **「负一屏 Hook 日志 尚无落盘日志」** —— 只看了文件存在性，没有实际读取内容。
   实际上 `pickup_pa.log` 有 146 KB、完整记录着适配过程。

顺带：「结论」段之前会直接断言「卡在 Picker 列表注入环节」，
这类推断在证据不足时误导性很强。现在实例检测改成 dumpsys 后，
有实例就直接说明适配成功，不再走那条推断。

---


### 判据变了

负一屏能不能用，**只看系统是不是 HyperOS 3 及以上**。
不再检查智能助手版本，也不再看手机型号和 ROM 号。

原来的门槛是「PA 版本 + 机型 + ROM 三条全等才算已实测」，换机型或换个小版本就报
「未实测 · 类名可能已变」，0.18.2 里甚至因此直接给出「卡在 Picker 列表注入环节」的错误结论
——而实际上组件早就加成功了。

v4.6.0 起负一屏 Hook 就是按方法签名动态定位混淆类的，本来不依赖某一版的类名，
那套版本比对只剩制造假警报的作用。

### 自检三处修正

| 项 | 改前 | 改后 |
|---|---|---|
| 版本基线 | 判 PA 版本是否命中实测表 | **整项删除**，改为「系统版本」判 HyperOS ≥ 3 |
| 桌面已有实例 | 只数标准款 provider → 恒报 0 个 | 数全部 4 个规格（本机实际是 `DesktopRows3`） |
| 负一屏 Hook 日志 | 只判文件存在，且用 App 身份读 PA 私有目录（必然读不到）→ 恒报「尚无落盘日志」 | 走 su 读实际大小（本机 143.2 KB） |

### 一个隐藏很久的根因

`dumpsys appwidget` 全文约 200 KB，正好撞上 `DRAIN_MAX_CHARS = 200_000` 的读取上限，
结尾的哨兵行被截掉，于是判成「su 没跑起来」——桌面实例、负一屏实例、宿主绑定三项
全部降级成「无法确认」。现在在 shell 侧就用 sed 只截实例段（约 2 KB），
哨兵必然落在上限内。

### 实测结果

```
[ OK ] 系统版本 · HyperOS 4.0 · 满足 HyperOS 3 及以上
[ OK ] 桌面已有实例 · 1 个（DesktopRows3）
[ OK ] 负一屏已有实例 · 1 个（已成功添加过）
[ OK ] 负一屏宿主绑定 · 已绑定
[ OK ] 负一屏 Hook 日志 · 已落盘 · 143.2 KB
【结论】负一屏适配已成功：负一屏里已经有本组件的实例，宿主也正常持有它。
```

### 界面

- 「部署到负一屏」不再弹「智能助手版本 X 未实测」，只在系统版本过低时说明原因
- 小组件页说明改为「当前智能助手 X · HyperOS 3 及以上通用适配」
- 适配日志包删掉「实测基线 / 与基线一致」两行，机型与 ROM 标注「信息 · 不参与判定」

### 回归

新增 `test/DumpCountTest.java`（7 例，含专门复现 0.18.2 误判的反向用例），
离线回归从 7 组扩到 **8 组全部通过**。

---

## 0.18.1 — 2026-12-09 — 修「链路测试误报写入失败」

### 问题

链路测试显示「写入未成功」，诊断写「尚未执行过写库操作（还没有收到取件短信/跑过一键测试）」。
但记录其实已经写进去了。

### 根因（两层）

1. **Provider 早已异步化**：从 0.8.9 起 `onSms` 是「先回执、再干活」——
   立刻返回 `{rc=0, status=accepted}`，真正的提取/写库在后台线程跑。
   返回的 Bundle 里**没有 `result` 字段**，而链路测试还在读它 →
   永远拿到 null → `wrote` 恒为空 → **无论成功失败都判「写入未成功」**。
2. **诊断答非所问**：那句「尚未执行过写库操作」是 `TodoWriter.lastWriteDiag`
   的初始值。「仅存本机」模式下 `TodoWriter.handle()` 走 `noTodo` 分支
   （记录已进本地库、`ok=true`），完全不调 `runSqlForOutput`，
   所以这个值永远停在初始状态。

### 改法

- 写入后**轮询本地库确认落库**（`findAllByCodeSync`，最多 3 秒），
  不再读那个不存在的字段。
- 区分「仅存本机」配置：此时 `wrote` 为空属正常，判为成功、标题不标红。

### 界面重写

- 结论前置，去掉「解析：通过　识别：通过　写入：通过…」那串标签
- 「LSPosed 注入 / 真实短信拦截 / 通知提取通道」这三项盲区说明压缩成三行短句

### 效果

改前（红）：
> **写入失败** — 取件码解析出来了，但写入这步没通过。诊断：尚未执行过写库操作…

改后（绿）：
> **全链路已跑通** — 整条链路工作正常。这条只记进了 App 的「待取」…
> 已写入：99-9-8981

---

## 0.18.0 — 2026-12-09 — 桌面小组件多规格 · 界面入口再收敛 · 链路测试说明

### 桌面小组件：四种规格可选

设置 → 小组件 → 「部署到桌面」现在会让你选规格：

| 规格 | 实测高度 | 显示行数 |
|---|---|---|
| 标准 | 291dp | 5 行 |
| 加高 | 393dp | 7 行 |
| 大 | 586dp 左右 | 约 9 行 |
| 特大 | 598dp | 11 行 |

**行高与字号始终不变**，行数完全由外框决定 —— 不再有「压行高塞更多行」那种做法。
外框大小本身仍由桌面决定（Android 没有让 App 改组件占位的 API）。

**负一屏做不到多规格**：实测负一屏无视注入的尺寸声明，一律给 143dp（2 行），
多注册 provider 也会被系统映射到同一个。已在代码里留了实测证据，不再尝试。

### 修掉一个真 bug：组件内容显示不全

每行真实高度是 **48dp**（`✓` 按钮 28dp + 上下 padding 各 10dp），
但代码里的行高常量长期写 36、一度改成 30 —— 都比真实值小，
于是算出的行数比实际能放的多，多出来的行溢出被裁（第三行只露出一点）。

现按布局实测值改为 48dp，宁可少算一行也不裁内容。

### 界面

- **首页去掉折叠**：「手动录入取件码」直接平铺展示，并改名「**手动补录**」（原名太长会挤掉副标题）
- **修 bug**：简洁模式下「手动录入」入口原本是死的（只创建了进阶模式的入口，
  而简洁模式没有那个 Tab，点了毫无反应）。现在按模式分流，简洁模式直接把录入页塞进内容区
- **「包裹状态」并入记录页「管理本地记录」**，改名「超时未取标记」，
  与「记录保留期」放一起（同属记录生命周期）
- **设置页去重**：删掉「规则库 / AI 补漏识别 / AI 本机学习」三行（规则页已有）；
  「漏抓记录」统一到规则页；「清理」从「关于」移到「排查」组，改名「清理与残留」
- **写入目标**回设置页「工具」组

### 链路测试说明补全

结果页现在会明确写出**本次测试没有验证什么**：

> LSPosed 注入、真实短信拦截、通知提取通道。
> 它是在 App 内直接调用写入接口，不经过 Hook。

以前只写「全链路已跑通」，容易让人以为注入也通了。

### 安装说明

- 需要已安装 LSPosed，作用域勾选「系统框架」
- 本版改动了注入进程侧逻辑，**安装后请重启手机**
- 桌面已有的旧组件不会自动重建界面，建议长按移除后重新添加

---

## 0.17.0 — 2026-12-09 — 设置页瘦身 · 入口归位 · 首页可折叠

### 入口归位（同一功能只留一个家）

- **设置页删掉「规则库」「AI 补漏识别」「AI 本机学习」三行**。
  规则页顶部「规则来源」卡（0.16.0 建的）成为唯一入口。
  当初两处都留是怕「入口消失」让人困惑；实测同一功能出现在两个页面
  只会让人不知道该点哪个。
- **「漏抓记录」从「设置 → 关于」搬到规则页**「规则来源」卡底部。
  漏抓样本的唯一用途就是生成规则草稿或上报补模板，属于规则域，
  放在「关于」里用户想不到去那找。简洁模式「更多选项」弹窗里那份也一并删除 ——
  现在全 App 只有一处。
- **「写入目标」「包裹状态」从设置页移到首页底部**。
  两者都是配一次就不动的低频项，放首页底部一步可达，不必翻进设置。

### 首页底部「快捷设置」

- 新增一张可折叠的卡，含三行：**手动录入取件码 / 写入目标 / 包裹状态**。
- **默认收起**，点标题行切换；副标题与右侧文字随状态变
  （收起「点击展开 / 展开」，展开「手动录入 · 写入目标 · 包裹状态 / 收起」）。
- 状态存 SharedPreferences，跨启动保持；只改可见性不重建页面，不丢滚动位置。

### 修掉一个真 bug：简洁模式下「手动录入」入口是死的

原先那个入口只在进阶模式创建（`if (!simple)`），因为简洁模式没有 `tabViews[1]`，
而 `showTab(1)` 会被边界兜底静默吞掉 —— **点了毫无反应**。
现在 `openManualEntry()` 按模式分流：进阶模式切 Tab；简洁模式直接把录入页
塞进内容区（复用 `buildManualTab()`，不复制表单逻辑），并设置页头标题与返回路径。

顺带删掉因此成为死代码的 `buildManualEntryEntry`（43 行）。

### 安装说明

- 需要已安装 LSPosed，作用域勾选「系统框架」
- **本版只改界面，不涉及注入进程逻辑**，装完可直接用，不必重启
- 覆盖安装即可，数据不丢

---

## 0.16.1 — 2026-12-09 — 临时文件卫生 · App 侧正则体检 · 一条旧通道退役

### 安全

- **App 进程侧也做危险正则体检**：0.16.0 只补了 `loadForSystemProcess()`（注入进程），
  但 App 自己也是执行方 —— `PickupExtractor.loadUserRulesInternal()` 读到的规则直接进
  `tryMatch`，规则列表的「测试」按钮同样在本进程跑。界面拦得住手输，
  拦不住「直接替换 SharedPreferences 里的 JSON」。现在 `loadAll()` 逐条扫，
  命中则把 `compiledOk` 置 false 并记 `dangerReason`。
  **关键取舍：不把条目从返回值里剔除** —— `loadAll()` 有 6 处调用方，
  其中规则列表靠它渲染；一旦静默剔除，用户看不到也就永远删不掉，反而更糟。
  置 `compiledOk=false` 后 `tryMatch` 与 `syncToSystemProcess` 都会自动跳过。

### 卫生

- **临时 SQL 文件用完即删**：`SystemDirectWriter` 的 `sys_direct.sql` / `sys_probe.sql`、
  `Repair` 的 `lsp_schema.sql` / `lsp_query.sql` 此前从不删除，内容含完整 SQL
  （取件码、驿站名、LSPosed 表结构）。现在统一在 `finally` 里清理。
- **启动清扫历史残留**：`TodoWriter` 的临时文件本来就在 `finally` 里删，逻辑没错，
  但进程被强杀时 `finally` 没机会执行。设备上实测残留 3 个 12-05 的文件，
  mtime 全在 finally 落地之后 —— 所以对策是启动清扫（`HouseKeeping.sweepTempSql`），
  挂在 `LauncherActivity.onCreate` 与 `TodoProvider.onCreate` 两处，
  覆盖「点开图标」与「只被短信冷启动」两条路径。只删自己认识的 `todo_sql_*.sql`。

### 退役

- **移除「冻结免疫直写」通道（`SystemDirectWriter`）**。这条通道设计上假设
  「su 能解决一切」，但实测在 SELinux 强制域隔离下不成立：
  1. 注入进程所在域（`u:r:radio:s0`）**不能 exec `sh` / `toybox`**（`entrypoint` 被拒），
     而代码用 `exec({"sh","-c",...})` 套了一层壳 → 五个 su 路径全 `exit=127`，
     日志看着像「su 没授权」，实际是壳都没跑起来；
  2. **`su` 只提权、不切换 SELinux 域** ——
     `runcon u:r:radio:s0 su -c 'cat /proc/self/attr/current'` 仍返回 `u:r:radio:s0`，
     拿到 uid=0 也读不了待办库；
  3. `sqlite3` 在 App 私有目录（`app_data_file`），`radio` 域 `entrypoint` 被拒。

  三层都要靠开放权限硬解，代价是给电话进程任意 App 私有文件的执行权，不值得。
  该功能的设置页 UI 行早在 0.8.1 就被 `updateSdwDisplay()` 隐藏并强制关闭，
  等于已经废弃了半年，只是类还留着。

- **替代方案（已实测）**：App 进程被系统回收后，**一次 `ContentResolver.call` 就能把它拉起**。
  `am force-stop` 后发短信 → 进程重建 → `rc=0` → 取件码正常写入。
  已改为 Provider 调用失败重试（3 次 × 800ms）。唯一唤不醒的是用户手动冻结 /
  `disable-user` —— 那种情况尊重用户意图、不绕过才是对的。

### 安装说明

- 需要已安装 LSPosed，作用域勾选「系统框架」
- **本版改动了注入进程侧逻辑，安装后请重启手机**
- 覆盖安装即可，数据不丢
- 若装过「HyperPickup 同步目录策略」KernelSU 模块，可以卸载了（已无用途）

---

## 0.16.0 — 2026-12-09 — 规则正则体检 · 开关单路径 · 规则域归并

### 安全加固（接 0.15.0 静态审计结论）

- **注入进程侧补危险正则扫描**：`scanDangerous` 原先只在 `validate()`（界面手输校验）里调用，
  而 `loadAll()`（App 进程）和 `loadForSystemProcess()`（注入进程）都是 `parseRule` +
  `compileRule` 直通。也就是说界面拦得住手输，拦不住「直接替换 `user_rules.json`」。
  这个文件在 `/data/local/tmp/pickup_sqlite/`，被 `system_server` 与负一屏注入进程读取后
  **在它们的进程里执行** —— 一条 `(a+)+$` 这类嵌套量词正则足以让通知/短信线程回溯卡死。
  现在 `loadForSystemProcess()` 在 `compileRule` 前对 `codeRegex` / `placeRegex` 各扫一遍，
  命中即跳过该条规则并记日志。
- **规则集自带正则也体检**：`dashPattern` / `alnumPattern` 是规则集里的自由字段，
  同样会进注入进程编译。`ExtractorRules.compile()` 新增 `checkPatternHealth()`：
  400 字符上限 + 复用 `UserRules.DANGEROUS_PATTERNS` 判据，命中即抛异常，
  由既有 catch 分支回落到内置默认，而不是带着一条会回溯爆炸的正则进系统进程。
  （`DANGEROUS_PATTERNS` 相应从 `private` 放宽到包内可见，判据只此一份。）
- **通知开关读写统一到同一个文件**：`NotiHook.readFlagFile()` 读的是
  `/data/local/tmp/pickup_sqlite/enable_noti_hook`，而界面侧
  `verifyNotiFlagIfRootReady()` / `toggleNotiHookFlag()` 读写的却是应用私有
  `files/rt/enable_noti_hook` —— **两个不同的文件**。当前靠 RemotePreferences（Binder）
  兜着才没暴露；一旦 Binder 通道不可用退回读文件，关掉通知抓取就会失效。
  现在两边统一到 `/data/local/tmp/pickup_sqlite/enable_noti_hook`。

### 界面

- **分段切换按钮配色跟着变**：原来只 `setVisibility` 两个内容宿主，分段按钮自己的配色
  是构建时一次性定死的 —— 选中块会从「通知提取」挪到「规则」，但两个按钮的文字色
  永远停在首次构建时的状态，切回去看着像没生效。现在选中段用 `onAccent`（压在强调色上的
  反色，对比度由调色板自动反推）、未选中段用 `accentInk`，切段时重建分段条本身。
- **规则域三件套归并**：「规则库」「AI 补漏识别」「AI 本机学习」三者本来就是规则域入口，
  原先散在「设置 → 工具」里，和「写入目标」「链路测试」混在一张卡上 —— 用户要从规则页
  跳去设置才能更新规则，路径是反的。现在移到「提取与规则 → 规则」段顶部，独立成
  「规则来源」卡。设置页保留同样三行（两处都能进，不制造「入口消失」的困惑）。
  - 顺带修：规则库徽标原来是单个字段，两处入口会互相覆盖（后建的那份覆盖前一份），
    改成列表统一刷新。
- **「Hook 目标」从「工具」摘出，降级到「排查」组**：它和「写入目标」「链路测试」不是
  一类东西 —— 那几个是日常操作，这个是排查工具，平时不该占视线。放到设置页末尾单独
  一组，副标题直接给汇总（「6 项开启 · 1 项已生效 · 4 项已就绪 · 1 项未生效」），
  一眼能看出有没有异常。**没有删除**：这是唯一能看出「某条链路到底跑没跑过」的地方
  （读 `hook_hits.json`，显示「N 分钟前 · 累计 N 次」），删掉之后出问题就只剩 logcat 可查。
- **删除「补全作用域」行**：「配置清单 → LSPosed 作用域」点进去就是同一个动作
  （`confirmRequestScope`），两个入口做同一件事只会让用户不知道该点哪个。
  作用域相关的动作统一走「配置清单」。
- 相关文案同步：注入成功提示改为指向「设置 → 排查 → Hook 目标」；
  规则页说明改为「先点上面的规则库」，不再指向设置页。

### 验证

- LSPosed 注入 5 个进程：`system` / `com.android.phone` / `com.android.mms` /
  `com.android.mms:mms_service` / `com.miui.personalassistant`
- 通知链路：`3-7-4412` 提取并写入，`status=local_only written=1`
- `hook_hits.json` 从 `n=1` 变为 `n=2`，重启后负一屏重新注入并成功上报
- 离线回归 7 组全绿（Extract 25 / 权威语料 213 / FullReg 20 / ChannelParity 7 /
  TierExclusion 32 / CallerPolicy 9 / NotiEventWindow 8）
- 界面：分段切换配色正确、规则来源三行齐全、设置页「排查」组只有 Hook 目标、
  「补全作用域」已消失

## 0.15.0 — 2026-12-09 — 命中记录改走 Provider Binder，修负一屏永远显示「未触发过」

- **根因（真机实测）**：`HookHit` 要在**被注入的别的进程**里记「这条链路真的跑过」
  （负一屏 uid 10143、电话/短信存储 uid 1001），却直接写
  `/data/data/com.github.hyperpickup/files/hook_hits.json`。那个目录是
  `drwx------ u0_a397` + `app_data_file:s0:c141,c257,...`，跨应用访问被 Unix 权限
  与 SELinux 双重拦住，实测抛
  `FileNotFoundException: ... open failed: ENOENT (No such file or directory)`。
  后果是设置页「Hook 目标」里负一屏永远显示「还没记录到这条链路的实际命中」，
  用户以为功能没生效。
- **改法**：写入方通过 `ContentResolver.call` 把命中事件交给本 App 进程
  （`TodoProvider` 新增 `hookHit` 方法），由本 App 自己落盘。与短信链路同一套 Binder
  通道，不碰文件权限、不依赖 root。只有本 App 进程自己才直接写文件，省一次 Binder 往返。
- **权限**：新增 `CallerPolicy.isTrustedHitReporter`，短信白名单之外单独放行负一屏 / 桌面。
  **单开一张表**而不是塞进短信白名单 —— 否则「起个同名包就能伪造短信」的口子会重开。
  载荷只有 `{包名 → 时间戳 + 计数}`，8KB 上限，只累加不覆盖。
- **过程中修掉两个自己引入的缺陷**：
  1. `isSelfUid` 原用 `ctx.getApplicationInfo().uid` 比较 —— 但被注入进程里反射拿到的是
     **宿主自己的** Application，两者恒等，会误判成「本进程 = 本 App」继续写私有目录。
     改用 `PackageManager.getPackageUid(本模块包名)` 比对当前进程 uid。
  2. 负一屏 Hook 在 `packageReady` 阶段安装，此时宿主 Application 还没创建，
     `currentActivity()` 返回 null，`flush()` 直接返回导致记录永远留在内存。
     加 `scheduleRetry`：宿主主线程 3 秒后重试，最多 10 次，拿到 Context 即停。
- **顺带**：「Hook 目标」里上报真出错时显示具体原因，不再只显示「未触发过」。
- 真机验证：`hook_hits.json` 生成
  `{"com.miui.personalassistant":{"at":...,"n":1,"d":"负一屏组件列表"}}`，
  logcat `HOOK_HIT: applied=1 from uid=10143 pkg=com.miui.personalassistant`，
  无 `HookHit.write failed`、无 `unauthorized`；短信链路回归 PASS。

## 0.14.0 — 2026-12-08 — 配置清单页：每项权限 ✓/✗，点进去直接配

- **新增独立页「配置清单」**：设置 →「开始配置」→「配置清单」。把需要配的东西列成一张清单，
  已就绪的打 ✓、待配置的打 ✗，**待配置的排在上面**（先看还差什么）。
  每行是「标记 + 标题 + 详情 + 右侧按钮」，未就绪显示「去配置」，已就绪显示「查看」。
  整行和按钮都能点——按钮内部会消费点击不冒泡，所以两处监听分开挂。
- **数据源复用体检结果**：直接吃 `Diagnostics.healthCheck()` 返回的 `List<Check>`，
  不再另写一套判定，避免「体检说好了、清单说没配」。
- **修复动作按项分派**：root → Root 管理器；LSPosed 注入 / 作用域 / 配置通道 → LSPosed；
  通知权限 → 系统通知设置；sqlite3 → 重新部署；待办库 → 提示先建一条待办。
- **从系统设置或 LSPosed 返回后自动重查**（`onResume`），不用手动刷新。
- **顺带把三处 smali 补丁回写进 Java 源码**：0.12.1–0.13.1 期间是「apktool 解包改 smali 单 dex 替换」，
  源码一直停在 0.12.1。本次构建前已回写 `Diagnostics.injectedEvidence()`、`showSetupGuide` 弹窗高度、
  `openLsposedManager` 三段式、`LsposedEntry` 死代码清理，否则一编译就把那些修复全丢掉。
- **arm64 aapt2 已装好**：Gradle 加 `-Pandroid.aapt2FromMavenOverride=/usr/local/lib/aarch64/aapt2`
  即可正常 `processDebugResources`，不再需要 qemu 转译或「只换 dex」的绕路。
- 真机验证：清单页显示「全部 7 项已就绪」（root 授权 / LSPosed 注入 / LSPosed 作用域 /
  通知权限 / sqlite3 部署 / 待办库访问 / 配置通道），7 项全 ✓，每项都有「查看」按钮。

## 0.13.1 — 2026-12-08 — 点「启用模块与配置作用域」不再无脑跳 LSPosed

- **问题**：设置里点这一行只会打开 LSPosed 首页，不是模块配置页，用户以为模块没启用。
- **根因**：`LsposedEntry.openModule()` 里 `putExtra("module_package_name", PKG)` 是死代码——
  反编译 LSPosed 2.2.2 确认全包 **0 处** `getIntent()` / `getStringExtra()`，只有一个纯 Compose
  的 Activity，Manifest 也没有任何 deep link。所以除了打开首页什么也做不了。
- **三种判据都试过，前两种不可用**：
  1. `ScopeRequester.isConnected()` 判 `sService != null`，而 `sService` 只有本 App 自己也在作用域里
     才会绑定；本机作用域表里没有本模块，恒 false。
  2. `Repair.lsposedStatus()` 依赖 `/data/data/<pkg>/files/rt/sqlite3`，本机该路径不存在
     （ROM 数据目录重定向），读库失败。
  3. **采用**：root grep LSPosed 的 modules 日志，看有没有本模块注入记录（本机实测 1945 条，
     system / com.android.mms 都有）。
- **最终行为**：日志里有本模块注入记录 → Toast「模块已启用且已注入，无需进 LSPosed」；
  没有 → 才打开 LSPosed，并提示「点模块 → HyperPickup → 启用」。
- 真机验证：连续两次点击该行，前台始终是 HyperPickup，`lsposed manager opened` 一次都没出现。

## 0.12.3 — 2026-12-08 — 「开始配置」弹窗放大到 88% 屏高

- **问题**：点进「开始配置」后弹窗只占屏幕一小块（内容区 24% 高），只能看到前 4 项。
- **根因**：`UiKit.dialog(...)` 第 7 个参数是**内容区高度占屏幕百分比**，`showSetupGuide()`
  传的是 24，所以内容区只有屏幕 24%。
- **改动**：24% → 88%。实测对比：24% 时弹窗顶部 y=366、可见 4 条；72% 时 y=438、9 条偏小；
  88% 时 y=309、9 条全可见；100% 与 88% 几乎一致（受 22dp 内边距限制）。
  选 88% 更稳，不会因状态栏/导航栏高度差异被裁切。
- 注：本版是 smali 单 dex 替换交付，`versionName` 当时仍显示 0.12.1，已在 0.14.0 一并回写源码。

## 0.12.2 — 2026-12-08 — 修「Hook 目标」全判 ✗ + 设置项归并

- **问题 1**：「Hook 目标」里全部显示「注入 ✗」，但系统框架 / 电话 / 短信 / 负一屏其实都在工作。
- **根因（静态反编译确认）**：`Diagnostics.injectedPackages()` 只读**最新的一个** `modules_*.log`
  的**末尾 400 行**。本机实测 `tail -n 400` 只能看到 `system` 一个进程，而全量日志里
  `com.android.mms`、`com.android.phone`、`com.android.providers.telephony`、
  `com.miui.personalassistant`、`system` 全都有 `package ready pkg=` 记录。
  **注入其实成功，是取证窗口太小导致判 ✗。**
- **改法**：`newestModulesLog()` 改为 glob 全部 `modules*.log`；`tail -n 400` → `4000`；
  新增 `injectedEvidence()`，对 6 个期望目标逐个 `grep -aqF` 精确取证
  （`(pkg)[com.github.hyperpickup,` 或 `package ready pkg=pkg`），不受日志轮转与行数限制。
- **顺带修**：`XposedEntry.hookReceiverModern()` 原先丢弃 `before/after` 标志恒传 `true`，
  导致 S1 走 after-hook 路径，已改为透传。
- **问题 2**：要求把「体检与诊断 / 补全作用域 / Hook 目标」三行从设置页移进「开始配置」。
  已移入，行为不变（仍调 `runTroubleshoot` / `confirmRequestScope` / `showHookTargetsDialog`）。
- 真机验证：「Hook 目标」从全部「注入 ✗」变为「已就绪 · 未触发过 · 作用域✓ · 注入✓」。
- 注：本版同样是 smali 单 dex 替换，`versionName` 当时仍显示 0.12.1，已在 0.14.0 回写源码。

## 0.12.1 — 2026-12-08 — 修体检「配置快照」恒红
- **问题**：体检里「配置快照」每台机器都恒定失败（`0/3 个文件是 system_data_file`），用户以为坏了。实测确认这是**代码自相矛盾**：
  - `ProcessSync` 每次写配置都 chcon 成 `shell_data_file`（0.8.8 实测：短信进程 priv_app 域读不了 `system_data_file`）；
  - `Repair.fixConfigLabels()` 体检时又改回 `system_data_file`，两者来回抵消；
  - 更关键的是这条**文件通道早已废弃**——SELinux 审计日志证实 `system_server` 读它被拒（`avc: denied { open } ... tcontext=u:object_r:shell_data_file`），配置实际走的是 RemotePreferences（Binder），那条是通的。
- **改判据**：`配置快照` → `配置通道`，不再看文件标签，改查 RemotePreferences 能否读到内容。这才是真正决定「改设置生不生效」的那条路。读不到时报「连不上 LSPosed 框架服务」并给出具体动作。
- **停用有害修复**：`Repair.fixConfigLabels()` 改为空操作——它把文件改回 `system_data_file` 会让短信进程读不到，等于把「关掉某个短信 App」的开关改坏。文件通道整体废弃，再改标签只剩副作用。
- **无 root 时也查通道**：通道检查走 Binder，本就不需要 root，不再和其它项一起被跳过。
- 真机验证：体检从「配置快照 0/3 失败」变为「✓ 已配置：配置通道」，7/7 全绿。

## 0.12.0 — 2026-12-08 — 保留期可自定义 · 负一屏一次取证 · 通知日志降噪
- **取件后不再立刻删除**：`markDoneAndRemoveSync()` 原先标记完紧接着 `delete()`，取件即删——「已取件」列表恒为空，保留期机制对它完全没生效。现在只标记，由保留期到点自动清理；标记后立刻按当前保留期清一次，改了天数立即生效。
- **保留期默认 3 天，可自定义**：`Retention.DEFAULT_DAYS` 90 → 3；`sanitize()` 从「白名单」（不在 {0,30,90,180,365} 里的一律掰回默认，自定义存不进去）改成「夹取 1～365」；选择器新增 3 天 / 7 天与「自定义…（1～365 天）」输入框，非法输入明确提示而非静默纠正。
- **负一屏适配自检（一次取证）**：新增 `NegativeScreenSelfCheck`，8 项检查一次跑完并给出结论——PA 是否安装、是否基线版本、机型/ROM、自动适配判定、两个 Provider 是否注册、实例数量、**宿主是否已绑定（关键判据）**、Hook 日志位置。结论段直接说明「卡在哪一环」：已绑定 → 问题在展示；未绑定 → 卡在 Picker 注入，按类探测表补候选。
- **自检接入日志包**：`NegativeScreenLogPack` 把自检结果放在报告最前面，用户导出后开发者先看这一段即可，不必翻几千行日志。
- **类探测表**：`ModernNegativeScreenHook` 安装结束时输出 10 个期望类的 OK/MISS 汇总表，MISS 项直接指向「该补哪个候选」。
- **通知日志降噪**：`noti hook entered` 本机实测占日志 69%（10938/15918 行），把 `extract`/`skip` 挤没了。改成「首次 + 每 100 次汇总一行」，保留 hook 存活证据但砍掉约 95% 噪声。
- **补三处静默门槛**：白名单未命中（「没反应」最常见原因，原先一个字日志都没有）、来源已关闭、system 项已关闭、30s 内重复，各记一行；白名单未命中按首次 + 每 50 次限流。
- **修 probeBoundHosts 误判**：`dumpsys appwidget` 里同一 Provider 出现两次（注册表段 + 实例绑定段，本机相隔 700+ 行），原实现遇到第一个就判、8 行内找不到 `host.callbacks` 就报「未绑定」，会假阴性。改为扫描全部出现位置，任一命中绑定即算已绑定。
- 保留期逻辑离线验证 20/20 通过；7 组回归全绿。

## 0.11.1 — 2026-12-08 — 支持不关联小米笔记待办
- **修「关掉系统待办就报同步失败」**：`PickupActions.markBackend()` 原先把「没有目标要写」（循环 0 次）和「写了但失败」都返回 -1，于是只留「软件内部记录」时每点一次取件都提示「系统待办同步失败」，列表页还会弹一个点了必然失败的重试提示。现在「无目标」直接返回 0（无需同步），只有真的写失败才报错。
- **通知栏跳转修正**：`NotificationActionActivity` 只在确实配了系统待办时才跳转到笔记 App；`targetPkg()` 在没配待办时返回本 App 包名，原先会变成「自己打开自己」，已挡掉。重试对话框同样要求真有待办。
- **列表页重试提示收敛**：`PickupListActivity` 的「重试同步系统待办」只在配了待办时出现。
- **写入目标弹窗加状态行**：顶部实时显示「当前：小米笔记待办 + 本机记录」或「当前：仅存本机（不写系统待办，不跨设备同步）」，切换开关即时刷新；正文补充「不想关联系统待办？关掉即可：只留本机，不进笔记、不跨设备同步，识别、提醒、首页待取和小组件全都照常工作」。
- **修设置页副标题不刷新**：原用 `selection().size()` 计数，但 `selection` 恒含「内部记录」这一位，只留本机时仍显示「已选 2 个目标」，且开关切换后不更新。改为复用状态行措辞并在 `afterTargetChanged()` 里就地刷新。
- 离线回归 7 组全绿。

## 0.11.0 — 2026-12-08 — Tab 重构：录入独立成页、短信与规则合并
- **录入独立成页**：原首页顶部的「手动录入取件码」整块搬到新的 Tab 1「录入」，首页只剩待取列表，打开就能看到有哪些码要取，不再被一张长表单打断。首页待取列表下方保留一行「手动录入取件码 ›」入口，跳转到录入页。
- **短信与规则合并**：原 Tab「短信」「规则」合并为「提取与规则」（Tab 2），页内顶部用胶囊分段切换「通知提取 / 规则」，头部副标题跟着分段动态变化。两个分段只构建一次、切换只改可见性，保证 `notiSw` / `blEdit` / `urSubView` 等字段引用不被替换成孤儿视图（这些字段会被 `onResume` 的回调访问）。
- **底栏**：`首页 / 录入 / 提取与规则 / 设置`，录入图标换成 `ic_qr`。
- **录入保存不再跳回首页**：原先保存后 `rebuildUi()`（= `recreate()`）会把用户弹回首页；现在改为就地清空表单 + 收起输入法 + Toast，留在本页可以继续补下一条，去看结果交给新增的「去首页看待取」按钮。
- **修复「恢复」按钮点不动**（0.9.9 起的缺陷）：`UiKit.chipButton()` 内部 `setClickable(true)` 会消费点击、不冒泡到外层 `row`，而「已移除」区的恢复监听原先只挂在 row 上，点按钮完全无反应。现改为监听挂在按钮自身，整行也保留同一监听。
- **修复简洁模式崩溃风险**：简洁模式只构建 `tabViews[0]`，首页新增的录入入口若被点击会 `showTab(1)` → `addView(null)` 崩溃。现在简洁模式不渲染该入口，且 `showTab` 增加边界与空值兜底。
- **分段状态持久化**：`extractSeg` 随 `onSaveInstanceState` 保存，切 Tab 回来不会复位。
- 离线回归 7 组全绿（Extract 25 / 权威语料 213 / FullReg 20 / ChannelParity 7 / TierExclusion 32 / CallerPolicy 9 / NotiEventWindow 8）。

## 0.9.3 — 2026-12-07 — 通知来源开关走 Provider 通道（定稿）
- **通道换向**：`/data/local/tmp/pickup_sqlite` 实测 App 进程写不进（`chmod 0771` 后仍 EACCES），「App 写轻量文件、system_server 读」这条路走不通。改为经已 exported 的 `TodoProvider` 双向传输：App 侧 `call("notiOffSet", csv)`，system_server 侧 `call("notiOff")` 取回 `Bundle["csv"]`。`notiOff` 只允许 `isTrustedSmsUid`（含 UID 1000/1001），`notiOffSet` 只允许本进程。
- **定稿修复 5 处**：① `installModern` 初始化白名单时仍 `addAll(BUILTIN_PKGS)`，system_server 重启会把关掉的来源全塞回来——改为按开关过滤；② `pullNotiOffFromApp()` 只试 `ActivityThread.currentApplication()`（system_server 里通常为 null，通道静默失效）——补 `systemMain().getSystemContext()/getSystemUiContext()` 兜底；③ 拉取排在 `stamp<=0` 的 `return` 之后，快照文件缺失时开关永远不生效——提到判断之前；④ 拉到 CSV 但快照 mtime 未变时不重建白名单——返回值改为「集合是否变化」，变化即重建；⑤ 老用户升级时 `KEY_CSV` 为空会返回 `""` 把已关来源冲成全开——缺键时以 `KEY_OFF` 重建并回填。
- **失败提示对齐现实**：开关写失败不再是「目录没权限、补一次 root」，改为提示模块配置通道无响应、去「体检与诊断」核查——旧文案引导的动作已经无效。
- **手动来源增删即时生效**：短信页「添加自定义来源」/ 红叉删除原先只调 `ProcessSync.push()`，而它在 `RootShell.isReady()` 为 false 时静默返回，冷启动后加/删要等下次 root 会话或重启。现补 `notiExtraSet`/`notiExtra` Provider 通道，改完 30 秒内被 system_server 拉到；`getExtraLocal()` 首次访问时从 `ProcessSync` 回填老用户的手动来源，避免升级后全部失效。
- **清理死代码**：删除 `notiQuickStamp`、`readQuickHookOff()`、`quickStamp()`（文件通道废弃后无消费方）。

## 0.9.0 — 2026-12-07 — 通知来源可调、界面重构
- **通知来源可逐项开关**（用户截图「已支持的 App 不要内置」）：新增 `NotiSources`，9 个内置 App 从写死常量变成可调状态；短信页每行右侧由「内置」徽标改为开关，关掉只影响读取它的通知，短信通道不受影响。开关随快照以 `notiOff` 下发，`NotiHook` 在 `handleEnqueueModern` 逐条判定；底部新增「恢复全部内置来源」。
- **弹窗穿透修复**：`UiKit.dialog` 给 `wrap` 垫 `alpha(pageBgColor, 0.94f)` 底色。此前玻璃面板全透明，设置页标题与行文字会透进「Hook 目标」弹窗。
- **状态说明**：`HookStatus.Item.hint()` 按缺失环节给出可执行提示（作用域没勾 / 进程没跑 / 打开一次应用就会注入）；汇总改为「N 项开启 · N 项已生效 · N 项已就绪（等第一条短信/通知触发）· N 项未生效（见下方逐项说明）」；标题 `setSingleLine` 防止「已就绪 · 未触发过」被挤成两行。
- **入口整理**：作者主页与酷安主页合并成一行（点开二选一）；源码仓库留在「关于」；反馈弹窗移除「项目源码仓库」，只留 QQ 群 1025304834（点按复制）与 GitHub Issues。
- **P1/P2**：多段拼接窗口 8s/4 段 → 30s/8 段；`RECENT` 去重指纹加 10 分钟时间窗；`HookHit` 落盘 30s → 2s 并加 `flushNow()`（`TodoProvider.onLowMemory` 主动落盘）；设置页「Hook 目标」副标题加 60s 缓存，不再每次 rebuildUi 都跑 `su + tail 400`；`NotificationActionActivity.handleCopy` 改名 `openTargetAndFinish`。
- **P0（本版前序）**：`hook_off` 轻量开关文件（不依赖 root）、`TodoProvider.onSms` 先回执后后台写库、`HookReload` 对 phone 二次 kill 补注入。

## 0.8.9 — 2026-12-07 — 开关即时生效、短信不丢、反馈加群、作者主页
- **开关不再等 root**：新增 `RuntimePaths.HOOK_OFF_FILE`（`/data/local/tmp/pickup_sqlite/hook_off`，一行 CSV）。`HookTargets.writeQuickHookOff()` 在改开关/加删自定义项/恢复默认时立刻写（App 自身权限，无需 su）；`applyFromSnapshot()` 优先读它，`refreshIfChanged()` 同时看它与 `app_state.json` 的 mtime。此前 `RootShell.warmUp()` 无调用点 + `push()` 前置 `isReady()`，冷启动后改开关不会刷新快照。
- **短信不再被 Binder 超时丢**：`TodoProvider.call()` 的 `onSms` 改为「立刻返回 `rc=0 / status=accepted`」，真正的提取→Room→`TodoWriter.handleDetailed`→`runSqlForOutput`（内含 RootShell，最长 20s）挪到单线程 `pickup-provider`。原来 `SmsBridge` 先 `RECENT.add(fingerprint)` 再 call，一旦超时那条短信既没写入也不会重试。
- **电话进程 Hook 不再永久丢**：`HookReload.commands("com.android.phone")` 由单次 `kill -9` 改为两次（间隔 3s），逼 LSPosed 在进程重启后再走一轮 `onPackageReady`；实测单次 kill 后 S1/S8 不再安装。
- **反馈增加 QQ 群**：关于 → 反馈改为多渠道弹窗（QQ 群 1025304834 / GitHub Issues / 源码仓库），点 QQ 群即复制群号；简洁模式同一入口一致。负一屏日志包末尾也带上群号。
- **作者主页**：统一为 `https://github.com/oi`（关于页与简洁模式更多选项两处副标题同步）。
- **链接对齐**：`ReleaseNotes` / `ChainTestActivity` / `UserRulesActivity` 里指向旧仓库名 `Xiaomi-HyperOs-pickup-code-grabber` 的地址改为现仓库 `HyperPickup`。

## 0.8.8 — 2026-12-07 — 开关运行时生效、失效方向修正、自定义包名接进通知
- **开关两层化**：新增 `HookTargets.refreshIfChanged()`，按快照 mtime 每 30 秒热重载开关；短信广播 / Provider 写入 / 通知入队三处入口在调用时先判一次 `anyEnabled(...)`。于是「关掉某项」不再需要重启进程或手机，只有「让某个进程以后不再注入」才需要重启。
- **失效方向修正**：`ProcessSync.State` 新增 `parseFailed`；快照文件存在但 Base64 / JSON 解析失败时调用 `HookTargets.failClosed()`，一律按关闭处理并在日志留 `HookTargets FAIL-CLOSED`。文件不存在（首次安装）仍按全开。
- **自定义包名有了真实用途**：`ProcessSync.notiPkgsOf()` 把 `HookTargets.custom(ctx)` 并入通知白名单——自定义项本身没有专属注入点，此前加完只会显示「已就绪·未触发」；现在它同时决定「这个 App 的通知要不要提取取件码」。
- **上游开关双向**：关闭「系统框架」时连带关掉下游，并记 `autooff.<pkg>`；重新打开上游时只恢复这些被连带关掉的项，不动用户自己关的。
- **UI 收尾**：开关后弹窗自动重开（此前 `rebuildUi()` 只刷主界面，弹窗行仍是旧状态）；自定义包名选择器改成带搜索框、最多 60 行（原来一次性列 160+ 项无过滤）；移除自定义包名加确认。
- **写放大**：`HookHit.record` 改为内存累计 + 30 秒落盘一次，不再每命中一次就重写整份 JSON。
- **修「关了仍装 Hook」的根因（SELinux）**：快照目录 `/data/local/tmp/pickup_sqlite` 原标签 `system_data_file`，短信进程（`com.android.mms`，priv_app 域）读它抛 `FileNotFoundException`，于是开关快照读不到、`stateOn` 恒为空、默认全开——表现为「关了短信 App 却仍在抓」。改用 `shell_data_file` 标签（`/data/local/tmp` 本身即此标签），短信进程与 system_server 实测都能读，开关双向生效（关 → `gate wantHook=false` 且不装 Hook；开 → `S4/S5H/S6 hooks=1`）。

## 0.8.7 — 2026-12-07 — Hook 目标开关与逐项生效判定
- 新增 `HookTargets`（内置 6 项目标的唯一事实源）与 `HookStatus`（作用域 / 注入 / 命中三段证据）、`HookHit`（命中时间与次数，不记正文）、`HookReload`（改开关后结束对应进程）。
- `ModernXposedEntry.dispatchPackage` 增加开关闸口：关闭的目标原地 return，一个 `hookAllMethods` 都不执行；`onSystemServerStarting` 同样按 `shouldHook("system")` 短路。
- `Repair.scopeRequired` / `ScopeRequester` 统一改为取 `HookTargets.scopeWanted()`，不再各写一份作用域清单。
- 设置 → 工具新增「Hook 目标」页：逐项开关 + 生效状态 + 自定义包名（支持手动输入与已安装列表）。

## 0.8.6 — 2026-12-07 — 补全作用域走 libxposed service 通道
- 新增 `ScopeRequester`：经 libxposed service 通道（`content://com.github.hyperpickup.XposedService` 的 `SendBinder`）拿到框架侧 `IXposedService`，用 `requestScope` 只补缺失的作用域；不用 root、不写 `modules_config.db`、不打开 LSPosed。
- 设置 → 工具新增「补全作用域」：副标题实时候显示通道状态（未连接 / 已连接 + 框架名与 API / 缺 N 项 / 已齐全），点击二次确认后才请求；失败只提示，不自动回退成 root 写库。
- `app/build.gradle` 增 `implementation 'io.github.libxposed:service:102.0.0'`：该 AAR 自带 `XposedProvider`，authorities=`${applicationId}.XposedService`，合并后即 `com.github.hyperpickup.XposedService`。
- 新增 `tools/probe_scope_channel.py`：装包后跑一次即可判定 provider 是否合并、通道是否能被 content call 触达（依赖 adb，需在宿主侧运行）。
- 版本轨迹同步到 0.8.6，五条要点覆盖 0.8.2–0.8.6 的用户可感知变化。
- 修两处自测暴露的问题：①设置页取副标题时把 String 塞进 `setTag` 再强转 TextView，导致启动即 `ClassCastException` 崩溃，改为按 `UiKit.row` 结构取子 TextView；②连接状态原是 Activity 实例字段，而 `XposedServiceHelper` 只在已有 listener 时回调、不缓存服务，界面重建后误显示「通道未连接」，改为进程级静态持有 + 连接回调 + onResume 补刷。

## 0.8.5 — 2026-12-07 — 体检误报与 LSPosed 直达
- 修「LSPosed 注入」误报：原判据只看「本应用进程有没有被注入」，而本应用根本不在作用域内（模块只需注入 system / 电话 / 短信 / 负一屏 / 桌面），配置完全正确时这一项也一直红着。改为按可靠度三重佐证，任一为真即通过：本进程内存标记 / 标记文件 → LSPosed 配置库 modules_state.enabled + 必需作用域齐全 → LSPosed 日志里的实际注入记录（列出注入了哪些进程、日志多新）。只有三者全拿不到才提示手动确认，且不再断言「未注入」。
- 新增 `LsposedEntry`：体检结果页主按钮改为「去 LSPosed 配置」，直接打开 LSPosed 并带上 module_package_name extra，同时 Toast 明确告诉用户点「模块 → HyperPickup」，不再让人自己找。
- 说明：反编译 org.lsposed.manager 2.2.2 确认管理器没有对外暴露「打开某个模块」的 deep link（MainActivity 只有 MAIN/LAUNCHER 与 APPLICATION_PREFERENCES，模块详情页是 Compose 内部导航），因此外部无法一步直达详情页，只能定位到模块列表并给出明确指引。


## 0.8.4 — 2026-12-07 — 负一屏预览图与桌面一致、不再拉伸
- 负一屏组件库里的预览图改为「用真实小组件布局渲染」：与桌面是同一棵视图树、同一套字体与间距，文字不再出现方块（旧设计稿缺中文字形）。
- 负一屏预览不再拉伸：卡片比例按实测 dp 渲染（4x2 = 359x188dp、2x2 = 188x188dp、4x4 = 359x360dp），并把 PA 的 `PickerItemContainer.showPreviewImage` 里 `FIT_XY` 改成 `FIT_CENTER`，图片等比缩放、完整可见。
- 新增 `WidgetPreviewExport`：启动时幂等渲染三张预览图到缓存与外部私有目录，方便后续更新资源；同时删掉三个旧设计稿 PNG。


## 0.8.3 — 2026-12-07 — 规则库检查反馈可见
- 「设置 → 工具 → 规则库」检查全程可见：开始检查、已更新/已是最新/校验未过/网络不可用都有 Toast；8 秒节流命中时提示“请 N 秒后再试”，不再静默无反应。


## 0.8.2 — 2026-12-07 — 仅保留小米路径、负一屏版本判定修复
- 移除 HyperOS／MIUI 以外的系统适配：删除 Honor/HonorSql/HonorWriter、ColorOs/ModernColorOsProviderWake、ArchiveClassProbe，NotesBackend 只保留 xiaomi 后端，相关分支、权限与作用域一并清理。
- 负一屏版本判定修复：PA 进程 Application 尚未创建时，直读其 base.apk 的 AndroidManifest.xml 取版本，日志恢复 `[实测基线]` 判定。
- 规则页去掉重复的「规则库」入口，规则检查与长按强更只保留「设置 → 工具 → 规则库」。


## 0.8.1 — 2026-12-05 — 负一屏适配与诊断改进
- 已实测基线同时核对机型、ROM 与智能助手版本，避免跨机型误标；HyperOS 3/4 其他设备继续采用通用适配。
- 日志包对空日志给出准确边界，不再把采集不到日志等同于用户未打开负一屏。


> 完整开发历程见 [docs/HISTORY.md](docs/HISTORY.md)。
>
> **版本号规范**：`version.properties` 里两个独立字段——
> `VERSION_NAME`（点分，界面与 Git 标签用，如 `V4.0.3`）与 `VERSION_CODE`（整数，只管升级判定与
> 规则兼容性闸门，如 `403`）。**不做推导**：改一处忘另一处的坑已经踩过，别再加规则。
> 详见 [docs/VERSION-MAP.md](docs/VERSION-MAP.md)。

**版本索引**：[0.8.1](#081---2026-12-05--负一屏适配与诊断改进) ·
[0.8.0](#080---2026-12-05--android-应用-id-迁移) ·
[0.7.0](#070---2026-12-05--界面材质--自定义背景图) ·
[0.6.3](#063---2026-12-05--规则页文案与组件设置去重) ·
[0.6.2](#062---2026-12-05--文案与隐私说明校准) ·
[0.6.1](#061---2026-12-05--作者署名调整) ·
[0.6.0](#060---2026-12-05--ai-本机学习--组件皮肤--主题升级) ·
[0.5.2](#052---2026-12-05--酷安主页入口) ·
[0.5.1](#051---2026-12-05--启动不弹更新说明) ·
[0.5.0](#050---2026-12-05--ai-补漏识别--自测后生成规则) ·
[0.4.3](#043---2026-12-05--智能助手推荐作用域修复) ·
[0.4.2](#042---2026-12-04--lsposed-推荐作用域) ·
[0.4.1](#041---2026-12-04--模块描述) ·
[0.4.0](#040---2026-12-04--极简首页--miuix-主题--自动适配机型) ·
[0.3.1](#031---2026-12-04--规则校验重试) ·
[0.3.0](#030---2026-12-04--三状态--货架排序--功能名直白化) ·
[0.2.2](#022---2026-12-04--长按二维码保存到相册) ·
[0.2.1](#021---2026-12-04--识别内核-v15--解除规则冲突) ·
[0.2.0](#020---2026-12-04--玻璃预设--工坊可滚动--镜像切换) ·
[0.1.1](#011---2026-12-04--打赏页接入收款码) ·
[0.1.0](#010---2026-12-04--全新词汇体系--液态玻璃铺开--机型加固) ·
[0.0.1](#001---2026-12-04--hyperpickup-版本线重启) ·
[4.8.0](#480---2026-12-04--更名-hyperpickup-液态玻璃主题-界面精简) ·
[4.7.0](#470---2026-12-04--负一屏适配日志一键打包) ·
[4.6.0](#460---2026-12-04--负一屏跨版本通用适配) ·
[4.5.0](#450---2026-12-04--去掉点击取件码自动复制) ·
[4.4.0](#440---2026-12-04--双端小组件独立外观) ·
[4.3.0](#430---2026-12-01--识别准确性与规则同步升级) ·
[4.2.0](#420---2026-11-19--规则-v13--小组件与取件记录打磨) ·
[4.1.0](#410---2026-11-11--荣耀-magicos-适配社区-pr-17) ·
4.0.6 ·
4.0.5 ·
4.0.4 ·
4.0.3 ·
4.0.2（2026-10-31）· 4.0.1（2026-10-31）· 4.0.0（2026-10-30）· 3.1.1（2026-10-17）· 3.1.0（2026-10-04）

## [0.8.0] - 2026-12-05 · Android 应用 ID 迁移

- Android `applicationId` 从 `io.github.okaidev.pickupcode` 改为 `com.github.hyperpickup`。
- 更新 Provider authority、应用自有广播 action、快捷方式目标包名、Hook 自包名判断、私有数据目录及设备探测/安装脚本。
- Java `namespace`、源码类包名与模块组件类路径也统一改为 `com.github.hyperpickup`。
- 这是 Android 的全新应用身份：不会覆盖旧包安装，也不会自动迁移旧应用私有数据；旧版可继续保留。
- 新包名尚需确认 LSPosed 官方模块目录的重新登记/映射，旧目录记录仍指向旧应用 ID。
- 首页收敛为只显示包裹记录；「开始配置」移入设置，配置清单可直接跳转到 LSPosed、Root 管理器和系统通知权限设置。
- 版本 0.8.0 / 527。

## [0.7.0] - 2026-12-05 · 界面材质 / 自定义背景图

### 材质

- 外观新增「材质」三档：磨砂、玻璃、液态。
  - 磨砂：页面 92~94% 不透明度、卡片 86%，高光与描边很弱，接近实底；
  - 玻璃：保持原有观感（页面 80~86%、卡片 60%）；
  - 液态：页面 70~74%、卡片 46%，高光与描边更强，透出感最明显。
- 材质只改卡片与页面的透明度、高光、描边，不改深浅和配色；`UiKit.glassify` 的缓存键带材质，切换后即时生效。

### 自定义背景图

- 外观新增「背景图片」：走系统文件选择器选图，按屏幕宽度采样后压成 JPEG 存应用私有目录（`files/ui_wallpaper.jpg`，随卸载删除），不保留原图。
- 窗口背景改为「图片铺满 + 一层约 75% 不透明的浅色/深色遮罩」，保证卡片和文字对比度；页面根 View 改用 `UiKit.pageBgColor()` 半透明遮罩色，否则不透明底色会把图整块盖掉。
- 页面根背景保持透明以显示底图，卡片与页面内容使用主题色层；支持更换与移除，读图失败自动退回渐变底色。

### 说明

- 材质与背景图只作用于 App 自身界面；桌面与负一屏小组件的皮肤各自独立，互不影响。
- 版本 0.7.0 / 526。

## [0.6.3] - 2026-12-05 · 规则页文案与组件设置去重

本轮只调整界面结构与文字，不改识别与写入逻辑。

### 规则页

- 删掉与下方入口矛盾的「不需要在这里添加任何东西」；说明压到两段，讲清「官方规则覆盖主流驿站 → 认不出先更新规则库 → 仍不行再写自建规则或用 AI 补漏」。
- 新增「漏识别时」分组：一行「规则库 v15 · 认不出时先更新官方规则」（点击即检查更新）、一行「AI 补漏识别」（带配置状态副标题）。
- 分组与卡片改名去重：「我的规则 / 用户自定义规则」→「自定义规则 / 自建规则」；「过滤与兜底」→「黑名单」（该组本来就只有黑名单）。
- 黑名单卡片补说明：「短信正文含这些词就整条跳过识别」，用户不用猜它过滤的是什么；空状态改为「还没有自建规则 · 点此新建」，不再与顶部说明重复。
- 页头副标题改为「自建规则 · 黑名单 · 漏识别补漏」。

### 小组件设置

- 样式参数只保留一处入口：小组件页移除「配色 / 组件背景色 / 透明度 / 字号」四段，只留「显示取件码」「显示取件地点」「显示内容」和「外观」入口。
- 原因：两页写同一份偏好且旧页会主动覆盖——调字号会顺带把透明度固化成旧档位、选配色会清掉外观页设的文字色、改背景色与皮肤语义重叠。
- 「外观」入口副标题改为「皮肤、颜色、字号、透明度、高光与圆角都在这里」；「显示内容」副标题补「选待取或含已取件」。
- 删掉小组件页的「重置组件样式」——它与外观页的「恢复当前组件默认样式」调的是同一个方法，属于重复入口。
- 设置页「小组件」这一行的副标题由「字号、显示内容与隐私」改为「显示什么、显示几条 · 样式在「外观」里」。
- 死代码清理：删掉 `WidgetSettingsActivity` 里配色 / 色阶 / 字号 / 主题相关的全部字段与方法（`togglePalette`、`buildPaletteChips`、`fillAlphaStrip`、`pickTheme` 等 31 个方法 + 16 个字段），`WidgetPrefs` 里不再有调用者的 `setFontLevel` / `setTheme` / `alphaIndex` / `setAlphaPct` / `alpha` / `setPalette` / `setCustomColor` / `showPlaceEffective` / `maxRows` / `setMaxRows` 与 `ALPHA_NAMES`、`ROW_MIN_DP` 常量，以及 `PickupWidgetProvider.alphaKey` / `escapeHtml`。
- 全仓顺带清掉其它零引用私有成员（`buildHomeTab`、`maybeShowWhatsNew`、`maybeAddUpgradeNotice`、`switchToFullMode`、`showEnvPicker`、`IDENTIFY_SOURCES`、`resolveByPackage`、`P_TIME`、`COL_USER`、`launcherPackage`、`READ_POLL_MS`、`FLAG_ASSET`、`PREVIEW_URL` 等），并用扫描脚本确认 app/src 内已无「私有且零引用」的成员。

### 版本

- 0.6.3 / 525。

## [0.6.2] - 2026-12-05 · 文案与隐私说明校准

本轮只改文案、说明与测试，不改抓取与写入逻辑。

### 隐私说明

- 用户协议与隐私说明重写：区分「本地处理」「可选 AI 联网」「更新联网」三段；明确 AI 补漏需启用并逐条确认才发送、
  手机号与链接在本机掩码、其他个人信息不保证自动脱敏；写明关闭自动更新不等于离线，AI 走独立配置。
- 区分三类数据的清除入口：AI 配置（含尝试删除加密 Key）、漏抓样本、本机学习样本，互不清除。
- README 同步：删除「唯一联网行为是检查更新」「不上传」等与 AI 功能冲突的绝对说法；权限、私有数据可见范围、
  外部运行文件改为按当前行为描述。

### AI 发送确认

- 样本选择器里的发送方先掩码、超长截断；确认页改为完整展示与请求同口径的发送方（≤160 字）与正文（≤4000 字），
  旧版只显示正文前 600 字且不显示发送方，用户无法核对实际发送内容。
- `safeError()` 从「消息含 HTTP 就放行」改为白名单精确匹配，第三方 HTTP 栈带出的接口 URL 不再回显到界面。
- 接口地址格式错误时给中文提示（需要完整 HTTPS 地址），不再抛英文异常原文。

### 文案与入口校准

- 学习面板写明：首页或列表标记取件才记录，通知/小组件按码取件不记录、测试记录不记录；补 200 条上限。
- 漏抓记录副标题改为「可复制上报或交 AI 分析」；开关副标题补「关闭只停新增，已有记录仍在」。
- 设置、Manifest 注释、类头结构注释、README 的功能位置统一到当前导航（短信页通知开关、设置三组、关于里的漏抓记录与清理）。

### 测试

- 新增 `test/AiPrivacyTest`（17 项）与 `test/AiDraftParseTest`（36 项），均已接入 `tools/run_all_tests.sh`；
  `UserRulesTest` 补两条空期望断言（45 → 47 项）。
- 版本 0.6.2 / 524。

## [0.6.1] - 2026-12-05 · 作者署名调整

- 应用内署名由「帅气欧巴」统一改为「帅气的欧巴」：首页副标题、设置关于行、版本信息弹窗、作者卡片与 README。

## [0.6.0] - 2026-12-05 · AI 本机学习 / 组件皮肤 / 主题升级

- AI 本机学习：`AiLearningStore` 在每次「✓ 取件」成功后记录该记录的取件码、驿站与来源短信（测试记录不入库）；本机保存、90 天过期、上限 200 条，同 (sender,sms,code) 去重；设置 → 工具新增「AI 本机学习」可查看按驿站统计、清除样本、生成规则草稿。
- 草稿门槛：同驿站 ≥3 条不同确认样本、码型一致可推导、且不误命中其它驿站样本，才产出草稿；草稿默认停用，进入现有 `UserRules` 编辑器后仍须通过危险正则扫描、捕获组检查、50ms 熔断与强制自测才能保存。
- 组件皮肤：新增磨砂 / 玻璃 / 液态三档（`WidgetAppearancePrefs.skin`），桌面与负一屏独立；未手动设置透明度/高光时按皮肤给默认值。
- 主题升级：米金→鎏金暖光、雾霾蓝→星河蓝、青瓷绿→翡翠流光、藕荷玫瑰→极光紫粉，MIUIX 同步微调；强调色同步加深。
- 负一屏预览：`tools/gen_widget_preview.java` 按 143×143 / 312×143 / 312×297 dp 比例分别生成 `widget_preview_2x2/4x2/4x4.png`，`NegativeScreenHook.previewUrlFor(originStyle)` 按尺寸取图，修复预览被拉伸变形。
- 版本 0.6.0 / 522。

## [0.5.2] - 2026-12-05 · 酷安主页入口

- 设置 → 关于新增「酷安主页」入口，跳转 https://www.coolapk.com/u/1083447
- 简洁模式「更多选项」同步提供该入口

## [0.5.1] - 2026-12-05 · 启动不弹更新说明

- 打开软件不再因新安装或版本变化自动弹出「本次更新」说明；首页版本号仍可手动打开版本轨迹。

## [0.5.0] - 2026-12-05 · AI 补漏识别 / 自测后生成规则

- 漏抓记录支持用户手动选一条短信，经明确确认后发送**脱敏正文与发送方**至用户自配的 OpenAI-compatible HTTPS 服务，分析取件码、来源、地点并生成可编辑规则草稿。
- AI 结果不会自动入库或改官方规则；草稿带原始短信作本地强制自测样本，需用户检查并通过既有 `UserRules.verify()` 才能保存。
- 设置 → 工具新增 AI 服务配置（接口地址、模型、API Key）；默认关闭；API Key 用 Android Keystore AES-GCM 加密，仅存本机，不进入日志/导出。

## [0.4.3] - 2026-12-05 · 智能助手推荐作用域修复

- 根因：本模块是 legacy 模块（`assets/xposed_init` + `xposedminversion`，无 `META-INF/xposed/java_init.list`），LSPosed `InstalledModule.getScopeList()` 对 legacy 模块读 Manifest `xposedscope` → `@array/xposed_scope`；`META-INF/xposed/scope.list` 只在 modern 分支生效。
- 修复：`app/res/values/arrays.xml` 的 `xposed_scope` 数组补入 `com.miui.personalassistant`。
- 0.4.2 新增的 `assets/xposed_scope.list` 对推荐判定不生效，保留为说明性副本。
- 版本 0.4.3 / 518。

## [0.4.2] - 2026-12-04 · LSPosed 推荐作用域

- 核实智能助手（`com.miui.personalassistant`）已在 `META-INF/xposed/scope.list`（LSPosed 实际读取的声明文件）中，无需改动即可进入推荐作用域。
- `assets/xposed_scope.list` 为兼容性冗余副本，内容与标准声明一致；反编译 LSPosed manager 确认 `ModuleUtil.InstalledModule.getScopeList()` 只读 `META-INF/xposed/scope.list`，该副本不参与推荐判定。
- 结论：本版本不新增功能，仅校正文档描述；若界面仍未显示「推荐应用」标签，原因是 LSPosed 管理器进程缓存未刷新，重启管理器或设备后生效。

## [0.4.1] - 2026-12-04 · 模块描述

- LSPosed 模块描述括号统一为「小米笔记待办，自动识别」，与当前默认写入目标一致。

## [0.4.0] - 2026-12-04 · 极简首页 / MIUIX 主题 / 自动适配机型

- 首页只放包裹记录；规则库、写入目标、链路测试、体检与诊断搬进「设置 → 工具」；升级建议卡不再显示，规则检查只更新徽标、不弹 Toast。
- 外观新增「MIUIX 原生」主题（浅灰底、白卡、小米蓝强调色），与浅色/深色/跟随系统并列。
- 新增自动机型适配：内置 Xiaomi 17 Ultra（OS4.0.7 / PA 25.41.91）、Xiaomi 14 Ultra（OS4.0.2 / PA 25.41.87）、Xiaomi 12 Pro（OS3.0.3 / PA 25.30.81）三档基线，命中后不再弹未实测提醒；未命中仍按通用适配运行。
- 适配日志包加多 su 路径与多 logcat 路径兜底，优先读 Hook 落盘日志，头部自动写入机型/ROM/PA 版本；KernelSU/APatch 授权提示更明确。
- LSPosed 推荐作用域保留 com.miui.personalassistant，并在应用内配置向导与排查提示中明确「智能助手」勾选项。

## [0.3.1] - 2026-12-04 · 规则校验重试

- 规则库双镜像首次不一致时，隔 2 秒重拉两份再判定；仅当重试后仍不一致才拒绝更新。
- 覆盖普通检查与长按「强制覆盖」两条路径；防劫持标准不变——最终应用的仍是两份字节完全一致的内容。
- 背景：jsDelivr 在仓库刚推送后短暂缓存旧 rules.json（实测 4059B vs raw 4761B），导致误报「校验未过」。

## [0.3.0] - 2026-12-04 · 三状态 / 货架排序 / 功能名直白化

- 记录状态从「在途 / 完成」扩为「待取 / 超时未取 / 已取件」：入库超过设定天数（默认 3 天，0 关闭）自动转超时未取，也可手动「标未取」；同码新短信让超时件退回待取重新计时。
- 列表 / 首页待取卡 / 桌面与负一屏小组件统一按货架序：驿站分组聚拢，组内按排 → 层 → 号升序；驿站记忆格式、自定义货架顺序（记录页长按驿站名编辑）、解析失败沉底。
- 应用内功能名全面直白化：首页 / 短信 / 规则 / 设置，待取 / 包裹记录 / 写入目标 / 链路测试 / 外观 / 小组件 / 漏抓记录 / 诊断 / 更新 / 打赏。
- 批量检查全部中文文案（1602 条清单），规则示例短信、正则捕获组与内部日志保持原样。

## [0.2.2] - 2026-12-04 · 长按二维码保存到相册

用户反馈：打赏页提示「长按二维码可保存到相册」但实际长按无反应。

### 修复/新增

- 二维码 `ImageView` 绑定长按监听：长按即把该码写入系统相册
  **Pictures/HyperPickup/**（API 29+ 走 MediaStore.Images 分区存储，无需权限；
  API < 29 回退 Download/HyperPickup/），带时间戳命名 + Toast 反馈；
- 提示文案明确两个保存路径：相册（长按）与 Download（下方按钮）。

## [0.2.1] - 2026-12-04 · 识别内核 v15 · 解除规则冲突

用户反馈：点「版本中心 → 立即检查」提示规则完整性校验未通过。日志定位：
`RULES CONFLICT: same version=14 and same updatedAt=... but different content — refused, keep local`
——本地缓存的 v14 规则与镜像返回的 v14 内容字节不一致（同版本同时间不同内容，
按完整性设计属于真分叉，拒绝自动处理）。

### 修复

- 规则集版本进位 **v14 → v15**（内容不变，updatedAt 刷新）：`decide()` 走
  「远端版本更新 → APPLY_REMOTE」，缓存平滑升级，冲突解除；
- 双镜像（jsDelivr + raw.githubusercontent，均已指向 HyperPickup 仓库）返回同一文件，
  与 APK 内置 v15 摘要一致，完整性校验通过；
- 「版本中心」的 App 版本比对同样恢复：releases/latest 与本版对齐后不再报「检查失败」。

### 说明

- 后续修订规则内容时，务必同步 `version` +1 并刷新 `updatedAt`，
  否则同版本不同内容会再次触发 CONFLICT 保护（这是防劫持的设计，不是 bug）。

## [0.2.0] - 2026-12-04 · 玻璃预设 · 工坊可滚动 · 镜像切换

### 玻璃预设（玻璃工坊）

- 新增六套一键预设：**冰川 / 云雾 / 琥珀 / 薄暮 / 曜石 / 松石**——
  每套含玻璃底色、文字色、透明度、高光、圆角的完整组合，点按即写入当前组件
  （桌面 / 负一屏分开套用），套用后仍可微调；预设圆片本身就是该参数的实时预览。

### 工坊布局修复

- 玻璃工坊整页包进滚动容器：预览被字号 / 内容放大后，下方颜色、滑杆、重置按钮
  不再被截断或遮挡（此前直接 setContentView 固定布局，小屏 / 大字号必遮挡）。

### 镜像切换（仓库更名跟随）

- 仓库更名为 HyperPickup 后，原 `…/Xiaomi-HyperOs-pickup-code-grabber` 路径失效；
  版本检查 / Releases 页 / 规则热更新双镜像（jsDelivr + raw.githubusercontent）
  与适配日志包内的 Issue 链接全部切到 `785327156/HyperPickup`。

## [0.1.1] - 2026-12-04 · 打赏页接入收款码

- 打赏页两张占位卡替换为作者本人的收款码：
  - 微信：`assets/donate_wechat.png`
  - 支付宝：`assets/donate_alipay.jpg`
- 「保存收款码到本地」按钮同步可用（写入 Download 目录）。

## [0.1.0] - 2026-12-04 · 全新词汇体系 · 液态玻璃铺开 · 机型加固

### 全新词汇体系（与上游命名彻底告别）

| 旧（上游） | 新（HyperPickup） |
|---|---|
| 首页 / 通知提取 / 高级规则 / 设置 | **速览 / 捕获 / 引擎 / 中枢** |
| 待取件 | **行动清单** |
| 取件记录 | **包裹档案** |
| 官方规则集 | **识别内核** |
| 取件码写入目标 | **落点配置** |
| 一键链路测试 | **全链路脉冲** |
| 桌面与负一屏外观 | **玻璃工坊** |
| 桌面小组件 | **玻璃组件** |
| 错题本 | **盲区档案** |
| 排查向导 | **诊断向导** |
| 待取 / 已取 | **在途 / 完成** |
| 恢复待取 | **重新入列** |
| 取件码通知 | **到件提醒** |
| 检查更新 | **版本中心** |
| 打赏作者 | **请喝一杯** |
| 更新日志 | **版本轨迹** |

- 筛选「全部 / 在途 / 完成」；列表动作「详情 / 复制 / 完成 / 重新入列 / 删除」。
- 搜索框「搜码 · 来源 · 地点」；排序「按时间 / 按地址」。

### 液态玻璃铺开

- 中枢（原设置）首屏只留「偏好」；玻璃卡 / 弹窗统一 iOS 液态玻璃质感。

### 机型加固

- root 路径补全：KernelSU（`/data/adb/ksu/bin/su`）、APatch（`/data/adb/ap/bin/su`）
  加入 RootShell 与 Diagnostics 候选表；
- 负一屏入口三级回退：显式 Activity → 隐式路由 → 智能助手主界面引导。

### 推荐作用域（LSPosed）

- 新增 `com.miui.personalassistant`（智能助手）说明注释：负一屏组件接入专用；
- 建议勾选：系统框架、电话、短信（小米 `com.android.mms` / 荣耀 `com.hihonor.mms`）、
  电话和短信存储；加强项：系统桌面（预览 1:1）、智能助手（负一屏）。

## [0.0.1] - 2026-12-04 · HyperPickup 版本线重启

- 版本号从 `0.0.1` 重新开始：小修按 `0.0.1 → 0.0.2 → …` 递增，
  大改动（功能 / 重构 / 主题）进位到 `0.1.x`、`0.2.x`。
- `VERSION_CODE` 沿用旧 4.x 线继续单调递增（`490` 起），只管升级判定与
  规则集 `minAppVersionCode` 兼容性闸门，不参与展示。
- 本版内容与 v4.8.0 相同（更名 HyperPickup / 液态玻璃主题 / 界面精简 /
  负一屏日志修复与打包 / 机型适配加固），仅版本线切换。

## [4.8.0] - 2026-12-04 · 更名 HyperPickup · 液态玻璃主题 · 界面精简

### 更名

- 派生版更名 **HyperPickup**：App 名称（桌面图标 / 通知 / 关于页 / 负一屏组件列表）与
  GitHub 仓库名同步；包名 `io.github.okaidev.pickupcode` 不变，覆盖安装不受影响。
- 上游署名（O-kai · MIT）与「源码来源」声明完整保留。

### 主题：iOS 液态玻璃

- `UiKit` 新增 `GLASS` 视觉模式（v4.8.0 起全局启用）：
  - 卡片 / 弹窗改为**半透明玻璃面板**：斜向高光渐变 + 半透明底 + 1dp 亮描边 + 22dp 圆角；
  - 窗口底改为上下渐变（页面底色同步半透明），玻璃卡透出渐变形成层次；
  - 深浅色各自推导（深色 62% 冷黑底 / 浅色 58% 雾白底），与小组件 v4.4.0 的玻璃效果同源。
- 静态平面卡与硬阴影全部退役；`GLASS=false` 可一键回退旧平面风。

### 界面精简

- **设置页**：页首「打赏作者 / 反馈与建议」两张卡移入「关于」组——打开即见「基础设置」；
  低频入口不再占首屏。
- **桌面小组件设置页**：负一屏说明三行长文案压成两行短文案。

### 修复（负一屏适配日志）

- `NegativeScreenLogPack.section()` 三处缺陷（Xiaomi 17 Ultra / HyperOS 4.0.4 实测复现）：
  1. `/system/xbin/logcat` 在 Android 8+ 不存在；
  2. `2>&1 | tail` 把 shell 报错并进 stdout，报错文本被当成日志内容原样返回
     （表现为段内容是 `/system/bin/sh: ... inaccessible or not found`）；
  3. `logcat -d -s` 只读 main 缓冲（2 MiB，轮转快），Hook 安装日志早已被冲掉。
- 修复后取数顺序：Hook 进程落盘文件 → `logcat -b all -d -s`（stderr 分离）→ 老 ROM xbin 兜底；
  报错文本由 `isUsableLog()` 过滤，不再被当日志。
- `NegativeScreenHook.log()` 双写落盘到智能助手私有目录 `files/pickup_pa.log`
  （256 KiB 滚动），App 端 root 读取，不再受 logcat 缓冲限制。

### 机型适配加固

- root 方案路径补全：KernelSU（`/data/adb/ksu/bin/su`）、APatch（`/data/adb/ap/bin/su`）
  加入 `RootShell.SU_BINS` 与 `Diagnostics.suExecPublic`。
- 负一屏入口三级回退：显式 Activity → 隐式 `widget://picker/detail` 路由 →
  打开智能助手主界面引导手动添加；适配不同机型 PA 内部结构差异。
- 报告新增「当前机型 ROM」字段，与实测基线对照（一致 / 通用适配范围）。

## [4.7.0] - 2026-12-04 · 负一屏适配日志一键打包

配合 4.6.0 的跨版本通用适配：其它版本的智能助手失效时，一键导出排查所需信息。

### 新增

- **设置 → 桌面小组件 →「打包负一屏适配日志」**：点一下即生成 txt 并拉起分享，内容包含
  - 模块版本、负一屏实测基线、当前安装的小米智能助手 versionName / versionCode（标注「已实测基线 / 未实测 · 通用适配已启用」）；
  - 机型与 HyperOS 增量版本号；
  - root 提取的 `PickupNegative` 全量日志（PaCompat 扫描类数、每个 Hook 点成败）；
  - root 提取的 `PICKUPDEBUG` 近 400 行（注入进程、链路状态）；
  - root logcat 受限时给出 `adb logcat -d -s PickupNegative:*` 备用命令，不给「无日志」假结论。
- 报告沿用诊断报告的脱敏与导出机制（Download 目录 + 系统分享面板）。

## [4.6.0] - 2026-12-04 · 负一屏跨版本通用适配

用户要求「解决其他版本的智能助手通用的问题」。v4.4.0 引入的负一屏 Hook 写死了
实测版本（25.41.91.00-11202016）的混淆类名 `utils.e1`（MIUIWidgetCompat）与
`o9.c`（DragHelper），换一个版本的智能助手就会失效。本版把版本敏感的部分全部改为
**运行时按签名特征动态定位**。

### 变更

- **新增 `PaCompat` 兼容层**：
  - 通过 `PathClassLoader → dexElements → DexFile.entries()` 枚举智能助手 APK 全部类名；
  - 过滤出「疑似混淆类」（全小写短名段）与 `utils` 包，逐个 loadClass（不触发静态初始化）；
  - 按方法签名特征匹配——参数里必须出现 PA 的稳定类
    （PickerHomeActivity / ItemInfo / AppWidgetProviderInfo），压低误伤率。
- **独立进程校验放行三层**：
  1. 框架层：Hook `PackageManager.getReceiverInfo`——PA 任何版本都走这个 API 查
     Provider 的 processName，对属于本应用的那份把 processName 改成
     `包名:widgetProvider`，任何版本的校验逻辑自然放行；
  2. 特征层：扫「静态 `(Context, AppWidgetProviderInfo) → boolean`」；
  3. 名字层：回退实测版 `utils.e1.e`。
- **拖拽门禁（DragHelper）**：按「类里同时存在
  `(PickerHomeActivity, ItemInfo, View) → boolean` 与 `(Context, View) → boolean`
  两个静态方法」的特征成对定位；找不到时回退实测版 `o9.c`。
- **bean 构造器自适应**：`PickerListAppData` / `PickerDetailResponseWidget` /
  `PickerDetailResponse` 实测签名优先；失败时按「参数类型集合包含全部关键 bean 类型且
  参数最少」选构造器，并按「参数类型逐位填充」构造实参。
- **入口放宽**：「添加到负一屏」不再要求 HyperOS 4 / 实测基线版本，
  检测到小米智能助手即显示；未实测版本标注「未实测 · 通用适配已启用」，
  点击添加前 Toast 提示基线与反馈方式（logcat 过滤 PickupNegative）。
- README / 设置页文案同步更新。

### 说明

- 智能助手业务类结构仍可能在大版本更新时变化；任何 Hook 点失效只会打日志降级
  （TAG=`PickupNegative`），不会崩溃。其它版本若不可用，请带日志反馈。
- 桌面小组件不受影响。

## [4.5.0] - 2026-12-04 · 去掉点击取件码自动复制

用户要求「去除点击取件码后复制取件码的功能」。本版把所有**隐式**写剪贴板的行为去掉，
复制只保留显式入口，避免误触就改掉正在输入的内容。

### 变更

- **桌面小组件**：点击取件码 / 地点不再复制到剪贴板（`setOnClickPendingIntent(id, null)`），
  `ACTION_COPY` 广播、`copyAction()`、`WidgetActionReceiver.copy()` 一并删除，
  Manifest 里 `io.github.okaidev.pickupcode.widget.COPY` action 移除。
- **App 首页**：点待取件整行不再复制（原先 `row.setOnClickListener(copyPickupCode)`），
  `copyPickupCode()` 删除；该行只保留「✓ 取件」。
- **取件记录列表**：点整张卡片不再复制（原先 `card.setOnClickListener(copy)`），
  每条右侧的显式「复制」按钮保留不变。
- **通知**：点通知本体不再复制到剪贴板，只打开目标待办 App（`NotificationActionActivity.handleCopy`）；
  通知正文文案由「点击复制并查看待办 / 点击复制」改为「点击查看待办」；
  通知上的「已取件」「查看待办」动作按钮不受影响。
- 首页使用说明、README 的对应文案同步更新。

### 说明

- 取件码在桌面组件与列表里仍完整显示，只是不再自动进剪贴板；
  需要复制时进「取件记录」点显式「复制」按钮。
- 「完整信息」区域的全文复制、错题本导出复制、诊断信息复制等
  **明确是复制用途**的按钮保持不变。

## [4.4.0] - 2026-12-04 · 双端小组件独立外观

本版是**功能增量**：桌面与负一屏小组件从此各存一套外观参数，互不影响；同时把「✓ 取件」的语义收敛为「只移除助手本地记录」。

### 新增：负一屏独立小组件

- 新增 `NegativeScreenWidgetProvider`（HyperOS 负一屏专用 AppWidget 组件），与桌面 `PickupWidgetProvider` 共用取件数据与点击动作，但**样式与刷新分开**。
- 新增 `NegativeScreenHook`，在 `com.miui.personalassistant` 作用域内注入负一屏组件库条目，使「取件码助手」可出现在负一屏组件选择列表；`scope.list` 相应增加该包名。
- 桌面小组件设置页新增「添加到负一屏 · HyperOS 4 适配」入口，走 PA 自身 `widget://picker/detail` 路由直达组件详情；仅当 `ro.build.version.incremental` 以 `OS4.` 开头时才显示可用，避免旧 ROM 误报已适配。

### 新增：桌面 / 负一屏独立外观（组件外观页）

- 新增 `WidgetAppearancePrefs`：桌面与负一屏各用一份 SharedPreferences（`pickup_widget_desktop.xml` / `pickup_widget_negative.xml`），参数互不覆盖，恢复默认只清当前范围。
- 新增 `WidgetAppearanceActivity`（设置 → 桌面小组件 → 桌面与负一屏外观）：可切换「桌面组件 / 负一屏」两个范围，分别调节字号 12–24sp、文字颜色、玻璃底色、背景透明度 20–90%、高光强度 0–100%、圆角半径 12–32dp，带即时预览与分范围重置。
- 文字色与玻璃色支持预设色块和 `#RRGGBB` / `#AARRGGBB` HEX 自定义输入；新增 `widget_glass_12/16/20/24/28/32.xml` 六档圆角渐变资源。
- 新增 `DesktopWidgetPrefs`、`NegativeScreenPrefs` 两个样式门面：分别把新 profile 参数映射到原渲染逻辑，桌面侧在未设置新值时回退旧的 `WidgetPrefs`（主题 / 配色 / 透明度 / 字号），旧设置继续有效。
- 液态玻璃用 RemoteViews 可用的静态渐变 + 描边 + tint + 圆角近似实现：Android 12+ 走背景 tint，旧版本降级为纯色透明填充；**不承诺壁纸实时模糊**。
- 负一屏与桌面共享同一套取件数据刷新，但外观变更只刷新当前 scope 的组件。

### 调整：✓ 取件只移除助手本地记录

- `PickupActions.markDone()` 改为「先标记本地已取 → 同步系统待办 → 移除助手本地记录」，由新增的 `PickupRepository.markDoneAndRemoveSync()` 承担；`PickupDao.delete(id)` 返回受影响行数以便区分「移除成功 / 记录已不在」。
- 通知按码操作（`NotificationActionActivity`）先查同码待取记录：**恰好一条**才执行，多条返回「有多个同码记录，请进入助手选择具体记录」并引导打开列表，不对系统待办做猜测性修改。
- 列表移除后提供 5 秒撤销条，按原 `eventHash` / 来源恢复记录；提示明确「撤销只恢复助手本地记录，不回滚系统待办」。
- 系统待办同步失败时区分两种结果：本地已移除但待办未同步 → 提示并给出「重试」入口（新增 `PickupActions.retryBackend()`）；本地移除失败 → 单独提示。
- 测试标记（`isTest != 0`）不写真实系统待办。
- **原短信始终保留**，本版不申请短信权限、不调用短信 Provider 删除、不改 Room schema。

### 修复

- 字号默认值：`WidgetAppearancePrefs.fontSp()` 原先把「未设置」的 `-1` 夹到 12，导致外观页滑块固定显示 12、桌面组件被强制成 12sp。改为未设置时返回 `-1`，由各 scope 门面回退（桌面 → 旧 `WidgetPrefs.fontScale`，负一屏 → 1.0f）。
- 外观页预览文字色改为按玻璃底色亮度推导（深底白字 / 浅底深字），浅色玻璃下预览不再白字看不清。

### 派生版信息（2026-12-04 追加）

- 应用内所有链接改为派生版仓库与作者主页：项目主页 / 更新日志 / 用户协议 / Issue 上报 / 规则手册 /
  规则热更新镜像 / 更新检查（GitHub Releases API）全部指向
  `github.com/785327156/Xiaomi-HyperOs-pickup-code-grabber`。
- 反馈入口由「QQ 群 / 酷安」改为「GitHub Issues」，应用内署名由上游作者改为 **帅气欧巴**；
  上游 MIT 许可与版权声明完整保留（见 `LICENSE` 的 derivative work notice）。
- 负一屏适配版本基线写入应用：`com.miui.personalassistant` 实测版本
  **25.41.91.00-11202016**（versionCode `2541910`，HyperOS 4.0.7.0.XPACNXM）。
  设置页与添加入口会显示当前安装版本并标注「已适配 / 未实测」，非基线版本不承诺可用。

### 已知限制

- 液态玻璃是静态近似，不是实时背景模糊。
- 负一屏卡片需先在负一屏组件库添加，才会看到实际渲染。
- 桌面已存在的旧组件不会因升级重建视图树，样式异常时先移除再重新添加。

## [4.3.0] - 2026-12-01 · 识别准确性与规则同步升级

规则集仍是 **v13**（本次只改引擎正则，规则数据未变），`minAppVersionCode` 保持 405。

真机两条拼多多「商品待取件提醒」通知里的取件码（`1-3-0924` / `3-4-2860`）
没有进待办，但手动粘进链路测试能识别。排查发现是通知通道特有的组合问题：

- TierA 锚点正则的分隔符类里有 `【】《》「」`，**没有全角圆括号 `（）`**，
  「取件码（1-3-0924）」锚定不到码
- 通知标题「商品待取件提醒」命中 `notifyOnlyPhrases`，Tier0 一票否决，
  连 TierD 弱兜底都跑不到

补 `（）()` 到分隔符类后，两条真机原文都正确出码，来源「拼多多通知」、
地点「海伦堡林隐菜鸟驿站代收点」。语料 179 → **183 条**（含同标题无码反例）。

> 这是**引擎正则**改动，随软件版本生效，规则热更新带不动。
> 前序规则 v13 / 淘宝通知 / 同码合并 / 错题本误报的改动见下方 4.2.0 段。

### 完整信息来源：同一条短信重复出现两次（11-27）

用户真机反馈：取件码 `4-2-6596` 的「完整信息」里，两条一模一样的菜鸟驿站短信
（发送方相同、正文相同，`at` 只差 **64ms**）。

根因是**并发竞态**：

- 同一条短信被两个 Hook 点（短信 Provider 进程 / `com.android.mms` 进程）各抓一次，
  两个进程各自的进程内 `RECENT` 集合独立，互相挡不住；
- 落到模块进程时两次 `ingest()` 并发，`findByEventHash` 的「查不到就写」竞态让
  第二次走同码聚合分支；
- `RawSources.append()` 无脑 `add`，于是同一个 `from+text` 存了两份。

修法两层：

- **判重键 = `from + text`（不带 `at`）**：重收的消息时间戳本来就不同，带上就永远判不出重复。
  `append()` 时不重复追加；`parse()` 时也收敛——**历史库里已经重复的记录在显示/全文复制时
  自动变成一条**，不需要改数据库或让用户清数据；
- **`PickupRepository.ingest()` 加 `synchronized`**，让「查重 → 写入/追加」原子化。

验证：5 项针对性测试（并发重复 / 不同来源 / 不同正文 / 历史重复 / 全文复制）全过，
全量回归全绿；真机 `4-2-6596` 从「来源 3 条」变为「来源 2 条」。

### 系统待办内容：同码后来消息只补空缺（11-27）

用户反馈：同一取件码先来短信、后来通知，内部取件记录的来源/地点会合并更新，
但**系统待办里那条还是第一条短信的旧内容**——两条链路各自为政。

根因：`TodoWriter.handleDetailed` 命中去重指纹（`code|当天`）后直接 `dedup skip`，
不会回头更新已写出的待办。

修法（与内部记录 `mergeField` 前后一致，采用「只补空缺」语义）：

- 新增 `TodoContentMerge.fill()`：把默认模板内容 `取件码 X｜来源｜地点｜时间` 拆开，
  **只在旧值是空缺**（空 / `—` / `未知`）时用新消息的非空值补；已有值保留、时间永不改。
  安全边界：极简（纯码）、自定义模板、已取件追加文案、码不匹配——解析不出一律不动，
  不猜用户格式；
- 命中指纹且待办仍在时，逐个已勾选后端执行补空缺；
- **四个后端统一**：小米 / ColorOS 日历待办 / ColorOS 便签走 `su sqlite3`
  （`NotesBackend.selectContentSqlOf` / `fillContentSqlOf`，WHERE 带「未完成 + 取件码前缀 + 码匹配」），
  荣耀走 Provider（`HonorWriter.fillBlank`，query title → merge → update title）；
- **写入目标开关硬前置**：只遍历 `todoTargets`（用户勾选的后端），关掉的后端不在这个列表里，
  既不新增也不更新。

验证：8 项边界测试（补空缺 / 已有值不覆盖 / 无新信息不写回 / 时间保留 /
自定义格式不动 / 极简不动 / 码不匹配不动 / 已取件不动）全过；全量回归全绿。

### 短信 bulkInsert：不再把云恢复的历史短信当新取件码（11-27）

真机：用户重新登录小米账号后 6 分钟内涌入 **799 条**取件记录，
来自宜宾、杭州等全国各家驿站——手机里所有历史取件短信被一次性重扫。

排查：这批记录 `raw_sources` 的 type **全部是「短信」**（无一条通知），
且集中在 20:17~20:23 → 唯一能一次批量灌入的入口是 `SmsProvider.bulkInsert`。
链路：账号重登 → 小米云恢复短信 → `bulkInsert(几百条历史短信)` →
S8b Hook 逐条 `handleContentValues` → 全部当作新件 ingest。

**不是 date 被重置**：代码里 `handleContentValues` 读了短信 `date`
却只打日志、没用它过滤——历史短信因此全部放行。

修法：**去掉 S8b（不再 hook bulkInsert）**。

- 正常收件一次一条，永远走不到 bulkInsert；会走它的只有云恢复 / 换机迁移 /
  短信备份还原——全是历史短信，没有一条是新取件码；
- 后台误杀本就该由用户锁后台 / 开自启解决，不该用「扫历史」兜底；
- S8（单条 insert）保留——它才是真·新短信兜底；
- 不做 date 存库 / migration，也不调阈值：去掉批量入口就从根上断了这条路。

数据清理（用户要求）：误抓的 798 条内部记录 + 815 条系统待办已按
20:17~20:23 时间窗精确删除；删除前备份至 `/data/local/tmp/*-1127.bak`。
清理后内部记录 15 条、待办 2 条（回到真实数据量）。

### 收件通知：新增开关，默认开启可手动关（11-27）

用户反馈：取件码通知一直弹、没有开关；有用户想关掉——待办和小组件里已经有信息，
不必每次都弹通知栏。

- `Notifier.notifyCodes()` 开头统一关断：prefs `pickup_notify`（默认 true），
  关掉后三个调用方（已写待办 / 仅内部记录 / 写入失败）全部不弹；
- 设置页「基础设置」里「取件提醒」之后加「收件通知」开关，同为铃铛图标 +
  UiKit.Switch，前后呼应；文案讲清只管弹通知、不影响待办/小组件/取件提醒；
- 与「通知取件提取」（从通知里读码）是两回事，副标题里讲清楚避免混淆；
- 与「取件提醒」（定时闹钟）语义不同，不受此开关影响。

真机验证：开关位置正确（基础设置分组内、取件提醒之后），默认开，
点击切换写入 `pickup_notify=false/true`，关闭后不影响待办与小组件。

### 待办排序：自动写入与手动新增用同一水位（11-30）

用户反馈：手动新增的待办能写入，但没出现在最上层、被插到列表中间，ID 顺序混乱。

真机排查（桌面小组件 + 小米笔记待办页 + todo.db）：

- 待办列表严格按 `custom_sort_id` 降序排（实测未完成项 137→136→135→…）；
- **小米笔记手动新增**：block 序列 129→131→…→138，连续 +1，基于「**未完成**待办的最大值」；
  实测新建一条拿到 block 138，当时未完成 MAX=137、全局 MAX=140（差 3 个 block，
  证明它不看已完成的）；
- **我们自动写入**：原来用 `(SELECT MAX(custom_sort_id) FROM todo) + 1048576`
  ——算**全部**（含已完成），把全局水位虚高到 140；
- 两套水位不一致 → 手动新增追不上自动写入抬高的水位 → 插到中间；
  更早还有几条自动/手动撞出相同 custom_sort_id（如 846/848、852/853）。

修法：我们的 INSERT 改成
`(SELECT COALESCE(MAX(custom_sort_id), 0) FROM todo WHERE is_finish=0) + 1048576`
——只算未完成，跟小米手动新增同一基准。

验证：真机上未完成 MAX=138、全局 MAX=140，旧公式算出 block 141、新公式算出 block 139；
用新公式实际插入一条拿到 block 139，接在手动新增的 138 之后，排序正确。测试数据已清理。

> 过渡期历史数据里会有旧公式写的已完成待办与新 block 重叠，但它们分属「已完成/未完成」
> 两组、不混排，不影响显示。以后所有新写入都走同一水位。

### 移除「取件提醒」功能（11-30）

用户判断：系统闹钟 + 待办自带提醒 + 桌面小组件已经够用，App 里再设一个
「每天 N 点提醒还有多少件没取」是重复提醒，且连带一堆代码。

**全链路移除**（用户确认「撤掉所有东西」）：

- 删 `Reminder.java`（254 行）、`ReminderReceiver.java`、`ReminderSchedule.java`；
- 删 `BootReceiver.java`——它唯一职责就是开机重排提醒；
- Manifest：删两个 Receiver 声明 + `RECEIVE_BOOT_COMPLETED` + `SCHEDULE_EXACT_ALARM`
  两个权限（后者是精确闹钟权限，删掉后少一个敏感权限）；
- `LauncherActivity`：删设置页开关行、时间选择器弹窗、测试按钮、刷新方法、
  onResume 重排调用（连带清掉 173 行）；
- `FeatureTest`：删 4 项提醒调度测试及调用；
- 真机确认：设置页「取件提醒」行消失、无编译残留。

> 精确闹钟权限此前是「取件提醒要准时」引入的（setExactAndAllowWhileIdle），
> 提醒移除后再无用途，一并撤销——这也让权限申请更干净。

### 模糊效果并入「外观」弹窗（11-30）

用户要求：同类视觉设置归堆，别让低使用频率的开关占设置页一行。

- 设置页删「模糊效果」独立行（含 `blurSw` 变量）；
- 「外观」弹窗加第三段「底栏效果」：半透明 / 纯实底，用与主题、配色
  完全相同的 `segmentRow` 分段控件（前后呼应）；
- 「外观」行副标题由「主题 · 配色」扩为「主题 · 配色 · 底栏效果」，
  一眼看全三项视觉设置。

真机验证：设置页不再有「模糊效果」行；外观弹窗三段样式一致；
点「纯实底」后副标题同步变「实底栏」、底栏生效；测试后恢复默认半透明。

### 规则同步：版本优先 + 时间戳仲裁（12-01）

场景：本机测试改了规则、辅助对话也推了同版本规则到云端 → 同版本号不同内容，
旧逻辑只看版本号（相同就跳过），本地和云端永远分叉、用户拉不到云端修复。

真机还发现一个 bug：`fetchRules()` 做「同版本锚定」时，hash 取 APK 内置、
版本却传「当前生效版本」——本地热更过、APK 没重打时，正常的同版本更新
被误判成 BUNDLED_MISMATCH 拒绝。

修法（7 处）：

1. `rules.json` 加 `updatedAt`（ISO 8601 带时区，构建期校验格式）；
2. `ExtractorRules` 解析/序列化 `updatedAt`，`createDefault()` 用 GeneratedRules.UPDATED_AT；
3. `RuleIntegrity` 加 `decide()`：版本优先 → 时间兜底 → hash 断同；
   修锚定版本传参（改传 GeneratedRules.VERSION）；
4. `UpdateCenter.fetchRules()` 接 decide()；本地 hash 从缓存文件原文算（与云端同格式）；
5. `build.gradle` 生成 UPDATED_AT 常量 + updatedAt 必填校验；
6. 首页「官方规则集」长按 = 强制用云端覆盖本地（跳过仲裁、保留双镜像/smoke/版本闸门），
   副标题写明这个能力；修 rr==4 提示（原来误报「网络不可用」）；
7. 9 项单测覆盖判定表（版本高低/同版本时间新旧/真冲突/时区换算/字段缺失）。

判定表：云端版本高→应用；云端版本低→保留（不降级）；同版本同 hash→不动；
同版本 hash 不同→时间戳新的赢；同版本同时间不同内容→CONFLICT 拒绝。

真机验证：装机后 `asset rules v14 newer than cache v13 — upgraded`，
updatedAt 写入手机缓存；规则行显示 v14 +「长按强制用云端覆盖」；
长按触发强制拉取、无崩溃（云端未推规则时提示网络不可用，符合预期）。

## [4.2.0] - 2026-11-19 · 规则 v13 + 小组件与取件记录打磨

> 4.1.0 之后这一波的全部改动：规则集 v13、小组件外观与添加入口、取件记录排序与原文、更新日志。

### 小组件外观：配色、透明度、字号、显示内容

这一段的设置项是按「用户在桌面上真正看到的」来做的，不是一堆开关堆着。

- **配色**：五套现成主题（彩虹 / 夕阳 / 极光 / 樱花 / 单色），另有 24 色自定义；
  选色盘在页内展开，不弹窗——弹窗正好盖住实时预览，选色时看不到效果
- **点色只改预览，点「确定」才落盘**：试色试到一半反悔不会留下痕迹
- **透明度七档**：实底 / 微透 / 轻透 / 半透 / 偏透 / 很透 / 全透。
  浅色主题下色块是白的，白页面上看不出「实底→全透」的区别，所以色阶下面铺了一块
  与主题相反的底色（浅主题铺深灰、深主题铺浅灰），七档的变化才看得出来
- **透明度七块的字色跟着配色走**，但按各自色块的实际底色做明度校正（对比度 ≥2.6），
  不会在浅色板上出现白底白字
- **单色配色的小字显示真实色值**（如 `#1C1C1E`），不再只写「单色」两个字
- **字号与显示内容**（取件码 / 地点 / ✓ / 已取件）都可调

### 小组件预览：把桌面上的那块格子还原出来

预览以前是一张普通卡片，滚到下面就被挡住了；调字号、配色时看不到效果。

- **预览固定在页面最下方**，上面怎么滚都不影响
- **桌面上没放组件也能预览**：用一块中性背景当底，用户可以先调好字号、显示项，
  添加组件后同一套设置直接生效，不再「还没添加就什么都不能试」
- **预览展示整块格子**（桌面拖尺寸那个蓝框），不是卡片本身。框不裁圆角——
  曲边由里面的卡片负责
- **四边留白一致**：以前卡片贴左边缘时左边留白被夹成 0、右边还有 12dp，看着不对称。
  现在预览框以卡片为基准向四周各扩 12dp，不夹屏幕边界
- **底部按卡片底收口**：按格子框裁会把桌面搜索栏一起裁进来（组件正下方 44px 就是它），
  预览底部因此露一块灰。现在下边收到卡片底
- **预览条数与标题同源**：标题写的条数和实际画出来的一致，不会出现「1 已取」却没画出来。
  中文地址的删除线只留一条——以前为了凑「双线」叠了下划线，看着像字底划了一道，反而别扭

### 小组件设置页：不再整页刷新

改主题、透明度、配色以前都走 `recreate()` 整页重建，用户看到的是预览闪一下、抖一下、
滚动位置回到顶部（新建的 ScrollView 没有 ID，状态不保存）。

现在改成**就地更新**：换完预览背景、标题值、配色条即刻生效，不闪不抖不回顶。
重画正被点击的那一行时把操作 `post()` 到下一拍，避免在事件分发中 removeAllViews。

`applyDockInsets()` 不再放 `post()`——第一帧 20dp、第二帧 nav+10dp，
dock 高度一变预览就跳，改成建视图时同步算。

### 预览底部灰带与顶部灰带

两个独立的根因，都修掉了：

- **底部灰块**：抓背景前弹了 Toast，450ms 后截图把它裁进背景图；预览底部因此一块浅灰圆角。
  现在抓背景前不弹 Toast
- **底部另一处**：页面 edge-to-edge，dock 只给 20dp 底距，手势条压在预览下沿。
  现在 dock 按 `navigation_bars` 让位（兜底取 `navigation_bar_height` 资源）
- **顶部灰带**：抓背景时状态栏没透出壁纸，顶部一条灰。现在状态栏也透出壁纸

### 无障碍服务改名 + 估算态引导闭环

- **服务名改成「取件码助手 - 桌面位置读取」**：列表里一眼能认出是哪个 App 的
- **「重新校准」只在当前是估算时才提示**：已经精确对齐过就不会再烦用户。
  服务已开但桌面被本页盖住时，弹窗文案换成「已经开启，还差一步」
- **无障碍探针要认两种标题**：切成「显示全部信息」后标题是「取件记录」，
  只认「待取件」会一条都匹配不上（预览一直用旧值）。`plausible()` 高度上限放到 0.92，
  否则 5×9 组件（0.78 屏高）会被当成整屏根节点排掉

### 小组件设置页：预览固定在底部，没有组件也能试

以前「预览」是一张普通卡片，滚到下面就被挡住了；调字号、配色时看不到效果。
现在它固定在页面最下方，上面怎么滚都不影响。

- **桌面上没放组件也能预览**：用一块中性渐变当背景，用户可以先调好字号、显示项，
  添加组件后同一套设置直接生效，不再「还没添加就什么都不能试」
- 预览的条数跟着组件实际尺寸走：4×2 的组件就画 2 条，不会顶到卡片底边
- 整块预览（行高、字号、间距）按同一个系数等比缩，和桌面上看到的比例一致
- **「预览位置」卡片去掉了**：里面只有一句位置说明和一个「重新定位」，
  和「更新背景」本来就是同一件事（都是让预览对齐桌面），现在合并成预览区右上角的
  「重新对齐」——点一次重测位置 + 重抓背景。界面少一行，操作少一次选择
- 换了组件（删掉重加、换了尺寸）会自动作废旧的位置缓存，不会把上一个组件的形状套上去

### 桌面作用域：直接读组件在桌面上的真实矩形

Android 没有公开 API 给「小组件在桌面上的位置」：`getAppWidgetOptions` 返回的是
我们声明的 minWidth 附近的值，`dumpsys` 与 `uiautomator` 都被桌面屏蔽。

唯一准确的数据在桌面进程的 View 树里：`AppWidgetHostView.getLocationOnScreen()`
加宽高，就是「开发者选项 → 显示布局边界」画出来的那个框。

- 新增 `LauncherProbe`：在桌面进程 hook `Activity.onResume`，延迟 800ms 遍历 View 树，
  把所有 `AppWidgetHostView` 的 id 与矩形写进桌面私有目录
- App 在「重新对齐」时顺带用 root 读一次，读到就用真实像素，读不到退回格子换算
- 预览标题会标出当前是「精确对齐」还是「按格子估算」

> 桌面作用域是**增强项**，不进必需清单：少了只影响预览精度，不影响抓取。

### 预览背景与桌面「调整框」对不齐（已修）

上一版是按「组件卡片的深色边缘」反推网格的，而卡片在格子里还有一圈 margin，
于是整块网格被算得偏下、每行偏矮 —— 预览抓到的背景和桌面上那个蓝框差了大半行。

现在按桌面本身的规律算：**格子是正方形，边长 = 屏幕宽 ÷ 列数**。
K90 实测 1200 ÷ 5 = 240px = 80dp，而「尺寸调节」的蓝框正好 240px 一格
（4×2 的框高 479px）。算出 1492~1972，蓝框实测 1491~1970，差 1~2 像素。

- 格子数（几行几列）仍由「桌面上用到的最右/最下边界」推断，不写死
- 只有「网格顶部那一小截留白」用比例（小米约屏高 2%），换分辨率等比缩放
- 裁切不再外扩：蓝框就落在格子边界上，多抓一圈反而对不上

### 长按图标「添加小部件」入口

- 桌面长按菜单里的「添加小部件」是**桌面自己加的**，只对它服务端清单里的合作应用显示，
  标准 AppWidget 第三方应用不会出现，**没有任何 manifest 字段能加进去**。
  所以本 App 用**静态快捷方式**（`res/xml/shortcuts.xml`）在同一张长按菜单里放一条，
  指向已导出的 `LauncherActivity` 再转交小组件页
- 快捷方式图标换成自带底色的版本，不再是透明图标
- **负一屏放不进安卓小部件**：负一屏「+」里根本没有「安卓小部件」入口，
  负一屏只收「小米小部件」maml 卡片，而那是商业化资源位。替代方案是放桌面第 1 页，
  或负一屏放 App 图标

### 添加入口：两个入口合一，透明中转页

长按图标的「添加小部件」以前会先闪主界面、进设置页、再弹回桌面，三次跳转。现在指向全透明中转页，点完直接发请求。

- 请求必须等 `onResume` 之后下一帧再发：`onCreate` 里发会抛 `IllegalStateException: Calling application must have a foreground activity or a foreground service`，表现是「有权限也只弹引导」
- 「重新添加小组件」与「添加到桌面」走同一条 `quickPin`：有权限直接加，没权限才引导
- 透明页不弹任何 Dialog —— 那种窗口上的弹窗会变成点不动也不消失的僵尸窗口；失败落到正常页面再弹
- 判定窗口 600ms → 400ms（实测系统 100ms 内接管）

### 取件记录：地址聚拢 + 完整信息

- 新增排序切换「时间倒序 / 地址聚拢」：分组键是完整地点，组内按时间倒序，组间按各组最新一条倒序（新消息整组压栈顶）；未识别地点单独成组、按自己的时间参与排序
- 「全部」页已取件固定沉底、不参与分组；「待取」「已取」页都可切两种排序
- 搜索与排序叠加，无命中的组整组隐藏
- 每条记录新增「完整信息」：就地展开显示来源原文（类型 / 时间 / 原文），一次只展开一条；「全文复制」只复制原文，解析好的码继续走「复制」
- 逐条保存来源原文，`pickup_records` 加 `raw_sources` 列，Room 1→2 迁移（非 destructive）
- 「管理」从裸文字改成原位胶囊按钮；界面模式两处开关对称化

### 规则集 v12：单段「字母-数字」取件码不再被拆成两个错码

真机样本（三条同模板）：

```
【菜鸟驿站】取件码D-3704的韵达81913包裹到派出所南隔壁快递站，请19:00前取
```

v11 提取出 `3704` 和 `81913` 两个码——**两个都不对**。真实取件码是 `D-3704`
（前面的字母和横杠都是码的一部分），`81913` 是韵达的运单尾号。

根因不在锚点层：TierA 其实已经正确捕获了整串 `D-3704`，
但 `dashPattern` 当时要求「至少两段」（`(?:-段){1,3}`），
单段「字母-数字」被判非法形状直接丢弃；结果集为空后引擎退化到 TierD 弱兜底，
`anyToken` 从 `-` 后面重新起扫，把 `3704` 和后面的 `81913` 一起捡了回来。

取件码部分的三处改动都在规则数据里：

- `dashPattern` 增一条「字母-数字开头、尾段 0~3」的分支——
  `D-3704` / `C-2605` / `M-2` 这类单段码形通过形状校验；
  纯数字仍要求至少两段，裸数字不会因此变成合法码
- `excludeHeadWords` 补 18 个承运商名（韵达/中通/圆通/申通/顺丰/邮政/EMS/极兔…）：
  品牌名后紧跟的**纯数字**按运单尾号排除，「韵达81913」不会再被抓
- `excludeTailPhrases` 补 7 个物流状态词（已发货/已发出/已寄出/已揽收/已签收/派送中/运输中）：
  「您的快递JD-889900已发货」这类不会再被当成取件码

语料 120 → **144 条**（24 条新增：12 条正向覆盖单段码形的各种写法，12 条反向覆盖订单号 /
运单尾号 / 日期 / 柜格号）；顺手删掉了 v10 时代重复贴过两遍的 101~105。
端侧冒烟沙箱同步补 7 条，热更新时会先跑这一关。

> 规则版本 v11 → **v12**，`minAppVersionCode` 仍为 405：规则部分只改数据，
> 4.0.5 及以上的引擎都能直接应用，**不需要发版就能生效**。

### 规则集 v13：同一波的收口（地点词表数据化 + 混排码）

> v12 已于 2026-11-14 推到 main；v13 是**同一波工作的收口**，不是新一轮改动。
> 版本号必须继续递增，是端侧安全门禁决定的——详见 `docs/RULES-V12-REPORT.md` 第九节。

从公开资料里收集到一批真实模板（短信网快递行业模板、众享驿站/快宝驿站规则文档、
光明网的丰巢短信截图、菜鸟取件码说明），批量跑规则引擎后发现两类新问题：

**① 数字字母混排码完全漏抓。** 菜鸟有 `8A3K` 这种 4 位数字字母组合，
旧 `alnumPattern = [A-Za-z]?\d{3,9}` 只认「1 字母 + 数字」或纯数字，
`8A3K` / `A3K8` 一个都抓不到。新分支要求出现「数字-字母-数字」的交替，
这样既能吃下混排码，又不会把 `iPhone15`、`MP3`、`A4` 这类型号当码抓。
固化语料时 `iPhone15` 确实被第一版放宽误抓过，收紧后已修。

**② 地点成色词表搬进规则。** `placeRejectWords` / `placeNoisePrefixes` /
`placeTailVerbs` / `placeGenericWords` / `placeTailNoiseWords` 五张表由 JSON 驱动，
以后补词改规则就行，不用发版。同时把「找店员/找店」这类半句话加进否决词。

新增 24 条真实样本进语料（145~168），其中 19 条正向、5 条反向。
语料总数 **144 → 168**，全量 14 套全过。

**兼容性实测**：把 v4.1.0 那版引擎（用户手机上跑的）原样编译出来，
加载 v13 规则——`runSmokeTest` 返回 `true`，三条真机 `D-3704`/`D-3770`/`C-2605`
与 `8A3K`/`A3K8`/`A-086`/`535212` 全部正确，反例不误抓。
所以这批规则不需要用户升级软件，热更新即可生效。

### 错题本三条误报：通知里的「快递」早就是泛词

从真机 `dedup.xml` 导出当前三条「疑似漏抓」：抖音的客服话术（客户拒收、
退货退款、运费险）、淘宝的在途快递、淘宝的物流状态更新——没有一条是取件短信。

三条都只命中泛词「快递/包裹」，`hasFeatureWords`（错题本入口）返回 true，
但正文没有【订单物流】这种标题，v11 那批状态词一个都没命中。
补 4 条精准短语进 `notifyOnlyPhrases`：在途快递 / 物流状态已更新 /
客户拒收 / 退货退款。刻意不用单字「拒收」以免误杀「包裹被拒收请取回」。

语料 173 → **179 条**：三条真机反例 + 三条「顶着否决词但带合法码」的边界正例，
确保强锚点例外仍能放行真取件短信。

### 淘宝 App 通知：取件码 / 来源 / 地点三处都修

真机通知：

```
【订单物流】您购买的宝贝已送达菜鸟驿站，包裹待签收【取件码-1-9-7026】，
手机号已加密，享号码保护服务，点击查看详情>>
```

- **取件码**：TierA 本来能抓到 `1-9-7026`，但 v9 的「订单物流」纯状态通知
  词表在三处做了整条否决。新增**强锚点例外**——有「取件码+合法码形」就不否决；
  5 条同模板的无码状态通知仍照旧拦截
- **来源**：通知通道改为按包名判定并放在括号品牌之前，统一输出「xx通知」
  （这条是 `淘宝通知`）。包名映射抽到无 Xposed 依赖的 `AppLabels`，
  离线测试终于能验这块
- **地点**：`placePrefixes` 补 `已送达`/`送达`，原本「送达菜鸟驿站」匹配不上

### 同码合并：后到的非空覆盖，空则保留

同一个包裹的短信与通知各带一部分信息，原先只在地点为空时补地点、来源永不更新，
谁先到谁的内容就固定了。现在 `source` / `place` 两个字段都按
`mergeField(existing, incoming)` 独立合并：非空覆盖、「—」保留原样。
决策放在 Java 层以脱离 Room 离线测试，DAO 只负责落库。

语料 168 → **173 条**（2 条正向淘宝通知 + 3 条同模板反例）。
新增单测：DataTest +11（合并规则）、FeatureTest +7（通知来源映射）。

> 强锚点例外与来源映射在引擎里，**随软件更新生效**；`placePrefixes` 是规则数据，
> 热更新即可。强锚点那条不升级的话仍会被拦，等软件更新时一起推。

### 地点提取：不再把半句话当成门店名

地点夹取策略有两条老毛病（v11 就存在）：

```
【菜鸟驿站】取件码为B-12，请到店领取      → 地点「店领」
【妈妈驿站】取货码Z-99001，您的包裹已到店  → 地点「您的包裹已到店」
```

前者的原因是 lookahead 里有单独的「取」，非贪婪匹配到「店领」就收工，
而且旧代码命中第一个匹配就 `return`，后面就算写了真门店名也再看不到；
后者是 `已到` 命中后非贪婪一路吃到句尾。

新增 `plausiblePlaceName()` 成色校验：含「包裹/快件/您的」→ 不是地点；
剥掉尾部动词（领/取/拿/收/寄）后只剩「店/站/柜/点」这类泛称 → 不是地点。
校验不过就继续找下一处匹配，全都不合格返回「—」。取件码才是这条链路的主体，
地点宁可空着，也不能把一句描述写进待办。

> 这处改在引擎里，**要随下一版 APK 才会生效**；不升级的用户取件码照常，
> 只是地点仍显示「店领」。地点回归 13 → 16 条全过。

### 提醒：精确闹钟 + 通知按码拆分

> 「选了 9:00、9:1x 才响」的根因是 `setInexactRepeating` 被系统按省电窗口批量推迟，
> 不是被冻结、也不是算错时间。现在用 `setExactAndAllowWhileIdle` + `fire()`，
> finally 里 `schedule()` 排下一天。`SCHEDULE_EXACT_ALARM` 没授权时降级并给「去开启」。
> 验证口径：`dumpsys alarm` 里 `window=0`、`exactAllowReason=permission`、
> `origWhen` 正好等于设定时刻。

- 通知按取件码拆分：一条短信两个码时，待办两条、通知也两条（以前拼成一条，像漏了一个）。
  id = `2000 + |code.hashCode()| % 900`；第 2 条起走静默渠道 `pickup_quiet`（IMPORTANCE_LOW），不连响；每条各带「已取件」

`setInexactRepeating` 会被系统按省电窗口批量推迟，选 9:00 可能 9:1x 才响。
现在用 `setExactAndAllowWhileIdle`，闹钟窗口为 0、到点就响；没有精确闹钟权限时降级并给「去开启」入口。

一条短信多个取件码时，通知按码拆成多条，第 2 条起走静默渠道；已取件的地址也一起划掉，和取件码保持一致。提醒时间选择器换成滚轮。

### 更新日志：单一数据源 + 首页版本号入口

- **数据与展示分离**：更新日志内容抽到 `ReleaseNotes`（`ENTRIES` / `HIGHLIGHTS`），
  发版只改顶部一条 + `version.properties` 两个字段，不用改界面代码
- **首页版本号那一行可点开「更新日志」**：标题栏与整行点击仍走原来的版本信息弹窗
  （那三页的标题写着功能名，点它弹版本号是意外行为），只有版本号行是新入口
- **只在版本变化后弹一次**：按 versionCode 记，同版本再进不打扰
- **弹窗一屏显示完，不滚动**：只放当前版本要点，不堆历史版本；历史在 CHANGELOG 里
- **QQ 群放第一行**：右侧「复制」按钮一点就复制群号，点击该行也复制
- **卡片内、卡片外、返回键都能关**：卡片外的点击原本会漏给下面的页面
  （点空白反而切了 Tab），把弹窗窗口撑成全屏并在未被子 View 消费时关闭
- **动画**：整张卡片从首页版本号斜向左上展开 / 收回。
  注意缩放对象是**整张白色卡片**而不是里面的内容——只缩内容会看着像原地缩小

### 界面模式：两处对称

设置页和简洁模式「更多选项」里的「界面模式」共用同一个 `buildModeSegments()`：
标题、副标题、右侧两段开关、点击行为完全一致。

- 右侧原来是一个「进阶」文字 + 箭头，看不出这两个是能互相切的状态。
  现在是**两段开关**（简洁 / 进阶），当前项填色，点另一个直接切
- 点当前那个不切换，改成弹切换说明——否则点了没反应像坏了
- 简洁模式的「更多选项」里那一行以前写的是「进阶模式 / 更多规则、来源与设置」，
  现在也改成同一套「界面模式」，两处长得一样

### 搜索与排序叠加

取件记录页搜索只作用当前页签，与排序方式可叠加使用：

- 地址聚拢下只显示**命中的组**，组头写「命中 N / 共 M」，没命中的组整组隐藏，不留空壳
- 「全部」页同时过滤未取段和已取段，保持上下两段结构
- 搜索词变化时清掉展开态，和切页签一致，避免高度错位

- 首页版本号可点开「更新日志」；新安装 / 版本变化后第一次打开自动弹一次，同版本不重复
- 弹窗只有当前版本要点、一屏不滚动，开发者 QQ 群放第一行可一键复制
- 日志数据抽成 `ReleaseNotes` 单一数据源，发版只改顶部一条 + 版本号两个字段
- 设置页「开发者 QQ 群」提到最上面，右侧换成「复制」按钮
- 「小组件自检」入口加回，页面精简成「跑一遍 → 复制结果 → 发群」，复制内容含版本 / 机型 / 三项结论

## [4.1.0] - 2026-11-11 · 荣耀 MagicOS 适配（社区 PR #17）

> 来自 **@GXR-SX** 的整包适配，在荣耀 MagicOS 11 / Android 17 真机上端到端跑通过。
> 这一版的重心就是把「第三家 ROM」补齐。

### 为什么不能照抄小米 / ColorOS

| | 小米 | ColorOS | 荣耀 MagicOS |
|---|---|---|---|
| 待办库 | 小米笔记 `todo.db` | 日历 `tasks.db` | `com.android.providers.calendar/task.db` |
| 表 | `todo` | `Tasks` | `Tasks`（62 列） |
| 完成标记 | `is_finish` | `finish_time` | `complete` + `date_completed` |
| 逻辑删除 | — | `deleted` | `delete_flag` |
| 写入入口 | root 直写 | root 直写 | **有 Provider**：`com.android.calendar.task` |

### 写入：Provider 优先，直写兜底

- 走 `content://com.android.calendar.task/tasks`，只要日历读写权限，**不需要 root**
- Provider 的 insert 内部会 `notifyChange`，桌面小组件就是靠这个即时刷新，
  顺带写进系统搜索索引
- 没权限或 Provider 拒收时回落 `su sqlite3` 直写 `task.db`，写完显式补一次 `notifyChange`

### 表结构运行时自适应（HonorSql）

不写死列名：`PRAGMA table_info` 读出实际存在的列，再按列拼 SQL；认不出的结构直接失败并报真实列名，
不猜。INSERT 末尾带 `changes() > 0` 的标记，上层只认 `PICKUP_OK`——
SQLite 对「被 WHERE 挡掉」不报错，没有这个标记，一次空转会被当成成功写进去。

### 捕获侧

主通道（SmsProvider.insert/bulkInsert）荣耀沿用；补了 `com.hihonor.mms`
这个独立后的短信包名（旧的 `com.android.mms` 在这代机器上不存在），
以及 `CallerPolicy` 的白名单——否则抓到了也唤醒不了模块。

### 顺带修一个跨 ROM 的老问题

去重指纹只记「写过」，不记「还在不在」：用户在日历里把待办删掉后，
驿站重发同一条短信会被永久跳过（现象：取件记录里有、待办里没有）。
现在命中指纹时先查一次「还有没有未完成的待办」，全被删掉才重写，已取件则不重写。

### 不再因为「版本变了」就弹重启提示

首页那张「建议重启一次」以前是**每个版本必弹一次**，用户升级完随手重启了也照弹。
现在只在真的需要时才出现：拿「本次开机时间」和「APK 安装时间」比——
LSPosed 只在进程启动时注入，system_server 只在开机时启动一次，
所以开机晚于安装 = 系统进程里已经是新代码，不提示。

> 真机验证：装 4.1.0 → 重启 → 打开 App，提示不再出现。

### 规则集 v11：状态通知词表按真机样本扩充

把用户那 20 条错题样本逐条归类后，新增 9 个「纯状态通知」词：
订单签收提醒 / 订单物流 / 订单已送达 / 包裹已寄出 / 骑士正在配送 / 骑士已接单 /
商家已接单 / 商品退货提醒 / 上门取件。

这些消息里没有取件码，是电商的进度推送，整条跳过。语料同步补了 15 条反例，
RuleLab 从 110 条增到 125 条，全部通过。

### 错题本只收「真有码形」的短信

原来只要含快递特征词就记，结果真机上 20 条样本全是
「订单签收提醒 / 商品派送通知 / 骑士已接单 / 包裹已寄出」这类状态通知——
本来就没有取件码，谈不上漏抓。现在要求**至少出现一个码形 token**才记。

同时修了详情弹窗：样本一多，正文把按钮顶出屏幕，看起来像「手动上报 / 清空」消失了。
正文限高 45%，按钮常驻底部；「记录疑似漏抓短信」开关移到滚动区外面，
滚动条只覆盖真正能滚的样本列表，不再从开关旁边开始。

### 推荐作用域换成新版声明方式（LSPosed）

新增 `META-INF/xposed/scope.list`（现代模块格式），框架按新版约定写成 `system`。
旧版 `xposedscope` 数组里写的是 `android`，LSPosed 会把它当普通包名，
框架那一项因此进不了「推荐应用」分组。

两种声明并存，老版本 LSPosed 读 manifest、新版本读 scope.list，互不影响。

### 首次使用不再漏勾「Android 系统」

LSPosed 作用域里只有 5 项带「推荐应用」标记，「Android 系统」在列表最底部、没有标记。
新用户按推荐勾完就开始用，结果模块显示已激活却抓不到东西。

现在装完第一次打开会自动核对一次作用域，缺项时弹一屏：列出缺哪几项、
说明「Android 系统在最底部、没有推荐标记」，并给一个直达 LSPosed 的按钮。
勾齐或点过「稍后再说」就不再打扰；查一次要 su，所以每个版本只查一次，不在启动时反复弹授权。

同时修了一个判断错误：LSPosed 2.x 把系统框架记作 `system`，旧版记作 `android`，
原先只认 `android`，会把勾了 `system` 的正常机器判成缺项。现在两者等价。

### 作用域实测：哪几项真的必须勾

在 K90 上逐项取消、每次重启后跑完整链路（注入短信 → 提取 → 本地库 → 小米笔记待办 → 通知通道）：

| 场景 | 作用域 | 短信通道 | 通知通道 | 待办写入 |
|---|---|---|---|---|
| 基线 | 6 项全勾 | ✅ | ✅ | ✅ |
| 取消「笔记」 | 5 项 | ✅ | ✅ | ✅ |
| 再取消「Android 系统」 | 4 项 | ✅ | ✅ | ✅ |

结论：**必勾 4 项**——系统框架、电话服务、短信、电话和短信存储
（「电话和短信存储」从建议升级为必须：它是短信库主通道，少勾时会少一层兜底）。

- 「笔记」从来不是 Hook 目标，写待办走 root 直写库，取消后完全不影响；
- 「Android 系统（android）」与「系统框架（system）」指同一个进程，取消任意一条都正常；
- 老版 LSPosed 只有「Android 系统」这一条，等价可用。

顺带修了一个自己的 bug：判断「缺的是不是框架」时用了子串匹配，
而 `com.android.providers.telephony` 里也含 `android`，导致「只少短信存储」被误报成「少了框架」，
引导文案还讲错方向。已改成按整项比对。

### 补测：框架项「一个都不勾」是什么后果

上一轮只测了「取消重复的 Android 系统、保留系统框架」。这一轮补测了真正的故障场景：

| 作用域 | 短信通道 | 通知通道 |
|---|---|---|
| 只留 system | ✅ | ✅ |
| **system + android 都不勾** | ✅ 仍能抓到 | ❌ **抓不到** |

这就解释了历史反馈里「模块显示已激活、有时灵有时不灵」：
短信主通道挂在 `providers.telephony`，框架没勾也能抓；
通知通道挂在系统进程，框架没勾就完全失效——两条通道表现不一致，看着像随机故障。

顺带确认了引导能认出这个状态：把 `system` 和 `android` 都去掉后打开 App，
会弹出「还差几项才能用 · 系统框架（置顶、带推荐标记；旧版显示为「Android 系统」）」。

### 推荐作用域收紧到 5 项

`xposedscope` 与 `scope.list` 都去掉了「小米笔记」和「ColorOS 便签」——
它们不是 Hook 目标，写待办是 root 直写它们的库，推荐用户勾只是白占作用域。
现在点「应用推荐作用域」只会勾：系统框架、电话、短信（或荣耀「信息」）、电话和短信存储。

已经在作用域里勾着的老用户不受影响，手动取消即可。

### 关于页重做：作者固定、合作者滚动

合作者只会越加越多，原先全塞在一个 TextView 里，滚动条从作者名字旁边开始，加人也得整段重排。
现在版本、简介、作者固定在顶部，只有合作者列表滚动：

- 作者名加粗放大、用强调色，职责缩进在名字下面
- 合作者一条一行：`序号. 名字 · 角色` 加粗，说明缩进一级
- 条目间距收紧，扫一眼就能看完，不会拖很长
- 新增第 6 位：**wangzhen9331**（桌面小组件的行数自适应与两段式刷新参考其改版）

### 顺手加固

`CallerPolicy` 原来只按包名放行。白名单里 `com.huawei.mms` 这种「本机根本没有」的名字，
可以被任意 App 占用后调 Provider 注入假取件码。现在再加一道：
必须是系统应用，或者用户当前设置的默认短信 App。

## [4.0.6] - 2026-11-10 · 去重只认取件码 / 直写开关热生效 / 不再乱让人重启

> 用户带截图报的：同一个取件码在列表里并排两条，
> 一条地点是「菜鸟驿站·南昌世纪中央城B06店」，另一条是「菜鸟驿站·—」。

### 去重判据从「码 + 地点」改成「码」

同一个包裹，短信和 App 通知给出的地点本来就不一样——短信里有门店名，通知里常常只有「—」。
旧判据把地点也算进指纹，于是同一个码被当成两个包裹。

- 本地库：同码且还在「待取」→ 只保留一条，只更新「最后出现时间」；
  后到的来源如果带来更完整的地点，补进已有那条（不新增）
- 已取件的码不挡新的：驿站会复用短码，昨天取完的号今天再来，仍算新包裹
- 系统待办：指纹从「码 + 地点」改成「码 + 当天」，同理

### 冻结免疫直写：改开关不用重启了

`SystemDirectWriter.enabled()` 原先把开关缓存成「每进程一次」，
于是设置里改了开关，系统进程那边要重启才认。

- 改成 5 秒 TTL：先直接读标志文件（便宜，不经过 su），读不到才回落 su
- 都读不到时按「关」处理——宁可关掉兜底，也不让一个读不到的状态把直写通道打开
- 设置页两处提示同步改成「约 5 秒生效」

### 不再动不动让人重启

核对实现后发现，通知来源增删、通知开关、规则集都走 `/data/local/tmp` 的跨进程文件，
system_server 每 30 秒重读一次——**根本不需要重启**。七处提示全部改成真实生效时间。

真正需要重启的只剩：首次安装、作用域变更、换 APK（解析代码在系统进程里）。

升级提示卡也从「重启手机后新代码才会生效」改成两句：
「已经生效：打开、搜索、导出、规则更新」/「还没换：短信与通知的解析代码」。

### 桌面组件进 App 自愈一次

组件原先只在「数据经 Room 写入成功后」刷新。库被别的途径改过、或刷新回调丢了，
组件就会停在旧快照（真机上出现过：库里已删的码还挂在第一行）。
现在 `onResume` 顺手刷一次，打开一次 App 就对齐一次。

### 诊断：区分「库不存在」和「表不存在」

ColorOS 用户报 `Tasks 表不存在`，实际多半是路径不对——`sqlite3` 打开不存在的路径会先建空库，
然后必然报 no such table。现在先判文件在不在，缺文件时提示「日历待办是懒创建的，先手动建一条」，
并扫一遍候选库；表名不符时用 `.tables` 把真实表名打出来。

## [4.0.5] - 2026-11-08 · 一条短信里的多个取件码（规则集 v10）

> 用户上报：【菜鸟驿站】您有2个包裹在xx待取，请凭1-3-1257, 2-4-0274等取件码，尽早取件。
> 只出来第一个。

### 根因

锚点「凭」的正则（TierB）只捕获**一个** token。这条短信的锚点在码前面、码之间用逗号分隔、
末尾用「等」收口——`凭` 匹配到 `1-3-1257` 就停了，`2-4-0274` 根本没进候选。

而「取件码 A、B、C」这种锚点在前面的写法本来就能拆（TierA 抓的是码簇），
所以这个坑只在「凭 … 等取件码」这一类句式上暴露。偶尔能出全，是 TierD 弱兜底
顺手把散落的 token 捞了回来，不稳定。

### 改法

- `patternBy` 从「单个码」改成「码簇」：`A, B, C` 一起捕获，
  末尾允许 `等 / 均 / 都` 收口（「…2-4-0274等取件码」的正确断句）
- 提取侧对码簇逐个拆分，每个码独立成条——待办、内部记录、桌面组件各一条
- 规则集升到 **v10**；`minAppVersionCode` 提到 **405**：
  拆簇逻辑在代码里，老版本即使拉到 v10 也还是只认第一个码，所以干脆不发给它们

### 回归

语料补 5 条，覆盖：2 个码、3 个码、4 个码；逗号分隔与顿号分隔；末尾有「等」与没有「等」；
以及一条「验证码 + 客服电话」的反例，确认不会被多码逻辑带偏。
RuleLab 110 项、全量 14 套全绿。

## [4.0.4] - 2026-11-07 · 合并社区 PR #15 / #16（ColorOS 唤醒体检 + 设置开关交互）

> 两笔都来自社区 @ByteJuno，都在 ColorOS 真机上验证过。本次只合并代码与版本信息，
> 维护者手上没有 ColorOS 实机，HyperOS 侧的回归由本地测试覆盖。

### 🩺 ColorOS 唤醒体检不再误报（PR #15）

原来只检查系统 JAR 里有没有 `ContentProviderHelperExtImpl.class` 这个 ZIP 条目。
但 Android framework JAR 里是 `classes*.dex`，**从来不会有独立 .class 文件**——
所有 ColorOS 机器都会被判成「找不到门禁类，唤醒放行不会生效」。

- 新增 `ArchiveClassProbe`：解析 DEX 的 `class_defs → type_ids → string_ids`，
  按完整类名判断**类定义**是否存在，不把同名字符串引用当成定义
- 兼容 legacy DEX 035–040、多 DEX、反端序；校验头部/索引/偏移/ULEB128 边界，
  并对单个 DEX、累计字节、条目数设预算，坏包按「扫描不完整」处理而不是猜
- 体检文案拆开三种证据：**静态找到类 ≠ Hook 已安装 ≠ 冻结后唤醒成功**，
  未定位到也不再断言「唤醒失效」，改为提示结合本次开机的 WAKE 日志复核

### 🎛 设置开关能正常点了（PR #16）

`UiKit.Switch` 是自绘 View，原先自己处理触摸，有两个硬伤：

- 收到**任意 ACTION_MOVE** 就把 `touchMoved` 置真，手指轻微抖动也算拖动，点不动
- `performClick()` 只调 `super`，切换写在 ACTION_UP 里，于是无障碍点击、键盘、
  程序调用 `performClick()` 都切不了

改为把触摸交回 `View` 自己分发（touch slop / pressed / cancel），
`performClick()` 成为唯一切换入口；补 `class` / `checkable` / `checked` 无障碍语义与焦点；
写入目标整行转发到同一开关（点标题、点空白都能切），启用态与二次确认期间的正确禁用；
关闭内部记录的确认框被取消（取消按钮 / 返回 / 点外部）时，开关恢复原状并解除禁用。

### 🧪 测试

- `tools/test_coloros_gate.sh`：33 项生成样本回归（多 DEX、引用不是定义、
  精确包名、反端序、坏头/越界/坏 ZIP、大小与条目预算），全部通过
- `test/ui/.../SwitchInteractionTest`：Robolectric 下的真实 View 分发回归
  （轻微移动、取消、performClick、无障碍 ACTION_CLICK、键盘、禁用态、整行点击）

## [4.0.3] - 2026-11-05 · 升级提示 / 清理与卸载 / 配置可读性 / README 重写

> 4.0.2 发布后的一轮集中收口。4.0.2 里的轮次记录（第三轮～第十轮）保留在下方，不删。

### 🔁 写入目标模型修正：小组件不是目标（第二轮）

上面那版「待办 + 桌面小组件」多选，模型仍然是错的。错在把小组件当成了一个写入目标——
它没有自己的库，读的是本地库；把它列进目标清单，会造出一个自相矛盾的状态：
数据在库里、桌面看得见、首页却看不见。

真正该让用户选的只有两处，**默认都开**：

| 目标 | 表现 |
|---|---|
| 系统待办 | 小米笔记待办；ColorOS 是日历待办与便签 |
| 软件内部记录 | 首页顶部「待取件」；桌面小组件读的也是它 |

- 关掉「软件内部记录」＝ 不要 App 帮你记：**本地记录全部清空**（删前二次确认并报出条数）、
  首页「待取件」整块消失（标题 / 条数 / 查看全部 / 每条记录），简洁模式同样；
- 同时桌面小组件从桌面移除——App 无权删 launcher 里的实例，做法是先同步刷成
  「取件记录已关闭」占位，再停用 Provider 请系统摘除（本机实测：停用后实例立刻消失）；
- 重新打开记录后，到「设置 → 桌面小组件」重新添加即可；
- **两处至少留一个**：关最后一个会被拦下；只留内部记录时「写入格式」卡自动隐藏；
- 关掉内部记录后，新到的短信不再落本地库——用户说了不要记，就不该偷存一份。

顺带修掉一个只有在这条路径上才会暴露的 bug：兜底直写通道原来把「backends 为空」
当成「老快照没有这个字段」，于是用户明明关掉了全部待办，冻结兜底还会按 ROM 推断
偷偷写一条。现在快照里单带 `noTodo` 标记，两种情况分开。

### 🔀 小组件外观：把否定开关翻正，并理清上下级

「显示取件地点」和「隐藏取件码」原来是两个平级开关。两个问题：

- **否定式**——「隐藏取件码：关」要在脑子里取反一次才知道是什么意思，
  跟旁边那个正向的「显示取件地点」放在一起，读起来是两种语法；
- **没有层级**——地点是取件码的附属信息，码都不显示了，地点开关没有任何意义，
  它俩不该平起平坐。

改成上下级：

- 上级 **「显示取件码」**（默认开）：关掉后组件整行收起，只显示「N 个待取 · M 个已取」；
- 下级 **「显示取件地点」**（缩进 28dp）：上级关掉时整行变淡、开关不可点。
  **用变淡而不是隐藏**——隐藏会让人以为没这个功能；变淡保留位置和当前值，
  一眼看出「它还在，只是现在不生效」；
- 下级的值不清空：重新打开上级，地点按用户原来的选择恢复；
- 旧值 `hide_code` 自动取反迁移到 `show_code`，只迁一次。

顺带修了 `UiKit.Switch` 的一个通用问题：自定义 View 不吃系统默认的
「disabled 不响应点击」，所以 `setEnabled(false)` 只改状态、点上去照样能切换。

### 🧪 链路测试改成「真写一条」

用户反馈：一键链路测试选「写入待办」提示全链路已跑通，系统待办里确实多了一条，
但 App 的「待取件」和桌面小组件里什么都没有，看起来像链路只通了一半。

根因是一行 `extras.putBoolean("test", true)`：Provider 把记录写成 `is_test=1`，
而本地库的所有查询都带 `is_test = 0`——记录其实写进去了，只是自己不显示。
当初这么写是为了「测试数据别污染待取件列表」，代价是这条最重要的链路根本没被验证。

现在测试事件和真实短信走完全相同的分支：

- 不再打 `test` 标记，按用户勾选的写入目标写待办、进本地库、刷新桌面小组件；
- 结果页按实际勾选说清楚「这条落在哪」（两处都开 / 只开待办 / 只开内部记录），
  不再一律说「已写入待办」；
- 入口与按钮文案从「写入待办」改成「写入」，与两处落点的模型对齐。

顺带修了一个首页的遮挡问题：`NAV_SCRIM_DP` 同时被当作底栏遮罩高度和内容底部留白，
两者相等时最后一张卡（正好是「一键链路测试」）滚到底仍被底栏压住、点不到。
拆成 `NAV_SCRIM_DP`（视觉遮罩 132dp）与 `NAV_CONTENT_BOTTOM_DP`（滚动留白 176dp）。

### ☁️ 写入目标弹窗补上「为什么还要系统待办」

原来只写「系统待办：在笔记 / 日历里生成一条待办，跟着系统的提醒走」——
这只说了它是什么，没说它**比内部记录多了什么**。用户看不出为什么已经有本地记录了还要它。

补上的核心差别：

- **系统待办**：写进笔记 / 日历的待办列表，跟着**小米账号（ColorOS 为 OPPO 账号）云同步**，
  同账号登录的平板、另一台手机也能收到；
- **软件内部记录**：只在这台手机上。

账号名跟着 ROM 走（`NotesBackend.cloudAccountName()`），ColorOS 上自动显示「OPPO 账号」。
末尾一句补回「系统待办里的记录不受影响」，避免用户以为关内部记录会连系统待办一起清掉。

### 🧹 规则集 v9：纯状态通知不再当「疑似漏抓」

真机错题本里攒了 4 条 —— 全是拼多多通知：`商品待取件提醒` / `订单发货通知` /
`商品派送通知` / `超 1 天未取`。它们含「取件 / 快递 / 驿站」等特征词，
但**根本不给取件凭据**，只是告诉你「有件了 / 在送了」。
旧逻辑只看特征词，于是全被判成「疑似漏抓」，把错题本灌满。

处理分两层，一层管规则、一层管结构：

1. **规则集新增 `notifyOnlyPhrases`**（v9）：命中即整条判定为不是取件短信，
   不进提取、不进错题本、不写待办、不发通知。
   词条刻意用**带平台的完整标题**（`商品待取件提醒` 而不是 `待取件提醒`）——
   后者是菜鸟驿站真实取件短信最常见的标题，整条排除会误杀。
2. **错题本入口收紧**：`hasFeatureWords` 现在也过这一层否决。
   这是错题本唯一的入口，不拦就还是会天天记录。

回归里加了 9 条断言：4 条拼多多样本（提取为空 + 判定非取件）、
2 条驿站真实「待取件提醒」（必须仍能抓到）、3 条 `hasFeatureWords` 正反用例。
TierExclusionTest 从 21 项涨到 32 项。

### 🧽 设置页瘦身：拆掉「反馈与支持」这层套娃

三件事一起做：

**① 修 bug：错题本清空后，「当前 N 条」不刷新。**
「反馈与支持」弹窗里那一行是构建时算好的静态文字，进错题本清空后返回，
外层还显示旧数字，得退出设置再进来才更新。现在这一行自己带着刷新回调，
清空成功后立刻改文字；同时把详情页也关掉——列表已经空了，留着一个显示旧内容的
弹窗只会让人以为没清干净。外层不能靠 `recreate()` 刷新：那会把正在显示的对话框
一起销毁，用户点完「确认清空」会莫名其妙回到上一页。

**② 进阶模式的「关于」：不再套弹窗。**
删掉「反馈与支持」入口，剩下的三项直接平铺在「项目主页」和「清理与卸载」之间：
疑似漏抓错题本 / 开发者 QQ 群 / 开发者酷安主页。
同时删掉弹窗里的「复制 JSON 诊断报告」和「GitHub Issues」两个入口。

> 排查向导里的「导出诊断报告」保留——那是故障排查链路里的动作，
> 和设置页里那个「随时复制的 JSON」不是一回事。

**③ 简洁模式底部：只留一个「更多选项」入口。**
上一版把 5 条次要功能平铺在首页最下面，用户得滚过整张写入格式卡才看得到，
等于「藏起来了」；而且它们全是低频操作，把「一页看完」的简洁模式又拉长了。
现在首页只留一个和「一键链路测试」同分量的入口，点开是 6 行：

| 顺序 | 入口 |
|---|---|
| 1 | 打赏作者 |
| 2 | 疑似漏抓错题本 |
| 3 | 开发者 QQ 群 |
| 4 | 开发者酷安主页 |
| 5 | 关于模块 |
| 6 | 进阶模式 |

「关于模块」是新加的——之前简洁模式里完全看不到版本号和作者（顶部标题的
版本弹窗只在设置 Tab 生效，简洁模式没有 Tab）。

**④ 酷安链接从「帖子」换成「个人主页」。**
原来是 `coolapk.com/feed/73558591` 这样一个具体帖子——帖子会沉、也会随版本失效，
新用户点进去可能看到几年前的动态。改成 `coolapk.com/u/1222904`，长期有效。
文案同步从「酷安发布帖」改成「开发者酷安主页」。

### 🎯 写入位置改成多选（待办 + 小组件）

4.0 加了桌面小组件之后，有一类用户被忽略了：他们只想在桌面上看到取件码，
根本不想用系统待办。而抓取链路默认一定会写一次待办，等于强迫他们用，
之后还得自己去清理。

一开始做的是「单一选项：仅桌面小组件」，但那个模型是错的——
**小组件不是一个和待办互斥的「后端」**，它读的就是本地库；
真正该让用户选的是「除本地库之外，还要写到哪里」，而且可能好几个都要。

所以改成 **多选**：

| 系统 | 可选位置 |
|---|---|
| 小米 / HyperOS | 小米笔记 待办、桌面小组件 |
| ColorOS | 日历 待办、便签 笔记、桌面小组件 |

- **只显示本机可用的选项**——小米用户看不到 ColorOS 的日历/便签，反之亦然；
- **ColorOS 的两个待办库可以同时写**：它们是各自独立的 SQLite 库、独立的 SQL，
  `markDoneAll` 会把标记已取同时打到两个库，不会留下一条永远清不掉的旧待办；
- **只勾小组件**时，取件码只进本地库 + 桌面小组件，一行系统待办都不写；
- 勾了小组件但桌面没有组件 → 无法勾上，弹窗提示先添加（否则取件码只躺在 App 里）；
- **组件被移除时自动取消小组件勾选**；如果当时只勾了它，会自动补回系统默认待办，
  不留下「既不写待办、也没组件可看」的死状态；
- 一个待办都不勾时，首页的「写入格式」整张卡隐藏——那个模板只决定写进待办的文字。

兜底路径也一并遵守：`SystemDirectWriter`（模块 App 被冻结时由系统进程直写）
读同步快照里的 `backends`（逗号分隔），为空就直接返回。

老设置自动迁移：原来的单选 `backend_override` 会转成新的集合
（`widget_only` → 只勾小组件；具体后端 → 该后端 + 小组件）。

**实现上踩了一个坑**：让 `NotesBackend` 直接调 `PickupWidgetProvider.hasWidget`
会把后者 → `PickupRepository` → Room / AndroidX 一整串拖进离线测试的编译链
（`-sourcepath` 自动推导），而离线环境没有 AndroidX 的 jar，规则回归直接编译失败。
所以抽了个只依赖 `android.jar` 的 `WidgetPresence`，用**字符串类名**构造
`ComponentName`（不加载那个类）。

### 🧹 界面收口（按用户逐条反馈）

| 改动 | 说明 |
|---|---|
| 顶部点击只在设置页生效 | 首页 / 通知提取 / 高级规则点头部不再弹版本信息；设置页保留 |
| 打赏作者上移 | 从「关于」提到设置页最上方，单独一张单行卡 |
| 删掉「sqlite3 自检与修复」 | 入口在「反馈与支持」里，与体检重复；能力没有丢——「一键部署」失败时自动做一次深度自检 + 修复 |
| 两个导入入口合并 | 记录管理里的「导入记录」与「导入历史取件记录」并成一个选择器（从文件 / 从小米笔记） |
| 升级提示覆盖全新安装 | 只要装了 4.0.3 就提示一次，不再要求「有历史版本」——3.1.0 直接升上来的用户同样要重启 |

### 🔔 升级后只提示一次「建议重启」

抓取逻辑跑在 `system_server`，LSPosed 只在**进程启动时**注入。装完新版本不重启，
系统进程里跑的还是旧代码——新功能和修好的 bug 都不会生效，用户很容易当成「更新没用」。

现在首页状态卡上方会出现一条提示：「V4.0.2 → V4.0.3 · 建议重启一次」，
点 ✕ 关闭后记住当前版本，不再出现。

判断「这是升级」不能只看偏好里的历史版本——从没有这个键的 4.0.2 及更早版本升上来时，
键是空的，会被误判成首次安装。所以再用 `lastUpdateTime - firstInstallTime > 60s` 兜一层。
首次安装不提示。

### 🗑️ 「清理与卸载」：一个入口，两种场景

设置 → 关于 →「清理与卸载」（原「清理旧版本残留」）。点开是一个说明弹窗，两个选项：

- **清理旧版本残留** —— 删掉旧目录里的 sqlite3 与依赖库（约 1.5MB），保留配置；
- **卸载前说明** —— 第二个弹窗把话说清楚：系统会自动删什么、还会留下什么、
  为什么不能一起删，最后一个「彻底清理（含配置）」按钮。

不新增分组、不新增按钮——设置页仍然只有「基础设置 + 关于」两组。
这类低频操作不该在界面上占位置，更不该诱导用户去点。

彻底清理只删已知的三个文件再 `rmdir`（不用 `rm -rf`），删完记一个「待同步」标记：
万一用户其实还想继续用，下次任何需要 root 的动作都会把配置重建回来。

### 🔐 配置可读性：chcon 真机验证 + 体检可见

`chcon u:object_r:system_data_file:s0` 在 HyperOS 4.0 / Android 17 上实测可用（`rc=0`）。
但升级上来的用户，老文件不会自动变——`enable_noti_hook` 与 `user_rules.json`
还是 10 月 22 日写下的 `shell_data_file`。

- `RuntimePaths.CONFIG_FILES` 集中列出三个文件，避免再漏（曾漏过开关文件）；
- `Repair.fixConfigLabels()` 一次 chmod + chcon 三个文件，按 `ls -Z` 输出核对是否全部成功；
- 首次完整体检自动补一次（只做一次，失败下次重试），放在检测之前；
- 新增体检项 **「配置快照」**，直接显示标签。

### 🪵 修掉「假成功日志」

`NotiHook.refreshConfig` 原来只要 mtime 变了就打 `config reloaded`，
哪怕 `ProcessSync.load()` 返回 null（SELinux 拦住）也照打——日志看着正常、
实际用的还是编译内置规则。现在拆成两行：

```
config reloaded (mtime=..., rules=8123B, pkgs=14)
config NOT readable -> load() 返回 null（SELinux 标签/目录权限？）
```

读失败时**不更新 stamp**，下个周期自动重试。
顺带把 `isFlagOn()` 改成 30 秒缓存——原来每条通知都要在 system_server 的通知入队线程上读一次文件。

### 📱 ColorOS 唤醒进体检（仅 ColorOS 显示）

`ColorOsProviderWake` 在找不到门禁类时静默跳过，对 HyperOS 是对的，
但对 ColorOS 用户来说「静默跳过」和「生效了但没触发」从外面看一样。
现在只在 ColorOS / OPPO 系设备上多显示一项「ColorOS 唤醒」，
用「读 jar 条目名」判断 `ContentProviderHelperExtImpl` 还在不在——不需要 root，也不会误报给其他系统。

### 🐛 全新安装不再误报「配置快照」失败

新装用户还没写过配置时 `app_state.json` 不存在，此时系统进程用编译内置规则，属正常状态。
上一版把它报红，会让刚装好的用户以为哪里坏了。现在判为通过并说明原因。

### 🧹 文档整理

- 4.0 之前的分析 / 规划 / 阶段报告（20 份）移入 [`docs/legacy/`](docs/legacy/README.md)，
  **不删**，写明为什么过时；`HISTORY.md` 加了导航；
- 旧截图移入 `docs/legacy/screenshots/`，`docs/screenshots/` 只留当前版本；
- **README 从零重写**：删掉所有历史叠加内容与过时描述，按 4.0 现状重写，
  截图全部换成 4.0.3 实机图（演示数据，无真实取件信息）。

### ✨ 其它

- 体检副标题不再写死「6 项」，改为按实际条数生成；
- 版本号升到 `4.0.3 / 403`；`AppVersion` 兜底值同步。

## [3.1.1] - 2026-10-17 · 修正 ColorOS 上的 Hook 点类名（S1 / S5，新增 S9–S11）

> 起因：ColorOS 16 上真实取件短信出现「解析成功、去重表也写入了，但待办里没有」。
> 翻 LSPosed 模块日志发现 S1 与 S5 在 ColorOS 上必然 NOT FOUND，
> 于是把 `Mms.apk` / `TeleService.apk` / `/system/framework/telephony-common.jar`
> 里的真实类名逐一挖出来核对后修正。

### 🪝 Hook 点

- **S1 类名过时（ColorOS / Android 12+ 必然 NOT FOUND）**：
  `com.android.internal.telephony.SmsBroadcastReceiver` 是旧版 AOSP 的顶层类，新版已改为
  `com.android.internal.telephony.InboundSmsHandler$SmsBroadcastReceiver`（**内部类**，
  实测存在于 `/system/framework/telephony-common.jar`）。现两个候选都挂，命中即用。
  补充事实：ColorOS 的 `TeleService.apk` 里除语音信箱 `VvmSmsReceiver` 外**没有任何短信接收器**，
  短信接收全在 framework 与 Mms 侧，所以在 phone 进程里找旧顶层类本来就是找错地方。
- **S5 类名多了一个词**：ColorOS / 新 AOSP 的类名是
  `com.android.mms.transaction.PrivilegedSmsReceiver`，**没有 "High" 前缀**。
  现同时挂 `PrivilegedSmsReceiver`（新）与 `HighPrivilegedSmsReceiver`（旧 MIUI）。
- **新增 S9 / S10 / S11（ColorOS 侧）**：`com.android.mms.receiver.SmsReceiver`、
  `com.android.mms.receiver.SmsDeliverReceiver`、`com.oplus.mms.datamodel.SmsReceivedReceiver`。
  注意 `com.android.mms.transaction.SmsReceiver`（S4）虽然类存在，但**不在 AndroidManifest 里**，
  系统广播不会调用它；manifest 中真正注册的是 `com.android.mms.receiver.SmsReceiver`。
  修正前，ColorOS 上真正生效的只有 S8（SmsProvider）+ WAKE 兜底。
- S2/S3/S7（`SmsReceiverService`）与 S6（`BeidouSmsReceiver`）在 ColorOS 上不存在，属正常缺失，
  保留以兼容 MIUI / HyperOS。

### 📄 文档

- `docs/14-hooks.md`：Hook 点清单同步更新（S1 / S5 类名、新增 S9–S11）；
  补充作用域说明——`com.android.phone` 与 `com.android.providers.telephony` 同为 **uid 1001**，
  KernelSU / Magisk 的 root 授权按 uid 记，给其中一个授权即对两者生效，无需重复授权。

## [4.0.0] - 2026-10-30 · 本地取件库 + 桌面小组件 + 简洁/进阶双模式 + 深色主题

> 这一版不是「换个皮肤」，而是把模块从「抓码写进第三方待办」升级成
> 「**自己就是取件信息的唯一事实源**」。
> 3.1.0 的用户升级后，历史待办可以一键导回本地库。

### ✨ 新增

- **本地取件库（Room）**：所有取件记录先落本地库，再按需写穿到小米笔记 / ColorOS 日历。
  - 字段：取件码、来源、地点、接收时间、状态（待取 / 已取件）。
  - **默认不存短信正文**，只存提取后的结构化信息。
  - 事件级去重（`event_hash`）+ 活跃码去重：同一条短信经多个 Hook 点重复上报只落一条。
- **桌面小组件**：固定 3 行起，随分配高度自适应 1–5 行；点码复制、点 ✓ 标记已取件。
  - 支持字号（ / 标准 / 大）、是否显示地点、最多显示 2–5 条。
- **简洁 / 进阶双模式**：首次启动二选一，数据共享。
  - 简洁模式：**一页全包**（与 3.1.0 同构）——取件信息、官方规则集、写入目标、写入格式、
    一键链路测试全在一页；不出现「通知提取」「高级规则」等进阶入口。
  - 进阶模式：四个页面分区（首页 / 通知提取 / 高级规则 / 设置）。
  - 设置里随时切换。
- **深色主题**：跟随系统 / 强制浅色 / 强制深色。四套配色各有一套夜间变体。
- **每日取件提醒**：到点检查本地库，**还有没取的件才提醒**，没有就保持安静；开机自动重排。
- **JSON 诊断报告**：机器可读的诊断信息（设备 / 应用 / 写入后端 / 六项体检 / 文本报告），
  一键复制并落盘，反馈时可直接贴到 Issue。
- **导入历史取件记录**：把小米笔记里已有的取件待办读回本地库，补齐 3.1.0 → 4.0 的历史断层。
- **sqlite3 自检与自动修复**：体检从「文件在不在」升级为
  「文件 → 动态库 → 可执行 → 真正建表写入查询」四段验证；坏了先备份再重装，仍不行自动回滚。
- **本地记录管理**（4.0 收口补齐）：
  - **保留期**：默认 90 天（可设 30 / 90 / 180 / 365 天或永久保留）。
    只清理**已取件**的记录——待取件是要去取的东西，永远不自动删。
  - **导出 / 导入**：JSON 与 CSV 双格式，走系统文件选择器，不需要任何存储权限。
    导出文件只含码、来源、地点与时间，**不含短信正文**；导入按取件码去重，坏行跳过并如实计数。
  - **搜索与筛选**：取件记录页支持「全部 / 待取 / 已取」筛选与按码 / 来源 / 地点搜索。
  - 超过 3 天还没取的件会标「可能已过期」（只提示，不自动删）。
- **小组件隐私开关**：「隐藏取件码，只显示件数」——桌面摆着组件时，
  别人一瞥就能看到取件码等于把凭据摆在明面上。默认显示，可自行关闭。
- **远程规则完整性校验**：热更规则改从两个互相独立的镜像各取一份，**内容必须字节一致**；
  同版本号的规则还必须与 APK 内置的 SHA-256 摘要一致。任何一项对不上就**拒绝应用**并明确告知。
  （真正的签名需要 Ed25519 + 内置公钥，能防住两个镜像同时被攻破，那属于 5.0 的范围。）

## [4.0.2] - 2026-10-31 · 体检入口整合 + 保留期自动生效

> **注**：这一版里曾短暂试行「版本号单体系化」（由点分版本号推导出 `VERSION_CODE`），
> 同日按用户反馈**已撤回**，回归「`VERSION_NAME` + `VERSION_CODE` 双字段」方案。
> 下面「版本号」小节保留当时的记录，实际做法见更下方的 v4.0.2（第三轮）条目与
> `docs/VERSION-MAP.md`。

#### 📜 版本号：曾试行全盘统一成一套（已撤回）

用户明确要求：「我没有想要两套数字体系并存，我只想要 V4.0.0 这种版本的类型」，
并且「把 Git 里的信息或者原来的信息，全部统一到这种版本类型中，
把原来老的内容都去掉或者调整掉」。

**版本语义（后续一律照此）**：

```
V<大版本>.<小版本>.<修复版本>
第一段 = 大版本：不兼容的架构/功能变更时 +1，例 3 → 4
第二段 = 小版本：新增功能时 +1，例 4.0.0 → 4.1.0
第三段 = 修复版本：修 bug 时 +1，例 4.1.0 → 4.1.1
```

- **（已撤回）`version.properties` 只剩一行**：`VERSION_NAME=4.0.2`。
  `VERSION_CODE` 这个独立数字**删掉了**——`versionCode` 改由构建脚本推导：
  `大版本 × 10000 + 小版本 × 100 + 修复版本`（4.0.2 → 40002）。
  改一处忘另一处是旧方案最大的坑，现在只有一个数需要人改。
- **构建期强制格式**：`VERSION_NAME` 必须匹配 `^\d+\.\d+\.\d+$`，
  带 `-internal` / `-rc2` 后缀**直接构建失败**。
  `AppVersion` 里那套后缀容错逻辑一并删除——
  那是历史包袱（早期带后缀导致版本比较抛异常被吞，「自动检查更新」恒为最新）。
- **规则集的 `minAppVersionCode` 同步到同一套数字**：293 → 30100（即 3.1.0）。
- **Git 标签**：从 4.0.2 起标签名 = `v` + 点分版本号，不加任何后缀。
- **文档基线**：`docs/VERSION-MAP.md` 整篇重写为新规范；
  `ARCHITECTURE.md` / `DECISIONS.md` / `STATUS-AUDIT` 的旧基线（310 / 400 / V400）
  全部更新。

#### 🧪 完整体检并入状态卡

原先有一个独立的「完整体检（含 root 检测）」按钮，现在**删掉了**——
用户原话：「把它完全整合进上面的『一切正常，已激活』里面，
点一下就可以进行完整的检查校验」「把『完整体检』四个字给拿掉，
磨磨唧唧的东西那么多，没有任何意义」。

- 状态卡的点击 = 跑完整体检（6 项，含 root 相关）。
- 副标题改成**一行不换行**：`LSPosed 已注入 · 点击可跑 root 相关检测`
  （原先那句太长会挤成两行，把状态卡拉高）。
- 轻量体检（自动、不碰 su）仍然保留，保证打开 App 时不会弹 Magisk 授权框。

#### 🗒 保留期自动生效

用户指出逻辑不合理：「如果设置的过期时间是 90 天，那么过了日期应该立马就被清理掉，
不需要我再点击管理并选择『立刻清理已过期的记录』」。

- **自动清理**：App 启动时 + 每次写入新记录时，各跑一次过期清理，
  用户不需要点任何按钮。
- **管理页按钮**：「立即清理过期记录」→「**立即清理所有已取件记录**」
  （手动按钮不再带「过期」条件——过期清理本来就自动发生）。
- **设置页文案写清楚**：如「已取件记录保留 90 天 · 到期自动清理 · 待取件永不删除」，
  选择器里每一项也带上完整说明。
- 待取件依然永不自动删、也不被手动删——那是要去取的东西。

#### 📱 桌面小组件

- **不再限制条数**：原先固定最多 5 条，现在显示几行**完全由组件高度决定**，
  组件拉大就能看到更多（布局层最多 12 行）。
  用户原话：「最多可显示条数不应该有太明显的限制框架，
  我们只需要根据小组件的实际大小来展示就可以了」。
- **新增「显示内容」选项**：只看待取件（默认）或**全部信息**。
  后者待取件的在上面、已取件的在下面，已取的划掉，
  「所有的内容都是倒排的，用户就能清楚看到哪几个已经取过，哪几个还没取」。
- 设置页里原先的「最多显示条数（2–5 条）」整个去掉，换成「显示内容」。
- 小组件端仍然只有勾选操作；已取的记录不再显示 ✓（没什么可点的）。
- **行高固定 40dp**：v4.0.1 改成 wrap_content 后暴露了一个新问题——
  LinearLayout 在空间不足且子视图无 weight 时会**均分压缩**子视图，
  于是行被压成十几 dp、标题行也被挤没。现在行高写死 40dp（固定值不会被压缩），
  放不下的行直接不显示，剩余空间留白。
- **新增「重新添加小组件」入口**（真机发现的关键约束，见下）。

#### 📣 真机发现的平台约束：桌面不重建小组件视图树

真机（K90 Pro Max / HyperOS 4.0）上做小组件时撞到的硬约束，值得单独记一笔：

- **App 更新后，桌面不会重建已有小组件的视图树。**
  新的 `initialLayout` 不生效——改根 id、改布局文件名、重新 `updateAppWidget`
  全部无效，桌面上那个组件会保持旧结构，表现为「行距被压扁、标题不见」这种明显错乱。
  系统层面没有让 App 主动重建的 API，唯一的办法是移除旧的、重新添加一次。
  → 因此小组件设置页新增「重新添加小组件」按钮 + 明确提示，
  免得用户看到一个坏掉的组件却找不到原因。
- **HyperOS 上 `requestPinAppWidget` 不生效**：调用返回成功，但桌面什么也不做
  （既有注释里已记录），所以「重新添加」按钮同时给出可手动完成的三步说明。

#### 🗃 通知提取页图标

- **蜂巢**与**设备互联**的图标原先是自绘兜底（随便找的），
  现在换成从用户真机上实际安装的 APK 里提取的**真实应用图标**：
  丰巢是黄色六边形 + 黑色蜂巢纹样；设备互联是蓝底 #439DF6 + 白色 N 形箭头
  （自适应图标需要合成 background 色与 foreground 图层）。
- 提取工具：`tools/make_icons.py`（用 JDK ImageIO，不依赖 PIL）。

### 🔄 v4.0.1：按评价合理化与体验收口

本轮按用户实际使用意见做了大量调整。

#### 📄 版本号：改成点分格式（V4.0.0）

界面上原来显示的是「V400」（构建号），而用户心里想的是「4.0.0」。
两套数字体系并存，代价是：界面版本号与更新说明、热更兼容性对不上。

- **新增 `AppVersion`：全项目取版本号的唯一出口**。
  - 展示用点分版本号（`V4.0.0`），`versionCode` 只留给 Android 升级判定与规则兼容性闸门；
  - 版本号解析与版本比较合并为同一处实现（原先「展示用的解析」与「比较用的解析」是两手写的）。
- **头部版本号后加上署名**：`V4.0.0  ·  design by 欧锴`，
  版本号半粗中灰、署名更小一号浅灰——原先一整串同色同字号，层次消不出来。
- 诊断报告、JSON 报告、链路测试页的版本号全部统一。

> 4.0.2 进一步把「两套体系」彻底收成一套：`versionCode` 改由点分版本号推导，
> 后缀容错逻辑全部删除。详见下面 4.0.2 的条目。

#### 📱 桌面小组件重做

- **行高固定，内容从上往下排**：每行的 `layout_weight=1` 被取消——
  之前五行会把整个组件高度均分，条数一变行高就跟着变（看着像在缩放）。
  现在一条就是一行，与条数无关；放不下的部分留白。
- **打勾 / 点取件码不再跳转 App**：动作从 Activity 改成广播（`WidgetActionReceiver`）——
  Activity 一定会带起界面，即使是透明主题也会被用户看到任务切换闪一下。
  只有点其它位置（标题 / 件数 / 查看全部 / 空白）才打开 App。
- **补位动画**：取完一条后，下面的内容顶上来。
  RemoteViews 没有真正的列表 item 动画（那需要 RemoteViewsService + ListView，
  而那在部分国产桌面上刷新不可靠），这里用 `setFloat` 驱动 alpha + translationY
  做「从下方淡入 + 上移」的过渡。

#### 🔥 去掉每次打开都弹的「超级用户权限」提示

根因是体检里的 `su`：App 一启动就跑完整体检，Magisk 每次都弹授权。

- **体检分两级**：
  - 轻量体检（默认、自动）——只查 LSPosed 注入 + 通知权限，**完全不调 su**；
  - 完整体检（需用户主动点「完整体检」或长按状态卡）——才跑需要 root 的四项。
- **LSPosed 作用域检查不再自动跑**：它也走 su。改成进入「通知提取」页时才查——
  那时候候选人本来就在看「通知能不能用」。
- 链路测试的预检改用轻量体检（真正写入时再调 root，那时用户本来就知道要写系统待办库）。

#### 📋 取件记录页优化

- **排序**：待取的顶在最上层，已取的排在下面（两组各自仍按时间倒排）。
- **视觉区分**：待取的左侧有强调色竖条；已取的整张卡片变灰 + 取件码加删除线。
- **单条操作**：每条增加「删除」（二次确认）；已取的增加「恢复待取」——点错了能反悔，形成闭环。

#### 🎨 界面与交互

- **模式切换弹窗统一为 UiKit 风格**：原先进阶→简洁用系统 AlertDialog、简洁→进阶直接切换
  （两边行为不一致），现在两个方向共用一个 UiKit 弹窗，视觉与 App 内部一致。
- **简洁模式布局（按用户要求调整）**：
  - 移除右上角的「进阶模式」入口，改到页面最下方（点击同样弹窗确认）；
  - 「反馈与支持」放到倒数第二位；
  - 「一键链路测试」改成淡蓝底色卡片，比其它行更醒目。
- **保留期改后立即刷新**：弹窗是一次性构建的，改值后外层文案不会自己变——现在改完立即刷新。
- **首页「已取」→「✓ 取件」**：它是动作按钮（点了就标记为已取），但字面意思更像状态标签。
- **错题本改回默认开启**（按用户要求）：风险由其他几道闸门控制（只存疑似漏抓的、
  30 天自动过期、上报前必须用户主动点、可一键清空）。

### 🧹 界面收口（4.0 收口）
### 🔧 v4.0.2（第三轮收口）：小组件加载失败 + root 提示归零 + 图标体系
### 🔧 v4.0.2（第四轮收口）：小组件行高自适应 + 状态卡回归 + 入口归口
### 🐛 v4.0.2（第五轮收口）：修「查看全部」闪退 + 隐私模式重做
### 🎛️ v4.0.2（第六轮收口）：滞留天数标签 + 小组件行高回归「固定高度」

#### 🏷️ 滞留提示：从「可能已失效」改成写具体天数

用户原话：「收到信息 24 小时之内的取件码：不要展示内容。超过 24 小时的取件码：
写具体的滞留日期，就显示『滞留1天』、『滞留2天』等等这个样式，然后最多显示到『滞留7天』。
如果超过7天的东西，就写『滞留7天以上』」「单纯写『可能』已失效，对于用户来说概念太模糊了。」

改动：
- **一天之内的新记录不标任何东西**（列表更干净）；
- 超过一天按实际滞留天数显示：滞留 1 天 … 滞留 7 天，超过 7 天写「滞留 7 天以上」；
- 阈值从 3 天改成 **24 小时**——原来「3 天才算过期」太迟，
  而且既然改成写天数，「可能已失效」这种**断言式**措辞就整体退役了
  （1 天没取其实还算正常，不该断言失效）；
- 顶部说明文字同步改写。

**表达方案的取舍**：「可能已失效」是**判断**，用户没法据以行动；
「滞留 3 天」是**事实**，用户一眼就能决定还值不值得跑一趟。
所以选了后者。判据与删除行为都不变——**只提醒，绝不自动删**。

新增 API：`Retention.staleDays()` / `Retention.staleBadge()`。

#### 📐 小组件行高：改回「固定高度」，不再均分

这一轮把上一轮的改法**推翻**了——用户在小米笔记里写下了原因：

> 「正常的每条内容显示就应该占据它正常的空间，然后一个一个排下来」
> 「我待取的件只有两件，但是我把尺寸调得比较大，那就让它下面空白着就行了。
>   这是合理的，没有必要把它全部填满」
> 「明明没几个件要取的，我把尺寸调大了，你就把它全部填满，这种效果显得太低端了」

上一轮做的是「行高按权重均分、必然填满」——**恰恰是用户最不想要的**：
内容只有两条时，一条会被拉成 200dp 高撑满整个组件。

现在的做法：
- **每一行固定 40dp**，一个一个往下排，内容多少都不变；
- 列表容器用 weight 撑满剩余高度，**多出来的空间留在列表底部**（空白是合理的）；
  列表容器内部没有带 weight 的可见子项，LinearLayout 因此**不会压缩**这些固定高度的行；
- 行数 = 可用高度 ÷ 40dp（取满），放不下的整行 GONE，**绝不做半行截断**。

> **这一轮的教训**：上一轮只看到「3 排格子显示 4 行、下面一堆空着」，
> 就直接做成「填满」，没有反过来想「空着是不是本来就合理」。
> 用户要的是**行高稳定**，不是**空间利用率最大化**。
> 两者冲突时，先问清楚哪个是本意——这次用户用文字给出了答案。

#### 回归

13 套、485 项断言全绿（WidgetTest 的性质断言改成「行高恒为 40dp、
行数取满、剩余留白不拉伸」）。

### 🧩 v4.0.2（第十轮）：配置可读性落地 + 体检项可见 + PR 处置脚本

> 背景：第九轮把 `chmod + chcon` 写进了代码，但没有在真机上验证过，
> 也没告诉用户「标签不对该看哪里」。这一轮把三件事补齐。

#### 1. 三个配置文件统一 chmod + chcon，并有可见的检查项

真机实测（REDMI K90 Pro Max / HyperOS 4.0 / Android 17）：
`chcon u:object_r:system_data_file:s0` **可用**（`rc=0`，标签确实被改）。

但升级上来的用户，老文件不会自动变——`enable_noti_hook` 与 `user_rules.json`
还是 10 月 22 日写下的 `shell_data_file`。所以：

- `RuntimePaths.CONFIG_FILES` 集中列出三个文件（快照 / 开关 / 用户规则），
  避免再漏（曾经漏过开关文件）；
- 新增 `Repair.fixConfigLabels()`：一次 chmod 755 目录 + chmod 644 文件 +
  chcon 三个文件，返回**是否三个都成功**（按 `ls -Z` 输出核对，不靠猜）；
- 完整体检时自动补一次（`fixConfigLabelsOnce`，只做一次，失败下次重试），
  且**放在检测之前**，免得用户看到「刚体检失败、其实已经修好」；
- 新增体检项 **「配置快照」**：直接显示标签，标签不对时给出原因与修复动作。

真机结果：`fixConfigLabels ok=true (3/3)`，三个文件全部 `system_data_file`。

#### 2. NotiHook：把「读到了」和「读不到」分开记日志

原来只要 mtime 变了就打 `config reloaded`，哪怕 `ProcessSync.load()`
返回 null（SELinux 拦住 / 目录权限不对）也照打——**日志看着正常，
实际用的还是编译内置规则**。这种「假成功日志」排查时最要命。

现在：

```
config reloaded (mtime=..., rules=8123B, pkgs=14)              ← 真读到并生效
config NOT readable -> load() 返回 null（SELinux 标签/目录权限？）  ← 要修
```

读失败时**不更新 stamp**，下个周期自动重试（比如刚被体检修好标签）。

#### 3. 通知开关改为 30 秒缓存，不再每条通知读一次文件

`isFlagOn()` 原来在 `enqueueNotificationInternal` 的钩子里每条通知都
`exists()` + `FileReader` 读一遍——这是 system_server 的通知入队线程，
纯属浪费。现在由 `refreshConfig()` 每 30 秒刷一次缓存，
只有「开机后第一条通知」才直读。

#### 4. 体检副标题不再写死「6 项」

加了「配置快照」之后清单变 7 项，副标题还是「6 项体检全部通过」——
自相矛盾。改成按 `checks.size()` 动态生成。

#### 5. PR 处置脚本

`tools/github_pr_action.py`：把 `docs/pr-review/prN.md` 的正文发成 PR 评论，
并按结论关闭（#13/#14/#12/#9 → completed，#8 → not_planned）。
保证「仓库里写的」与「GitHub 上发的」是同一份内容，不靠手工复制。
支持 `--dry-run` 与 `--only 13,14`。

回归：14 套、493 项断言全绿；真机冷启动 0 崩溃，完整体检 7 项全通过。

### 🤝 v4.0.2（第九轮）：合并社区 PR（#13 / #14），ColorOS 与 HyperOS 双系统校验

> 详细评审与逐条结论见 [`docs/PR-REVIEW-2026-11-05.md`](docs/PR-REVIEW-2026-11-05.md)，
> 每个 PR 的公开评论原文见 `docs/pr-review/`。

社区两位贡献者提了 5 个 PR，其中 2 个带真功能。它们的 base 都是 `main`（3.1.0），
而 `release/4.0` 已领先 62 个提交，所以不是 cherry-pick，而是**逐条对照移植**。

#### PR #14 · ColorOS 17 / Android 16 通知通道修复（@ByteJuno）

采纳 8 项、3 项因 4.0 已更严格而不适用：

| 采纳 | 说明 |
|---|---|
| 入队参数校验放宽 | `args.length < 10` → `args[0] instanceof String` + `findNotification()` 兜底。旧写法在新系统上会让**整条通知通道静默失效** |
| 30 秒事件节流（新增 `NotiEventWindow`） | 同名重载会让同一条通知进两次；配 8 项单测 |
| 只取公开文本字段（新增 `NotificationText`） | 加长度上限，防御 OEM 自定义 extras；保留 MessagingStyle 反射兜底 |
| 配置 30 秒热重载 | 按 `app_state.json` mtime 判断，改完设置不用重启 |
| 内置白名单补回 | 真 bug：`clear()` 后只填快照，快照为空时内置项**整份丢失** |
| 抖音进白名单 | `com.ss.android.ugc.aweme` |
| 结构化回执 | `TodoWriter.HandleResult` + Provider 返回 `status/code_count/...`，不再用进程级 `lastWriteDiag` 判断（并发会误报） |
| 配置可读性 | `chmod 755` + `chcon system_data_file`，只处理配置文件 |

不适用：
- `SmsEventReceiver` 的 `miss` 类型修复 —— 4.0 已删除广播入口，只走 Provider；
- `NotiRelay` 改 Provider 优先 —— 4.0 本来就是单入口，但**采纳了异步化**：
  原来在 `enqueueNotificationInternal` 钩子里同步调用，冷启动会卡住 system_server 的通知入队线程；
- 设置页开关状态 —— 结论采纳，实现改为「以本地偏好显示 + 仅在已有 root 通道时回读校对」，
  避免为了渲染一个开关再唤一次 su（那正是第八轮刚清掉的弹窗）。

#### PR #13 · ColorOS 冻结后放行 Provider 唤醒（@ByteJuno）

新增 `ColorOsProviderWake`：在 system_server 里 hook
`ContentProviderHelperExtImpl` 的四道门禁，**只放行「目标是本模块 Provider + 调用方 system/phone」**。

- 动机很关键：KernelSU 内核禁止 UID < 2000 取 su，短信进程（1001）无法开「冻结免疫直写」，
  而 4.0 又把跨进程入口收成了 Provider 单入口——一旦唤不醒，整条链路就断，没有广播可退。
- **HyperOS 上零参与**：找不到那个类就 `findClassIfExists == null` 直接 return，
  只留一行 `WAKE skip` 日志。
- 额外防御：`hookAllMethods` 是按名字挂的，先判断返回类型是 `boolean` 才 `setResult`，
  避免某个 ROM 把同名方法改成 void 时破坏系统调用。

#### PR #9 / #12 · 已在仓库里

- #9（ColorOS 短信 Hook 类名）：提交 `61b9699`（2026-10-16，随 3.1.1 发布）已包含
  S1 双候选、S5 双候选、S9–S11 全部内容；
- #12（CI 修复）：提交 `7919d2b` 已应用同样的改动。

#### PR #8 · UI 重构：不合并

4.0 的界面是按同一套思路（Java + UiKit、矢量图标、主题色体系）重新实现的，
直接合并只会冲突，没有功能增量。

#### 验证

真机 REDMI K90 Pro Max / HyperOS 4.0 / Android 17，以系统身份（uid 1000）直调 Provider：

```
status=written        code_count=1 written_count=1 dedup_count=0 failed_count=0
status=deduplicated   code_count=1 written_count=0 dedup_count=1
status=written        result=[6-7-8899]
```

日志：`RootShell ready via su` → `root shell exec: exit=0` → `TODO OK` → `PROVIDER-CALL: status=written`。
冷启动 0 崩溃、0 次 su。回归 **14 套、493 项断言全绿**（新增 `NotiEventWindowTest` 8 项）。

#### 待验证（需 ColorOS 真机）

- `ColorOsProviderWake` 与 `chcon` 只在 ColorOS 上真正生效，我这边无 ColorOS 设备；
- `NotiHook` 跑在 system_server，**必须重启手机**才会加载新代码（LSPosed 进程启动时注入）。

### 🔧 v4.0.2（第八轮收口）：小组件尺寸自适应根治 + 打开不再弹 root + 卸载零残留

#### 📐 小组件「拉大之后下面空一大块」：三个真因叠在一起

用户第三次反馈同一个现象，前两次都没修对。这次逐层验证到位：

**真因 1：组件根本没在重新加载布局。**
Android 桌面判断「要不要重新 inflate 小组件的视图树」比的是
`RemoteViews.getLayoutId()`，也就是编译后的【资源 ID 数字】。
而资源 ID 是按资源表顺序分配的 —— App 里只要只有一个小组件布局，
叫 v2 / v3 / v4 都是 `0x7f050000`，桌面就认定「布局没变」。
于是改了行高、把行改成 `wrap_content`，屏幕上**逐像素纹丝不动**。
对照实验才发现的：同一份布局在 App 内用 `RemoteViews.apply()` 渲染是 40dp 行距，
桌面上却是 31dp —— 两边根本不是同一棵树。
→ 留一个按名字排在前面、**永远不被使用**的极小布局
（`widget_pickup_v3.xml`）把 ID 顶成 `0x7f050001`，桌面才真正重新 inflate。
这个空文件不要删。

**真因 2：桌面把布局里的 dp 按 ~0.778 倍渲染，而文字不缩。**
实测：声明 40dp 的行渲染成 31dp、36dp 渲染成 28dp、34dp 的 ✓ 圆点渲染成 26dp，
但 18sp / 17sp 的文字宽度与高度在 App 内和桌面上完全一致。
原因是文字尺寸由我们用 `setTextViewTextSize(SP)` 按本 App 的密度下发，
而布局尺寸走的是桌面 inflate 时那套密度。
→ 行高改成 **`wrap_content` + 上下 padding**，让行高由【文字】撑出来，
和文字同一个尺度，与桌面怎么缩放 dp 无关。实测行距由 28dp 回到 38dp。

**真因 3：`maxResizeWidth/Height` 没声明，组件实际不可缩放。**
真机读到的 options 是：
```
appWidgetMinHeight=195  appWidgetMaxHeight=195
appWidgetSizes=[257.86x195.36]      ← 只有一个尺寸
```
区间退化成一点，拖动边角放大只是把旧画面拉伸去填格子，
回调里的尺寸永远是 195dp，行数当然不增加。

三处修完后同一个小部件：**8 行、行距 38dp 均匀、底部空白 112dp → 34dp**（不到一行）。

#### 🔔 打开 App 不再弹「已被授予超级用户权限」

真凶是 `ProcessSync.pushThrottled`：每次冷启动（30 分钟节流）都跑一次 `su`
去写跨进程配置快照，于是「时不时」弹一次。

改法：**绝不为同步去唤 su**。
- 进程里已经有常驻 root 通道（说明用户刚做过需要 root 的事）才顺手同步；
- 没有通道就只记一个「待同步」标记，等下一次真正需要 root 的动作
  （写待办 / 完整体检 / 部署）一起带出去；
- 实测冷启动 **0 次 su**。

#### 🗑️ 卸载零残留：sqlite3 搬进应用私有目录

`/data/local/tmp/pickup_sqlite` 在应用数据之外，卸载时系统不清理 ——
1.5MB 的 sqlite3 + 依赖库会永久留在手机上。
搬到 `/data/data/<pkg>/files/rt`（真机已验证 root 可直接执行），
卸载时随应用数据一起被系统删除。

顺带的收益：**部署不再需要 root**（目标就是私有目录，App 自己有写权限），
少了一次「部署必弹授权框」。

- 升级迁移：启动时后台静默补齐文件（纯拷贝、不碰 root），
  否则升级用户第一次「标记已取」会找不到可执行文件；
- 旧残留：复用已有的常驻通道删掉旧二进制与依赖库（一次性，跑完打标记），
  设置 → 关于 → 「清理旧版本残留」也可手动触发；
- 只剩 `/data/local/tmp/pickup_sqlite` 里 3 个跨进程同步的小文本
  （约 5.4KB）——系统进程要靠它们读配置，删了通知通道会回落内置规则。

#### 工程

`ProcessSync` 被 `TodoWriter` 引用后，`-sourcepath` 自动推导把 `NotiHook`
拖进了离线编译链，而它依赖 compileOnly 的 Xposed API（本地没有 jar），
「规则依赖链」整条编译失败。给测试加了一个只保留常量的 `NotiHook` 替身。

回归：13 套、485 项断言全绿。
真机（REDMI K90 Pro Max / HyperOS 4.0 / Android 17）：
- 小组件 8 行、行距均匀、底部空白 34dp
- 冷启动 0 崩溃、0 次 su
- 完整体检：常驻通道就绪后自动清理旧残留，旧目录只剩 3 个文本
- 标记已取：`root shell exec: exit=0`（复用通道，无新增授权）


#### 🐛 首页「查看全部」点一下闪退（**上一轮我自己引入的 bug**）

用户反馈：「首页里面『待取件』上面的『查看全部』点一下之后，它会闪退。
这个问题非常严重。」

**根因**：上一轮加「可能已失效」说明文字时写的 `staleHint()` 方法
**既自己 `listBox.addView(v, lp)`、又被调用方 `listBox.addView(staleHint(...))` 挂了一次**——
同一个 View 被挂到父容器两次，第二次抛：

```
java.lang.IllegalStateException: The specified child already has a parent.
    at PickupListActivity.render(PickupListActivity.java:227)
```

只��「有失效记录」时才会走到那条分支，所以是**必现的闪退**（用户的数据里正好有）。

**修法**：`staleHint()` 只负责创建 View，添加交给调用方。

**教训**：这类「顺手加的说明文字」最容易出这种错——
写完没有立刻走一遍「进记录页」的真实路径。
上一轮我验证记录页时点到了别的位置（实际是闪退后回到了桌面），
没注意到，于是漏了过去。**每个改动都要走真实路径点一遍。**

#### 🔒 隐私模式（隐藏取件码）重做

用户原话：
1. 「当开启『隐藏取件码』时，目前桌面上仍会保留取件码后面的『勾勾』，
   这个勾勾已经没有意义了，建议将其拿掉。也就是说，当隐藏取件码时，
   下面这些内容都取消掉。」
2. 「直接在展示区展示取件码的位置直白显示有几个待取、几个已取。
   当然，这个信息也跟显示内容的选项关联，如果是只看待取件的话，
   就显示有几个待取。」

改动：
- 隐藏取件码时，**所有数据行整行隐藏**——取件码、地点、✓ 一并消失
  （原先只清了码的文字，✓ 按钮还在，点了也只会标记已取，毫无意义）；
- 展示区（原本逐条列码的位置）改为**直白汇总**：
  - 「只看待取件」→ 「N 个待取」
  - 「全部信息」 → 「N 个待取 · M 个已取」
- 标题右侧的件数文案也改成直白表述（「N 个待取」而不是「N 个」）；
- 小组件设置页的预览同步改成一致的行为（原先预览只画码不画地点，与实际不符）。

#### 回归

13 套、485 项断言全绿；真机：首页「查看全部」进入记录页 0 崩溃，
隐私模式的真实渲染确认只剩汇总、无码/地点/勾勾。


#### 📐 小组件：行高自适应，彻底解决「下面一堆空着」

用户实测：「占用 2 排格子能展示 2 行；占用 3 排格子能展示 4 行，下面一堆是空着的。」

根因有两层：
1. **行数算少了**：行数公式减掉了「查看全部」的 18dp（这行已被去掉），
   **又额外减了一个 -1 的保守余量**——两行误差叠加，少显示一行；
2. **行高写死 40dp**：即使算对了行数，放不下的整行 GONE 之后，
   剩余空间就是一块死白。

改法——**行高改成按权重自适应**：
- 每个数据行改成 `layout_height="0dp"` + `layout_weight="1"`，
  列表容器也用 weight 撑满剩余高度；
- 行数仍按「每行至少 40dp」算（保证文字不被裁），
  但实际行高 = 可用高度 ÷ 行数，**必然填满整个组件**，
  且落在 40–79dp 这个可读区间内。

举例（195dp 高的组件，真机实测）：
- 旧：127 ÷ 40 = 3 → 再 -1 = **2 行**，底部空 47dp
- 新：143 ÷ 40 = **3 行**，行高 47dp，**刚好填满**

真机日志：`WIDGET size: h=195dp w=333dp -> rows=3 rowH=47dp`

#### 🧹 去掉冗余的「查看全部」

用户原话：「最右下角的『查看全部』我觉得完全可以拿掉。
因为点击上方『取件记录』最顶上的标题时，就可以直接跳转过去，
这已经足够完成跳转功能。这种重复的工作没有必要在两边同时展开。」

- 底部「查看全部」整行删除；
- 标题、件数、空状态三处仍可点击跳转（已经是这样），现在只剩**一个**跳转入口。

#### 🔠 标题放大 + 区域确定

- 标题 16sp → **18sp**，加粗；
- 标题行给确定的 `minHeight="28dp"`，解决用户反馈的「标题下沿好像被截取」。

#### 📋 极端情况的处理方式

用户给了三条备选，我按「不误导」优先取舍：
- **放不下的整行一律 GONE，不做半行截断**——半行会被误读成完整的一条；
- 行高按权重均分后，**放得下就填满**，不会留空白；
- 组件被拉到最小时至少显示 1 行，且那一行是完整的（地点文字超长时用 ellipsize 截断）。

#### 🔔 状态卡回归：展开清单 + 手动体检

用户原话：「原来点开时会列出一排校验内容，现在不列出来了，只剩下体检……
点击『一切正常已激活』，正常列举出校验内容。在内容下方补充一个『点击体检』的步骤……
再次点击上面的标题，内容可以缩回去，回到正常的场景。
……省得每次用户点到外面的标题或内容上就开始体检。其实正常情况下一切都正常，
不用整天体检，可以减少这样的操作。」

- 状态卡点击 = **展开 / 收起校验清单**（不再触发任何体检）；
- 清单下方两个按钮：**「点击体检（完整校验，含 root）」**（主按钮）+
  **「进入排查向导」**（描边）；
- 手动跑完体检后清单**保持展开**，结果留在眼前；
- 副标题从「点击可跑 root 相关检测」改成「**点此查看校验清单**」——
  点击语义变了，文案必须跟着改，否则会误导用户以为点一下就弹 root 授权。

真机实测：点状态卡展开清单 = **0 次 su 调用**；点「点击体检」后 6 项全通过。

#### 🧭 「排查问题向导」并入状态卡

用户原话：「把设置里的『排查问题向导』与首页『一切正常（已激活）』的体检功能合并一下。」

- 设置页的「排查问题向导」行**删除**；
- 排查向导改为状态卡清单里的「进入排查向导」按钮；
- 状态正常时也保留该入口（用户可能想主动做一次深度排查）。

#### 📦 「反馈与支持」移进「关于」

用户原话：「把设置里的『反馈与支持』内容放到『关于』里面去。
这样设置里面就可以少一个细分类，界面清爽一点。」

设置页于是从 4 个分组变成 **2 个**：「基础设置」+「关于」。

#### 🏷️ 「可能已过期」→「可能已失效」+ 说明

用户反馈：「我都不知道这是什么情况，为什么会有这样的场景？你这么设计它的意义又是什么呢？」

**设计意图**（保留）：取件码通常只有几天有效期，
驿站过了几天就会清理。收到超过 **3 天**还没取的待取件，多半已经失效了，
所以提醒一下用户去处理——但**绝不自动删**（说不定用户过两天才去取）。

改动：
- 标签「可能已过期」→「**可能已失效**」——原文案有歧义，
  用户会以为「这条记录过期了」，其实是「取件码多半已失效」；
- 记录页顶部加一段说明，把判据和「不会自动删」讲清楚。

#### 🧪 自检页新增「真实渲染」

自检页除了三项静态检查，现在还用 `RemoteViews.apply()` **真实渲染**一份小组件
（用示例数据 + 固定 280dp 高度，模拟 3 排格子），于是
「行高是否均匀、内容是否填满」这种只有真机才看得出的效果，在 App 里就能直接验。

#### 📌 桌面组件要移除重加（平台约束，App 现在会主动提示）

Android 桌面在 App 更新后**不会重建**已有小组件的视图树——
它只在首次添加时 inflate 一次 `initialLayout`，之后的 `updateAppWidget`
只是往那棵已存在的视图树上套新数据。布局结构一变，桌面上的组件就会错乱
（码和地点分行、底部有残留文字）。

系统层面没有让 App 主动重建的 API，只能移除后重新添加。
所以小组件设置页现在会**主动检测桌面上是否已有组件**并提示，
别让用户对着一个坏掉的组件猜原因。

#### 回归

13 套、485 项断言全绿（WidgetTest 增至 13 项，新增「行高落在可读区间」
与「行数填满可用高度」两条性质断言）。


#### 🐛 桌面小组件加不上：「载入窗口小部件时出现问题」

**根因**：布局里用了裸的 `<View>` 做弹性占位。
Android 的 RemoteViews 只允许 inflate 一份白名单里的**具体 View 类**，
`android.view.View`（所有 View 的基类）不在其中，桌面 inflate 直接失败。
而这个失败**不会在系统日志里留痕**，所以从 logcat 完全看不出所以然。

**修法**：占位改用空白 `<TextView>`（0dp 高 + weight=1），在白名单内。

**顺带加了一个「小组件自检」页**（设置 → 桌面小组件 → 小组件自检）：
它在 App 进程内用 `RemoteViews.apply()` 复现同一次 inflate，
逐项检查「布局能否加载 / 内容与交互能否应用 / 是否含不允许的控件」，
把结论翻译成人话。以后再遇到桌面侧的无声失败，不用再猜。

#### 🔕 root 授权提示归零：常驻 root 通道

**现象**：「取件码助手已被授予超级用户权限」时不时弹一次。
**根因**：Magisk 的 `su` 每被调用一次就弹一次通知，而本模块**每写一条待办就要调一次 su**
（抓件码 → TodoProvider → TodoWriter.handle → su）。
取件短信本来不常有，所以显得像随机。

**修法**（新增 `RootShell`）：用 `su -M -c sh` 起一个**常驻 root shell**，
之后所有 SQL 都走它的 stdin/stdout，不再重复调 su。
于是 su 只在建立 shell 时调一次（点首页状态卡跑完整体检时建立，
此刻用户正在看着屏幕，Magisk 弹框是可预期的），之后全程静默。

**两个关键细节**：
- 必须带 `-M`（mount master），否则 root 进程看不到别的 App 在 `/data/user/0/...` 下的数据，
  sqlite3 会报 `unable to open database file`；
- Magisk 的横幅走 stdout，建立 shell 后先发一条 `echo "__PC_READY__"`，
  读到该标记之前的内容全部丢弃，否则横幅会混进业务输出。

**任何异常都回退**到原来的一次性 su 逻辑——功能可用性优先于「不弹框」。

#### 🧹 设置去重：记录相关功能统一归口

用户反馈「同一个去处出现多次，会让人以为有好几件事要做」。

- 设置页的**「本地记录」分组整个去掉**（记录保留期 / 导出与导入 / 导入历史取件记录）。
- 这些功能统一到**「取件记录 → 管理」**这一个入口。
- 「导入历史取件记录」原先只在设置页里，管理面板反而没有——现已补进管理面板。

#### 🎨 图标体系：不再是黑白简笔画

用户反馈「每一个栏目的左前方都有一个小图标，目前这个图标有点太简约了，
是黑白样式或者简单的简笔画状态」。

- **图标砖**：每个功能行图标坐在一块**主题色**的圆角底上
  （底色 = 主题色的 34% 透明叠在 `accentSoft` 上，形成斜向渐变）。
  换配色（米金 / 雾霾蓝 / 青瓷绿 / 藕荷玫瑰）整套图标跟着换色——
  这就是「图标与外观配色匹配」的落地方式。
- **图标本体**：22 个核心图标用**填充 + `fillType="evenOdd"` 镂空**重绘
  （靶心、文档、放大镜、铃铛、对话框、盾牌、代码括号…），
  细节做负形而不是细描边，摆脱廉价感。
- 其余图标统一加粗描边（1.7 → 2.3），闭合轮廓补半透明填充层。
- 规格归一：底块 34dp / 圆角 10dp / 图形 18dp，所有行严格对齐。

> 为什么镂空层次在主题色下还在：`setColorFilter(color, SRC_IN)` 的结果是
> 「源的 RGB × 源的 alpha」——tint 只换颜色、不吃掉 alpha，
> 所以半透明那层在着色后仍是主题色的浅色，与不透明的主形形成明暗两层。

#### 📐 首页底部空白

滚到底后下方一块生硬的空白。根因是底栏渐隐遮罩 188dp 里 55% 是**实底**，
滚到底时那 100dp 看起来就是一块色墙。
现在遮罩收短到 132dp、实底比例降到 42%（≈55dp，足够盖住底栏本体），
上方留出更长的渐隐带——内容是「淡进」底栏的。

#### 🔢 版本号：回归「双字段」方案

用户反馈「版本号越搞越复杂了，回归原来的状态，不要改动那么多框架性的东西」。
4.0.2 曾把版本体系改成「一个点分号推导出 versionCode」，本轮**撤回**：

- `version.properties` 恢复 `VERSION_NAME` + `VERSION_CODE` 两个字段（`4.0.2` / `402`）；
- 去掉构建期的 `X.Y.Z` 强校验与推导公式；
- 规则集 `minAppVersionCode` 回到 `293`（`VERSION_CODE` 口径）；
- `AppVersion` 恢复历史后缀容错（`-internal` / `-rc2`）；
- 界面展示仍是点分 `V4.0.2`——**展示层统一、机制简单**，两件事分开。

规范全文见 `docs/VERSION-MAP.md`。

#### 🔧 小组件设置项

- 「显示取件地点」开关原先**对预览无效**：`refreshPreview()` 根本没读 `showPlace`，
  只处理了 `hideCode`。现在预览与真实组件行为一致
  （地点列保留占位只清空文字，右侧 ✓ 不会贴过来）。
- 隐私模式下预览也照常画行（真实组件里行还在、只是内容为空），
  否则预览与桌面对不上。

#### 🧪 工程：依赖链不再手工维护

`tools/run_all_tests.sh` 与 `test/RulesRegression.java` 里**各有一份**依赖链文件清单，
新增一个类只要忘了改其中一处就编译失败（本轮加 `RootShell` 就又踩了一次）。

现在两处都改用 javac 的 `-sourcepath`，**依赖由 javac 自动推导**：

- `-sourcepath` 必须指向**包根目录**（`app/src`），不是包目录本身——
  javac 会在它下面按 `io/github/okaidev/pickupcode/` 的结构找源码，
  指向包目录会找不到，于是「自动推导」静默失效；
- `Runtime.exec(String)` 按空白切词、**不处理引号**，
  所以要写成 `-sourcepath "a;b"` 必须改用 `exec(String[])`。

**验证**：把 `RootShell.java` 从两处清单里都删掉，13 套回归依然全绿。

**回归**：13 套、485 项断言全绿。


真机验收又挖出两个真缺陷（两个都是“亮色下看不见”这类）：

- **深色模式下三个页面的文字看不见**：打赏页 / 一键链路测试页 / 用户自定义规则页的标题与输入框是浅色写死的，深色背景下就看不见。
  现全部改用 UiKit 语义色（INK / INK2 / INK3），按钮字色按底色反推（inkOn）。
- **最后一张卡片被底栏吞掉**：内容底部预留写死 148dp，而底栏渐隐遮罩高 188dp——
  预留必须 ≥ 遮罩高度，否则首页的「一键链路测试」滚到底仍然压在遮罩下、也点不到。
  内容越长（待取件卡片 + 写入格式编辑器都展开）越容易撞上。

用户反馈「设置里各种打开 GitHub 的乱七八糟的功能，很多都可以合二为一」后，对全场景做了清点与收拢：

- **设置页从 21 行降到 14 行**，分组改为「基础设置 / 本地记录 / 排查与反馈 / 关于」。
- 「外观（配色）」+「主题（跟随系统 / 浅色 / 深色）」→ 合并为一个「外观」入口（弹窗里分两段）。
- 「自动检查更新」+「检查更新」→ 合并为一行「检查更新」（右侧开关 + 点行立即查）。
- 「加入开发者 QQ 群」「GitHub 反馈」「复制 JSON 诊断报告」「疑似漏抓错题本」「sqlite3 自检与修复」
  → 合并为一个「反馈与支持」入口，简洁模式与进阶设置共用同一弹窗。
- 「项目仓库」「GitHub 反馈」「更新日志」三个跳 GitHub 的行 → 合并为一个「项目主页」；
  「用户协议」并入「关于模块」弹窗。
- 首页「官方规则集」不再显示词表规模（那是给维护者看的），改为说明这行可点；
  「写入格式」副标题不再重复右侧已有的当前值。
- 通知提取页「需要重启」原本在开头和末尾各说一次，合并成一条提示。

### 🔒 安全

- **跨进程入口收口**：`TodoProvider` 增加调用方 UID 白名单
  （短信通道只接受 system / phone / mms / telephony / 自身，标记已取只接受自身）。
- **移除对外暴露的广播入口**：删除 `SmsEventReceiver` 与 `ACTION_ON_SMS`，
  任意 App 不能再伪造「取件短信」触发写库和通知。
- **通知动作改为非导出组件**：复制 / 已取件走 `exported=false` 的专用 Activity。
- **release 日志不再打印短信正文**：只记录长度与取件码。
- **错题本默认关闭**：原先是默认开启的——用户没做任何选择，模块就在后台悄悄保存
  他收到的疑似漏抓短信正文，与本项目「默认不存正文」的取舍自相矛盾。
  现在需要用户在「反馈与支持 → 疑似漏抓错题本」里显式打开，且样本 30 天后自动过期。

### 🧩 规则集 v8

在 v7 基础上补一处语义闸门，并把特征化语料从 39 条扩到 **100 条**：

- **新增 `excludeTailPhrases`（可分隔的尾词短语）**：
  「取件码 X 暂未生成」这类码还没生效的短信不该入库。
  原有的 `excludeTailWords` 要求紧邻（码后必须直接跟该词），带个空格就漏过去了；
  于是把否定语气短语单独成表，匹配时允许码与短语之间有空格 / 逗号。
  详见 `docs/RULES-V8-REPORT.md`。
- **语料 39 → 100 条**：新增 36 条正例（9 家主流快递 × 12 个锚点词 × 各种码形）
  与 25 条反例（银行/订单号/验证码/会员码/优惠券/挂号单/共享单车/停车/话费/授权码…）。
- **修掉规则实验台的一处隐患**：`test/RuleLab.java` 原先手抄了一份
  「把 rules.json 填进 ExtractorRules」的加载逻辑，与 App 的 `fromJson` 各写各的，
  新增字段时就会漏掉一处。现在直接复用 App 的加载器——实验台跑的就是 App 会跑的那份规则。

### 🧩 规则集 v7

- 修复 GitHub issue **#11**：`CC3-3214` 原先被截成 `3214`（丢了双字母前缀）。
- 修复 GitHub issue **#10**：`1023-a-66` 原先完全抓不到（中间是纯字母段）。
- 码形放宽为「一段 = 可带 1–2 字母前缀的数字段，或纯字母段」，
  并强制**纯字母段只能夹在中间且后面必须跟数字段**——
  这样 `e-mail`、订单号 `A-1023`、行程号 `B-24680` 不会被误判。
- **规则单源**：`rules/rules.json` 成为唯一需要人工维护的规则文件，
  构建时自动生成内置默认与 APK 资产两份副本，从物理上杜绝「漏改副本」。

### 🐛 修复

- 首页在 App 处于前台时收到新取件不再不刷新（改为本地库变更实时驱动）。
- 每次回到 App 都弹 Magisk 授权提示的问题（体检结果缓存 120 秒，长按状态卡可强制重查）。
- 底部导航栏半透明导致卡片文字透出来（改为实底 + 淡出过渡）。
- 系统字体放大到 1.3x / 1.5x 时，最后一张卡被悬浮底栏压住（底部留白随字体缩放自适应）。
- 版本号带 `-internal` 后缀导致「自动检查更新」永远判定为已是最新（解析异常被吞）。

### 🧾 其它

- 界面版本改为**单一套点分版本号**（如 `V4.0.2`），不再暴露内部版本后缀。
  （这一版原先显示的是构建号 V400；4.0.2 起彻底统一为点分形式，
  `versionCode` 由点分版本号推导。）
- 新增 `test/RuleLab.java` 脱机规则实验台：直接加载 `rules/rules.json` 跑语料，
  改规则不必编译装机。
- 桌面小组件移除了 `targetCellWidth/Height`——按格数换算出的 640dp×460dp
  比手机屏宽还大，会被桌面直接排除。

## [3.1.0] - 2026-10-04 · 更新链路打通 + 四轮代码审计后的正确性修复

> 这一版没有新增大功能。起因是一条朴素反馈——软件更新会自动检查，规则集好像也有，
> 但两者是两套互不知情的机制。顺着这条线做了四轮独立代码审计
> （提取引擎 / 跨进程 / 界面 / 并发与失败路径），把「单独看都正常、凑在一起就出错」
> 的地方系统性清理了一遍。下列问题**全部能通过编译、都能通过全部回归测试**，
> 但装到真机上会出错——这也是它们之前一直没被发现的原因。

### 🔧 更新链路

- **「检查更新」合并为一个入口**：菜单原本分「检查软件更新」和「检查规则更新」两项，
  现合并为「🔄 检查更新（软件 + 规则）」，一次把两边都查完并给出一条合并结论。
- **规则集改为和软件更新同频检查**：此前规则检查只在 App 冷启动触发，
  从后台切回 App 时永远不会触发，体感像「规则集没有自动更新」。现两者共用同一套调度。
- **手动检查不受「允许联网」开关限制**：用户主动发起的动作不该被开关拦住（沿用原有行为）。
- **温和版联动**：即使发现了新版本，也**照样先把规则集拉下来**。
  这样你选择「下次再说」不升级软件时，规则集其实已经是新的了。
- 升级 App 后自动清一次规则检查时间戳，保证装完新包会拉一次最新规则。

### 🐛 提取引擎正确性

- **锚点短信抓错码**：此前「取件码 xxx」这类锚点短信只做码形检查、
  不做语义排除，于是「3号柜284号格口，取件码284」误取 284（其实是柜号）、
  「取件码为159\*\*\*\*6739」误取 159（掩码手机号前半段）。
  而锚点短信恰恰是用户反馈「抓错码」的主要来源。现已补齐，
  并新增 **21 项专项回归**（一半验证该拦的拦住，一半验证真码不被误伤）。
- **关键词表被清空时门禁失效**：`featureWords` 为空会编译成「匹配一切」的正则，
  Tier0 特征门禁就此消失，停车码/缴费凭证号都会被误提，且冒烟测试拦不住。
  现在拒绝加载并回落到内置默认规则。`placeSuffixes` 同理。
- **写入失败仍被记入去重**：指纹在写库之前就加入去重集合，写入失败没有回滚。
  一次 root 授权超时或 sqlite3 异常，这个取件码从此被去重永久挡掉，
  用户再也收不到这条提醒，且界面上看不出任何异常。现改为失败即撤销。
- **单段短信永远不处理**：短信片段缓冲区要凑够「多段」或「超 8 秒窗口」才派发，
  而超时检查只在**下一条短信到达**时触发。当天不再收短信就永久丢失，
  且没有任何日志。这是唯一一条**默认配置下就会丢码**的路径。
- 两条短信通道的前置门禁强度不一致（一个要求特征词+形状、一个只要特征词），
  导致同一条短信在两条通道上结论不同，已统一。

### 🔗 跨进程一致性

本模块有一半代码运行在别人的进程里（短信进程 / system_server / telephony），
它们读不到 App 的私有存储，此前只能用「编译进代码的默认值」，因此产生了一类
界面上完全看不出来的**不一致**。

- **通知通道一直在用编译内置的旧规则**：规则热更对通知提取完全不生效——
  短信通道修好了、通知通道还在漏，用户毫无感知。
- **兜底通道与主通道配置不一致**：黑名单、模板模式、取地点时的发送方都各用一套，
  用户在设置页改的设置对它无效，格式也不一致；严重时会「查重查 A 库、写入打进 B 库」。
- **升级 App 后新规则读不到**：本地旧缓存会「压住」新版 App 自带的新规则，
  离线或弱网用户会一直用旧规则。现改为比对版本取新的一份。
- 快照改为 **Base64 传输**：此前经命令行写入时双引号会被替换成单引号，
  规则集这种含大量转义符的内容会被静默篡改（真机实测已损坏）。
  同一问题从 v3.0.0 就存在于用户规则同步文件，一并修掉。
- 写文件改为「先写 .tmp 再原子改名」，避免读方读到半截内容后静默回落旧配置。
- 同步前剥掉测试样本：那是用户粘贴的真实短信原文，而同步文件是
  `/data/local/tmp` 下 chmod 644 的全局可读文件。系统进程从不读样本，剥掉不影响功能。
- 黑名单清空、模板「恢复默认」、写入目标切换现在都会正确同步给系统进程。

### ⚡ 并发与阻塞

- **root 授权弹窗不响应会卡死所有短信**：写库路径的 `waitFor()` 没有超时，
  su 卡在弹窗时线程永久挂死；更糟的是这发生在去重锁内部，一挂死后续所有短信全部堆积。
  现加 15 秒超时并强制中断。
- **去重集合的读在锁外**：两条通道真并发时各自读到同一份旧集合，
  后写的把先写的指纹整个抹掉，导致同一取件码被判「未见过」而写两条。现改为读改写同一临界区。
- **短信缓冲容器无锁**：与进程内去重集并排声明却只有后者加了锁；
  清理逻辑边遍历边删除会抛异常，而该异常被上层吞掉，
  表现是「触发本次的短信连缓冲都没进就被丢弃」。
- **临时 SQL 文件被并发覆写**：写入路径持锁而「已取件」路径不持锁，
  `FileOutputStream` 是截断写会互相抹掉。最坏情况是该待办永远不会被写入也永不重试。
- **三处主线程跑 root + sqlite3**（会 ANR）：通知栏「已取件」、广播兜底通道、
  链路测试写入，均已移入后台线程。

### ✨ 体验改进

- **写入失败会告诉你**：目标待办表不存在 / root 未授权 / sqlite3 未部署…
  这些情况以前完全静默，你只看到「待办里什么都没有」。现在弹通知说明原因。
- **通知开关不再显示假的「已开启」**：没在 LSPosed 勾选「Android 系统」作用域时，
  通知取件根本不会工作，但界面一直显示绿字、重启也没用。
  现在后台校验作用域，缺失时明确提示并给出指引。
- **一键链路测试支持发送方**：此前无法验证「号码专属规则」
  （sender 为空时精确/前缀/包含一律不匹配），而这正是用户规则页重点推荐的功能。
  现在第 2 步解析与第 3 步写入使用同一个号码。
- 用户规则页补上「地点取第几个捕获组」输入框（该字段此前有校验和解析，但界面改不了）。
- 错题本增加清空入口。
- 切换写入目标时先检查对应 App 是否安装，未安装直接拒绝并说明。

### 🩺 诊断模块

- `suExec` 的超时逻辑此前是死代码（先阻塞读流再等待，进程不退出就永久阻塞），
  现改为先等待、超时强制销毁再收流。
- 4 处体检/报告硬编码只试 `su` 一条路径，在 HyperOS 上会出现
  「root 授权 ✓ 但 sqlite3 探测失败」的自相矛盾，现改走多路径。
- 脱敏只覆盖横线码，字母码（`A88123`）、裸数字码、身份证号全部明文。现已扩充，
  并验证过版本号、日期、堆栈行号、日志 PID 等关键信息不会被误伤。

### 🔬 测试与文档

- 新增 `test/TierExclusionTest.java`（21 项语义排除回归）与
  `test/check_rules_consistency.py`（规则三副本一致性校验）——
  规则文件在仓库里有三份副本必须一致，而系统进程只读其中一份，漏改不会有任何界面提示。
- `RulesRegression` 去掉硬编码绝对路径，可换机器运行。
- 新增 `docs/ARCHITECTURE.md`（技术全景，含「哪些问题脱机测试覆盖不到」）
  与 `docs/COMBO_TEST_DESIGN.md`（组合场景测试设计）。
- 通知来源白名单后端已改为可扩展（界面入口按需开放，内置 6 个 App 通常够用）。

## [3.0.1] - 2026-09-28 · 用户规则模块的稳定性修复

> 3.0.0 发布后社区反馈较多的一轮修复，全部围绕「用户自定义规则」的可用性与体验，
> 无新增功能，改动集中在 bug 与交互细节。

### 🐛 修复

- **升级后体检误报「未注入，请重启手机」**（老问题，本轮彻底解决）
  - 根因：注入判定只查一个「历史标记文件」，而该文件需等短信/电话进程重启才写入；
    升级安装后 App 进程先启动时，检查必然误判（实际 Hook 一直是好的）。
  - 修复：判定改为**实时探测** LSPosed 运行时（XposedBridge / XposedApi 类加载），
    标记文件降级为辅助佐证；同时修复标记写入时因 `files` 目录未建而静默跳过的问题。
  - 文案同步软化：不再断言「未注入」，改为「若功能正常可忽略」。
- **一条短信里的多个取件码无法一次提取**：用户规则此前只取第一个匹配，
  现与官方引擎对齐，支持多码簇（按 `,，、;；` 拆分，每个码写一条待办）。
- **规则状态内外显示不一致**：保存规则后内部提示「已启用」但实际未启用，
  且返回首页不刷新。现保存即自动启用，首页 `onResume` 原地刷新徽章与摘要。
- **编辑规则加到第 3 条测试样本后内容被挤出可视区**：编辑区未包滚动容器，已修正。
- **危险正则扫描误伤**：多码簇写法（如 `(?:\s*[,，、;；]\s*[0-9-]+)*`）曾被当成
  嵌套量词拦截，现按「内外是否匹配同一段可变文本」精准区分——
  安全写法放行，`(a+)+` 这类真危险构造仍拦截。

### 🎨 交互优化

- **测试样本简化为单条必填**：移除「+ 再加一条」（此前可无限添加却无删除入口），
  保留向后兼容（编辑已有规则时自动回填第一条）。
- **自测失败不再丢失编辑页**：此前点「自测并保存」会直接关闭整页导致重填，
  现自测不通过时保持页面打开，可原地修改后再次自测。
- **链路测试明示规则来源**：结果页区分「📘 官方规则集 v4」与
  「🧩 用户自定义规则 · 规则名」，并明确本次解析是谁匹配的。

### 🧪 质量门禁

- 官方规则回归 **38/38** ｜ 用户规则安全测试 **55/55**（新增多码 10 条）
- 规则溯源测试 **7/7**（新增）｜ 编译 0 error

## [3.0.0] - 2026-09-26 · 用户自定义规则（社区生态版）

### 🧩 全新：用户自定义规则（高级功能）

- **自己给自己写规则**：官方规则集（`rules.json`）已覆盖全国主流快递，
  但全国几十万家自建驿站 / 学校自提柜 / 物业柜的文案千差万别。
  现在你可以为**自己所在的那一家**单独写一条规则，从此再也不漏抓。
- **四层发送方匹配**（核心设计）：

  | 模式 | 适用场景 | 例子 |
  |---|---|---|
  | 🌐 不限来源 | 官方规则没覆盖到的，兜底 | — |
  | 📞 精确匹配 | 驿站/快递员**固定号码** | `1069888877` |
  | 📞 前缀匹配 | **虚拟号前几位固定、后几位随机** | `1069` |
  | 📞 包含匹配 | 号码里带文字 | `菜鸟驿站` |

- **优先级自动处理**：精确 > 前缀 > 包含 > 全局。号码专属规则不会被宽泛的全局规则抢先匹配。
- **权限边界（不可配置，写死在代码里）**：用户规则**只回答「这条短信里取件码/来源/地点是什么」**，
  无法也无法修改任何数据库写入行为。规则写错的后果最多是「这条短信解析错了」，
  绝不会变成任意代码执行或数据损坏。
- **三道安全防线**：
  1. 危险正则静态拦截（嵌套量词、相邻通配、量词叠加、超长正则）
  2. 强制自测样本——不通过不允许启用，并逐条告诉你「第几条、期望什么、实际什么」
  3. **50ms 耗时熔断**——防止写得不好的正则卡住系统短信处理线程
- **完全本地**：规则存在手机本地（App 私有目录 + `/data/local/tmp` 供系统进程读取），
  不经过任何服务器。
- **导出 / 导入 / 社区贡献**：一键导出分享给朋友，或提交到 GitHub Issue 供官方收录
  （社区规则**不会自动入库**，需人工审核 + 全量回归）。
- 📖 完整参考手册：[docs/user-rules-guide.md](docs/user-rules-guide.md)

### 🔧 架构修复（此前存在的隐性缺陷）

- **冷启动热更失效**：`PickupExtractor.init()` 原先只在 `LauncherActivity.onCreate` 调用，
  导致**用户未手动打开过 App 时，真实短信链路（Hook 进程）走的是编译内置旧规则**，
  热更新能力形同半失效。现已在 `TodoProvider` / `SmsEventReceiver` /
  `NotiHook` / `SystemDirectWriter` 四个进程入口统一初始化。
- **用户规则被前置门禁拦死**：官方词表没有的词（如「校园」「物品编号」）
  会在进入提取引擎前被短路，导致用户规则永远无法生效。
  现已让 `hasFeatureWords` / `lookLikePickupSms` 在用户规则命中时放行。

### 🧪 质量门禁

- 官方规则回归 **38/38**
- 用户规则安全测试 **45/45**（危险构造 / 强制自测 / 熔断 / 四模式匹配 / 优先级 / 导入导出往返）
- SQL 列值一致性 **3/3**（小米 todo 20/20、ColorOS 日历 18/18、ColorOS 便签 47/47）
- 公开短信语料集入仓：`test/sms-corpus-public.jsonl`（18 条，已脱敏）
- 真机端到端：号码分层 4 组场景全部符合预期

## [2.9.5] - 2026-09-25 · 修 ColorOS 便签写入失败 + 手动测试体验

- **🔧 ColorOS 便签（rich_notes）写入失败修复**：感谢社区 PR #1 作者 Vv-Ww 定位问题——
  INSERT 语句的值数（48）比列数（47）多一个，导致 ColorOS 上写入必报错。
  本版按 PR 修正为 47/47。**小米笔记（todo）与 ColorOS 日历（Tasks）后端一字未动**
  （20/20、18/18 保持不变）。
  已新增列数/值数自动校验工具，防止此类问题再次回归。
- **✍️ 手动输入短信测试**（一键测试下方）：
  粘贴任意短信 → 立即看到「取件码 / 来源 / 地点 / 规则版本」的解析结果。
  - **默认只解析不写库**，不会污染真实待办；需要验证完整链路时可点「确实写入这条」
  - 初始保持空白 + 灰色提示「请粘贴短信的完整内容」，不再自动读取剪贴板
  - 「填入示例」不再关闭对话框，且示例文案与「一键测试」完全一致
- **🔧 通知通道来源显示优化**：「通知:com.xxx」清洗为可读来源名
- **🧪 规则回归扩充至 38 条**（含 6 条真实用户反馈反例：积分商城 / 卡券 / 外卖 / 营销短信等）

## [2.9.2] - 2026-09-13 · 规则引擎评分体系进化与正反向过滤机制

- **🛑 正反向规则体系与评分熔断机制**：
  - 针对“商品在代收点已超6小时未取，为避免生鲜损坏请尽快取件”等催取/滞留/超时提醒短信，引入正反向双通道判定；
  - 细化评分系统：在候选扫描层，结合时长（小时/天/分）、前置修饰（超/过/满）以及整体负向词库（已超/超时/滞留/损坏等）进行严密特征扣分与安全熔断，彻底杜绝单字数字“6”被误认为取件码的严重逻辑 bug；
- **⚡ 规则集热更新平滑兼容 v3**：
  - 更新发布 rules.json v3 规则集，无缝向下兼容，规则拉取支持端侧本地冒烟自愈校验；
- **📋 疑似漏抓错题本交互优化**：
  - 无论错题本是否为空，均提供极简直达的「✍️ 手动上报」入口，一键唤起浏览器自动带出预填模板，免去繁琐说明；
- **🧪 语料回归集扩充与全量绿灯**：
  - 增加催取反例与特殊短信回归用例，27 条取件码与 13 条地点用例 100% 全量自动化测试通过。

## [2.9.1] - 2026-09-11 · 提取规则 v2（用户真实语料驱动）

- **码形大扩展（修复 5 类真实漏抓）**：支持字母段码——`M-2-5341`（字母-数字开头段）、
  `D4-7048` / `S3-2043`（字母+数字）、`109-6-4006`（三位开头段）、`4-2-02015`（五位尾段）、
  `267961`（凭取件码连写锚定）全部稳定提取；
- **「尾号」防误抓**：`取尾号9100包裹` 这类快递单尾号不再被误当取件码（上下文排除）；
- **地点提取重构（双策略）**：
  - 策略1（新，首选）：动词夹取——「到/至……取/领取」之间即地点，
    任意结尾（门面房/小平房/文化广场东侧/快递服务中心二楼）通吃，不再依赖后缀词表；
  - 策略2（回退）：原前缀+后缀词表匹配保留；
  - 新后缀：门面房/小平房/中心/驿站/服务/广场；新增「至」引导词；
- **来源识别重构**：优先取短信【】括号内品牌名（欢猫驿站等新品牌零规则自动支持），
  无括号回退关键字表；
- **热更新安全闸门**：rules.json 新增 `minAppVersionCode` 强校验——
  为新引擎设计的规则永远不会被拉进老版本 App（不兼容即忽略，安全回退内置）；
- **回归集扩至 39 断言**（26 码 + 13 地点）全 PASS，含 2 条反例防误报。

## [2.9.0] - 2026-09-10 · 通知取件提取（双通道时代）

- **🔔 通知取件提取（默认关，设置页一键开）**：在 system_server 通知管线内拦截
  快递/电商 App 的取件通知（菜鸟 / 菜鸟裹裹 / 京东 / 淘宝 / 拼多多 / 顺丰白名单初筛），
  通知文本拼合（标题+正文+BigText）后喂给动态提取引擎；
  与短信通道共用「码+地点」指纹去重——同一包裹既发短信又弹通知绝不重复写；
  开启需重启手机生效（system_server 侧标志文件机制）；
- **提取成功走伪短信广播**，复用既有「提取→去重→写入→通知」全链路，零新代码路径；
- **含特征词但提不出码的通知**同样入「疑似漏抓错题本」，与短信共用一个闭环。

## [2.8.0] - 2026-09-10 · 规则热更新 + 离线优先 + 错题本

- **⚡ 提取规则热更新（引擎/规则冷热分离）**：
  - 规则数据（特征词/关键词锚/凭码词/码形/地点前后缀）外置为 `rules/rules.json`，
    引擎架构（多层判定/评分/排除）保留在代码中；
  - 三级回退：本地缓存 → APK assets 内置档案 → 编译内置默认规则——**断网/禁网全功能可用**；
  - 拉取源：jsDelivr CDN（大陆友好）+ GitHub raw 兜底，默认 3 天一次静默检查；
  - **沙箱冒烟门禁**：候选规则必须在端侧本地通过 10 条黄金用例（含 2 条反例）
    才能原子替换生效，任何一条失败立即丢弃回退——从根上杜绝"恶意/写坏的规则翻车"；
  - 体检折叠行实时显示当前规则集版本；
- **🌐 允许联网总开关（离线优先设计）**：关闭后软件自动更新 + 规则自动热更新
  全部停止（纯离线模式）；核心功能（提取/写入/通知/体检）零影响；
  手动检查（菜单「检查软件更新」「检查规则更新」）不受开关限制，属用户主动行为；
- **📋 疑似漏抓错题本**：含快递特征词但提取为空的短信自动捕获（最多 30 条，
  同正文自动去重合并），右上角「⋮」查看，一键脱敏（手机号/链接掩码）复制上报；
- **默认关闭项一览**：通知取件提取（关）、规则热更新（联网开时 3 天一查）、
  软件更新检查（联网开时 3 天一查）——所有自动行为用户可完全掌控。

## [2.7.1] - 2026-09-10 · 规则增强与动态适配微调

- **🐛 修复 ColorOS 便签后端写入失败**：合并社区开发者 [Vv-Ww](https://github.com/Vv-Ww) 的 PR #1，修正 `rich_notes` INSERT 列值数量不匹配错误；
- **📍 地点提取与来源识别规则优化**：
  - 地点提取新增支持“xx快递”网点结尾（如“圆通快递”、“申通快递”），匹配率大幅提升；
  - 来源识别新增“妈妈驿站”、“兔喜生活”、“申通快递”、“极兔速递”等细分规则；
  - 未提取到地点或来源时，统一优雅降级显示为“—”（不再展示生硬的“未知地点”）；
- **🛡 冻结免疫直写按系统动态显隐**：
  - 小米系统环境：默认隐藏该栏目并强置关闭，避免小米用户误开或产生 root 授权疑虑；
  - ColorOS 系统环境：栏目正常展示并默认开启，保障划掉后台时的短信入库；
- **🧪 语料回归集扩充**：新增妈妈驿站与申通快递真实短信测试用例，18/18 全量通过。

## [2.7.0] - 2026-09-09 · 多 ROM 支持（整合社区 ColorOS 适配）

- **🎉 ColorOS 16 官方支持（上游整合）**：自动识别 ROM——小米 HyperOS/MIUI 写小米笔记待办
  （行为与 v2.6.1 逐字节一致），ColorOS 16 写**日历「待办」**（`tasks.db` Tasks 表，
  完成态 = `finish_time`）；基于社区开发者
  [Vv-Ww](https://github.com/Vv-Ww) 的 [ColorOS 二改版](https://github.com/Vv-Ww/pickup-code-grabber-coloros)
  （MIT）整合，逆向侦察与端到端验证记录见
  [docs/17-coloros-adaptation.md](docs/17-coloros-adaptation.md)；
- **🎯 写入目标可手动切换**：设置页新增「写入目标」选择器——自动识别（默认）/
  小米笔记待办 / ColorOS 日历待办 / ColorOS 便签置顶笔记（备用后端）；
- **🛡 冻结免疫直写（默认关闭）**：ColorOS 会冻结从最近任务划掉的 App，导致模块收不到短信事件；
  开启后由短信系统进程直接 su 写库（`SystemDirectWriter`，需给系统进程授权 root，风险自评），
  设置页一键开关 + 风险文案；不开启时与 v2.6.1 行为一致；
- **架构**：新增 `NotesBackend` 后端抽象（目标库路径 / chmod / INSERT / 已取件 / 探针 SQL
  全部按后端分派），`TodoWriter`/`TodoProvider`/`Notifier`/`Diagnostics`/`Repair` 全面改走后端；
  短信捕获侧（S1–S8）**零改动**；
- **作用域提示更新**：写入目标 App（笔记/日历）不再是 Hook 目标——ColorOS 上只需勾
  3 项（Android 系统 / 电话 / 短信）+ 可选短信库；小米侧保持原 5 项不变（体检按 ROM 自动区分）；
- **诊断报告增强**：报告新增 ColorOS 版本行与「写入后端」行，排查跨 ROM 问题不再靠猜；
- **Manifest**：新增 `<queries>` 包可见性声明（com.coloros.note / com.miui.notes，
  Android 11+ 后端探测需要）；模块描述更新为多 ROM 表述；
- **兼容性**：小米侧为代码级等价保留（同版本真机回归待补），ColorOS 侧实测一加 9 Pro；
- 鸣谢：[Vv-Ww](https://github.com/Vv-Ww) 的 ColorOS 16 适配工作（二改声明规范、
  MIT 协议保留，欢迎社区继续这样玩）。

## [2.6.1] - 2026-09-08 · 提取引擎 v3（语料驱动重构）

- **提取引擎 v3**：从"关键词表 + 固定结构"改为"码形状优先 + 上下文排除"三层策略
  （关键词锚定 / 凭·出示容忍引号包裹 / 全文候选评分兜底），未见过的新品牌、新措辞、
  新码形也能兜住（实测：兔喜生活、妈妈驿站、引号码"72778"全通过）；
- **门禁反误报**：无快递特征词的短信（验证码/银行/支付）入口即拒收，
  实测拦截"【支付宝】动态验证码 33-3-0444"类干扰；
- **码形扩展**：横线尾段支持 5-6 位（如 2-3-05025）、纯数字 4-9 位、字母数字混合（A88123）；
- **地点提取增强**：门牌形地址（…185号店）完整写入待办；
- **语料回归集**：`test/sms-cases.txt` 16 条真实样本 + 反例 + JVM 测试器，
  后续所有漏抓样本先入回归再改规则，杜绝"修一个坏一个"；
- 一键测试短信带地点样例（XX小区）。

## [2.6.0] - 2026-09-07 · 界面大修版

- **界面大扫除**：六项体检全绿时自动收起为一行「✅ 一切正常」，点开看详情；
  有问题自动展开——常用功能（模板/测试/黑名单）上移，不再被绿字刷屏；
- **待办模板重构**：极简/完整改为只读效果预览（所见即所得）；自定义模式
  「✏️ 编辑模板」→ 保存 / 恢复默认 / 取消，保存带校验（必须含 {code}，
  最长 500 字，空内容自动落默认）；
- **切换模板不再触发体检重跑**（旧版会连带 root 探测全流程重跑 2-5 秒，现已解耦）；
- **主界面瘦身**：移除与排查向导重复的「导出诊断报告」按钮（向导里每步都能导出）；
- **QQ 群入口**：版本号下方明文群号 + 一键复制；反馈渠道弹窗（QQ 群 / GitHub / 酷安）；
- **作用域避坑指引**：「Android 系统」不带推荐角标也必须勾选（LSPosed 把它归在
  系统分组，别漏勾；也别勾成中部的「系统框架」）；
- **下一步计划**：通知信息分析与取件码读取（见 Release 说明），欢迎进群聊。

## [2.5.2] - 2026-09-06 · 修复空表写入失败（酷安网友反馈）

- **🐛 修复致命 bug**：todo 表为空（0 条）时，`MAX(custom_sort_id)` 返回 NULL，
  `NULL + 1048576` 触发 `NOT NULL constraint failed: todo.custom_sort_id`，
  导致首次安装用户（或清空过待办的用户）永远无法写入。
  修复：`COALESCE(MAX(custom_sort_id), 0)`，空表时从 0 起算；
- 诊断文案微调：system 残留项提示改为"请直接在 LSPosed 作用域里删除这一项"
  （android 已勾的情况下无需再确认）。

## [2.5.1] - 2026-09-05 · 应用内检查更新

- **新增自动检查更新**：默认每 3 天最多 1 次，仅访问 GitHub Releases API 读取最新版本号；
  发现新版本弹窗提示并可一键打开 Releases 下载页；右上角「⋮」菜单新增「🔍 检查更新」手动入口；
- **⚠️ 权限变化（透明说明）**：新增 `INTERNET` 权限——这是本应用**唯一**的联网行为：
  不下载 APK、不上传任何数据、无统计 SDK；此前"零网络权限"承诺改为
  "唯一联网行为 = 检查更新"，其余承诺（零短信权限 / 本地处理 / 不收集数据）不变；
  对网络做限制不影响模块核心功能，仅无法检查更新；
- 打赏页维持二维码方案。

## [2.5.0] - 2026-09-05 · 排查向导 + 打赏页 + 作用域避坑指引

- **🔍 新增「排查问题」按钮**：按「未注入 → root 未授权 → 作用域缺失 → 通知权限 →
  sqlite3 缺失（自动修复）→ 笔记库异常 → 一切 OK」的决策树逐层定位，
  每层给出可执行动作（一键直达 LSPosed / Magisk），能自动修的自动修；
  排查不通时可顺路「导出诊断报告」并附 GitHub Issues / 酷安反馈入口；
- **⚠️ 作用域避坑指引（重要修复）**：实测很多用户误勾「系统框架（system）」——
  它是旧版本文档遗留的无效项！本版本在体检结论 / 使用说明 / 排查向导中明确：
  必须勾选「**Android 系统（android）**」（带"推荐应用"角标），勾 system 无效；
- **右上角「⋮」菜单**：🏠 项目仓库（直达 GitHub）/ 💰 打赏作者；
- **打赏页**：内置支付宝 + 微信收款码合成图（构建期拼接），页面下方大按钮
  一键保存图片到本地 Download 目录（MediaStore，无需存储权限）；
- README 增加 LSPosed 官方模块仓库入口链接。

## [2.4.0] - 2026-09-05 · 应用 ID 迁移第二跳（组织前缀，最终包名）

- **应用 ID 变更：`io.github.okai.pickupcode` → `io.github.okaidev.pickupcode`**；
- 原因：官方申诉结论（[appeal #1748](https://github.com/Xposed-Modules-Repo/submission/issues/1748)）——
  GitHub 用户名 `o-kai` 含连字符无法用作 Android 包名，`okai` 用户名又已被他人注册；
  按官方给出的选项**创建组织 `okaidev`（成员公开）**，前缀 `io.github.okaidev.`
  可被官方机器人自动验证通过，无需再依赖人工特批；
- **⚠️ 老用户升级须知：本次仍需卸载重装**（迁移步骤同 v2.3.0，小米笔记数据不受影响）；
- 功能与 v2.3.0 / v2.2.0 完全一致（纯身份变更，此为最终包名）。

## [2.3.0] - 2026-09-05 · 更换应用 ID（为进入 LSPosed 官方模块仓库）

- **应用 ID 变更：`com.pickupcode.grabber` → `io.github.okai.pickupcode`**；
- 原因：LSPosed 官方模块仓库要求包名符合反向域名所有权（自有域名或
  `io.github.<GitHub用户名>` 免验证，见 [submission #1725](https://github.com/Xposed-Modules-Repo/submission/issues/1725)
  官方审核意见）。`O-kai` 含连字符不符合 Java 包名规范，转为 `okai`；
- **⚠️ 老用户升级须知：本次必须卸载重装**（应用 ID 变更无法覆盖安装）：
  1. 备份：小米笔记待办数据在小米笔记应用内，不受卸载影响；
  2. 卸载旧版 → 安装 v2.3.0 → LSPosed 重新启用模块 → 重新勾选 5 项作用域 → **重启手机**；
  3. Magisk 重新授权一次 → 打开 App 跑「部署体检」→「一键部署 sqlite3」（如需要）→「一键测试」；
- 功能与 v2.2.0 完全一致（无新增功能，纯身份变更）。

## [2.2.0] - 2026-09-05 · 一键部署版

- **内置 sqlite3（重磅）**：APK 自带经实机验证的 sqlite3 3.53.4（arm64）+ 依赖库；
  设置页新增「🚀 一键部署 sqlite3」——体检发现缺失且 root 可用时自动出现，
  一键完成释放 → su 拷贝 → 赋权 → 版本验证，**彻底告别 adb/Termux 手工部署**；
- **LSPosed 状态自动检测**：root 读取 LSPosed 配置库（实测 schema），
  体检直接判定：模块是否启用、作用域缺哪一项（逐个点名），并给出修复路径；
  同时检测出 v2.1.1 推荐的无效 `system` 残留项（提示删除）；
- **通知权限体检**：Android 13+ 未授权通知时明确提示；
- 体检升级为 6 项：LSPosed 注入 / root / **LSPosed 作用域** / **通知权限** / sqlite3 / 笔记库；
- 兼容说明：HyperOS 将短信库进程合并进 `com.android.phone`，作用域判定将
  `com.android.providers.telephony` 列为推荐项（其他 ROM 必要，HyperOS 上缺失不影响）。

## [2.1.2] - 2026-09-05 · 部署诊断版（酷安网友反馈修复）

- **修复作用域推荐错误（重要）**：
  - `system` → `android`：LSPosed 中系统框架的包名是 `android`，旧写法匹配不到任何应用；
  - 补上 `com.android.providers.telephony`：S8 主捕获通道所在进程，旧推荐漏勾导致网络短信捕获失效；
  - 现在推荐作用域共 5 项，模块内使用说明与 README 已同步更新；
- **新增「部署体检」**：设置页状态卡改为动态体检（LSPosed 注入 / root / sqlite3 / 笔记库四项，
  逐项 ✅❌ + 修复指引），替代原来静态的"模块已激活"；
- **新增「导出诊断报告」**：一步收集设备信息、体检结果、最近写库失败原因、
  PICKUPDEBUG 日志（root 提取，含被 Hook 进程）、LSPosed modules.log、注入进程清单，
  自动脱敏（手机号 / 取件码）后保存到 Download 并拉起系统分享——发反馈附上此文件即可；
- **模块自注入标记**：模块被 LSPosed 加载时写入标记文件，体检据此判断"作用域是否勾了模块自身 + 是否重启过"；
- **一键测试失败原因显性化**：失败时直接显示断在哪一步（如"全部 su 路径失败 exit=127"），
  不再只显示"无"；
- **注入进程日志**：记录被加载的每个进程 + 未命中目标的包名（最多 20 条），便于报告判定"作用域勾错"。

## [2.1.1] - 2026-09-03

- 黑名单设置改版：预览当前关键词 → 「修改」→ 编辑保存，交互更清晰；
- 一键测试改为**随机取件码**（`99-9-XXXX`），永不撞上去重记录，可反复自测；
- 状态卡新增「写入位置」提示；版本号与界面文案统一为 v2.1.1；
- 按钮布局修正（独立整行按钮使用 MATCH_PARENT，避免被 weight 布局挤压）；
- **移除桌面小组件与 MarkDoneReceiver**（回归精简；小组件后续版本再评估）。

## [2.1.0] - 2026-09-03

- 待办模板三档：极简（仅取件码）/ 完整（码+来源+地点+时间）/ 自定义占位符模板（`{code}` `{source}` `{place}` `{time}`）；
- 通知增强：点击通知复制取件码 + 打开小米笔记；每条码带「已取件」动作按钮（联动更新待办完成态）；
- 设置页新增「🧪 一键测试」（不消耗短信，注入测试短信验证全链路）；
- 新增黑名单关键词（默认 12306 / 验证码 / 余额 / 充值 / 账单 / 银行 / 优惠券 / 退订）；
- 新增桌面小组件（最近取件码展示，点击复制）—— **注：该功能已于 2.1.1 移除**；
- 设置页启动时引导申请「通知」权限（Android 13+）。

## [2.0.0] - 2026-09-03 · 全面重构（里程碑：端到端实机验证通过）

- **根治历史 Bug**：弃用一切手工 stub，改用官方 `xposed-api-82.jar` 编译，
  `AbstractMethodError` 从根上消除（见 [docs/13-pipeline-log.md](docs/13-pipeline-log.md) 节点 1）；
- **主捕获通道 S8**：Hook `SmsProvider.insert` / `bulkInsert`（短信库写入必经点），
  普通短信与小米网络短信 100% 覆盖；保留 S1–S7 多点冗余兜底；
- **后台唤醒**：Hook 进程经 `ContentResolver.call` → 模块 Provider 处理，
  规避 MIUI 后台冻结 / 进程未启动问题；
- **待办写入**：`su -M`（全局挂载命名空间）+ sqlite3 直写小米笔记 `todo.db`，
  `custom_sort_id = MAX + 0x100000` 实现新码堆栈置顶；解决 su 127（二进制不可执行）、
  su 后打开 DB 失败（挂载命名空间）、目录权限 700 等系列问题；
- **提取引擎重构**：支持「凭 22-2-3579 到…取件」（无关键词锚定）、一条短信多个取件码（簇提取）、
  代码形状校验（横线码 / 字母数字码）；
- **去重**：码 + 地点指纹，防止同码重复写入；
- 新增通知（点击复制）、模块设置页（模板 / 说明 / 版本）、通知权限引导。

## [1.x] - 早期历史版本（存档，不再维护）

- 一代方案：Xposed Hook 短信广播 + NotificationListenerService 通知监听（菜鸟 / 丰仓 / 京东等 App）；
- 取件码存储于 `/sdcard/Documents/pickup_codes.json`（用户可读）；
- 可选「便签同步」：root 直写小米便签库（按笔记 ID）；
- 迭代 12+ 个版本（v12 前通知监听时代 → v13 图标/同步优化 → v14/v15 手工构建管线 →
  v16 定位 `AbstractMethodError`，未部署）；
- **教训**：手工 stub 构建的模块入口从未被真正调用（签名错误），
  遗留经验即可，代码不再维护（详见 [docs/HISTORY.md](docs/HISTORY.md)）。

[2.1.1]: https://github.com/O-kai/Xiaomi-HyperOs-pickup-code-grabber/releases/tag/v2.1.1
[2.1.0]: https://github.com/O-kai/Xiaomi-HyperOs-pickup-code-grabber/releases/tag/v2.1.0
