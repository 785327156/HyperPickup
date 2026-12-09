# HANDOFF 0.15.0 – 0.16.0（2026-12-09 安全加固 + UI 归并批次）

> 接续方式：**先读本文件**，需要细节再读 `.todo.md` 顶部「当前状态」与对应日期条目。
> `.todo.md` 已 1453 行，后 1080 行是历史归档，不要通读。
>
> 上一份接续文档是 `HANDOFF-0.10.x.md`（0.9.7–0.10.4 界面批次）。

## 一句话状态

**0.16.0 / 632 已装机、已重启验证、已发 Release。工作树干净，远端 `main` = `d0b4e90`。
所有待验证项清零。剩余三条源码级卫生项不阻塞。**

## 版本与产物

| 项 | 值 |
|---|---|
| 源码版本 | `0.16.0` / `versionCode 632` |
| 设备已装 | 0.16.0 / 632，`lastUpdateTime=2026-12-09 00:37:04`，**已重启** |
| 远端 main | `d0b4e90`（本地已 `reset --hard origin/main` 对齐） |
| APK | `/sdcard/Download/Eta/HyperPickup_0.16.0_1208-1636_api28.apk`，sha256 `a4dbdc34e39e81ae708ff2e360ed7d6a551e8fae7fd0e42b6f531581abbeeea7` |
| 签名 | `CN=Android Debug`，SHA-256 `70:11:12:FA…A8:15:A4:8F`（与 `/root/.android/debug.keystore` 同一把） |

## 已发布

| tag | Release | 资产 |
|---|---|---|
| `v0.16.0` | id=474500856 | `HyperPickup_0.16.0_1208-1636_api28.apk` 7,544,582 字节 |
| `v0.15.0` | id=474501083 | `HyperPickup_0.15.0_1208-1501_api28.apk` 7,544,582 字节 |

- https://github.com/785327156/HyperPickup/releases/tag/v0.16.0
- https://github.com/785327156/HyperPickup/releases/tag/v0.15.0

**`v0.9.7`–`v0.14.0` 八个版本已决定不补发**：0.12.1–0.13.1 是 smali 单 dex 替换交付、
`versionName` 恒显示 0.12.1，挂上 Release 反而误导；0.16.0 的 Release 说明已完整覆盖那段改动。

## 本批次做了什么

### 0.15.0 — 命中记录改走 Provider Binder

**问题**：设置页「Hook 目标」里负一屏永远显示「还没记录到这条链路的实际命中」，但组件其实正常。

**根因**：`HookHit` 要在被注入的别的进程里写命中记录（负一屏 uid 10143、电话/短信存储 uid 1001），
却直接写本 App 私有目录 `files/hook_hits.json`。那个目录 `drwx------ u0_a397` +
`app_data_file:s0:c141,c257,...`，跨应用被 Unix 权限与 SELinux 双重拦住，实测抛
`FileNotFoundException: ENOENT`。

**改法**：写入方走 `ContentResolver.call` 交给本 App 进程落盘（`TodoProvider` 新增 `hookHit` 方法）。
权限新增 `CallerPolicy.isTrustedHitReporter`，**单开一张表**放行负一屏/桌面，
不塞进短信白名单（否则「起同名包伪造短信」的口子会重开）。

**过程中修掉两个自己引入的缺陷**：
1. `isSelfUid` 原用 `ctx.getApplicationInfo().uid` 比较 —— 被注入进程里反射拿到的是**宿主自己的**
   Application，两者恒等，误判成「本进程 = 本 App」继续写私有目录。改用
   `PackageManager.getPackageUid(本模块包名)` 比对当前进程 uid。
2. 负一屏 Hook 在 `packageReady` 阶段安装，宿主 Application 还没创建，
   `currentActivity()` 返回 null，`flush()` 直接返回导致记录留在内存。加 `scheduleRetry`
   （主线程 3 秒后重试，最多 10 次）。

