# HyperPickup 0.9.4 进度存档（2026-12-08 00:10）

## 一句话状态

**通知取件链路已端到端跑通，真机验证通过。** 提取 → 转发 → 写入待办全绿。

## 真机验证证据（2026-12-08 00:01:54）

```
[RAW] RA passed gates pkg=com.xiaomi.mi_connect_service
PROVIDER-CALL: sender=通知:com.xiaomi.mi_connect_service ts=1796659314080
NOTI-HIT codes=[3-9-7788] from com.xiaomi.mi_connect_service result=Bundle[...]
PROVIDER-CALL: 已写入待办 [3-9-7788]
PROVIDER-CALL: status=written codes=1 written=1 dedup=0 failed=0
```

## 本轮修复的四个根因（层层叠加，逐个排除）

### 1. `ModernHookRuntime.handles` 是实例字段 → 热重载替换空转

热重载会 `new` 一个全新的 `ModernHookRuntime`，新实例的 Map 是空的，
`replaceAllHooks()` 遍历 0 项返回 0。日志特征：
`onHotReloaded 替换 Hook 实例数=0 / 框架侧旧 Hook 数=4`。
**修复**：改成进程级静态 `HANDLES`；并按 `param.getOldHookHandles()` 兜底替换。

### 2. `NotiHook.modernRuntime` 未重绑 → RemotePreferences 读陈旧值

热重载后新 runtime 持有新 `XposedInterface`，但静态字段还指着旧实例。
`RemotePreferences.mMap` 只在构造时赋值、`getString()` 从不刷新，
于是 App 明明推了 `true`，Hook 侧 `readEnabledRemote` 恒读到 `"0"`。
**修复**：`onHotReloaded` 调用 `NotiHook.bindRuntimeAfterReload(runtime)`。
（`bindRuntimeAfterReload` 早就写好了，但**从来没人调用过**。）

### 3. 总开关依赖被 SELinux 拒绝的文件 → 恒判关闭

```
avc: denied { open } path="/data/local/tmp/pickup_sqlite/enable_noti_hook"
  scontext=u:r:system_server:s0 tcontext=u:object_r:shell_data_file:s0 tclass=file
```
文件内容是 `1`，system_server 打不开 → `readFlagFile()` 返回 null → `isFlagOn()` 恒 false。
**修复**：新增 `NotiSources.pushEnabledRemote/readEnabledRemote`（`noti_enabled` 键，
与 `off_csv` 同 group），`NotiHook.readFlagAnywhere()` **先远端再回退文件**。

### 4. 诊断日志自吞 → 6 个探针一条都没落盘

`ModernHookRuntime.log()` 是 `try { api.log(...) } catch (Throwable ignored) {}`。
api 失效时整条日志链静默，表现为「hook 进了但一条诊断都没有」。
**修复**：新增 `rawLog()` 用 `android.util.Log.println` 直写（`[RAW]` 前缀）。
**教训：诊断代码不能依赖被诊断的日志封装。**

## 排查期踩过的坑（别重走）

1. **`[RAW]` 在 logcat，不在 LSPosed modules 日志**。`android.util.Log.println` 直写 logcat，
   不经过 LSPosed 转发。排查时一直 grep modules 日志，白看很久。
2. **Gradle 构建缓存会返回过期 dex**。`assembleDebug` 显示 UP-TO-DATE / FROM-CACHE 时，
   装进去的包可能没有新代码。必须 `--no-build-cache --rerun-tasks`。
   验证手段：解包 APK 的 dex，`strings classes*.dex | grep <新符号>`。
3. **中文在 dex 里是 MUTF-8**，`strings` 抓不到中文探针，用 ASCII 符号（如 `readEnabledRemote`）做版本标记。
4. **`pm install` 不能读 `/sdcard`**（system_server 无 fuse 读权限），
   要先 `cp` 到 `/data/local/tmp` 再装。
5. **测试通知必须在 `app_process` 起进程后立刻看日志**，不要用时间窗口截；
   `dumpsys notification | grep` 看 `not_intercepted` 时间戳更准。

## 已确认的环境问题

- system_server 自行重启后 LSPosed 不一定重新注入模块。
- 每次 `pm install` 新 APK 后**必须重启**。
- 虚拟屏 App 会被 `freezeUid(WIDGET_APP)` 冻结导致黑屏；主屏启动更稳。

## 清理状态

- 已删除 `handleEnqueueModern` 里全部 `RA ...` 逐条探针、`GD ...` 探针、
  `noti handle begin`、`readEnabledRemote ->`、`readFlagFile fallback ->`、
  `refreshConfig pull threw` 的 try 包装。
- 保留：`rawLog()` 方法（仅异常路径使用）、`noti extract` 常驻诊断、
  `noti skip: 总开关关闭 / 无 Notification 参数 / 正文为空`。
- 清理版 APK：`HyperPickup_0.9.3_1208-0008_api28.apk`（待装机+重启复验）。

## 工具（0.9.4 新增，后续所有验证都走它们）

### `tools/hp_test/e2e_noti.sh` — 真机端到端断言

一条命令替代「装机 → 重启 → 手点开关 → 发通知 → 分别 grep 两处日志」。

```bash
sh /data/local/tmp/hp_test/e2e_noti.sh --code 8-2-3456        # 期望提取并写入
sh /data/local/tmp/hp_test/e2e_noti.sh --expect skip          # 期望被拦截（验关开关）
```

要点：
- **基线用日志行号而非时间戳**，只读新增行，避免把上一次通知当本次结果（踩过）
- **同时读 LSPosed modules 日志和 logcat**——`PICKUPDEBUG` 有两个源头，只看一边会得出「什么都没发生」
- `--expect skip` 会报出具体停在哪一步；若实际写入了则判失败（说明开关没生效）
- 断言失败非零退出，并打印本次新增日志

