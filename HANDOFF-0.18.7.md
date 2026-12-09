# HANDOFF 0.18.7（2026-12-09 深夜 · 负一屏适配攻坚，未完待续）

> 接续方式：**先读本文件**。上一份是 `HANDOFF-0.16.1.md`。
> `.todo.md` 顶部「当前状态」+ 底部「0.18.7」系列条目是细节事实源。

## 一句话状态

**负一屏适配大突破：详情页闪退已修通、预览成功展示。剩最后一步——点「添加到负一屏」无反应，
根因已定位到字节码级，修法已明确但【尚未实现】。工作树有 7 个未提交改动，版本 0.18.7/643，
最新构建 `1209-1443`（不含下一步修法）。**

## 已修通（本轮成果）

1. **详情页闪退（ANR 白屏的后续）** — 根因 `PickerDetailFragment.updateShow` 渲染我们注入的
   wrapper 时 `getAppIcon().length()` NPE（appIcon 为 null）→ PA 进程崩溃循环。
   修法：新增 `installWrapperNullGuardModern`，**按返回类型自适应兜底**（不写死字段名），
   遍历 `PickerDetailResponseWrapper` 全部无参 getter，null 时按类型补默认值：
   String→""、装箱数→0、List→空列表；Drawable/bean 保持 null。跨 PA 版本自适应。
2. **`autoMarkMissed` 主线程访问 DB** — 原在主线程调 `autoMarkMissedSync()` 抛
   `IllegalStateException`（被兜住不崩，但超时标记一直不生效）。新增 `autoMarkMissedAsync(Runnable)`
   走 `io` 单线程执行器，两个调用点（LauncherActivity/PickupListActivity）改后台异步，
   保持"先标记后查询"顺序。
3. **适配日志系统大升级** — `logErr(msg,t)`（展开完整 cause 堆栈，WARN+双写落盘）替换全部
   吞 cause 的 catch；`crashSection`+`lastFatalBlock` 抓完整 FATAL（按 FATAL EXCEPTION 切块，
   不再被 tail 截掉头部）；install 日志加模块自身版本 `moduleVersionSuffix`。

## 【下一步 · 待实现】点「添加到负一屏」无反应

### 现象
12 Pro（智能助理 25.30.81-05202100）实测：详情页预览成功展示（`detail wrapper preset ->
success fast path`），但点「添加到负一屏」按钮**毫无反应**。

### 真因（已用 12 Pro APK 字节码定位，非推测）
- 展示读的是 `PickerDetailViewModel.mPickerDetailData`（wrapper）——我们注入了 → 预览出来。
- 点添加走 `PickerDetailFragment.processWidgetAdd(position)` →
  `PickerDetailViewModel.getDragItemInfo(position)` → 从 **`mDataList:ArrayList<PickerDetailResponse>`**
  按 position 取 → `PickerDetailUtil.getAddTargetItemInfo(response)` 转 ItemInfo。
- **我们只注入了 `mPickerDetailData`，从没填 `mDataList`**。`mDataList` 只在 ViewModel
  构造器里被 `new ArrayList()` 成空列表，之后正常流程由网络数据填充。我们绕过了网络，
  所以它是空的 → `getDragItemInfo` 取出 null → `processWidgetAdd` 里 `if-eqz v0, :cond_10f`
  静默跳走 → 点了没反应。
- 已确认 `getAddTargetItemInfo`：只要 Response 的 `implType==1` 且 `widgetImplInfo` 非空
  就能正常转 ItemInfo。**我们 `buildDetailResponse` 构造的 Response 这两个字段都对**
  （implType 走 originStyle、widget 已设），所以填进 mDataList 就能加。

### 修法（明确，待实现）
在 `installDetailHookModern` 的 `getPickerDetailList` hook 体里，preset `mPickerDetailData`
（约 380–387 行）的**同一处**，同时把我们的 responses 填进 ViewModel 的 `mDataList`：
1. 反射取 `mDataList` 字段（`PickerDetailViewModel.mDataList`，类型 `ArrayList`，**final 但可反射写**）。
2. 拿到我们 `buildDetailWrapper` 里构造的那批 `PickerDetailResponse`（注意：`buildDetailWrapper`
   当前把 responses 包进 wrapper 返回，responses 本身没暴露——需改成同时返回/传出 responses 列表，
   或在 hook 里单独再构造一份 responses）。
