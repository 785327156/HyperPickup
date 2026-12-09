#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""创建 v0.18.0 Release 并上传 APK（幂等：已存在先删再建）。"""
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
TAG = "v0.18.0"
APK = "/workspace/mounts/Eta/HyperPickup_0.18.0_1209-0537_api28.apk"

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

**桌面小组件四种规格 · 界面入口再收敛 · 链路测试说明补全。**

### 桌面小组件：四种规格可选

设置 → 小组件 → 「部署到桌面」现在会让你选规格：

| 规格 | 实测高度 | 显示行数 |
|---|---|---|
| 标准 | 291dp | 5 行 |
| 加高 | 393dp | 7 行 |
| 大 | 约 586dp | 约 9 行 |
| 特大 | 598dp | 11 行 |

**行高与字号始终不变**，行数完全由外框决定 —— 不再有「压行高塞更多行」那种做法。
外框大小本身仍由桌面决定（Android 没有让 App 改组件占位的 API）。

**负一屏做不到多规格**：实测负一屏无视注入的尺寸声明，一律给 143dp（2 行），
多注册 provider 也会被系统映射到同一个。已在代码里留了实测证据，不再尝试。

### 修掉一个真 bug：组件内容显示不全

每行真实高度是 **48dp**（`✓` 按钮 28dp + 上下 padding 各 10dp），
但代码里的行高常量长期写 36、一度改成 30 —— 都比真实值小，
于是算出的行数比实际能放的多，多出来的行溢出被裁（第三行只露出一点）。

现按布局实测值改为 48dp，宁可少算一行也不裁内容。

### 界面

- **首页去掉折叠**：「手动录入取件码」直接平铺展示，并改名「**手动补录**」
- **修 bug**：简洁模式下「手动录入」入口原本是死的（只创建了进阶模式的入口，
  而简洁模式没有那个 Tab，点了毫无反应）。现在按模式分流
- **「包裹状态」并入记录页「管理本地记录」**，改名「超时未取标记」
- **设置页去重**：删掉「规则库 / AI 补漏识别 / AI 本机学习」三行；
  「漏抓记录」统一到规则页；「清理」从「关于」移到「排查」组
- **写入目标**回设置页「工具」组

### 链路测试说明补全

结果页现在会明确写出**本次测试没有验证什么**：
LSPosed 注入、真实短信拦截、通知提取通道 ——
它是在 App 内直接调用写入接口，不经过 Hook。
以前只写「全链路已跑通」，容易让人以为注入也通了。

### 安装说明

- 需要已安装 LSPosed，作用域勾选「系统框架」
- 本版改动了注入进程侧逻辑，**安装后请重启手机**
- 桌面已有的旧组件不会自动重建界面，建议长按移除后重新添加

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

    payload = json.dumps({"tag_name": TAG, "name": "HyperPickup 0.18.0",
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
