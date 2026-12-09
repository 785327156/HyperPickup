#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""创建 v0.16.1 Release 并上传 APK（幂等：已存在先删再建）。"""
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
TAG = "v0.16.1"
APK = "/workspace/mounts/Eta/HyperPickup_0.16.1_1209-0214_api28.apk"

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
        # 404 是合法结果（tag/release 不存在），不重试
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

**临时文件卫生 + 一处安全缺口补齐 + 一条走不通的旧通道退役。**

### 安全

- **App 进程侧也做危险正则体检。** 0.16.0 只补了注入进程那条路径，
  但 App 自己也是执行方（规则列表、链路测试都在本进程跑）。
  界面拦得住手输，拦不住直接替换配置里的 JSON。
  现在 `loadAll()` 逐条扫描，命中就把该条标记为不参与匹配，
  **但条目仍留在列表里** —— 否则用户看不到也就永远删不掉它。

### 卫生

- **临时 SQL 文件用完即删。** 系统直写与 LSPosed 体检会往私有目录写含完整 SQL
  的临时文件（里面有取件码、驿站名），此前从不删除，每用一次就永久留一份。
  现在统一在 `finally` 里清理。
- **启动时清扫历史残留。** 进程被强杀时 `finally` 没机会执行，文件会留下。
  新增启动清扫，只删自己认识的临时文件名，不碰二进制与配置。

### 退役

- **移除「冻结免疫直写」通道。** 这条通道设计上假设「su 能解决一切」，
  但实测在 SELinux 强制域隔离下不成立：
  注入进程所在的域不能执行 `sh`，而 `su` 只提权、不切换 SELinux 域，
  拿到 uid=0 依然读不了待办库。三层障碍都要靠开放权限硬解，
  代价是给电话进程任意 App 私有文件的执行权，不值得。

  替代方案实测更可靠：**App 进程被系统回收后，一次 Provider 调用就能把它拉起**。
  已改为失败重试（3 次，间隔 800ms），短信链路在 App 未运行的情况下实测正常。

### 安装说明

- 需要已安装 LSPosed，作用域勾选「系统框架」
- **本版改动了注入进程侧逻辑，安装后请重启手机**
- 覆盖安装即可，数据不丢
- 若之前装过「HyperPickup 同步目录策略」KernelSU 模块，可以卸载了（已无用途）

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

    payload = json.dumps({"tag_name": TAG, "name": "HyperPickup 0.16.1",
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
        print("  资产大小:", up.get("size"), "state:", up.get("state"))
        return 0
    print("  资产上传失败:", str(up)[:300])
    return 1


if __name__ == "__main__":
    sys.exit(main())
