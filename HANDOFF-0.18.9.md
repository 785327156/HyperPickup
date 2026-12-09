# HANDOFF 0.18.8 – 0.18.9（2026-12-10 · 负一屏竞态治本 + 桌面快捷方式权限）

> 接续方式：**先读本文件**。上一份是 `HANDOFF-0.18.7.md`（0.18.7 负一屏攻坚过程，已被 0.18.8 治本覆盖）。
> `.todo.md` 顶部「✅ 0.18.8 / ✅ 0.18.9 已发版」横幅是状态事实源。

## 一句话状态

**0.18.9 / 645 已装机、已发版。两版解决两件事：负一屏添加竞态治本（0.18.8）、
桌面快捷方式权限引导（0.18.9）。远端推送曾漏 0.18.6–0.18.9，2026-12-10 已补推对齐（见下「远端状态更正」）。**

## 版本与产物

| 项 | 0.18.8 | 0.18.9 |
|---|---|---|
| 版本 | 0.18.8 / 644 | 0.18.9 / 645 |
| Release id | 475527285 | 475553409 |
| APK | `HyperPickup_0.18.8_1209-1652_api28.apk` | `HyperPickup_0.18.9_1209-1714_api28.apk` |
| 远端 commit | 重建后见下方「远端状态更正」 | 重建后见下方「远端状态更正」 |

- https://github.com/785327156/HyperPickup/releases/tag/v0.18.8
- https://github.com/785327156/HyperPickup/releases/tag/v0.18.9
- 回归均 9 组全绿；当前这台已装 0.18.9/645。

## 远端状态更正（2026-12-10 接续时发现）

上一版 HANDOFF 写的「0.18.8/0.18.9 远端 commit 已推送」**与远端实际不符**：
fetch 后确认远端 `main` 当时仍停在 `ed24292`（0.18.5），0.18.6–0.18.9 全部发版提交都没推上去。
本机 `origin/main` 引用也过期停在 `ed24292`，不能当准。

2026-12-10 已通过 `push_via_api.py`（`BASE_REF=ed24292`）一次性补推 `ed24292..25e3a91` 共 8 笔
（0.18.6 fix + 0.18.8 feat/docs + 0.18.9 feat/docs + HANDOFF + readme 机型补充 + 作者主页链接修正）。
API 重建后远端 `main` = `cd1ca9a`，本地已 `reset --hard origin/main` 对齐，工作树干净。

**教训**：`push_via_api.py` 重建的提交 SHA 与本地不同；判断远端真实状态只能 `git fetch` 后看
`origin/main`，不要信本地引用或历史 HANDOFF 里记的 SHA。

## 0.18.8 —— 负一屏「点添加时好时坏」竞态治本

### 根因（反编译 12 Pro 智能助理 25.30.81 classes2.dex 定位）

详情页点添加后，真正 bind 走 **od.c Messenger 总线**：

```
od.c.b(od.a) → od.c$a.a.d(od.a)Z  把消息分发给已注册 handler（CopyOnWriteArraySet 里的 od.b.handleMessage）
handler 才真正执行 bind（最终走系统 AppWidgetManager.bindAppWidgetIdIfAllowed）
```

`od.c$d` 有 **3 个丢弃出口**（任一 `return false` 即消息被丢、bind 不执行）：

```
messengerTo == -1   → "postMessenger failed: unknown messengerTo."
messengerFlag == -1 → "postMessenger failed: unknown messengerFlag."
handlers.isEmpty()  → "postMessenger failed: messenger queue is empty."   ← 竞态
```

**竞态 = 负一屏 widget handler 尚未注册完成时点添加 → 消息被丢 → bind 不执行。**
同代码时好时坏，纯 handler 注册时序差异，与我们的注入无关。

### 两个前置断点（也在 0.18.8 修掉）

| 问题 | 现象 | 修法 |
|---|---|---|
| mDataList 从未填 | 点添加取不到 ItemInfo → 静默放弃 | 注入时同时填 wrapper（渲染读）和 mDataList（添加读） |
| isWidgetAddable 恒 false | 被判「不可添加」 | 注入态（pickupDetailActive）下放行，非注入态走 PA 原判定 |

### 治本：messenger 丢弃自动重试

`ModernNegativeScreenHook.installMessengerRetryHook`：

- **定位分发器不依赖漂移混淆名**：遍历 `PaCompat.obfuscatedClasses`，按结构特征找——
  含 CopyOnWriteArraySet 字段 + 1参 boolean 方法，其参数消息类含 int,int,Object,boolean 字段结构
- hook 该 d 方法：**return false（消息被丢）时自动延迟重投同一条消息**（15 次 × 400ms）
- 重试走 PA 自己 messenger → handler → 完整 bind + stack 登记 → **真上屏**
- 扫描逐类容错：个别类引用缺失（如 PubSubTrack 抛 NoClassDefFoundError）跳过不中断

### 关键纠正：弃用自建 host bind

