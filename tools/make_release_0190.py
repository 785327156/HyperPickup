#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""创建 v0.19.0 Release 并上传 APK（作者主页链接修正，幂等）。"""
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
TAG = "v0.19.0"
APK = "/workspace/mounts/Eta/HyperPickup_0.19.0_1209-1757_api28.apk"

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

**修正界面里「作者主页」的 GitHub 链接。**

此前界面里作者主页误指向 `github.com/oi`，本版统一更正为派生版仓库真实账号
`github.com/785327156`。共 4 处：`AUTHOR_URL` 常量、进阶模式「关于」作者主页行
副标题、简洁模式作者主页行副标题、`showAuthorLinks()` 选择器文案。

纯文案/链接修正，无逻辑改动，**无需重启**。

---

### 同批补记（此前已发、CHANGELOG 此前漏记的版本）

**0.18.9 — 桌面快捷方式权限引导**：「配置清单」新增「桌面快捷方式权限」检查项
（点一下直达权限页），「部署到桌面」在权限未开启导致系统吞请求时加明确提示。
该权限（`MIUIOP 10017`）第三方读不到真实开关，检查项状态是「是否已确认去过权限页」。

**0.18.8 — 负一屏「点添加时好时坏」竞态治本**：根因是负一屏 widget handler 未注册
完成时点添加、消息被 Messenger 总线丢弃。治本为消息被丢时自动延迟重投
（15 次 × 400ms），按结构特征定位分发器、不依赖跨版本漂移的混淆名。

**0.18.6 — 修首启点模式按钮无反应/白屏**：主线程等待 RootShell 锁超时放宽到 20s。

---

### 安装说明

- 需要已安装 LSPosed，作用域勾「系统框架」+「电话」（建议再加「短信」和「电话和短信存储」）
- 本版改动不涉及注入侧，**无需重启**
- 桌面已有旧组件显示异常时，先长按移除再重新添加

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

    payload = json.dumps({"tag_name": TAG, "name": "HyperPickup 0.19.0",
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
