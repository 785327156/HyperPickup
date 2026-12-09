#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""创建 v0.17.0 Release 并上传 APK（幂等：已存在先删再建）。"""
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
TAG = "v0.17.0"
APK = "/workspace/mounts/Eta/HyperPickup_0.17.0_1209-0253_api28.apk"

H = ["-H", "Authorization: Bearer " + TOKEN,
     "-H", "Accept: application/vnd.github+json"]


def curl(args, data=None, tries=6):
    cmd = ["curl", "-sS", "--max-time", "180"] + args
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

**设置页瘦身 + 入口归位 + 首页底部可折叠。**

### 入口归位（同一功能只留一个家）

- **设置页删掉「规则库」「AI 补漏识别」「AI 本机学习」三行**。
  规则页顶部「规则来源」卡成为唯一入口。当初两处都留是怕「入口消失」让人困惑；
  实测同一功能出现在两个页面只会让人不知道该点哪个。
- **「漏抓记录」从「设置 → 关于」搬到规则页**。漏抓样本的唯一用途就是生成规则草稿
  或上报补模板，属于规则域，放在「关于」里用户想不到去那找。
  简洁模式「更多选项」弹窗里那份也一并删除 —— 现在全 App 只有一处。
- **「写入目标」「包裹状态」从设置页移到首页底部**。两者都是配一次就不动的低频项，
  放首页底部一步可达，不必翻进设置。

### 首页底部「快捷设置」

- 新增一张可折叠的卡，含三行：**手动录入取件码 / 写入目标 / 包裹状态**
- **默认收起**，点标题行切换；副标题与右侧文字随状态变
- 状态跨启动保持；只改可见性不重建页面，不丢滚动位置

### 修掉一个真 bug：简洁模式下「手动录入」入口是死的

原先那个入口只在进阶模式创建（`if (!simple)`），因为简洁模式没有 `tabViews[1]`，
而 `showTab(1)` 会被边界兜底静默吞掉 —— **点了毫无反应**。
如果你一直用简洁模式，这个入口对你一直是失效的。

现在按模式分流：进阶模式切 Tab；简洁模式直接把录入页塞进内容区
（复用同一套表单，不复制逻辑），并设置页头标题与返回路径。
顺带删掉因此成为死代码的 `buildManualEntryEntry`（43 行）。

### 安装说明

- 需要已安装 LSPosed，作用域勾选「系统框架」
- **本版只改界面，不涉及注入进程逻辑**，装完可直接用，不必重启
- 覆盖安装即可，数据不丢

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

    payload = json.dumps({"tag_name": TAG, "name": "HyperPickup 0.17.0",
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
