# 项目交接

更新时间：2026-12-07
项目：`<项目根>`

> 路径约定：文中 `<项目根>`、`<Android SDK>`、`<Gradle 缓存>`、`<JDK 21>`、`<设备临时目录>`、`<设备数据目录>`、`<导出目录>` 是本机真实路径的占位符，换机时按自己的环境替换即可。

## 当前状态（2026-12-07 20:35 更新；权威事实源仍是 `.todo.md`）
- `HEAD` 见 `.todo.md`，未推 origin。
- **已装机** `HyperPickup_0.9.3_1207-1224_api28.apk`（lastUpdateTime 2026-12-07 20:24:08）。
- **热重载通道已真机验证通过（20:32:41）**：关→开京东开关，日志链
  `off pushed via remote prefs: []` → `hotReload system 已提交 (pid=4114, state=UP_TO_DATE)` →
  `onHotReloading: 同意热重载` → `onHotReloaded: 重载完成，重建配置` →
  `config cache invalidated` → `hotReload system 成功`，约 11ms；
  随后 hook 侧 `noti pull(remote): off=[]` → `noti whitelist rebuilt: pkgs=9 off=`。
- 剩余：git push / tag `v0.9.3` / Release（APK 已在 `/sdcard/Download/Eta/`）。
- 测试注意：虚拟屏 App 会被系统 `freezeUid(WIDGET_APP)` 冻结导致窗口空白，`am force-stop` 后重启即可。

### 下一步（新会话从这里开始）
**需要重启一次手机**（让带 `onHotReloading` 的新 Hook 进入 system_server），然后验证：
1. 虚拟屏打开 HyperPickup → 短信页 → 关闭某个内置来源（如京东）
2. 查日志应依次出现：
   - `off pushed via remote prefs: [com.jingdong.app.mall]`
   - `hotReload system 已提交 (pid=N, state=STALE)`
   - `onHotReloading: 同意热重载`
   - `onHotReloaded: 重载完成，重建配置`
   - `noti whitelist rebuilt: pkgs=8 off=com.jingdong.app.mall`
3. 若 `hotReload system 失败: status=...`，看 `msg` 与框架侧 `LSPosedContext` 日志定位
4. 通过后：`git push origin main`、打 tag `v0.9.3`、发 Release（APK 资产）

### 已验证的关键结论（不要再重复试错）
- **文件通道不可行**：App(`untrusted_app_34`) 对 `/data/local/tmp`、`/data/misc/user/0`、
  `/data/system`、`/data/adb` **写入全部 FAIL**；system_server 读 `shell_data_file` 亦 denied。
  `chmod`/`chcon` 均无效（拦的是类型转换）。**别再往这条路上修**。
- **Provider 通道不可行**：system_server 调 `ContentResolver.call()` 必抛
  `SecurityException: Given calling package android does not match caller's uid`；
  `ContentProviderClient` 4 参 call 同样被拦。
- **RemotePreferences 冷启动读取准确**（实测 `off=[] extra=[null]` → `pkgs=9`），
  但**无实时性**：`getString()` 只读 `mMap`，只在构造时赋值一次，
  `getRemotePreferences()` 用 `computeIfAbsent` 返回同一陈旧对象。
- **hotReloadModule 是唯一可行路**：首次报
  `Class ... ModernXposedEntry refused to be hot reloaded, skipping`，
  已实现 `onHotReloading` 返回 true 修复，**尚未验证通过**。

### 设备侧注意事项
- 19:27–19:52 发生 4 次完整开机，`dmesg`/`logcat` 无 system_server 被杀痕迹
  （无 critical process、无 am_crash/am_anr、tombstones 为空）；
  `boot.reason` 的 `shutdown,battery` 时间点电量在 40% 以上，**该字段本机不可信**。
  已排除「我们 kill 进程导致重启」。测试期避免频繁重装。
- 全部 UI 验证走虚拟屏（`launch_app display=virtual`），非必要不动主屏。
- 构建：`sh build.sh`（已封装 JDK/SDK/aapt2）；静态校验需带 `GeneratedRules` + R 桩，
  见 `.todo.md` 里的可复用命令。

## 历史状态（0.8.4 / 540 起）
- 已提交 `HEAD=59dca63`（0.9.3），已推 `origin/main`（`8408cd3..59dca63`）。
- **0.9.3 已构建、已装机**：`versionName=0.9.3 / versionCode=603`，lastUpdateTime 2026-12-07 19:17:01。
- APK：`app/build/outputs/apk/debug/app-debug.apk`，8,395,934 B，sha256 `579a52ec65c4c407fd015cf3edd82237232108b6296790b6178f52e2fbd816f6`；导出 `/sdcard/Download/Eta/HyperPickup_0.9.3_1207-1116_api28.apk`（同 hash）。
- 本轮核心：通知来源开关与手动来源增删**改走 `TodoProvider` 的 `notiOffSet`/`notiOff`、`notiExtraSet`/`notiExtra` 双向通道**——`/data/local/tmp` 在 App 进程实测 EACCES（`chmod 0771` 亦无效），文件通道不可用。
- **静态校验已清零**：把 Gradle 生成的 `GeneratedRules`（`app/build/generated/rules/java/io/github/okaidev/pickupcode/GeneratedRules.java`，package `com.github.hyperpickup`）加进编译源后，`app/src` 全量 javac **0 错误**。此前报的 27 条全部是缺这个生成类，不是源码缺陷——以后手动 javac 复核必须带上它和 R 桩。
- 真机回归未做（关闭来源后重启 system_server 不回弹、30 秒内停止提取、增删即时生效、日志 `noti sources reloaded (provider pull)`、无 `SecurityException`）。
- 未打 tag / 未发 Release：`v0.9.3` 等回归通过后再发。
- 已装机 `0.8.4 / 540`（lastUpdateTime 2026-12-07 08:39）；负一屏组件详情页预览已真机验证：真实卡片外观、三行取件码、中文正常、不拉伸不裁切。
- 构建产物 `app/build/outputs/apk/debug/app-debug.apk`，8,073,751 字节，sha256 `b4b59bde72868006add2183610d7ea5c07fdf03ec9051e1135681eae3a15484b`。
- 版本线：0.8.1(528) Modern Xposed API 102 全量迁移 + 无 Context 时直读 APK manifest 取负一屏版本；0.8.2(538) 删除荣耀/ColorOS/EMUI 等外系统适配、规则库入口去重；0.8.3(539) 规则库检查全程 Toast；0.8.4(540) 负一屏预览图改用真实布局渲染 + PA `FIT_XY`→`FIT_CENTER`。
- 构建必带参数：`./gradlew --no-daemon :app:assembleDebug -Pandroid.aapt2FromMavenOverride=<arm64 aapt2>`——AGP 8.2.2 拉下来的是 x86_64 aapt2，aarch64 chroot 直接 `Exec format error`；另外 `/root/.gradle/daemon` 软链目标必须存在。
- 预览图更新流程：改 `WidgetPreviewExport` → 装机启动一次生成到 `Android/data/com.github.hyperpickup/files/preview/` → 拷进 `res/drawable-nodpi/widget_preview_vN_*.png` → 同步 `previewUrlFor()` 的资源名（PA 的 Glide 按 URL 缓存，不换名会继续显示旧图）。
- 未打 tag / 未发 Release：最新只到 `v0.8.0`，0.8.1–0.8.4 都缺。
- 源码不一致：`ReleaseNotes.java` 仍是 `CURRENT_CODE = 528` / `CURRENT_VERSION = "V0.8.1"`，应用内「本次更新」内容停在 0.8.1。
- 真机已验证：短信 → `SmsProvider.insert` hook → 提取取件码 → 写待办 → 通知 → 首页列表（实测 `8-1-2345` / 幸福路驿站）；负一屏 install 全 hook 面与版本判定（`v=25.41.91.00-11202016 [实测基线] [无Context·APK直读]`）；规则库检查 Toast 与 8 秒节流提示。
- 真机未验证：负一屏「添加到负一屏 / 桌面」最终落位与 RemoteViews 实际渲染、撤销/重试/同码歧义、自动超时计时、AI 补漏 HTTPS 三态。
- 下方按版本倒序保留的段落是历史交接记录，均已发布或已归档，不表示当前待办。

