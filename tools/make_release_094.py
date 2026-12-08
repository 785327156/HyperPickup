#!/usr/bin/env python3
"""创建 GitHub Release 并上传 APK 资产（走 API，绕开不可用的 git 传输层）。"""
import json, os, subprocess, sys, time

REPO = "785327156/HyperPickup"
TAG = "v0.9.6"
APK = "/tmp/hp_096.apk"
NAME = "HyperPickup 0.9.6"
BODY = """## 本版重点

**不再把电话号码当成取件码。** 驿站公告里常写「取件码问题请咨询 400-123-4567」，
这类客服热线以前会被误存成待办，现在不会了。

## 修复

- **客服电话不再误取** —— `400-123-4567`、`138-1234-5678`、`010-12345678`
  这类带分隔的电话号码不会再被当成取件码
- **残缺码不再入列** —— 「取件码 12.3456 到站」以前会被截成 `3456` 存进待办，
  用户拿着错的码去取件；现在直接跳过。**不抓比抓错好**
- **门牌号不再误抓** —— 「3 栋 502 户」「302 房」这类号码已排除
- **语料扩到 213 条** —— 新增客服电话、分隔符、门牌号、空格写法等易混场景

## 说明

本轮做了一次系统的规则审计：用 35 条贴近真实、但语料未覆盖的文案逐条验证。
新兴取件方式（快递超市、菜鸟直送、京东配送柜、邮政自提点）、字母码形
（`A1234`、`M-2`）等现有规则都已正确处理，只修了上面两个真缺口。

## 安装说明

- 需要已安装 LSPosed，作用域勾选「系统框架」
- 本版改动了系统进程侧的提取逻辑，**安装后请重启手机**
- 覆盖安装即可，数据不丢

---

校验：`__SHA__`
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