#!/usr/bin/env python3
"""给 HyperPickup 补发 0.8.1–0.8.6 的 Release。

tag 已经用 git 打好并推上去了，这里只负责建 Release 和（可选的）上传 APK 资产。
用法：
  python3 tools/make_releases_08x.py --dry-run
  python3 tools/make_releases_08x.py            # 只建 Release，不上传资产
  python3 tools/make_releases_08x.py --upload   # 只给 0.8.6 上传 APK（其它版本本地没有产物）
"""
import json
import subprocess
import sys
import time
import urllib.parse
from pathlib import Path

REPO = "785327156/HyperPickup"
CRED = Path("/root/.git-credentials")

RELEASES = [
    {
        "tag": "v0.8.1",
        "name": "v0.8.1 · Modern Xposed API 102 迁移",
        "body": """把模块整体切到 libxposed Modern API 102，并只保留小米路径。

- 全量迁移到 Modern API 102（`XposedModule` 生命周期 + `intercept`），移除 legacy `de.robv.android.xposed` 依赖与 `assets/xposed_init`。
- 新增 `ApkVersion`：智能助手进程 Application 还没建好时，直读 `base.apk` 的 Manifest 取版本，恢复「已实测基线」判定。
- 移除荣耀、ColorOS、Pixel、vivo、三星等非小米适配代码，短信与待办只走小米路径。
- `tools/verify_xposed_packaging.sh` 全绿：Modern API 102 打包面完整、APK 内无 de.robv 类。

**版本** 0.8.1 / 528。""",
    },
    {
        "tag": "v0.8.2",
        "name": "v0.8.2 · 只留小米路径、规则库入口去重",
        "body": """- 删除 Honor / HonorSql / HonorWriter、ColorOs / ModernColorOsProviderWake、ArchiveClassProbe（-1944 行）；`NotesBackend` 只保留 xiaomi 后端，相关分支、权限与作用域一并清理。
- 规则页去掉重复的「规则库」入口，规则检查与长按强更只保留「设置 → 工具 → 规则库」。

**版本** 0.8.2 / 538。""",
    },
    {
        "tag": "v0.8.3",
        "name": "v0.8.3 · 规则库检查反馈可见",
        "body": """- 「设置 → 工具 → 规则库」检查全程可见：开始检查、已更新 / 已是最新 / 校验未过 / 网络不可用都有 Toast；8 秒节流命中时提示「请 N 秒后再试」，不再静默无反应。

**版本** 0.8.3 / 539。""",
    },
    {
        "tag": "v0.8.4",
        "name": "v0.8.4 · 负一屏预览图不再拉伸",
        "body": """- 预览图改为按实际小组件布局渲染：`WidgetPreviewExport` 用 `widget_pickup_v4` inflate 成普通 View 树、填示例数据后 measure/layout/draw 成 Bitmap，按实测 dp 出 4x2=359×188、2x2=188×188、4x4=359×360 三张。
- 旧预览图是设计稿导出的静态 PNG，生成环境缺中文字形（全是方块），比例 2.184 也与实测卡片 359×188dp（≈1.91）不符。
- PA `PickerItemContainer.showPreviewImage` 的两处 `setScaleType(FIT_XY)` 改为 `FIT_CENTER`，图片等比显示不再被拉变形。
- 注意：PA 侧 Glide 按 URL 缓存，以后换预览图内容必须换资源名（v4 → v5）。

**版本** 0.8.4 / 540。""",
    },
    {
        "tag": "v0.8.5",
        "name": "v0.8.5 · 体检误报与 LSPosed 直达",
        "body": """- 修「LSPosed 注入」误报：原判据只看「本应用进程有没有被注入」，而本应用不在作用域内（模块只需注入 system / 电话 / 短信 / 负一屏 / 桌面），配置完全正确时也一直红着。改为三重佐证，任一为真即通过：本进程内存标记 / 标记文件 → LSPosed 配置库 modules_state.enabled + 必需作用域齐全 → LSPosed 日志里的实际注入记录。
- 新增 `LsposedEntry`：体检结果页主按钮改为「去 LSPosed 配置」，直接打开 LSPosed 并带上 module_package_name extra。
- 说明：反编译 org.lsposed.manager 2.2.2 确认管理器没有对外暴露「打开某个模块」的 deep link，外部无法一步直达详情页。

**版本** 0.8.5 / 550。""",
    },
    {
        "tag": "v0.8.6",
        "name": "v0.8.6 · 补全作用域走官方通道",
        "body": """设置 → 工具新增「补全作用域」：经 LSPosed 官方 service 通道补缺失的作用域，不用 root、不写框架配置库、不用打开 LSPosed。

- 新增 `ScopeRequester`：经 `content://com.github.hyperpickup.XposedService` 的 `SendBinder` 拿到框架侧 `IXposedService`，用 `requestScope` 只补缺失项，不整表覆盖。
- 依赖 `io.github.libxposed:service:102.0.0`（AAR 自带 `XposedProvider`，authorities 合并为 `com.github.hyperpickup.XposedService`）；`compileSdk` 34→37（`targetSdk` 仍 34）。
- 设置页那行副标题实时显示通道状态：未连接 / 已连接（框架名 + API）/ 缺 N 项 / 已齐全；点击二次确认后才向框架请求。
- 修两处自测暴露的问题：副标题 `setTag(String)` 强转 TextView 导致启动崩溃；连接状态放在 Activity 实例而 helper 不缓存服务，重建后误报未连接（改进程级静态 + 连接回调 + onResume 补刷）。

**实测**：`removeScope(com.android.phone)` 后界面显示「缺 1 项」，点补全后 logcat `scope approved: [com.android.phone]`，链路端到端可用。

**版本** 0.8.6 / 560。""",
        "asset": "/workspace/pickup-hp086f.apk",
        "asset_name": "HyperPickup_0.8.6_1207-libxposed-service_api28.apk",
    },
]