### 0.16.0 — 三处安全加固 + 四项界面

**安全（源码级，接静态审计结论）**：

1. `UserRules.loadForSystemProcess` 补 `scanDangerous` —— 原只 UI 校验路径调用，
   注入进程读 `user_rules.json` 是 `parseRule` + `compileRule` 直通。
   **UI 拦得住手输，拦不住直接替换那个文件**，而它在 `/data/local/tmp/pickup_sqlite/`，
   被 system_server 与负一屏读取后**在它们进程里执行**。
2. `ExtractorRules.compile` 加 `checkPatternHealth` —— `dashPattern`/`alnumPattern`
   是自由字段，同样进注入进程编译。400 字符上限 + 复用 `UserRules.DANGEROUS_PATTERNS`
   （该类字段从 `private` 放宽到包内可见）。命中即抛异常，由既有 catch 回落内置默认。
3. `enable_noti_hook` 单路径 —— `NotiHook.readFlagFile()` 读
   `/data/local/tmp/pickup_sqlite/`，而 `LauncherActivity` 读写的是
   `Repair.TARGET_DIR`（私有 `files/rt`）—— **两个不同文件**。靠 RemotePreferences 兜着
   才没暴露，Binder 一挂退回读文件则开关失效。统一到 `RuntimePaths.FLAG_FILE`。

**界面**：

- 分段切换配色跟着变：选中 `onAccent` / 未选中 `accentInk`，切段时重建分段条本身
  （原只 `setVisibility` 内容宿主，按钮配色构建时定死）。
- 规则域归并：规则库 / AI 补漏识别 / AI 本机学习移到「提取与规则 → 规则」段顶部
  「规则来源」卡。设置页保留同样三行（两处都能进）。`ruleBadgeView` 单字段改
  `ruleBadgeViews` 列表（两处徽标会互相覆盖）。
- 「Hook 目标」从「工具」摘出，降级到设置页末尾「排查」组。**没删** —— 它是唯一能看出
  「某条链路跑没跑过」的地方。
- 删「补全作用域」行（与「配置清单 → LSPosed 作用域」重复）。`scopeRowSub` 字段与
  `refreshScopeRow` 保留（`ScopeRequester` 三个回调挂着它），只摘 UI 行。

## 验证记录（全绿）

| 项 | 结果 |
|---|---|
| LSPosed 注入 | 5 个进程：`system` / `com.android.phone` / `com.android.mms` / `com.android.mms:mms_service` / `com.miui.personalassistant` |
| 通知链路 | `3-7-4412` → `status=local_only written=1` |
| hook_hits.json | `n=1` → `n=2`，重启后负一屏重新注入并成功上报 |
| 离线回归 | 7 组全绿（Extract 25 / 权威语料 213 / FullReg 20 / ChannelParity 7 / TierExclusion 32 / CallerPolicy 9 / NotiEventWindow 8） |
| 进阶模式 UI | 分段切换配色正确、规则来源三行齐全、排查组只有 Hook 目标、补全作用域已消失 |
| **简洁模式 UI** | 首页/设置跳转/切进阶/切回全部正常，无 `FATAL EXCEPTION` |
| 测试数据 | 已清理，库内 `PENDING 7 / PICKED_UP 1` 与验证前一致 |

**重要纠正**：`.todo.md` 长期写着「简洁模式未真机验证（需切视图模式，会改用户配置）」，
但实测 `pickup_ui.xml` 里 `ui_mode=simple` —— **YG 本来就一直在用简洁模式**。
不是「切过去看」，是「天天在用的模式一直没被系统验过」。

## 开发环境（本机，避免重走弯路）

