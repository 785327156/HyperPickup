# HyperPickup 0.9.4 进度存档（2026-12-07 22:56）

## 一句话状态

通知 hook 链路已打通到 `handleEnqueueModern`（246 次进入 / 201 次 handle），
但 `PickupExtractor.extract()` 仍未执行，卡在 `handleEnqueueModern` 内的某道前置门槛。
**最后一次改动的 6 个 `GD` 探针已装机，但尚未重启验证。**

## 已确认的根因与修复

### 1. `ExceptionMode.PROTECTIVE` 会静默吞掉整段逻辑（已修）

`ModernHookRuntime.hook()` 原来用 `PROTECTIVE`：目标方法抛异常时，框架跳过
hook 体后半段，`proceed()` 之后的提取逻辑永不执行，日志里只有一个字都没有。

已改为 `PASSTHROUGH`。这是今晚最关键的一处：
修复前 `enqueueNotificationInternal` 回调 **0 次**，修复后 **246 次**。

### 2. `hotReloadModule` 不会给“从未装过 hook 的进程”补 hook（部分修）

实测：热重载返回 `成功`，但 `onHotReloaded 替换 Hook 实例数=0`。
因为 `handles` 是进程内静态 Map，新 PID 里从没执行过 `installModern`。

`onHotReloaded` 已加补装：当 `替换数==0` 且 `getOldHookHandles()` 为空时
重新跑 `installHooksForProcess()`。但实测那次 `框架侧旧 Hook 数=4`（hook 在），
补装被正确跳过 —— 所以这条路径**尚未真正验证过**。

### 3. 诊断日志位置错了（已修）

原来探针放在 `handleEnqueueModern` 内，`proceed()` 抛异常时整段不执行，什么也看不到。
现在 `noti hook entered` 放在 `proceed()` **之前**，`noti handle begin` 放在
`handleEnqueueModern` 第一行。

## 待办（下次从这里接）

1. **重启**，因为这 6 个 `GD` 探针还没进 system_server
2. 发测试通知，看 `GD` 哪一条出现：
   - `GD arg0 非字符串`
   - `GD 不在白名单 pkg=...`
   - `GD 来源被关闭 pkg=...`
   - `GD 总开关关 pkg=...`
   - `GD system项关闭 pkg=...`
   - `noti skip: 无 Notification 参数`
   - `noti skip: 正文为空`
3. 按结果修对应门槛
4. **收尾时必须删掉所有探针**（`noti handle begin`、`GD ...`），
   `noti hook entered` / `noti extract` 可保留为常驻诊断

## 测试环境（重要，别重走弯路）

- `cmd notification post` **恒以包名 `android` 发布**，被 AppOps 拒绝，永远进不了白名单。
  **不要再用它做测试载体**。
- 唯一可行的造通知方式：`app_process` + uid 1000 + 白名单包名。
  工具在 `tools/hp_test/`：
  - `Post.java` → `out/classes.dex`（以进程自身身份发）
  - `Post2.java` → `out2/classes.dex`（以 `com.xiaomi.mi_connect_service` 身份发，**用这个**）
  - 用法：
    ```
    su 1000 -c 'CLASSPATH=/data/local/tmp/hp_test/post2.dex app_process /data/local/tmp/hp_test Post2 "标题" "取件码 8-2-3456" 标签'
    ```
- 为什么是“设备互联”：只有 uid 1000 能通过 AppOps 校验，
  而白名单里绑到 uid 1000 的包只有 `com.xiaomi.mi_connect_service`。

## 日志位置（踩过坑）

**LSPosed 模块日志不在 logcat**，在 `/data/adb/lspd/log/modules_<时间>.log`。
之前误用 `logcat | grep PICKUPDEBUG` 得到“0 次”，白排查很久。

App 进程侧的日志才在 logcat（tag `PICKUPDEBUG`）。

## 已知环境问题（与代码无关）

- 这台机器 system_server 会自行重启（今晚多次），且**重启后 LSPosed 不一定重新注入模块**。
  曾观察到 hook 装在 PID 4009，当前 PID 变成 16393 而新进程没有模块记录。
- 每次 `pm install` 新 APK 后，**必须重启**才会进 system_server
  （通知栏会提示「Xposed 模块已更新…需重新启动」）。
- App 后台会被系统 `freezeUid(WIDGET_APP)` 冻结，虚拟屏窗口空白时 `am force-stop` 重启即可。

## 提取器本身已验证正常

离线跑了 5 条真实文案，全部正确提取：

| 输入 | 输出 |
|---|---|
| `京东快递取件码 6-7-8901 幸福路驿站` | `[6-7-8901]` |
| `您的包裹已到幸福路驿站，取件码 8-2-3456，请及时领取` | `[8-2-3456]` |
| `【京东快递】您的包裹已到幸福路菜鸟驿站，取件码 5-6-7890` | `[5-6-7890]` |
| `取件码 4-5-6789` | `[4-5-6789]` |
| `包裹已到幸福路驿站，取件码 2-3-4567，请及时取件` | `[2-3-4567]` |

`hasFeatureWords` 全为 true。所以**规则引擎不是问题**，问题全在链路前段。

离线验证方法（复用）：
```bash
CP=/workspace/work/Xiaomi-HyperOs-pickup-code-grabber/app/build/intermediates/javac/debug/classes:/workspace/work/android-sdk/platforms/android-34/android.jar
# 反射调用 PickupExtractor.initForSystemProcess(null) 后 extract(body)
```

## 代码改动文件

| 文件 | 改动 |
|---|---|
| `ModernHookRuntime.java` | `PASSTHROUGH`、HookHandle 登记、`replaceAllHooks` |
| `ModernXposedEntry.java` | 热重载补装、`installHooksForProcess` 抽取 |
| `NotiHook.java` | hooker 工厂、防重复安装、诊断探针 |

已提交：`5da2247`（wip，未推送）。
