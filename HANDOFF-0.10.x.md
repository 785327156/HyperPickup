# HANDOFF 0.9.7 – 0.10.4（2026-12-08 界面与交互批次）

> 接续方式：先读本文件，再读 `.todo.md`。本批次全部是**界面/交互/提取规则**改动，
> Hook 侧（system_server）代码只在 0.9.4–0.9.6 动过。

## 一句话状态

**待取列表已置顶、默认显示 10 条可折叠、按「同地址→同货架→同层→时间」排序；
手动录入区（含剪贴板识别、录入时间）在待取下方。全部真机验证通过。**

版本 `0.10.4 / 614`，装机时间 2026-12-08 12:45，设备于 13:29 重启后已跑完一轮全量回归
（离线 7 组全绿 + 真机通知链路/UI/开关双向验证通过），**回归中发现 1 个必修缺陷：
「已移除」里的「恢复」胶囊按钮点了没反应**（详见 `.todo.md` 13:45 段）。

## 本批次做了什么（8 个版本）

| 版本 | 内容 |
|---|---|
| 0.9.7 | 来源列表显示中文名（`AppLabels.displayName` 三级回退）、按名称排序（Collator）、功能按钮置顶 |
| 0.9.8 | 去掉「内置 / 手动添加」徽标 |
| 0.9.9 | 删除入口统一到开关后的文字按钮；补回「已移除（点一下恢复）」 |
| 0.10.0 | `UiKit.chipButton()` 胶囊按钮；删除改按钮；所有控件补功能说明 |
| 0.10.1 | 首页手动录入取件码（取件码/地址/录入时间/保存）+ `insertManual()` |
| 0.10.2 | 「从剪贴板识别」+ 列表显示录入时间 |
| 0.10.3 | 首页待取改用货架序（同驿站聚拢） |
| 0.10.4 | 待取置顶 + 前后 10 条折叠 + 排序优先级明确 |

## 关键实现位置

| 功能 | 位置 |
|---|---|
| 待取卡片与折叠 | `LauncherActivity.refreshPickupCard()`，常量 `PICKUP_QUERY_LIMIT=100` / `PICKUP_FOLD_AT=10` |
| 手动录入区 | `LauncherActivity.buildManualEntryCard()` |
| 剪贴板识别 | 同文件内 `pasteBtn` 的 OnClickListener，走 `PickupExtractor.extract/extractPlace` |
| 手动落库 | `PickupRepository.insertManual()`（**不能**用 `insertImported`，它要求 eventHash 非空） |
| 货架排序 | `ShelfOrder.Helper.fullComparator()`，与「全部记录」页共用 |
| 中文名解析 | `AppLabels.displayName(ctx, pkg)`：内置表 → 系统 applicationLabel → 包名末段 |
| 胶囊按钮 | `UiKit.chipButton(ctx, p, text, "danger"/"ghost")` |
| 表单输入框 | `UiKit.input(ctx, p, hint, inputType)` / `UiKit.fieldLabel()` |

## 已确认的排序语义（别再改错）

列表排序是**三级**：驿站名 → 货架/层/号（从取件码解析）→ 时间倒序。

- 驿站名来自 `place`，未识别（`—`）的排最后
- 货架/层/号由 `ShelfOrder.Key.parse(code)` 从取件码解析，**没有独立字段**
- 只有「完全同码」时才按时间

## 开发环境（本机，避免重走弯路）

```bash
# 构建（必须禁缓存，Gradle 会返回过期 dex）
cd /workspace/work/Xiaomi-HyperOs-pickup-code-grabber
./tools/build_apk.sh                  # 已封装强制重建 + dex 符号自检

# 离线回归（7 组，213 条语料）
./tools/run_tests_linux.sh

# 装机（必须先 cp 到 /data/local/tmp，pm install 读不了 /sdcard）
cp app/build/outputs/apk/debug/app-debug.apk /data/local/tmp/hp_ins.apk
chmod 644 /data/local/tmp/hp_ins.apk
pm install -r /data/local/tmp/hp_ins.apk

# 推送（git push 走 HTTPS 在本机会挂死，只能用 API）
python3 tools/push_via_api.py
git fetch origin main --force         # 推送后用这个对齐本地 origin/main
```

## 踩过的坑（本批次新增）

1. **`git push` 挂死**：本机 HTTPS 推不上去（`ls-remote` 超时），但 curl 正常。
   必须用 `tools/push_via_api.py`（GitHub Git Data API）。
2. **`git ls-tree` 会把中文路径转义**：不带 `-z` 时输出 `"docs/COOLAPK-\345\217\221..."`，
   曾把远端 9 个中文文件名写坏。已在脚本里改 `-z`（NUL 分隔原始字节）。
3. **Gradle 构建缓存会返回过期 dex**：`assembleDebug` 显示 UP-TO-DATE 但包是旧的。
   必须 `--no-build-cache --rerun-tasks`，`build_apk.sh` 已内置。
4. **`strings` 输出近 1MB，塞进 shell 变量会被截断**，导致符号误判缺失。落临时文件再 grep。
5. **中文在 dex 里是 MUTF-8**，`strings` 抓不到，校验符号要用 ASCII。
6. **App 数据目录读不到**：`dataDir=/data/user/0/...` 但实际不存在（该 ROM 有重定向），
   `run-as` 也报 `wrong owner`。要看运行时状态只能加日志，别指望直接读 SharedPreferences。
7. **依赖 App 私有数据的验证要用日志**：曾推测「自定义来源读错键」连改两版都没生效，
   最后加一行 `Log.i("PICKUPDEBUG", "EXTRA-DIAG ...")` 打印三个数据源原始值才定位。

## 尚未做（新窗口接续建议）

| 优先级 | 事项 | 说明 |
|---|---|---|
| P0 | **修「恢复」按钮点不动** | 见 `.todo.md` 2026-12-08 13:45 段：`row.setOnClickListener` 应挂到 `chipButton` 上；0.9.9 起就坏了 |
| P1 | **重启 + 全量回归** | 2026-12-08 13:29 重启后已完成一轮，结果见 `.todo.md`（含 1 个新缺陷） |
| P1 | **发版** | 0.9.7–0.10.4 均未打 tag / Release（只有 0.9.4–0.9.6 发过） |
| P2 | 待取列表分组标题 | 现在同驿站只是"挨着"，没有视觉分组头。「全部记录」页有分组头，首页可考虑搬过来 |
| P2 | 折叠状态记忆 | 当前每次进首页都回到折叠；若用户常用展开可考虑记忆 |
| P3 | 手动录入的编辑能力 | 现在只能录入/删除，不能改码或改时间 |

## 已有的规范文档（改代码前建议先看）

- `docs/19-portability.md` — 不许写死任何机器路径，SDK 从 `TestPaths` 取
- `docs/20-rule-maintenance.md` — 改提取规则的单源结构、判定分层、语料规范

## 工作流提醒

- 构建只在用户明确说「开始编译」后触发（本批次按用户消息逐版本构建，符合要求）
- 提取规则改动必须：改 `rules/rules.json` 单一来源 + 补 `test/sms-cases.txt` 语料 + 跑全量
- 反例必须用真实原文，不能靠模板拼（曾用模板拼出「取件码 284」误判为 bug）
