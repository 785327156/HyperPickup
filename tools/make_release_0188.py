#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""创建 v0.18.8 Release 并上传 APK（负一屏适配治本，幂等）。"""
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
TAG = "v0.18.8"
APK = "/workspace/mounts/Eta/HyperPickup_0.18.8_1209-1652_api28.apk"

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

**负一屏（智能助理）添加组件「时好时坏」的竞态问题，查到根因并治本。**

之前的现象是：进组件详情页点「添加到负一屏」，有时一次就上屏，有时点了没反应、
得反复点几次才成。同一份代码、同一台手机，纯看运气。

### 根因：bind 走的是一条 Messenger 消息总线

反编译智能助理（25.30.81）定位到，详情页点添加后，真正把组件绑上负一屏的动作，
不是直接调用，而是往一条内部 **Messenger 消息总线**投递一条消息，再由**已注册的
handler** 领走执行。这条总线的分发方法有三个「丢弃出口」，任一命中就直接把消息扔掉、
bind 不执行：

```
messengerTo == -1
messengerFlag == -1
handlers.isEmpty()      ← "messenger queue is empty"
```

竞态就是第三个：**handler 还没注册完成时点了添加，消息被直接丢弃**。
handler 注册有早有晚，所以同代码时好时坏——跟我们的注入无关，是宿主自己的时序。

### 顺手修掉的两个前置断点

在追到总线之前，先补了两个会让「添加」根本走不到 bind 的问题：

| 问题 | 现象 | 修法 |
|---|---|---|
| 添加时取不到组件数据 | 点了没反应（渲染读的是 wrapper、添加读的是另一个列表，后者从没填） | 注入时把组件数据同时填进「添加」读的那个列表 |
| 被判「不可添加」 | 校验恒返回 false | 注入态下放行，PA 自己的正常组件判定不受影响 |

### 治本：消息被丢就自动重投

新增一个兜底：定位这条 Messenger 总线的分发器，在它**返回 false（消息被丢）时，
自动延迟重投同一条消息**，直到 handler 注册好、消息被真正处理。

- 定位不依赖会漂移的混淆名，而是按结构特征（持有并发集合字段 + 消息类字段布局），
  跨版本更稳
- 重试走宿主自己的总线 → handler → 完整 bind + 列表登记，所以是**真上屏**，
  不是「系统层绑上了、宿主列表却不知道」的假成功
- PA 原生成功时兜底完全不介入

> 中途试过「自己 new 一个 host 直接 bind」的兜底，后来否掉了：
> 系统层 bind 成功，但负一屏显示还需要宿主把这个 widget id 登记进它的列表，
> 自建 host 绑的 id 宿主不认，很可能 bind 成功却不上屏。治标不治本。

### 验证

加了个测试开关人为制造竞态（把第一次投递强制判为丢弃），实测重试链路：

```
messenger retry hook installed on od.c.d
TEST force-drop 1st post to simulate race, trigger retry
messenger retry success on try 1        ← 400ms 后重试成功
```

发布版已关闭该测试开关（`FORCE_DROP_FOR_TEST=false`）。

### 适配日志也完善了

这次排查依赖日志，顺手把负一屏适配的诊断补齐：bind 各级返回值、失败原因码、
类探测，以及逐类容错的类扫描（之前会被个别引用缺失的类打断整个扫描）。

### 安装说明

- 需要已安装 LSPosed，作用域勾「系统框架」+「电话」（建议再加「短信」和「电话和短信存储」）
- 负一屏相关改动需要**重启智能助理**（或重启手机）后生效
- 负一屏上已有的旧组件若显示异常，先长按移除再重新添加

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

    payload = json.dumps({"tag_name": TAG, "name": "HyperPickup 0.18.8",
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
