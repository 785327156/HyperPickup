#!/usr/bin/env python3
"""创建 GitHub Release 并上传 APK 资产（走 API，绕开不可用的 git 传输层）。"""
import json, os, subprocess, sys, time

REPO = "785327156/HyperPickup"
TAG = "v0.9.4"
APK = "/tmp/hp_094.apk"
NAME = "HyperPickup 0.9.4"
BODY = """## 本版重点

**通知取件真正生效了。** 0.9.3 及以前存在一个隐蔽问题：界面上「通知取件提取」开关是开着的，
系统侧却一直判定为关闭，导致通知里的取件码完全不会被提取。根因是开关状态放在一个
Android 系统进程**读不到**的文件里（被 SELinux 拦住），现已改为走模块自己的配置通道。

## 修复

- **通知开关真正生效** —— 总开关改走模块配置通道，不再依赖读不到的文件；
  界面显示与实际行为终于一致了
- **不再误取无关数字** —— 「3 号柜 284 号格口」「服务费 500 元」这类数字不会再被当成取件码
  （数字与量词之间带空格时的排除逻辑失效）
- **开关改完即生效** —— 调整总开关或来源开关后 1-2 秒内生效，不用重启
- **配置不再回弹** —— 重启后关掉的来源不会自己变回开启
- **热重载修复** —— 修掉了「模块热重载显示成功、行为却没变」的一整类问题

## 内部改进（用户不可见，但影响可靠性）

- Hook 侧状态收拢到单一所有者（`HookState`），根治热重载后状态错乱
- 诊断日志改为裸写系统日志，不再被自身的异常处理静默吞掉
- 新增端到端验证脚本与构建产物自检脚本
- 补齐离线回归测试：提取逻辑从此不必上真机验证

## 安装说明

- 需要已安装 LSPosed，作用域勾选「系统框架」
- 本版改动了系统进程侧代码，**安装后请重启手机**
- 覆盖安装即可，数据不丢

---

校验：`ca092f8c3034843b1a0b5fb21043a9ec0758a54b3effdca762b0870bad69f926`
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