## 历史（0.5.1 / 520 阶段）：启动不弹更新说明、AI 补漏首版
- 启动不弹更新说明：`onWindowFocusChanged()` 静默，手动点首页版本号打开版本轨迹。
- 简介模式设置入口：标题行「设置 ›」，点击切进阶并直达设置 Tab。
- AI 补漏识别（YG 选择 B）：`AiRuleAssistant.java` OpenAI-compatible HTTPS 请求，API Key 用 Android Keystore AES-GCM 加密；漏抓记录「AI 分析样本」→单条选择→脱敏预览确认→仅发脱敏正文/发送方；AI 无 codeRegex 时按候选 literal 生成 `Pattern.quote` 安全正则；AI 草稿预填进 `UserRulesActivity`，期望值留空强制用户核对真实取件码，AI 不自证闭环；错误不回显响应正文。
- 构建+装机+虚拟屏 smoke：`assembleDebug` 通过（APK sha256 `1f4dcd56…c16`，8,053,829 字节），装机读回 0.5.1/520（lastUpdateTime 2026-12-05 02:30:15）；设置→工具含 AI 入口，配置弹窗含启用开关/接口/模型/Key/保存/清除/取消；未配置保存直接返回不发请求。
- 待办：改动未提交 Git；深度回归（真实配置网络路径、AI 成功/失败/无码渲染、空期望自测被拒）待用户实测。
- 历史版本遗留：撤销/重试/同码歧义分支、负一屏组件实际渲染、自动超时计时触发未手测。

## 已发布：0.5.0 AI 漏抓补漏 + 自测后生成规则（源码在 0.5.1 工作树中延续）
- YG 已选择 B：AI 分析漏抓样本 + 生成可编辑规则草稿，沿用现有 UserRules 强制样本自测后才保存/启用。
- 新增 `AiRuleAssistant.java`：用户自配 OpenAI-compatible HTTPS Chat Completions endpoint/model/API Key；Key 用 Android Keystore AES-GCM 加密；每次点 AI 前显示脱敏预览并确认，仅发送脱敏正文/发送方，不记录响应或 key 日志。
- 设置→工具新增 AI 补漏配置；漏抓记录增加「AI 分析样本」→选择一条→确认发送→结果预览→跳 `UserRulesActivity` 预填可编辑字段及原始短信自测样本。草稿默认 ANY / disabled；现有 quickValidate、危险正则扫描、50ms 熔断、自测通过后保存启用仍是最后门禁。
- 版本已在源码升为 0.5.0 / 519，CHANGELOG/ReleaseNotes 已写；`git diff --check` 通过。`git diff --check` 与 `compileDebugJavaWithJavac` 已通过；尚未跑单测/虚拟屏，也未 assemble APK（完整构建仍等独立「开始编译」）。
- 本轮待续：先在 Linux Gradle 跑 `compileDebugJavaWithJavac`（仅源码编译检查需按工程门控确认），修编译错误；再完整构建/装机与虚拟屏测试 AI 配置加密、未确认不发请求、候选草稿自测成功/失败路径。



- **0.4.3 / 518（2026-12-05）**：修复 LSPosed「智能助理」无「推荐应用」标签。根因：模块是 legacy 格式，LSPosed 只认 Manifest `xposedscope`→`@array/xposed_scope`；`META-INF/xposed/scope.list` 仅在 modern 模块生效。已改为 API 102 modern 格式（新增 `META-INF/xposed/java_init.list` + `module.prop`），并在 arrays.xml 数组补入 `com.miui.personalassistant`。装机验证：标签已出现。
- APK 产物 `<导出目录>/HyperPickup_0.4.3_1205-lsposed-api102_api28.apk`（7,142,597 字节，sha256 `b5382576…8f67`）；提交 `a5608fc` 已推 main，tag `v0.4.3` 已推；Release <https://github.com/785327156/HyperPickup/releases/tag/v0.4.3> 已建并上传 APK 资产。

## 历史：4.4.0 已构建、已安装、虚拟屏已验

- **0.4.1 / 516（2026-12-04）**：LSPosed 模块描述括号改为「小米笔记待办，自动识别」；构建装机读回 0.4.1/516；提交 `5df1994` 已推 main，未建 tag/Release。

