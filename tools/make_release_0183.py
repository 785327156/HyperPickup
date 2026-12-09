#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""创建 v0.18.3 Release 并上传 APK（0.18.1–0.18.3 合并说明，幂等）。"""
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
TAG = "v0.18.3"
APK = "/workspace/mounts/Eta/HyperPickup_0.18.3_1209-0701_api28.apk"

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

**负一屏自检不再误报：只看系统 HyperOS 3 及以上，不比对智能助手版本、不看机型。**

本版合并 0.18.1 – 0.18.3 三个版本的改动，重点是把「自检」这一页真正修对。

### 判据变了（0.18.3）

负一屏能不能用，现在**只看系统是不是 HyperOS 3 及以上**。
不再检查智能助手版本，也不再看手机型号和 ROM 号。

原来的门槛是「PA 版本 + 机型 + ROM 三条全等才算已实测」，换机型或换个小版本就报
「未实测 · 类名可能已变」，甚至直接给出「卡在 Picker 列表注入环节」的错误结论
—— 而实际上组件早就加成功了。

v4.6.0 起负一屏 Hook 就是按方法签名动态定位混淆类的，本来不依赖某一版的类名，
那套版本比对只剩制造假警报的作用。

### 自检修正

| 项 | 改前 | 改后 |
|---|---|---|
| 版本基线 | 判 PA 版本是否命中实测表 | 删除，改为「系统版本」判 HyperOS ≥ 3 |
| 桌面已有实例 | 只数标准款 provider → 恒报 0 个 | 数全部 4 个规格（本机实际是加高款） |
| 负一屏已有实例 | 用只看得见自己 host 的 API → 恒报 0 个 | 读系统 dumpsys 实例段 |
| 负一屏 Hook 日志 | 只判文件存在，且用 App 身份读负一屏私有目录（必然读不到） | 走 root 读实际大小 |

修完之后本机实测：

```
[ OK ] 系统版本 · HyperOS 4.0 · 满足 HyperOS 3 及以上
[ OK ] 桌面已有实例 · 1 个（DesktopRows3）
[ OK ] 负一屏已有实例 · 1 个（已成功添加过）
[ OK ] 负一屏宿主绑定 · 已绑定
[ OK ] 负一屏 Hook 日志 · 已落盘 · 143.2 KB
【结论】负一屏适配已成功：负一屏里已经有本组件的实例，宿主也正常持有它。
```

### 一个隐藏很久的根因

`dumpsys appwidget` 全文约 200 KB，正好撞上读取上限，结尾的哨兵被截掉，
于是判成「root 命令没跑起来」—— 桌面实例、负一屏实例、宿主绑定三项
全部降级成「无法确认」。现在只截实例段（约 2 KB），不再被长度截断。

### 链路测试误报（0.18.1）

链路测试显示「写入未成功」，但记录其实已经写进去了。根因两层：

1. Provider 从 0.8.9 起就是「先回执、再干活」，返回的 Bundle 里没有 `result` 字段，
   而测试还在读它 → 永远拿到 null → 无论成败都判「写入未成功」。
2. 「仅存本机」模式下完全不调写库接口，那句「尚未执行过写库操作」永远停在初始值。

改为写入后轮询本地库确认落库，并区分「仅存本机」配置（此时没有外部写入属正常）。

### 界面

- 「部署到负一屏」不再弹「智能助手版本 X 未实测」，只在系统版本过低时说明原因
- 小组件页说明改为「当前智能助手 X · HyperOS 3 及以上通用适配」
- 适配日志包删掉「实测基线 / 与基线一致」两行，机型与 ROM 标注「信息 · 不参与判定」

### 回归

离线回归从 7 组扩到 **8 组全部通过**，新增 `DumpCountTest`（7 例），
其中一例专门复现 0.18.2 的误判场景，防止再犯。

### 安装说明

- 需要已安装 LSPosed，作用域勾选「系统框架」
- 本版未改动注入进程侧逻辑，**无需重启**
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

    payload = json.dumps({"tag_name": TAG, "name": "HyperPickup 0.18.3",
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