实测：`hit` 分支 PASS（`codes=[5-5-1234]` + `已写入待办` + `status=written`）。

### `tools/build_apk.sh` — 构建 + 产物自检

```bash
./tools/build_apk.sh            # 构建、校验、导出
./tools/build_apk.sh --symbol foo   # 额外校验符号
```

要点：
- 强制 `--no-build-cache --rerun-tasks`：构建缓存**曾两次返回过期 dex**，
  装进手机后新代码没生效，白重启两轮
- 构建后解包 dex 校验关键符号（`readEnabledRemote` / `readFlagAnywhere` /
  `bindRuntimeAfterReload` / `replaceAllHooks`），缺一个就失败
- 坑：`strings` 输出近 1MB，塞进 shell 变量会被截断导致**误判符号缺失**，
  必须落临时文件再用 `grep -F`
- 不用中文字符串做标记：dex 里是 MUTF-8，`strings` 抓不到

## 待办

1. [ ] 装清理版 + 重启，复验链路仍然通
2. [ ] 关闭某来源 → 30 秒内不再提取该 App；重新打开 → 恢复
3. [ ] 关闭总开关 → 立即停止提取；打开 → 恢复（热重载 1-2 秒生效）
4. [ ] 全部通过后 tag `v0.9.4` + Release

## 后续重构方向（已与 YG 讨论）

| 优先级 | 事项 | 状态 |
|---|---|---|
| P0 | `e2e_noti.sh` / `build_apk.sh` | ✅ 已完成并实测 |
| P1 | `HookState` 收拢散落的静态状态 | ✅ 已完成（见下） |
| P1 | 提取逻辑离线回归测试 | 待做 |
| P2 | 配置「快照 + 信令」两段式 | 待做 |

### HookState 收拢（2026-12-08 完成）

**核心洞察**：本轮四个根因本质都是**状态生命周期没有单一所有者**。热重载会 `new`
新实例，而静态/实例字段的归属全靠人工记忆——`bindRuntimeAfterReload` 写好了
却从没被调用，就是这么来的。结构上让「只有一个地方能改状态」，比靠记得更可靠。

新增两个类：
- **`HookState`** — 唯一所有者。`rebind(rt)` 是唯一更新 api 的入口，内部一并作废
  所有派生缓存（`enabled` / `configStamp` / `nextRefreshAt`）。少清任何一个都会
  重现「改了配置没反应」。
- **`HookLog`** — 裸写 logcat 的日志层（`android.util.Log.println`），替代临时
  `rawLog`。铁律：**诊断代码不能依赖被诊断对象的日志封装**。

迁入的状态（9 处散落 → 1 处集中）：

| 来源 | 字段 |
|---|---|
| `NotiHook` | `modernRuntime`、`installedFor`、`configStamp`、`nextRefresh`、`flagOn`、`lastUnreadableLogAt` |
| `ModernHookRuntime` | `HANDLES` 句柄表 |
| `NotiSources` | `hookOff` / `hookExtra` 快照 |
| `HookTargets` | `stateOn` / `hookCustom` / `lastStamp` / `nextCheck` |

刻意**不迁移**：`NotiSources.lastWriteOk`、`HookTargets.lastQuickOk`——
纯 UI 提示标志，不参与 hook 侧判定，留在原地更清楚。

**注意**：`HookState` 只放「需要跨热重载存活」的状态。一次性局部变量、纯计算结果
不要进来，否则它会退化成杂物间，那时和散落的静态字段没区别。

### 待做：离线提取回归

**✅ 已完成（2026-12-08）**，且抓到一个没人知道的真缺陷。

新增 `test/ExtractRegressionTest.java`（22 项）+ `tools/run_tests_linux.sh`。

**真缺陷**：`isExcludedToken` 取尾词用 `body.substring(end, end+4)` 直接 `startsWith`，
原文写成「284 号格口」「500 元」（数字与量词间有空格）时整条排除**静默失效**：

| 输入 | 修复前 | 修复后 |
|---|---|---|
| 请到 3 号柜 284 号格口取件 | `[284]` | `[]` |
| 取件码服务费 500 元，请在线支付 | `[500]` | `[]` |

关键规律：**有真码存在时排除逻辑正常工作**（因为特征词锚点让 `r` 与窗口都到位），
只有「纯噪声、无锚点」时 TierD 会把噪声当结果。所以老用例一直没测出来。

修复：匹配前跳过空格/全角空格，与第 3.5 步短语匹配保持一致。

### 顺带修复的既有测试漂移（均非本轮引入）

| 问题 | 成因 |
|---|---|
| `CallerPolicyTest` 断言 oplus/coloros 被信任 | 0.8.1 移除小米以外适配时测试没跟着改，一直红着 |
| `FullReg`/`ChannelParity` 运行时重编源码 | `NEED` 清单缺依赖（ProcessSync/RuntimePaths/GeneratedRules）就崩 |
| 多个测试写死 `D:\project\...` | 只在该 Windows 机器上能跑 |

改法：路径改 `-Dhp.repo` / `HP_REPO` 可配置；运行时重编改成**直接用已编译的 app classes**
（就是装机同一份字节码，比重新编译更能代表真实行为）。

### 离线测试现状（6 组全绿）

```bash
./tools/run_tests_linux.sh
# Extract 22 / FullReg 20 / ChannelParity 7 / TierExclusion 32 / CallerPolicy 9 / NotiEventWindow 8
```

提取逻辑从此**不需要真机验证**。