- **0.4.0 / 515（2026-12-04）极简首页 / MIUIX / 自动适配**：首页只放包裹记录，工具入口搬进设置；外观新增 MIUIX 原生主题；`DeviceProfile` 自动识别 Xiaomi 17 Ultra / 14 Ultra / 12 Pro 三档基线；日志包多路径兜底；PA 已保留在 LSPosed 推荐作用域并在应用内提示勾选。构建+装机+虚拟屏验证通过；产物 `<导出目录>/HyperPickup_0.4.0_1204-1410_api28.apk`（sha256 5c28e226…）。


- **0.3.1 / 514（2026-12-04）规则校验重试**：`UpdateCenter.fetchMirrorsWithRetry()`——双镜像首次不一致隔 2 秒重拉一次再判定，仍不一致才拒绝；普通/强制两条路径都覆盖。起因是 jsDelivr 推送后短暂缓存旧 rules.json（4059B vs 4761B）。版本/CHANGELOG/ReleaseNotes 已同步，编译检查通过，提交 `cf79e95` 已推 main；未构建 APK / 未装机。
- **0.3.0 / 513（2026-12-04）**：三状态（待取 / 超时未取 / 已取件，Room status 加 MISSED 不加列，超时惰性标记默认 3 天可调）+ 货架排序（驿站 → 排 → 层 → 号，通用解析 / 驿站记忆 / 长按驿站头自定义货架顺序）+ 全量文案直白化（123 处字面量）；新增 `ShelfOrder.java`。`git diff --check` + `assembleDebug` 通过；产物 `<导出目录>/HyperPickup_0.3.0_1204-1250_api28.apk`，sha256 `1aacd6d87997950d0074551055841ddc46d4574ee73d59ce05401773d47f4596`。已装机（读回 0.3.0/513）并虚拟屏回归：三状态往返、货架分组与顺序、自定义顺序弹窗、设置页入口均正常；合成记录已清理。自动超时计时触发、撤销/重试/歧义、小组件实际渲染未手测。
- 已提交 `089fd5c`，`git push origin main` + tag `v0.3.0` 已推到 `785327156/HyperPickup`；Release <https://github.com/785327156/HyperPickup/releases/tag/v0.3.0> 已建，APK 资产 `HyperPickup_0.3.0_1204-1250_api28.apk`（7,137,782 字节）已上传。
- 历史：4.4.0 已构建、已安装、虚拟屏已验
- 版本 4.4.0 / versionCode 440，已写入 `version.properties`，`CHANGELOG.md` 已有 4.4.0 条目；构建 `git diff --check` 通过。
- 构建命令（ARM64 必须带三个环境）：`JAVA_HOME=<JDK 21> PATH=$JAVA_HOME/bin:$PATH ANDROID_HOME=<Android SDK> ANDROID_SDK_ROOT=<Android SDK> ./gradlew --no-daemon -Pandroid.aapt2FromMavenOverride=<aapt2 包装> assembleDebug`。
- 产物 `app/build/outputs/apk/debug/app-debug.apk`；导出 `<导出目录>/PickupCodeGrabber_4.4.0_20261204-1323_api28.apk`（sha256 `2c1e7cc43e4a081420b29a2a74aae7633e73ac56ee7c98df6c267af83d8f19d6`）。安装前先 `cp` 到 `<设备临时目录>` 再 `pm install -r`，否则 system_server 读不到共享存储。旧版备份 `.backup/pickupcode_before_440_20261204-132411.apk`。
- 设备读回 versionName=4.4.0 / versionCode=440，lastUpdateTime 2026-12-04 13:30。
- 本轮修掉两个外观页缺陷：字号缺省被夹到 12（现缺省 -1，桌面回退旧 `WidgetPrefs.fontScale`、负一屏回退 1.0f）；预览文字色改为按玻璃底色亮度推导。
- 虚拟屏实测：桌面 scope 字号 24→重置 17、负一屏 scope 字号 20；两端分别落 `pickup_widget_desktop.xml` / `pickup_widget_negative.xml`，重置只清当前 scope，互不影响。`dumpsys appwidget` 两 Provider 均已注册，桌面有实例。
- 派生版已推到 `785327156/Xiaomi-HyperOs-pickup-code-grabber`（fork 自上游 O-kai）：提交 `012b301`（4.4.0 功能）、`2088466`（链接/署名/版本基线）；tag `v4.4.0` + Release 已建，APK 资产已上传；仓库 description/homepage 已改。
- 应用内链接全指派生仓库；反馈入口统一 GitHub Issues；署名「帅气欧巴」。
- 负一屏适配基线：`com.miui.personalassistant` 25.41.91.00-11202016 / versionCode 2541910（HyperOS 4.0.7.0.XPACNXM）；设置页显示当前安装版本并标「已适配 / 未实测」。
- 最终 APK：`<导出目录>/PickupCodeGrabber_4.4.0_20261204-1352_api28.apk`，sha256 `9f74cade5a492cc1525ba3c7986eccbf36865988e92fdec58f6afd6f4999c21b`。
- 4.7.0（负一屏适配日志一键打包）：新增 `NegativeScreenLogPack`（设置 → 桌面小组件 →「打包负一屏适配日志」），
  一键导出 PickupNegative/PICKUPDEBUG 日志 + 智能助手版本/机型，MIUI 实测落盘于 下载/文档/pickup_diag_*.txt；
  提交 `8e04184`，tag v4.7.0 + Release 已发（APK 资产已上传）。
- GitHub 仓库名不可用中文（「取件码助手」被 sanitize 成 "-"）；用户已确认保持现名 Xiaomi-HyperOs-pickup-code-grabber，
  中文项目名呈现在 README 标题 / description / Release 标题。
- **0.2.2 长按存相册（2026-12-04）**：打赏页二维码长按 → 写入系统相册 Pictures/HyperPickup/
  （MediaStore.Images 分区存储；API<29 回退 Download/HyperPickup/），带时间戳命名；
  提交 `0fe6338`，tag v0.2.2 + Release（APK）已发；APK HyperPickup_0.2.2_1204-1144_api28.apk（512）。
- **0.2.1 识别内核 v15 + 信任上游（2026-12-04）**：rules.json v14→v15 解除 CONFLICT 死锁；
  RuleIntegrity.TRUST_UPSTREAM=true（双镜像一致即同步，MIRROR_MISMATCH 仍拒绝）；
  build.sh 无参构建落盘 <设备临时目录>；提交 a502f27，tag v0.2.1 + Release（APK）已发；
  APK HyperPickup_0.2.1_1204-1124_api28.apk（511）。
