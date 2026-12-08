# HyperPickup 0.9.4 发版记录（2026-12-08）

## 状态：已发布

| 项 | 值 |
|---|---|
| 版本 | `0.9.4` / 604 |
| 远端 | `3b5a78d4a5`（tag `v0.9.4`） |
| Release | https://github.com/785327156/HyperPickup/releases/tag/v0.9.4 |
| APK | `HyperPickup_0.9.4_1208-0019_api28.apk`，7,499,498 B |
| sha256 | `ca092f8c3034843b1a0b5fb21043a9ec0758a54b3effdca762b0870bad69f926` |
| 装机 | 已装 604，lastUpdate 2026-12-08 08:19:11 |

## 本版解决的问题

### 1. 通知取件「界面开着、实际不工作」（主因）

四个层层叠加的根因，全部经真机日志与 dmesg 实证：

| # | 根因 | 现象 |
|---|---|---|
| 1 | `ExceptionMode.PROTECTIVE` 吞掉 `proceed()` 之后的逻辑 | 回调 0 次，日志空白 |
| 2 | 热重载后 `NotiHook.modernRuntime` 未重绑 | RemotePreferences 读到陈旧值（恒 `"0"`） |
| 3 | `ModernHookRuntime.handles` 是实例字段 | 替换 Hook 空转（替换数=0 / 框架侧=4） |
| 4 | 总开关依赖被 SELinux 拒绝的文件 | 恒判关闭（`avc: denied { open }`） |

### 2. 提取器漏判（离线回归抓到，之前无人知晓）

`isExcludedToken` 取尾词用 `substring(end, end+4)` 直接 `startsWith`，
数字与量词之间有空格时整条排除静默失效：

- `请到 3 号柜 284 号格口取件` → 误取 `284`
- `取件码服务费 500 元，请在线支付` → 误取 `500`

规律：**有真码时排除逻辑正常**（锚点让窗口与规则对象到位），
只有「纯噪声、无锚点」时 TierD 会把噪声当结果——所以 100 条既有语料一条都没测出来。

## 结构性改进

- **`HookState`**：跨热重载状态唯一所有者，`rebind()` 是唯一更新 api 的入口
- **`HookLog`**：裸写系统日志，诊断不再依赖被诊断对象
- **`tools/hp_test/e2e_noti.sh`**：端到端断言，一条命令替代 15 分钟手工验证
- **`tools/build_apk.sh`**：构建 + dex 符号自检（构建缓存曾两次返回过期 dex）
- **`tools/run_tests_linux.sh`**：离线回归 6 组（Extract 22 / FullReg 20 / ChannelParity 7
  / TierExclusion 32 / CallerPolicy 9 / NotiEventWindow 8）
- **`tools/push_via_api.py`**：git 传输层不通时用 GitHub API 推送
- **`tools/make_release_094.py`**：API 建 Release + 传资产

## 踩过的坑（重要，避免重走）

1. **`[RAW]` 日志在 logcat，不在 LSPosed modules 日志**。两条通道都要看。
2. **Gradle 构建缓存会返回过期 dex**。必须 `--no-build-cache --rerun-tasks`，
   并解包 dex 校验符号。
3. **`strings` 输出近 1MB，塞进 shell 变量会被截断**，导致符号误判缺失。落临时文件。
4. **中文在 dex 里是 MUTF-8**，`strings` 抓不到，用 ASCII 符号做版本标记。
5. **`pm install` 读不了 `/sdcard`**（system_server 无 fuse 权限），先 cp 到 `/data/local/tmp`。
6. **e2e 脚本曾只会拼模板正文**，用 `--code 284` 测「格口号反例」时实际发出的是
   「取件码 284」——合法取件码当然会被提取，于是误判成「修复没生效」，白排查一轮。
   反例必须用 `--body` 传真实原文。
7. **git push 走 HTTPS 在这台机器上会挂死**（curl 正常），改用 API 推送。
   删除文件的 tree 条目不能写 `sha: null`（BadObjectState），也不能省略 sha
   （Must supply either tree.sha or tree.content）——唯一可靠做法是不用 `base_tree`，
   每步提交用完整 tree。

## 待办（下一版本）

- [ ] 配置「快照 + 信令」两段式：RemotePreferences 管正确性，信令管时效性
- [ ] 补 `sms-cases.txt` 的「数字与量词间带空格」语料，锁住本次修复
- [ ] 把 `rawLog` 残留调用点统一到 `HookLog`（现仅异常路径使用）