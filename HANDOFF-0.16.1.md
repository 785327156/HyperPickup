# HANDOFF 0.16.1（2026-12-09 临时文件卫生 + 一条旧通道退役）

> 接续方式：**先读本文件**，需要细节再读 `.todo.md` 顶部「当前状态」。
> `.todo.md` 已 1500+ 行，历史条目不要通读。
>
> 上一份接续文档是 `HANDOFF-0.16.x.md`（0.15.0–0.16.0 批次）。

## 一句话状态

**0.16.1 / 633 已发版、已装机、已重启前验证。工作树干净，远端 `main` = `1a065cc`。
所有待办清零。`v0.9.7`–`v0.14.0` 仍不补发。**

## 版本与产物

| 项 | 值 |
|---|---|
| 源码版本 | `0.16.1` / `versionCode 633` |
| 设备已装 | 0.16.1 / 633，`lastUpdateTime=2026-12-09 10:14:26` |
| 远端 main | `1a065cc`（本地已 `reset --hard origin/main` 对齐，内容零差异） |
| APK | `/sdcard/Download/Eta/HyperPickup_0.16.1_1209-0214_api28.apk`，7,540,486 字节 |
| sha256 | `36c45b228ac367935847c6545932161f4b0fcc42f3f1e72b3e12c0ecda40c8a5` |
| 签名 | `CN=Android Debug`（与之前同一把） |

## 已发布

| tag | Release | 资产 |
|---|---|---|
| `v0.16.1` | id=474589036 | `HyperPickup_0.16.1_1209-0214_api28.apk` 7,540,486 字节，`state=uploaded` |
| `v0.16.0` | id=474500856 | 7,544,582 字节 |
| `v0.15.0` | id=474501083 | 7,544,582 字节 |

- https://github.com/785327156/HyperPickup/releases/tag/v0.16.1

## 本批次做了什么

### 1. 安全：App 进程侧补正则体检

0.16.0 只补了 `loadForSystemProcess()`（注入进程）。但 App 自己也是执行方：
`PickupExtractor.loadUserRulesInternal()` 读到的规则直接进 `tryMatch`，
规则列表的「测试」按钮同样在本进程跑。

`loadAll()` 现在逐条扫 `scanDangerous`，命中则 `compiledOk=false` + 记 `dangerReason`。

**关键取舍（想清楚再改）**：**不把条目从返回值里剔除**。`loadAll()` 有 6 处调用方，
其中 `UserRulesActivity` 靠它渲染列表；静默剔除 → 用户看不到 → 永远删不掉，比不检查更糟。
置 `compiledOk=false` 后 `tryMatch`（`!r.compiledOk` 就 continue）与
`syncToSystemProcess`（`r.enabled && r.compiledOk`）都会自动跳过，两个方向都生效。

### 2. 卫生：临时 SQL 用完即删

| 文件 | 位置 | 改法 |
|---|---|---|
| `sys_direct.sql` / `sys_probe.sql` | `SystemDirectWriter`（已删） | — |
| `lsp_schema.sql` / `lsp_query.sql` | `Repair.lsposedStatus` | 拆 `lsposedStatusInner` + 包装层 `finally` 删（覆盖 6 处提前 return） |
| `todo_sql_*.sql` | `TodoWriter.runSqlForPath` | **delete 本来就有**，新增启动清扫 |

### 3. 卫生：启动清扫

`HouseKeeping.sweepTempSql(Context)`，挂两处：`LauncherActivity.onCreate`、
`TodoProvider.onCreate`（覆盖「只被短信冷启动、没点开图标」路径）。

**为什么需要**：`TodoWriter` 的 `finally { sqlFile.delete(); }` 从 `4218dc0` 起就在，
逻辑没错。但设备上残留 3 个 12-05 的 `todo_sql_*.sql`，mtime **全在 finally 落地之后**
—— 根因是**进程被强杀**，finally 没机会执行。所以对策是启动清扫，不是补 delete。
（`.todo.md` 与 `HANDOFF-0.16.x.md` 里「killer.join 超时分支漏 delete」那条记录是错的。）

### 4. 退役：删除 `SystemDirectWriter` 整条通道

**这是本轮最有价值的发现。** 该通道设计上假设「su 能解决一切」，实测三层都不成立：

1. **注入进程不能 exec `sh`**：`u:r:radio:s0` 对 `shell_exec` / `toolbox_exec` 的
   `entrypoint` 被拒。代码用 `exec({"sh","-c",cmd})` 套壳 → 壳起不来 → 五个 su 路径
   全 `exit=127 inaccessible or not found`。**日志伪装成「su 没授权」，实际是壳没跑起来。**
2. **`su` 只提权、不切换 SELinux 域**：
   ```
   runcon u:r:radio:s0 /system/bin/su -c "cat /proc/self/attr/current"
   → u:r:radio:s0        （不是 u:r:ksu:s0）
   ```
   拿到 uid=0 依然读不了 `/data/user/0/com.miui.notes/databases/todo.db`。
3. **`sqlite3` 在 App 私有目录**（`app_data_file`），`radio` 域 `entrypoint` 被拒。

三层都要靠开放权限硬解，代价是给电话进程任意 App 私有文件的执行权，不值得。

