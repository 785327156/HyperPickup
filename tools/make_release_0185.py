#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""创建 v0.18.5 Release 并上传 APK（涵盖 0.18.4 + 0.18.5，幂等）。"""
import hashlib
import json
import os
import subprocess
import sys
import time

REPO = "785327156/HyperPickup"
TOKEN = open("/root/.git-credentials").read().strip()
TOKEN = TOKEN.split("//")[1].split("@")[0].split(":")[1]
API = "https://api.github.com"
TAG = "v0.18.5"
APK = "/workspace/mounts/Eta/HyperPickup_0.18.5_1209-0837_api28.apk"

H = ["-H", "Authorization: Bearer " + TOKEN,
     "-H", "Accept: application/vnd.github+json"]


def curl(args, data=None, tries=6):
    cmd = ["curl", "-sS", "--max-time", "240"] + args
    if data is not None:
        cmd += ["-d", "@-"]
    for i in range(tries):
        r = subprocess.run(cmd, input=data, capture_output=True, text=True)
        try:
            d = json.loads(r.stdout, strict=False)
        except Exception:
            time.sleep(3 + i * 2)
            continue
        if isinstance(d, dict) and d.get("message") == "Not Found":
            return None
        if isinstance(d, dict) and "message" in d and "id" not in d \
                and "browser_download_url" not in d:
            print("  retry:", d["message"][:90])
            time.sleep(3 + i * 2)
            continue
        return d
    return {"error": r.stdout[:300] or r.stderr[:300]}


BODY = """## 本版重点

**把「系统桌面」从 LSPosed 作用域推荐里拿掉** —— 它在本机从来取不到数据。

本版合并 0.18.4 / 0.18.5 两个提交，只做这一件事，不动任何抓取逻辑。

### 为什么要去掉

「系统桌面」（`com.miui.home`）这个作用域的唯一用途，是读组件在桌面上的
真实像素矩形、让预览做到 1:1。但实测它从未生效：

| 检查项 | 结果 |
|---|---|
| LSPosed 里是否勾选 | 勾着（`stateOn` 里 `com.miui.home=true`） |
| 模块日志是否有该进程 | **一次都没有**（只有 system / phone / mms / personalassistant） |
| 桌面私有目录的探针输出 | **不存在** |
| 无障碍替代通道的输出 | **不存在** |

代码里为此另外写过一条无障碍通道（`WidgetA11yService`），类注释本身就写着
「LSPosed 在本机（HyperOS + LSPosed 2.2.1）不向 `com.miui.home` 加载模块」——
也就是说，这条路当年就是为绕开桌面注入失败才写的，现在同样没有产出。

取不到时预览本来就会退回「格子 = 屏幕宽 ÷ 列数」换算，误差 1~2px。
既然从来没有取到过，留在推荐清单里只会让人以为必须勾、勾了又没效果。

### 改了什么

- `HookTargets` 内置目标从 6 项减到 5 项，移除 `com.miui.home`
- 连带：不再向 LSPosed 请求这个作用域、不再把它算进「配置清单」的缺项校验、
  设置页「Hook 目标」不再显示这一行
- **代码路径全部保留**：`isLauncherModern()` / `LauncherProbe` / `WidgetA11yService`
  都没动。若某个 ROM 上桌面注入能生效，仍可通过「自定义 Hook 目标」手动加回

### 实测

装机后「Hook 目标」弹窗从 6 行变 5 行：

```
系统框架          已就绪 · 未触发过
电话（Telephony）  已生效 · 2 小时前
短信 App          已就绪 · 未触发过
短信存储          已生效 · 2 小时前
负一屏（智能助手）  已生效 · 2 小时前
```

副标题同步从「6 项开启」变为「5 项开启」。

### 你这边需要做一件事

App 已不再推荐它，但 LSPosed 里**已经勾上的旧项不会自动消失** ——
那个勾在 LSPosed 自己的配置库里。请手动去
**LSPosed → 模块 → 取件码助手 → 作用域**，把「系统桌面」取消勾选。

取消后不需要重启（桌面进程本来就没注入过）。

### 顺带

README 的作用域说明也重写了：原来写「必勾 4 项」，与代码语义对不上
（代码里 `essential=true` 的只有「系统框架」和「电话」两项）。
现在按实测证据分三级，逐项写清它实际负责什么。

### 安装说明

- 需要已安装 LSPosed，作用域勾「系统框架」+「电话」（建议再加「短信」和「电话和短信存储」）
- 本版未改动注入侧逻辑，**无需重启**
- 桌面已有的旧组件不会自动重建界面，显示错乱时先长按移除再重新添加

---

校验：`__SHA__`
"""


def sha(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for b in iter(lambda: f.read(1 << 20), b""):
            h.update(b)
    return h.hexdigest()


def main():
    if not os.path.exists(APK):
        print("FAIL: 找不到 APK", APK)
        return 1

    print("=== " + TAG + " ===")
    ex = curl(H + [API + "/repos/%s/releases/tags/%s" % (REPO, TAG)])
    if isinstance(ex, dict) and ex.get("id"):
        print("  已存在 Release id=%s，先删除" % ex["id"])
        curl(H + ["-X", "DELETE",
                  API + "/repos/%s/releases/%s" % (REPO, ex["id"])])

    payload = json.dumps({"tag_name": TAG, "name": "HyperPickup 0.18.5",
                          "body": BODY.replace("__SHA__", sha(APK)),
                          "draft": False, "prerelease": False})
    rel = curl(H + ["-X", "POST", "-H", "Content-Type: application/json",
                    API + "/repos/%s/releases" % REPO], data=payload)
    if not isinstance(rel, dict) or not rel.get("id"):
        print("  创建失败:", rel)
        return 1
    print("  Release id=%s  %s" % (rel["id"], rel.get("html_url")))

    size = os.path.getsize(APK)
    aname = os.path.basename(APK)
    print("  上传 %s (%d 字节)..." % (aname, size))
    up = curl(H + ["-X", "POST",
                   "-H", "Content-Type: application/vnd.android.package-archive",
                   "--data-binary", "@" + APK,
                   "https://uploads.github.com/repos/%s/releases/%s/assets?name=%s"
                   % (REPO, rel["id"], aname)])
    if isinstance(up, dict) and up.get("browser_download_url"):
        print("  资产已上传:", up["browser_download_url"])
        print("  大小:", up.get("size"), "state:", up.get("state"))
        return 0
    print("  资产上传失败:", str(up)[:300])
    return 1


if __name__ == "__main__":
    sys.exit(main())