中途试过「自建 AppWidgetHost(hostId=2048) 直接 bind」的兜底，**否掉**：
系统层 bind 成功，但负一屏显示还需 PA 把 widget id 登记进它自己的 stack 列表；
自建 host 绑的 id PA 列表不知道 → 很可能 bind 成功却不上屏。治标不治本。

### 验证

加测试开关 FORCE_DROP_FOR_TEST（现已在发布版置 false）人为制造竞态丢弃，实测：

```
messenger retry hook installed on od.c.d
TEST force-drop 1st post to simulate race, trigger retry
messenger retry success on try 1        ← 400ms 后重试成功
```

## 0.18.9 —— 桌面快捷方式权限引导

### 硬限制（先记住）

MIUI「桌面快捷方式」权限 = MIUIOP 10017，**第三方没有任何公开接口能读到它真实的开/关状态**
（不在 AppOps 公开表、不是标准 runtime 权限，真机验证过）。所以只能引导用户去权限页手动确认，
App 无法自动判断或代开。

### 改动 1：配置清单新增检查项

SetupChecklistActivity：

- collect() 末尾 out.add(desktopShortcutItem())
- 状态用持久化标记 PREF_SHORTCUT_CONFIRMED（SharedPreferences setup_checklist）：
  ✗ 待确认 / ✓ 已确认（去过权限页）
- **状态含义是「是否已确认去过权限页」，不是权限真实开关**——文案如实说明避免误导
- 点「去配置」→ WidgetPin.openDesktopShortcutPermissionPage(this) 跳权限页 + 置 confirmed
- onResume 自动重查刷新

### 改动 2：部署到桌面加明确提示

WidgetPin.showGuide 文案开头加：

> **桌面快捷方式权限未开启，无法创建桌面组件。**

触发时机：点「部署到桌面」→ quickPin → watchPin 检测系统吞请求（权限未开启的表征）→
fail → showGuide。因为权限读不到真实状态，只能在系统吞请求后判定，提示这时出现。

WidgetPin 新增 public static openDesktopShortcutPermissionPage(Activity)：
openPermissionEditor（MIUI 权限编辑页）失败退 openAppDetails（系统应用详情）。

## 关键实现位置

| 功能 | 位置 |
|---|---|
| 负一屏 messenger 重试 | ModernNegativeScreenHook.installMessengerRetryHook / scheduleMessengerRetry |
| mDataList 填充 | ModernNegativeScreenHook.fillDataList（buildDetailWrapper 内调用） |
| isWidgetAddable 放行 | ModernNegativeScreenHook.installAddFlowDiagnosticsModern |
| 测试开关 | ModernNegativeScreenHook.FORCE_DROP_FOR_TEST（发布版 false） |
| 配置清单桌面快捷方式项 | SetupChecklistActivity.desktopShortcutItem / openDesktopShortcut |
| 跳桌面快捷方式权限页 | WidgetPin.openDesktopShortcutPermissionPage |
| 部署提示文案 | WidgetPin.showGuide（steps 开头） |

## 发版流程（本机已跑通，避免重走弯路）

    cd /workspace/work/Xiaomi-HyperOs-pickup-code-grabber
    ./tools/build_apk.sh          # 编译 + dex 符号自检，导出 /sdcard/Download/Eta/
    ./tools/run_tests_linux.sh    # 离线回归 9 组
    # 装机：先 cp 到 /data/local/tmp（pm install 读不了 /sdcard）
    cp /sdcard/Download/Eta/<apk> /data/local/tmp/hp.apk && pm install -r -d /data/local/tmp/hp.apk
    # 推送：git push 走 HTTPS 会挂，用 API
    BASE_REF=<本地父提交> REMOTE_BASE=<远端main完整40位sha> python3 tools/push_via_api.py
    # 发版：改 tools/make_release_018X.py 的 TAG/APK/BODY，或复制上一版改
    python3 tools/make_release_0189.py

推送坑：
- push_via_api.py 的 REMOTE_BASE（parents）必须 **40 位完整 sha**，短 sha 报错
- BASE_REF 用 `BASE_REF=<目标commit>^` 才能列出目标 commit 本身（BASE_REF=<目标commit> 会待推 0）
- API 重建的远端 commit SHA 与本地不同，本地要对齐需 git fetch && git reset --hard origin/main（fetch 本机时通时不通）

## 未提交 / 待办

无。0.18.9 已全部提交推送发版。.todo.md 顶部有 0.18.8 / 0.18.9 发版横幅。

## 环境坑（继承，别再踩）

- 终端默认受限 mount namespace，/data/data 只见 3 目录，必须 su -M -c（或确认 root 后直接用）
- App 私有库要 LD_LIBRARY_PATH=<pkg>/files/rt/lib + 自带 sqlite3；sqlite3 语句字符串用单引号；WAL 连 .db-wal 一起
- /data/local/tmp/pickup_sqlite 是 0777（有意为之，勿收紧）
- GitHub 查不存在的 tag 返回 404 + {"message":"Not Found"}，和真正 API 失败长得一样（发版脚本有分支处理）
- 反汇编：pa12pro.apk 有 2 个 dex，od/深层混淆类在 classes2.dex，用 baksmali d classes2.dex -o <dir> 单独反