**旁证**：该功能的设置页 UI 行早在 0.8.1 就被 `updateSdwDisplay()` 设为 `GONE`
并强制关掉开关，注释写着「仅非小米环境需要；本分支只服务 HyperOS／MIUI，直接隐藏并关掉」
—— 等于已经废弃半年，只是类还留着。

**替代方案（实测有效）**：App 被系统回收后，**一次 `ContentResolver.call` 就能拉起它**：

```
am force-stop → 进程数 0
发短信 → PROVIDER-CALL 正常 → EVENT dispatched (provider), rc=0
PROVIDER-CALL: 仅记入内部记录 [7-2-9901]
```

已改为 Provider 失败重试（`PROVIDER_ATTEMPTS=3`，间隔 800ms）。
唯一唤不醒的是用户手动冻结 / `disable-user` —— 那时尊重用户意图、不绕过才对。

### 5. 附带：KSU sepolicy 模块建了又删

中途为了让 `radio` 域读到同步目录，建过 `hyperpickup_sync_policy` 模块
（`allow radio shell_data_file dir search` + `pickup_sync_file` 标签，两层缺一不可）。
它确实让 `SYS-WRITE enabled` 从 false 变 true，但第 2、3 层障碍绕不过，
随 `SystemDirectWriter` 一起作废。**已 `ksud module uninstall`，
`modules_update` 副本已清，目录标签已恢复 `shell_data_file`。重启后模块目录会真正消失。**

## 验证记录

| 项 | 结果 |
|---|---|
| Gradle `compileDebugJavaWithJavac` | BUILD SUCCESSFUL（删除 `SystemDirectWriter` 后） |
| 离线回归 7 组 | 全绿（Extract 25 / 语料 213+16 / FullReg 20 / ChannelParity 7 / TierExclusion 32 / CallerPolicy 9 / NotiEventWindow 8） |
| dex 符号 | `HouseKeeping` / `sweepTempSql` / `dangerReason` / `PROVIDER_ATTEMPTS` 全在 |
| 启动清扫 | `HouseKeeping: swept 3 stale temp sql file(s)`，12-05 那 3 个已清 |
| `lsp_*.sql` | 受控实验：手动造两个文件，进「配置清单」后均被清 |
| `loadAll` 体检 | 受控实验：注入危险规则 + 正常对照 → 危险规则被拦但仍留在列表并标 `⚠ 正则有风险`，对照无标记，条数不变 |
| Provider 重试 | force-stop 后发短信，进程重建、`rc=0`、取件码正常写入 |
| 装机 | 0.16.1/633，`lastUpdateTime=2026-12-09 10:14:26` |

**测试数据已全部清理**：`pickup_records`=8（基线）、测试短信 0 条、
`ui_mode=simple`、App `files/` 无 `.sql` 残留。

## 开发环境

```bash
cd /workspace/work/Xiaomi-HyperOs-pickup-code-grabber

./tools/build_apk.sh                    # 强制重建 + dex 符号自检
./tools/run_tests_linux.sh              # 离线回归 7 组
BASE_REF=<远端sha> python3 tools/push_via_api.py   # 推送（git push 走 HTTPS 会挂）
python3 tools/make_release_0161.py      # 建 Release + 传 APK（幂等）

# 装机（必须先 cp 到 /data/local/tmp，pm install 读不了 /sdcard）
cp app/build/outputs/apk/debug/app-debug.apk /data/local/tmp/hp.apk
pm install -r -d /data/local/tmp/hp.apk
```

**推送必须显式给 `BASE_REF`**（本地 `origin/main` 会过期）。推完 API 会重建提交，
SHA 与本地不同，要 `git fetch && git reset --hard origin/main`。

## 环境坑（都已踩过）

- **终端默认在受限 mount namespace**：`/data/data` 只见 3 个目录，必须 `su -M -c '...'`
- **App 私有库要 `LD_LIBRARY_PATH` + 自带 sqlite3**：
  ```bash
  su -M -c 'export LD_LIBRARY_PATH=/data/data/com.github.hyperpickup/files/rt/lib; \
    /data/data/com.github.hyperpickup/files/rt/sqlite3 \
    /data/data/com.github.hyperpickup/databases/pickup_records.db "select ..."'
  ```
- **sqlite3 语句字符串必须单引号**，双引号会被当列名
- **WAL 模式**：只看 `.db` 会漏最新数据，要连 `.db-wal` 一起复制
- **`/proc/1/root/data/...` 只读**，写要走 `/data/data/...`
- **查 tag 不存在时 GitHub 返回 404 + `{"message":"Not Found"}`**，和 API 失败长得一样，
  脚本里要 `allow404` 分支
- **`/data/local/tmp/pickup_sqlite` 是 0777**（`ProcessSync.ensureSyncDirWritable` 里
  `chmod 0777` 是有意为之：目录属主 root、App UID 在 other 段，0771 会 EACCES）。
  **不要试图收紧**，`ProcessSync.java:186` 的注释是前人踩坑写的。
- **`ksud module install` 要 zip**，设备上没有 `zip` 命令，在 linux 端用 python 打包

## 剩余待办

**无。** 三项源码级卫生项已全部完成，`v0.16.1` 已发。

若以后要重新考虑「App 被冻结时也能抓」：唯一可行方向是让用户别冻结
（或引导把 App 加进电池优化白名单），不要再用 su 直写 —— 见上面第 4 节的三层障碍。