- **0.2.0 玻璃预设 + 镜像切换（2026-12-04）**：玻璃工坊六套一键预设（冰川/云雾/琥珀/薄暮/曜石/松石）
  + 整页 ScrollView 修复遮挡；UpdateCenter 镜像与 Issue 链接切到 HyperPickup 新仓库名；
  提交/tag v0.2.0 + Release（APK 资产）已发。APK HyperPickup_0.2.0_1204-1110_api28.apk（510）。
- **0.1.0 全新词汇体系（2026-12-04）**：Tab/页面/功能全面换新词（速览/捕获/引擎/中枢、
  行动清单/包裹档案/识别内核/落点配置/全链路脉冲/玻璃工坊/玻璃组件/盲区档案/诊断向导、
  在途/完成/重新入列/到件提醒/版本中心/请喝一杯）；提交 `4f7af6b`，tag v0.1.0 + Release 已发。
- **机型加固**：RootShell/Diagnostics 补 KernelSU/APatch su 路径；负一屏入口三级回退。
- scope.list：com.miui.personalassistant 已在推荐列表（v4.4.0 起），注释已明确用途；
  其他不需要新增（待办 App 走 root 直写不 Hook，SystemUI 不需要）。
- **更名定稿 HyperPickup + 版本线重启（0.0.1/490）**：App/仓库全局更名（大小写修正）；
  版本语义：小修 0.0.x 递增、大改动进位 0.1.x/0.2.x；VERSION_CODE 沿用旧线单调递增。
  提交 `c942bff`，tag v0.0.1 + Release（含 APK）已发；remote 已指向 HyperPickup.git。
- 未完：其它版本智能助手未实测（用 App 内「适配日志导出」反馈）；负一屏全流程待用户实测；打赏页长按存相册待用户确认（相册 Pictures/HyperPickup/）；撤销/重试/同码歧义分支未手测；正式发布仍需生产 keystore。


## 当前推进：双端小组件独立外观
- 已在源码新增独立 `NegativeScreenWidgetProvider` 并让 PA Hook 详情指向它；桌面 Provider 保持原组件名，两者共享数据/动作，但刷新与外观 profile 分开。
- 新增 `WidgetAppearancePrefs`（desktop/negative 两个 SharedPreferences 区）、profile facade 和 `WidgetAppearanceActivity`，提供字号、文字/玻璃颜色、透明度、高光、圆角调节、预览与分范围重置；液态玻璃是 RemoteViews 静态渐变/描边/tint 的视觉近似，不是实时壁纸模糊。
- 设置入口已加到现有小组件设置页；Manifest 注册新 Activity 与第二 Provider；RemoteViews 渲染按负一屏/桌面 profile 选择参数；全局刷新会更新两种 Provider。新外观页有 HEX 自定义色；旧桌面主题/预设色/字号更改会清掉对应 profile override。当前新页预览是简化文字卡，后续应抽取现有 `WidgetSettingsActivity` 的真实桌面组件预览供两种 profile 共用。
- 静态审查：Manifest 目前有一条负一屏 Provider 声明；桌面 Provider 原样保留；PA Hook descriptor 指向负一屏专用组件；普通数据刷新刷新两个组件，样式参数分别读取 profile。Widget Settings 已加外观入口；Activity含范围切换、颜色预设与HEX、自定义滑杆、实时刷新和单scope重置。
- `git diff --check` 通过；尚未编译/安装/虚拟屏测。需下一步完整构建检查错误后再准备 UI 回归。项目版本当前4.3.1/431；本次为功能增量，建议下一次升4.4.0/440，编译前更新版本与变更日志。

## 已整合的体验优化（源码待重编译）
- “已取”移除范围是助手本地记录，原始短信保留；撤销仅恢复助手记录，不自动撤销系统待办。
- 列表移除后提供5秒撤销，保留原 eventHash/来源，避免通过伪造新 hash 造成重复事件。
- 通知按取件码操作前要求待取匹配唯一；多条时提示打开列表选择，不对系统待办做猜测性修改。
- 系统待办同步失败后提供重试；本地记录移除失败单独提示。测试标记不会写真实系统待办。
- README 已说明移除行为及短信保留；安装段已有 LSPosed 作用域、重启、体检说明。

## 恢复入口
1. 先读 `.todo.md`，它是完整任务清单和决策记录；本文件仅作快速导航，不替代它。
2. 工作树当前在 `main` 分支，`HEAD=59dca63`（0.9.3），干净且与 `origin/main` 同步；动代码前仍先看 `git status` 与 diff。
3. 当前没有 `HANDOFF.md` 旧版；本文件为新建交接记录。

## 交接导航（2026-12-07）
- 当前进度、待办、未验证项一律以 `.todo.md` 顶部的「当前状态」「P0」为准，本节不再复写。
- 短信删除功能：`app/src` 内已无短信删除相关实现；`.todo.md` 历史归档记「已取消」，本文件旧文记「方案已同意、未实现」。两者冲突，重启前须向 YG 确认，不要直接按旧设计动手。

## 签名决策提示
- 调试构建可使用自动生成的 debug keystore；但调试签名变化可能导致现有安装无法直接覆盖更新。
- 发布签名必须使用长期固定、妥善保存的生产 keystore；不要每次构建重新生成。
- 先检查项目现有 Gradle 签名配置与密钥管理，不要把 keystore 或密码提交进仓库。