```bash
cd /workspace/work/Xiaomi-HyperOs-pickup-code-grabber

./tools/build_apk.sh                 # 强制重建 + dex 符号自检
./tools/run_tests_linux.sh           # 离线回归 7 组
./tools/push_via_api.py              # 推送（git push 走 HTTPS 会挂）
./tools/make_release_016.py          # 建 Release + 传 APK（幂等）

# 装机（必须先 cp 到 /data/local/tmp，pm install 读不了 /sdcard）
cp app/build/outputs/apk/debug/app-debug.apk /data/local/tmp/hp.apk
pm install -r -d /data/local/tmp/hp.apk
```

**推送必须显式给基线**：本地 `origin/main` 引用会过期，`BASE_REF=<已知远端sha>` 才能正确算增量。
```bash
BASE_REF=d0b4e90 python3 tools/push_via_api.py
```
推送完 `timeout 60 git fetch origin main` 可能一次就通（本机时通时不通），通了就
`git reset --hard origin/main`。**注意 fetch 可能早于推送完成，拿到旧 SHA，要重试。**

## 环境坑（都已踩过，别再踩）

- **终端默认在受限 mount namespace 里**，`/data/data` 只能看到 3 个目录。
  必须 `su -M -c '...'` 才进真实 mount namespace。
- **应用私有库要用 App 自带 sqlite3 + `LD_LIBRARY_PATH`**：
  ```bash
  su -M -c 'export LD_LIBRARY_PATH=/data/data/com.github.hyperpickup/files/rt/lib; \
    /data/data/com.github.hyperpickup/files/rt/sqlite3 \
    /data/data/com.github.hyperpickup/databases/pickup_records.db "select ..."'
  ```
  不带 `LD_LIBRARY_PATH` 报 `libz.so.1 not found`。
- **sqlite3 语句里字符串必须用单引号**，双引号会被当列名报错。
- **WAL 模式**：只看 `.db` 会漏最新数据，要一起复制 `.db-wal`。
- **`/proc/1/root/data/...` 只能读不能写**（sqlite3 报 `unable to open database file`），
  写要走 `/data/data/...`。
- **查 tag 是否存在时 GitHub 返回 404 + `{"message":"Not Found"}`**，
  和真正的 API 失败长得一样。`make_release_016.py` 里有 `allow404` 分支处理。

## 剩余待办（都不阻塞）

1. **`SystemDirectWriter` 的 `sys_direct.sql` / `sys_probe.sql` 一次都没删**
   （`grep -c 'File;->delete()Z'` = 0），内容含完整 SQL。属卫生问题。
2. **`TodoWriter` 的 `killer.join` 超时分支漏 `delete`** —— `files/` 下残留 3 个
   `todo_sql_*.sql`（12-05 的测试数据，内容是 `取件码 99-9-xxxx｜菜鸟驿站｜XX小区快递驿站`）。
3. **`UserRules.loadAll()`（App 进程侧）也没过 `scanDangerous`** —— 0.16.0 只补了
   `loadForSystemProcess()`。

## 关键实现位置

| 功能 | 位置 |
|---|---|
| 命中记录上报 | `HookHit.java`（`flush`/`mergeIntoFile`/`reportViaProvider`/`scheduleRetry`）、`TodoProvider.hookHit` |
| 命中上报权限 | `CallerPolicy.isTrustedHitReporter`（`TRUSTED_HIT_REPORTERS` 单独一张表） |
| 规则危险扫描 | `UserRules.scanDangerous`、`UserRules.DANGEROUS_PATTERNS`（包内可见）、`ExtractorRules.checkPatternHealth` |
| 通知开关 | `RuntimePaths.FLAG_FILE`（唯一路径）、`NotiHook.readFlagFile`、`LauncherActivity.toggleNotiHookFlag` |
| 分段配色 | `LauncherActivity.buildExtractSegments` / `buildExtractRulesTab`（`extractSegHost`） |
| 规则来源卡 | `LauncherActivity.buildRulesTab` 顶部 |
| Hook 目标入口 | `LauncherActivity.buildSettingsTab` 的「排查」组 |
| 版本号 | `version.properties`（单一事实源） |
