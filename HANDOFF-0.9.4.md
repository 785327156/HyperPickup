# HyperPickup 0.9.4 进度存档（2026-12-07 23:20 更新）

## 一句话状态

**上一轮判断「卡在某道前置门槛」是错的。** 真实原因是**日志通道自己坏了**：
`handleEnqueueModern` 确实执行到了（`noti handle begin n=12` 每次都打），
但它之后的每一条诊断都走 `logModern → ModernHookRuntime.log() → catch(Throwable ignored)`，
这条路径在热重载后静默失效，于是 6 个 `GD` 探针**一个都没落盘**——不是没命中，
是根本写不出来。已改为裸 `android.util.Log.println` 的 `rawLog`，并补了补装空转的修复。

## 本轮定位的两处真问题

### 1. 诊断本身依赖了被诊断的东西（已修）

```java
// ModernHookRuntime.log() 原文
try { api.log(priority, tag, message); } catch (Throwable ignored) { }
```

`modernRuntime` 在热重载后可能仍指向旧 runtime，`api()` 已失效 → 整条日志链静默。
**现象**：hook 进了（`noti handle begin` 有），但之后一条诊断也没有，看着像「被门槛拦掉」。
**教训**：诊断代码不能走产品代码的日志封装；要诊断日志，就用 `android.util.Log` 直写。

已加 `NotiHook.rawLog(String)`（裸 `Log.println` + `[RAW]` 前缀），
替换了 `refreshConfig` 前后、白名单判定、`system` 项判定、无 Notification 参数的探针。

### 2. 热重载补装是空转（已修）

`installModern` 里 `installedFor == nms` 时直接 `count = -1; return`，
而热重载补装走的正是这条路——于是「补装」什么也没做，hooker 仍是旧类的实现。
现在该分支改为先调 `replaceHooksForHotReload(runtime)`，替换到就真正生效并返回。

## 待办（下次从这里接）

1. **构建 + 装机 + 重启**（构建需独立消息「开始编译」触发）
2. 发测试通知，看 `[RAW]` 序列：
   - `[RAW] RA pre-refresh arg0=...` → 已进方法体
   - `[RAW] RA post-refresh arg0=... wl=N` → `refreshConfig()` 没抛
   - `[RAW] RA not-whitelisted pkg=...` → 白名单判定
   - `[RAW] RA passed gates pkg=...` → 四道门槛全过
   - `[RAW] RA 无 Notification 参数 pkg=... n=...` → 参数扫描问题
   - `[RAW] handle err: ...` / `[RAW] refreshConfig pull threw: ...` → 异常定位
3. 按实际落点修
4. **收尾必须删干净**：`rawLog` 全部调用点、`RA ...` 字样、`refreshConfig` 里的 try 包装、
   `NotiHook handle begin`。`noti extract` 可留常驻诊断。
   （`rawLog` 方法本身可保留，但要改成只在 DEBUG 生效。）

## 已确认的根因与修复（历史，仍然有效）

### A. `ExceptionMode.PROTECTIVE` 会静默吞掉整段逻辑（已修）

`ModernHookRuntime.hook()` 原来用 `PROTECTIVE`：目标方法抛异常时，框架跳过
hook 体后半段，`proceed()` 之后的提取逻辑永不执行，日志里一个字都没有。
已改为 `PASSTHROUGH`。修复前 `enqueueNotificationInternal` 回调 **0 次**，
修复后 **246 次**。**以后写 libxposed 拦截链一律用 `PASSTHROUGH`。**

### B. `hotReloadModule` 不会给「从未装过 hook 的进程」补 hook

`handles` 是进程内静态 Map，新 PID 里从没执行过 `installModern`。
`onHotReloaded` 已加补装分支（`替换数==0 && getOldHookHandles() 为空`）。

### C. 日志位置

**LSPosed 模块日志不在 logcat**，在 `/data/adb/lspd/log/modules_<时间>.log`。
App 进程侧日志才在 logcat（tag `PICKUPDEBUG`）。

## 测试环境（重要，别重走弯路）

- `cmd notification post` **恒以包名 `android` 发布**，被 AppOps 拒绝，永远进不了白名单。
- 唯一可行的造通知方式：`app_process` + uid 1000 + 白名单包名。
  ```
  su 1000 -c 'CLASSPATH=/data/local/tmp/hp_test/post2.dex app_process /data/local/tmp/hp_test Post2 "标题" "取件码 8-2-3456" 标签'
  ```
- 为什么是「设备互联」：只有 uid 1000 能过 AppOps 校验，
  而白名单里绑到 uid 1000 的包只有 `com.xiaomi.mi_connect_service`。

## 已知环境问题（与代码无关）

- system_server 会自行重启，且**重启后 LSPosed 不一定重新注入模块**。
- 每次 `pm install` 新 APK 后**必须重启**才会进 system_server。
- App 后台会被 `freezeUid(WIDGET_APP)` 冻结，虚拟屏窗口空白时 `am force-stop` 重启即可。

## 提取器本身已验证正常

离线跑了 5 条真实文案，全部正确提取（`hasFeatureWords` 全 true）。
规则引擎不是问题。

## 代码改动文件

| 文件 | 改动 |
|---|---|
| `ModernHookRuntime.java` | `PASSTHROUGH`、HookHandle 登记、`replaceAllHooks` |
| `ModernXposedEntry.java` | 热重载补装、`installHooksForProcess` 抽取 |
| `NotiHook.java` | hooker 工厂、`rawLog` 裸日志、补装空转修复、防重复安装 |

已提交：`a0ada98`（docs）；本轮改动未提交。