## 本轮续接进展
- 已审阅负一屏未提交 diff：按钮使用显式 PA Activity + `widget://picker/detail` 路由，HyperOS 4 检测仅接受 `ro.build.version.incremental` 的 `OS4.` 前缀；Hook 在 `com.miui.personalassistant` 作用域启用。静态审阅未编译、未实机复测；深链参数有效性仍需设备验证。
- 已只读追踪短信采集与记录：Provider `insert` 在 afterHook 中调用 `SmsBridge.processProviderInsert`，但当前实现只消费 args 的 URI/ContentValues，不使用返回值 URI；跨进程 `onSms` 只带 sender/body/ts。广播/PDU 同样不含 Provider row ID。入库 Repo 仅收到 sender/body/codes/source/place/test；记录按 code 生成记录并同码合并，raw_sources 保存来源原文但不含 row ID。
- Xiaomi Messages Manifest 的 `HighPrivilegedSmsReceiver` 接收受 `BROADCAST_SMS` 保护的 `SMS_DELIVER`。已追清主收件核心链：`SmsReceiverService.k()` 构建入站 ContentValues 后调用 `r1.R()`；`r1.R()` 对非重复短信使用 `Telephony.Sms.Inbox.CONTENT_URI` 调 `g5.k2.d()`；wrapper 原样返回 `ContentResolver.insert()` URI；TelephonyProvider insert 成功后按输入 URI追加 row ID。因此当前 Provider insert afterHook 可从同一事件直接绑定入参和返回 row ID，不必正文回查。拦截/去重/失败或 null result 不建立可删 link；广播 Hook 重复上报按 SMS row ID 幂等。特殊 ROM 分支仍需动态验证。
- 已续查 `RawSources`、`TodoProvider`、`PickupActions` 与列表完成入口：RawSources 仅存 type/from/at/text 并按 from+text 判重；TodoProvider onSms 仅传 sender/body/ts 给 PickupRepository.ingest；取件入口由 PickupActions 更新本地 Room 后同步待办。当前无短信删除队列或 UNDO 逻辑。
- 已追清 MIUI 主收件核心链路：`SmsReceiverService.k()` 构建入站 ContentValues 后调用 `r1.R()`；`r1.R()` 对非重复短信用 `Telephony.Sms.Inbox.CONTENT_URI` 调 `g5.k2.d()`；wrapper 原样返回 `ContentResolver.insert()` URI；TelephonyProvider insert 成功后按输入 URI追加 row ID。故 Provider insert afterHook 可从同一事件直接取得 body/address、inbox URI 与返回 row ID，不必正文回查。拦截/去重/失败/null result 不建立可删 link；广播重复上报按 SMS row ID 幂等。
- 已盘点 `TodoProvider`/`CallerPolicy`：markDone 仅模块 UID，onSms 仅可信系统/短信调用方；不复用其短信事件语义做删除。模块 Manifest 无 TelephonyProvider 进程组件，也没有 Hook 进程专用删除 IPC。框架 Transport.call 只校验 authority/设置调用归属后调用 Provider 实现，call 方法授权需由 TodoProvider 自行做 UID 校验。
- 交互/数据约束：小组件后台完成动作不能弹对话框，安全默认应只标记已取并保留短信，待用户从 App 前台处理。前台列表可在本地状态更新后询问删除；通知 action 是 Activity，核对其前台 UX 后走同一询问。短信 link 只能由 Provider insert 返回 URI 同一事件闭环传递，不得按号码/正文回扫历史猜 ID。取件状态、系统待办同步和短信删除不是单一原子事务；后端同步失败不能触发 SMS 删除。
- 删除任务状态机建议：PENDING_UNDO→READY→IN_FLIGHT→DONE/RETRYABLE/NEEDS_USER；IN_FLIGHT 要原子锁任务并记录 attempt token，进程崩溃恢复时仅核对精确短信 ID 是否存在，不存在即 DONE、存在可有限重试；同 job 重复回调幂等。短信真正删除后不可恢复，UNDO 只在开始删除前取消。
- Room 当前 v2、仅有 migration 1→2；新增 link/job 表需升 v3，保留禁止 destructive migration 的约束，并补旧 v2 DB migration-and-read 测试（目前未发现迁移测试）。
- 数据方案清单已补到 `.todo.md`：link 表保存 authority+row ID、record FK、来源/置信度和 body/sender hash（不重复存正文）；job 表保存 UUID、状态、UNDO deadline、attempt token hash、错误码。还须确认多用户/ID 生命周期、hash 盐与活动任务唯一性。
- 已核对通知动作：`NotificationActionActivity.handleDone()` 是前台 Activity，但当前标记后 Toast 并立即导航/finish；后续可在本地标记成功后暂留 Activity 询问关联短信，再执行导航。按码操作若不能唯一确定记录/link，必须保留短信、不模糊删除。
- TelephonyProvider URI matcher 有 sms/inbox 及带 ID 路径；insert result 分支可能返回规范 CONTENT_URI+ID 或按原 URI 追加 ID。真实 incoming SMS 的统一 insert input 尚无实机证据，link 必须只由可验证的成功返回 URI 建立；不确定路径不关联、不自动删。
- 初步 IPC 方案（尚未实现）：由模块 App 先持久化单条 delete job 与 undo deadline；TelephonyProvider Hook 进程以 UID 1001 call 模块 Provider 领取已授权 job，模块只给受限的一次性授权（绑定 job ID、短信 ID、过期时间及随机 nonce），Hook 只执行该 ID 的规范 `content://sms/<id>` 删除，再回报有限状态。Hook 不能自行指定 ID，调用失败不得扩大为会话/selection 删除。此路线尚需做专用测试短信验证，不能删除真实短信。
- 第一阶段源码切片已落地但未编译：新增 `PickupSmsLink`/`SmsDeleteJob` 实体与 DAO；Room v3 + 2→3 非破坏性迁移建表和索引；Repo 可选接收 SmsEvent，仅在成功新建本地记录时写唯一约束保护的 link。同码合并/既有 eventHash 不授予新的短信删除资格。
- SmsBridge Provider insert Hook 限定精确 `content://sms/inbox` 入参、非空正文/发送方以及成功返回 `content://sms/inbox/<positive-id>`；通过 `onSms` 传入专用 provider event。TodoProvider 核验 calling UID 包集合含 TelephonyProvider、authority= sms、row ID 正数且 user 0；广播/PDU 不携带 SMS ID。
- 第二阶段 UI/执行切片也已增加（未编译）：ASK/AUTO/KEEP 策略类默认 ASK；列表前台取件状态更新后检查关联，显示确认；显式用户动作创建 delete job，5秒撤销对话框后调用 Repo 执行 exact `content://sms/<id>` 删除，执行端再次核对任务状态、所有 link 引用记录已取且没有 link 被清除。绝不从短信 insert Hook 自动删除；widget 后台动作没有接入该流程。
- Repo 删除失败有限分类：权限失败→NEEDS_USER，其他异常→RETRYABLE，成功→DONE；没有短信查询/扫描，也没有 selection。实际平台权限和 MIUI 云软删除行为未验证。
- 未完成：通知 action Activity 复用前台询问、设置页暴露 ASK/AUTO/KEEP 的全部选项、进程重启调度恢复、测试和迁移真库验证。SMS insert link 只在新记录创建时关联；广播先行 eventHash 已存在时保守不补 link，仍需设计可靠的跨 Hook 同次事件关联，不可正文反查。
- 已做 `git diff --check`，通过；未编译、未运行测试、未安装。
- 已检查 app/build.gradle：release signing 仅在传入 `PICKUP_KEYSTORE` 时启用；无仓库内 keystore 路径硬编码。此前 `.todo.md` 记载 ARM64 下 AAPT2 阻塞，历史尝试已穷尽；当前阶段先选 x86-64 Linux 构建 runner 更稳，不做 QEMU/binfmt 设置，也未启动构建。

