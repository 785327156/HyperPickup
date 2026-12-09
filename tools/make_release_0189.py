#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""创建 v0.18.9 Release 并上传 APK（桌面快捷方式权限，幂等）。"""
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
TAG = "v0.18.9"
APK = "/workspace/mounts/Eta/HyperPickup_0.18.9_1209-1714_api28.apk"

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

**「桌面快捷方式」权限：配置清单新增检查项 + 部署到桌面加明确提示。**

这个权限是 MIUI 私有权限，关着时点「部署到桌面」会**静默无响应**——
之前用户不知道为什么组件加不上。这版把这件事讲明白。

### 配置清单新增检查项

「配置清单」里新增「桌面快捷方式权限」一项：

- 未确认时显示 ✗，点一下直达权限页（其他权限 → 桌面快捷方式）
- 去过权限页后标记 ✓ 已确认，下次进来不再显示 ✗

**诚实说明**：这个权限（`MIUIOP 10017`）第三方**没有任何公开接口能读到它真实的
开/关状态**（不在 AppOps 公开表、不是标准 runtime 权限，真机验证过）。
所以这一项的状态是「你是否已确认去过权限页」，**不是权限的真实开关**。
文案里如实写明了这点，避免误导。

### 部署到桌面加明确提示

权限未开启时点「部署到桌面」，系统会静默吞掉请求（真机实测：
`requestPinAppWidget` 返回 true 却什么都不发生，桌面组件数不变）。

现在这种情况下，引导弹窗开头会明确提示：

> **桌面快捷方式权限未开启，无法创建桌面组件。**

下面保留原有的手动添加步骤和「直达权限页」按钮，照着走就能开。

### 怎么开这个权限

系统设置 → 应用 → 取件码助手 → 其他权限 → **桌面快捷方式** → 打开。
开着的时候「部署到桌面」会正常弹出系统确认框。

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

    payload = json.dumps({"tag_name": TAG, "name": "HyperPickup 0.18.9",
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