3. `mDataList` 是空 ArrayList，直接 `clear()` 后 `addAll(responses)`（或反射 set 一个新 list）。
4. 这样 `getDragItemInfo(0)` 就能取到我们的 Response → 转 ItemInfo → addWidgetOrMaMl 走通。

### 关键实现位置
| 功能 | 位置 |
|---|---|
| detail hook / preset wrapper | `ModernNegativeScreenHook.installDetailHookModern`（约 341–395 行） |
| 构造 wrapper（内含 responses） | `ModernNegativeScreenHook.buildDetailWrapper`（约 750 行起） |
| 构造单个 Response | `ModernNegativeScreenHook.buildDetailResponse`（originStyle 1/2/4 三档） |
| null-guard（防闪退） | `ModernNegativeScreenHook.installWrapperNullGuardModern` + `nullDefaultFor` |
| autoMarkMissed 后台化 | `PickupRepository.autoMarkMissedAsync`；调用点 LauncherActivity/PickupListActivity |

### 12 Pro APK 分析产物（已存盘，可复用）
- `pa12pro.apk`（linux `/workspace/pa12pro.apk`）= 12 Pro 智能助理 25.30.81，**与 12 Pro 实测一致**。
- 反汇编：`/workspace/pa12_smali/`（classes.dex）。关键类：
  - `PickerDetailFragment.smali`：`updateShow`（15820 行，读 5 个 getter）、`processWidgetAdd`（8903 行）
  - `PickerDetailViewModel.smali`：`getDragItemInfo`（读 mDataList）、`mDataList` 字段（53 行，构造器 158 行赋空）
  - `PickerDetailResponseWrapper.smali`：21 个构造器，`getAppIcon` 直接返回 appIcon 字段
  - `PickerDetailUtil.smali`：`getAddTargetItemInfo`（Response→ItemInfo，需 implType==1 + widgetImplInfo）
- 本机 PA 是 25.41.91（`/workspace/pa_base.apk`、`pa_smali/`、`pa_smali2/`），**与 12 Pro 不同版本**，
  但 updateShow/添加流程同构，崩点一致。

## 开发环境（避免重走弯路）
```bash
cd /workspace/work/Xiaomi-HyperOs-pickup-code-grabber
./tools/build_apk.sh          # 构建 + dex 符号自检，导出 /sdcard/Download/Eta/
./tools/run_tests_linux.sh    # 离线回归 9 组
# 装机：先 cp 到 /data/local/tmp（pm install 读不了 /sdcard）
cp app/build/outputs/apk/debug/app-debug.apk /data/local/tmp/hp.apk && pm install -r -d /data/local/tmp/hp.apk
# 改动 PA 相关后必须 force-stop 智能助理让它重新注入：
am force-stop com.miui.personalassistant
```
- 推送：`sync_tree_to_remote.py`（git push 走 HTTPS 会挂，详见 HANDOFF-0.16.1.md 环境坑）。
- 发版：`make_release_0161.py`（幂等）。
- **编译前自动巡检日志系统**：已建定时任务 `编译前自动完善适配日志系统`
  （id `40e977a2`，每 7 天 + 可手动触发），会补吞异常/静默 catch/诊断钩子。

## 未提交改动（7 个文件，工作树）
`.todo.md`、`LauncherActivity.java`、`ModernNegativeScreenHook.java`、`NegativeScreenLogPack.java`、
`PickupListActivity.java`、`PickupRepository.java`、`version.properties`（0.18.7/643）。
HEAD = `0dd59c7`（0.18.6）。**全部未 commit、未 push、未发版。**

## 验收清单（下一步做完应达成）
- [ ] 点「添加到负一屏」有反应，组件真正加进负一屏
- [ ] diag 自检「负一屏已有实例」> 0、「宿主绑定」OK
- [ ] 日志无 `FATAL EXCEPTION`、无 `autoMarkMissed failed ... main thread`
- [ ] 离线回归 9 组全绿
- [ ] 通过后 commit + push + 发版 v0.18.7

## 环境坑（都已踩过）
- 终端默认受限 mount namespace，`/data/data` 只见 3 目录，必须 `su -M -c`。
- App 私有库要 `LD_LIBRARY_PATH=<pkg>/files/rt/lib` + 自带 sqlite3；sqlite3 字符串用单引号；WAL 连 `.db-wal` 一起。
- `/data/local/tmp/pickup_sqlite` 是 0777（有意为之，勿收紧）。
- 查 tag 不存在 GitHub 返回 404 + `{"message":"Not Found"}`，和 API 失败长得一样。