## 本轮补充核对
- 已将当前 APK 复制至共享工作区 `.analysis/sms-apk-audit/`（原件仍在系统路径），并用 JADX 对 TelephonyProvider 成功反编译；MIUI Messages 更新 APK 反编译有 60 个错误，产物有部分结果，尚未据此定论。
- 静态发现 `SmsProvider.insert()` 的成功路径会将 row ID 追加到 SMS URI 后返回；`delete()` id-path 分支按最后 path segment 解析 ID，再以 `_id=<id>` 调用删除逻辑。Manifest 中 `sms` provider exported=true、authority=sms、声明 READ_SMS readPermission、未见 writePermission。ContentProvider 写权限可能默认回退到 readPermission，故不能把未声明 writePermission 视为开放删除；Android Framework gate 尚未从可用源码核实。delete 片段未见显式 default-SMS 检查，但框架层及 ROM 行为仍未动态确认。
- MIUI BDSMS APK 的 JADX 反编译有 96 个错误，目前未发现可用于判断 SMS 删除路径的可靠证据；不据此下结论。
- ProviderUtil.canWriteRestrictedMessages 在此反编译结果中恒 true，但调用点用于读限制 metadata，不等于 delete 权限开放。
- 设备包信息确认本机短信栈含小米定制/预装组件：`com.android.mms` 18.0.0.48（UPDATED_SYSTEM_APP，更新包在 `/data/app`）、`com.android.providers.telephony` 18.0.0.42（`/product/priv-app/MiuiMms`）及 `com.xiaomi.bdsms`（系统应用）。
- `inspect_app` 确认模块 4.3.0 UID 10391 为非系统应用，未请求 READ_SMS/WRITE_SMS；READ_SMS appop 为 ignore。小米短信应用 UID 10152 已获 READ_SMS/WRITE_SMS，TelephonyProvider UID 1001 为系统组件。`cmd role get-role-holders android.app.role.SMS` 确认当前角色持有者为 `com.android.mms`。模块不应为此功能要求替换默认短信 App；项目 Manifest 也未实现 SMS 收发处理器。
- 已反编译本机 `/system/framework/framework.jar` 的 `android.content.ContentProvider`。`attachInfo()` 将 ProviderInfo.readPermission/writePermission 分别装入；`enforceWritePermissionInner()` 对 exported Provider 在 writePermission 为空、无匹配 PathPermission 时设置 allowDefaultWrite=true 并放行，不回退到 readPermission。结合 TelephonyProvider Manifest 的 SmsProvider 仅声明 READ_SMS readPermission、未声明 writePermission/provider permission，静态上存在 framework Transport 允许写入的路径。OEM 是否补丁、运行时 ProviderInfo 实值、AppOps/其他策略仍未动态验证；因此还不能定论普通 App UID 的 ContentResolver.delete() 实际成功/失败。
- 因模块 App 自身未持有 READ_SMS，常规 ContentResolver 删除仍可能受 read gate 限制；LSPosed 在 TelephonyProvider 进程执行时与 Provider 同 UID，framework 会跳过组件权限检查，技术上可能行得通，但这不是应直接实施的依据。需先完成认证请求/单 ID/延迟撤销/幂等审计威胁建模，再用专用测试短信验证；不在 insert Hook 里删，不碰真实短信。
- 静态检查 `app/AndroidManifest.xml`：未声明 READ_SMS/WRITE_SMS；当前代码调用 `Telephony.Sms.getDefaultSmsPackage` 仅用于默认短信应用状态识别，没有短信查询/删除实现。因此不能由现有源码断言模块 App UID 有权删除短信，也不能把 Root/LSPosed 注入当作 Provider 授权证据。
- developer.android.com 的搜索与静态文档请求连续超时；本机 SDK 源码包未安装，不能仅由平台 SDK 文件核实短信权限条款。公开 API/默认短信角色限制仍未确认，已在 `.todo.md` 标注。
- 设备侧测试应限于专用测试短信/备份副本和精确单条 URI；不遍历/导出用户短信，不对真实取件短信试删。先验证 insert 返回 URI 与权限，再评估 delete。

## 下一步建议
1. 以 SDK/API 官方文档核实短信 provider 的写入/删除限制；本轮网页搜索超时，未确认。
2. 构建侧确定 x86-64 runner 可用性；只有用户单独发出“开始编译”后再执行构建。
3. 后续设备验证只用专用测试短信；负一屏验证仍需编译和实机，不覆盖现有未提交改动。


## 2026-12-05 接续：核对 GitHub 完成记录并统一描述
- 已从 GitHub 仓库主页、main 提交记录与 raw CHANGELOG 核实：最新 `11609b5` = 0.6.1 作者署名统一；`4b8308a` = 0.6.0 AI 本机学习、桌面/负一屏组件皮肤、主题升级、按尺寸生成负一屏预览图。旧待办记录 0.5.1，必须视为历史信息。
- README 已按当前已确认内容更新：AI 可选外发的隐私边界、设置/工具入口、简洁/进阶模式、小组件皮肤、版本、派生基线、构建目录与过时描述。
- App 内 `LauncherActivity.showAgreementDialog()` 更新隐私文案：自动更新开关不关闭 AI 请求；区分 AI 配置/漏抓记录/学习样本清除；说明脱敏边界。
- `chooseAiSample()`/`confirmAiSend()` 发送确认流程已改：列表不再直接显示原始发送方；发送确认页显示脱敏发送方与请求上限内（发送方 160、正文 4000 字）的完整预览。旧页漏显示发送方且正文只显示前 600 字，是已发现并修正的文案/隐私 UX 缺陷。
- `git diff --check` 已通过。仅 README 与 LauncherActivity 有已跟踪修改；未构建、未安装、未运行 GUI/测试。后续先做静态复核与测试设计，APK 构建仍需独立“开始编译”指令。

