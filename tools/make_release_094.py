#!/usr/bin/env python3
"""创建 GitHub Release 并上传 APK 资产（走 API，绕开不可用的 git 传输层）。"""
import json, os, subprocess, sys, time

REPO = "785327156/HyperPickup"
TAG = "v0.9.5"
APK = "/tmp/hp_095.apk"
NAME = "HyperPickup 0.9.5"
BODY = """## 本版重点

**少误抓一类数字。** 门牌号「3 栋 502 户」「302 房」以前会被当成取件码提取出来，
现在不会再进待办了。

## 改进

- **门牌号不再误抓** —— 补齐「户」「房」两个量词，`3 栋 502 户` → 空、
  `302 房` → 空，而同一句里的真取件码仍能正常提取
- **回归语料扩容到 199 条** —— 新增门牌号、格口号、金额、数字与量词间带空格等
  易混场景，防止同类问题再次出现
- **内部清理** —— 移除废弃的日志辅助方法；测试不再往仓库根目录丢临时文件

## 说明

上一版 0.9.4 修复了「通知取件开关界面开着、实际不工作」的核心问题，
这一版是在其基础上的规则打磨。从 0.9.3 之前的版本升级，请直接装本版。

## 安装说明

- 需要已安装 LSPosed，作用域勾选「系统框架」
- 本版改动了系统进程侧的提取逻辑，**安装后请重启手机**
- 覆盖安装即可，数据不丢

---

校验：`838e25c6b05f1d70618f58b52ae9d3f95c03dd9dea5fa2e82bc5d02844e2679c`
"""

TOKEN = open("/root/.git-credentials").read().strip()
TOKEN = TOKEN.split("//")[1].split("@")[0].split(":")[1]

API = "https://api.github.com"


def curl(args, data=None, tries=6):
    cmd = ["curl", "-sS", "--max-time", "180"] + args
    if data is not None:
        cmd += ["-d", "@-"]
    for i in range(tries):
        r = subprocess.run(cmd, input=data, capture_output=True, text=True)
        try:
            return json.loads(r.stdout, strict=False)
        except Exception:
            time.sleep(3 + i * 2)
    return {"error": r.stdout[:300] or r.stderr[:300]}


H = ["-H", "Authorization: Bearer " + TOKEN, "-H", "Accept: application/vnd.github+json"]

# 已存在就先删（幂等重跑）
ex = curl(H + [API + "/repos/%s/releases/tags/%s" % (REPO, TAG)])
if isinstance(ex, dict) and ex.get("id"):
    print("已存在 Release id=%s，先删除" % ex["id"])
    curl(H + ["-X", "DELETE", API + "/repos/%s/releases/%s" % (REPO, ex["id"])])

payload = json.dumps({"tag_name": TAG, "name": NAME, "body": BODY, "draft": False, "prerelease": False})
rel = curl(H + ["-X", "POST", "-H", "Content-Type: application/json",
                API + "/repos/%s/releases" % REPO], data=payload)
if not isinstance(rel, dict) or not rel.get("id"):
    print("创建 Release 失败:", rel)
    sys.exit(1)
print("Release 已创建 id=%s url=%s" % (rel["id"], rel.get("html_url")))

if not os.path.exists(APK):
    print("找不到 APK:", APK)
    sys.exit(1)

size = os.path.getsize(APK)
# 上传走的不是 api.github.com，而是 uploads.github.com；
# 用 /repos/.../releases/{id}/assets?name=... 时必须以 uploads 为前缀，
# 写成 API + "/uploads/repos/..." 会 404（实测踩到）。
name = os.path.basename(APK)
print("上传 %s (%d 字节)..." % (name, size))
up = curl(H + ["-X", "POST", "-H", "Content-Type: application/vnd.android.package-archive",
               "--data-binary", "@" + APK,
               "https://uploads.github.com/repos/%s/releases/%s/assets?name=%s" % (REPO, rel["id"], name)])
if isinstance(up, dict) and up.get("browser_download_url"):
    print("资产已上传:", up["browser_download_url"])
else:
    print("资产上传失败:", str(up)[:300])
    sys.exit(1)