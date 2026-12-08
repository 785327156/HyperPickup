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

## 待办

1. [ ] 装清理版 + 重启，复验链路仍然通
2. [ ] 关闭某来源 → 30 秒内不再提取该 App；重新打开 → 恢复
3. [ ] 关闭总开关 → 立即停止提取；打开 → 恢复（热重载 1-2 秒生效）
4. [ ] 全部通过后 tag `v0.9.4` + Release