### 2026-12-05 第二轮补记
- 隐私审计完成，结论：出站仅 AI 分析一条路径且需双重确认；Key 只进授权头；导出不含 Key/学习样本。
- 修复：`safeError()` 收紧为白名单（原 `contains("HTTP ")` 会把第三方异常里的接口 URL 回显到界面）。
- 修复：学习面板/副标题/漏抓开关文案与实现对齐（按码取件不记录、关闭只停新增、上限 200）。
- 新增并实跑 `test/AiPrivacyTest.java`：PASS=17 FAIL=0；已进 `run_all_tests.sh` 与 `test/README.md`。
- 仍未编译、未装机、未跑 Windows 全量脚本。

### 2026-12-05 第三轮补记
- 草稿链路回归完成：`AiDraftParseTest` 36 项 + `UserRulesTest` 新增 2 条空期望断言，实跑分别 PASS=36/0 与 PASS=47/0。
- `save()` 的非法 URL 改为中文提示。
- 待补：`test/README.md` 中 UserRulesTest 独立编译命令缺 RuntimePaths/ColorOs/RootShell 等依赖，可改用 build 中间产物 classpath。

### 2026-12-05 构建与装机（0.6.2 / 524）
- 构建成功；首次因 HIGHLIGHTS 数组缺 `};` 失败，补回后通过。
- 版本 0.6.2 / 524，README/CHANGELOG/ReleaseNotes 同步。
- APK 7,221,471 字节，sha256 `790306f9…820b`，导出 `<导出目录>/HyperPickup_0.6.2_1205-text-privacy_api28.apk`，已装机读回 0.6.2/524。
- 虚拟屏回归：版本轨迹 5 条、设置工具组、AI 配置弹窗、学习面板、漏抓记录副标题、用户协议新文案、简洁模式「设置 ›」直达闭环，全部通过。
- 未做：真实 AI HTTPS 三态、Windows 全量脚本、Git 提交/tag/Release。

### 2026-12-05 规则页 / 组件去重（未编译）
- 规则页改为「说明 + 漏识别时（规则库检查、AI 补漏）+ 自定义规则 + 黑名单」，删掉矛盾句。
- 组件页只留内容项，样式统一走外观页。
- 版本 0.6.3 / 525，文档同步；javac 单文件校验通过，未构建未装机。
- 再次踩到 HIGHLIGHTS 数组替换丢 `};` 的坑，已在 .todo 记录规避方式。

### 2026-12-05 重做并装机（0.6.3 / 525）
- 上一轮改动未编译，用户看到的仍是旧界面；本轮补齐文案后构建装机。
- 规则页补黑名单说明与空状态新文案；设置页小组件副标题改准确；删掉与外观页重复的「重置组件样式」。
- APK sha256 `edd4bca6…a6d8e`，已装机 0.6.3/525；虚拟屏确认规则页三段结构与小组件页只剩内容项。
- 遗留：旧页遗留控件方法待清理；未提交 Git。

### 2026-12-05 死代码彻底清理
- 按「零引用」标准清空 WidgetSettingsActivity（31 方法 / 17 字段，1712→1038 行）、WidgetPrefs 无调用者 setter 与常量、Provider 死方法，并全仓清理 21 处历史零引用私有成员。
- 扫描脚本判定到 clean；compile 与 assembleDebug 均通过；装机冒烟五页正常。
- 累计 diff 20 文件 +264/−1221。仍未提交 Git。

### 2026-12-05 提交推送
- 提交 `6e9b86e` 已推到 origin/main，本地与远端一致，工作树干净。
- **git push 走 TLS 会断（GnuTLS -110），必须用 Git Data API 推送**；重建 commit 时尾换行要省略、时区用 +0800，否则 sha 不匹配。
- 脚本：`/tmp/push_hp.py`。
- 未打 tag、未发 Release。

### 2026-12-05 发布
- `v0.6.3` Release 已发：https://github.com/785327156/HyperPickup/releases/tag/v0.6.3
- 资产 HyperPickup_0.6.3_1205_api28.apk，digest sha256:aef4c5bb…070c；已实机下载复核一致。
- 脚本 /tmp/release_hp.py（tag + release + uploads）。
### 2026-12-07 文档回写（本轮）
- `.todo.md` 与 `HANDOFF.md` 回写到 0.8.3：折叠 0.5.1 / 0.6.3 的过期勾选，待办压缩为 5 项真实未完成；只改文档，未动源码、未构建、未装机。
- 核对结论：HEAD `d937d4b`，工作树干净且与 `origin/main` 同步；设备 0.8.3 / 539；tag 最新仍是 v0.8.0；`ReleaseNotes.java` 停在 0.8.1 / 528。