def api(method, path, payload=None, tries=8):
    token = CRED.read_text().strip().split("//")[1].split("@")[0].split(":")[1]
    cmd = ["curl", "-sS", "--max-time", "90", "-X", method,
           "-H", f"Authorization: Bearer {token}",
           "-H", "Accept: application/vnd.github+json"]
    if payload is not None:
        cmd += ["-H", "Content-Type: application/json", "-d", "@-"]
    cmd.append(f"https://api.github.com{path}")
    last = ""
    for i in range(tries):
        data = json.dumps(payload) if payload is not None else None
        r = subprocess.run(cmd, input=data, capture_output=True, text=True)
        last = r.stdout or r.stderr
        try:
            d = json.loads(r.stdout, strict=False)
        except Exception:
            time.sleep(3 + i * 2)
            continue
        if isinstance(d, dict) and "message" in d and "id" not in d and "sha" not in d:
            low = str(d).lower()
            # 404 = 还没建过这个 Release，属于正常情况，直接返回给调用方判断
            if "not found" in low:
                return None
            if "already_exists" in low or "validation failed" in low:
                return d
            time.sleep(4 + i * 3)
            continue
        return d
    raise RuntimeError(f"{path}: {last[:300]}")


def main():
    dry = "--dry-run" in sys.argv
    upload = "--upload" in sys.argv
    for rel in RELEASES:
        tag = rel["tag"]
        if dry:
            print(f"[dry-run] {tag} -> {rel['name']} ({len(rel['body'])} 字)")
            continue
        existing = api("GET", f"/repos/{REPO}/releases/tags/{tag}")
        if isinstance(existing, dict) and existing.get("id"):
            print(f"{tag} 已存在：{existing.get('html_url')}")
            continue
        created = api("POST", f"/repos/{REPO}/releases", {
            "tag_name": tag,
            "name": rel["name"],
            "body": rel["body"],
            "draft": False,
            "prerelease": False,
        })
        rid = created.get("id")
        print(f"{tag} -> {created.get('html_url') or json.dumps(created)[:200]}")
        asset = rel.get("asset")
        if upload and rid and asset:
            token = CRED.read_text().strip().split("//")[1].split("@")[0].split(":")[1]
            up = created["upload_url"].split("{")[0] + "?name=" + urllib.parse.quote(rel["asset_name"])
            r = subprocess.run(["curl", "-sS", "--max-time", "900", "-X", "POST",
                                "-H", f"Authorization: Bearer {token}",
                                "-H", "Content-Type: application/octet-stream",
                                "--data-binary", "@" + asset, up],
                               capture_output=True, text=True)
            a = json.loads(r.stdout)
            print("  asset", a.get("name"), a.get("size"), a.get("state"))
    return 0


if __name__ == "__main__":
    sys.exit(main())