### 版本线 0.7.0 → 0.8.3（简要）
- 0.7.0 / 526（2026-12-05）：界面材质 + 自定义背景图；已构建、装机并发布 Release。
- 0.8.0 / 527（2026-12-05）：应用 ID 与 Java namespace 统一为 `com.github.hyperpickup`（提交 `1e80626`，121 文件）；首页收敛到包裹记录 + 首次配置引导 + 配置排查全量状态；tag `v0.8.0`，Release 资产 `HyperPickup_0.8.0_1205_api28.apk`，sha256 `948c2501…b84e`。
- 0.8.1 / 528：Modern Xposed API 102 全量迁移并清理 legacy 命名空间（`53f5d5f`）；补 6 个平台接入类与 `ModernColorOsProviderWake`（`fc7cc27`）；删误入的 legacy 类并恢复脚本可执行位（`dcfbad8`）；新增 `ApkVersion.java` 直读 PA `base.apk` manifest，修复实测基线判定（`21d90ad`）。
- 0.8.2 / 538：删 Honor / ColorOS / ArchiveClassProbe 等外系统代码（`e36f2d7`，−1944 行）；规则库入口去重并升版（`1ac12fc`）。
- 0.8.3 / 539：规则库检查全程 Toast，8 秒节流命中提示「请 N 秒后再试」（`d937d4b`）。
- 0.8.1–0.8.3 均未打 tag、未发 Release；`ReleaseNotes.java` 未随 0.8.2 / 0.8.3 同步。### 2026-12-07 作用域补全方案备选（已入 .todo.md，未实施）
- 实证：设备上 HyperIsland 自身带 `io.github.libxposed.service.XposedProvider`，`call("SendBinder")` → `queryLocalInterface("io.github.libxposed.service.IXposedService")` → `XposedServiceHelper.onBinderReceived`；`requestScope` 走 `IXposedService.requestScope(List, IXposedScopeCallback)`。
- 官方 `io.github.libxposed:service:102.0.0` AAR 的 provider authorities 是 `${applicationId}.XposedService`，本项目合并后即 `com.github.hyperpickup.XposedService`；依赖已在 `/root/.gradle/caches/modules-2/files-2.1/io.github.libxposed/{service,interface}/102.0.0/`，离线可加。
- 方案分两步：先接通道（A 加 implementation 依赖 / B 拷 6 个类手写 provider），再加 `ScopeRequester`（只补缺失项、用户主动触发、失败给 root 兜底指引）+ 设置 → 工具入口。详见 `.todo.md` 的「P0｜备选方案」。
- 未做：没有改 build.gradle、没有改 Manifest、没有新增 Java 文件；等用户批准与「开始编译」。
### 2026-12-07 0.8.6 已实施并装机验证（libxposed service 补作用域）
- 代码：`app/build.gradle` 加 `implementation 'io.github.libxposed:service:102.0.0'` 并把 `compileSdk` 34→37（该 AAR metadata 要求 ≥37，targetSdk 保持 34）；新增 `ScopeRequester.java`；`LauncherActivity` 设置 → 工具加「补全作用域」行与确认弹窗；`version.properties` 0.8.6/560。
- 环境处置：本机只有 `platforms/android-37.2`，AGP 8.2.2 只认 `android-37`，已复制出 `android-37` 并把 `source.properties` 的 `AndroidVersion.ApiLevel` 改为 37、`package.xml` 的 `platforms;android-37.2` 改为 `platforms;android-37`。另 `/tmp/aapt2` 是 qemu 包装的死链，改用 `/root/.gradle/caches/9.9.2/transforms/3f5957af…/aapt2-9.5.2-…-linux_arm64/aapt2`。
- APK 核验：`aapt2 dump xmltree` 确认含 `io.github.libxposed.service.XposedProvider`，authorities=`com.github.hyperpickup.XposedService`；`content call --method SendBinder` 返回 `Bundle[{}]`（方法可达），`--method NoSuchMethod` 返回 `null`（对照）。
- 真机结果：0.8.6/560 已装机（lastUpdateTime 2026-12-07 12:38），无新崩溃；logcat 见 `XposedService bound: LSPosed`；设置 → 工具那行显示「已连接 LSPosed · API 102 · 6 项作用域齐全」，与 `META-INF/xposed/scope.list` 6 项一致。
- 自测修掉两个真 bug：①副标题回引用 `setTag(String)` 强转 TextView → 启动即崩，改为按 `UiKit.row` 结构取子 TextView；②连接状态是 Activity 实例字段且 helper 不缓存服务 → 重建后误报「未连接」，改为进程级静态 + `addConnectListener` + `onResume` 补刷。
- 未验证：`requestScope` 的成功路径（当前 6 项齐全，无缺项可请求）；要测需先 `removeScope` 一项再补回，会触发框架授权弹窗，属用户可见动作，需 YG 同意后再做。### 2026-12-07 requestScope 受控实测（A 方案）已通过
- 加临时调试入口：长按「补全作用域」→ 移除 `com.android.phone`（`ScopeRequester.removeScope`），观察 UI 变为“缺 1 项”，再点补全走 `requestScope`。
- 结果：logcat `HyperPickup: scope approved: [com.android.phone]`，随后 App 重启确认 `XposedService bound: LSPosed`；0.8.6/560（lastUpdateTime 2026-12-07 12:56:38）双 Provider 均在（`XposedProvider` + `TodoProvider`）。补全链路端到端可用。
- 调试代码（`debugRemoveOneScope`、长按监听）已删除并重新构建安装（sha256 `6ea678f7…320b`）。
- 备份：实测前已把 `modules_config.db(-wal/-shm)` 复制到 `/data/local/tmp/lspd_bak_086/`，可用于异常时回滚。
- 未复测：补全后界面文案是否显示“6 项齐全”——实测后设备锁屏，未能解锁观察；逻辑上与移除前一致（`getScope()` 已含该项）。

### 0.8.6 环境备注（换机器/重建时必看）
- `compileSdk` 已升 37；本机 SDK 只有 `platforms/android-37.2`，已复制出 `android-37` 并改 `source.properties` 的 `AndroidVersion.ApiLevel=37`、`package.xml` 的 `platforms;android-37.2 → platforms;android-37`。
- `/tmp/aapt2` 是坏掉的 qemu 包装脚本，构建改用 `/root/.gradle/caches/9.9.2/transforms/3f5957af124b5c80cc57dccc7159f8e3/transformed/aapt2-9.5.2-16666295-linux_arm64/aapt2`。
### 2026-12-07 补发 0.8.1–0.8.6 的 tag 与 Release
- 提交 `8ed0d0f`：0.8.6 代码 + ReleaseNotes 同步（`CURRENT_CODE=560` / `V0.8.6`，五条要点覆盖 0.8.2–0.8.6）+ `tools/probe_scope_channel.py`，已推 main。
- 提交 `4a38419`：`tools/make_releases_08x.py`，已推 main（第二次 `git push` 成功；第一次报 GnuTLS -110，重试即过）。
- annotated tag：`v0.8.1→21d90ad`、`v0.8.2→1ac12fc`、`v0.8.3→d937d4b`、`v0.8.4→1d95a6f`、`v0.8.5→b036f2d`、`v0.8.6→8ed0d0f`，全部已推。
- Release：6 个全部创建成功，`draft=false`，URL `https://github.com/785327156/HyperPickup/releases/tag/v0.8.x`。
- 资产：仅 `v0.8.6` 上传 `HyperPickup_0.8.6_1207-libxposed-service_api28.apk`（8,290,638 B，digest `sha256:1ac83edc…`）。0.8.1–0.8.5 的实物 APK 本机已不在，未伪造。
- 经验：GitHub API 查 `releases/tags/<tag>` 无记录时返回 404，脚本里不能把 404 当可重试错误，否则永远重试到超时。
