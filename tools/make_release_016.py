#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""创建 GitHub Release 并上传 APK（走 API，绕开不可用的 git 传输层）。"""
import json, os, subprocess, sys, time

REPO = "785327156/HyperPickup"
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
            d = json.loads(r.stdout, strict=False)
        except Exception:
            time.sleep(3 + i * 2)
            continue
        if isinstance(d, dict) and d.get("message") == "Not Found":
            return None
        if isinstance(d, dict) and "message" in d and "id" not in d and "browser_download_url" not in d:
            print("  retry:", d["message"][:90])
            time.sleep(3 + i * 2)
            continue
        return d
    return {"error": r.stdout[:300] or r.stderr[:300]}


H = ["-H", "Authorization: Bearer " + TOKEN, "-H", "Accept: application/vnd.github+json"]


def make_release(tag, name, body, apk):
    print("=== " + tag + " ===")
    ex = curl(H + [API + "/repos/%s/releases/tags/%s" % (REPO, tag)])
    if isinstance(ex, dict) and ex.get("id"):
        print("  已存在 Release id=%s，先删除" % ex["id"])
        curl(H + ["-X", "DELETE", API + "/repos/%s/releases/%s" % (REPO, ex["id"])])

    payload = json.dumps({"tag_name": tag, "name": name, "body": body,
                          "draft": False, "prerelease": False})
    rel = curl(H + ["-X", "POST", "-H", "Content-Type: application/json",
                    API + "/repos/%s/releases" % REPO], data=payload)
    if not isinstance(rel, dict) or not rel.get("id"):
        print("  创建失败:", rel)
        return False
    print("  Release id=%s  %s" % (rel["id"], rel.get("html_url")))

    if not apk or not os.path.exists(apk):
        print("  跳过资产（文件不存在）")
        return True

    size = os.path.getsize(apk)
    aname = os.path.basename(apk)
    print("  上传 %s (%d 字节)..." % (aname, size))
    up = curl(H + ["-X", "POST",
                   "-H", "Content-Type: application/vnd.android.package-archive",
                   "--data-binary", "@" + apk,
                   "https://uploads.github.com/repos/%s/releases/%s/assets?name=%s"
                   % (REPO, rel["id"], aname)])
    if isinstance(up, dict) and up.get("browser_download_url"):
        print("  资产已上传:", up["browser_download_url"])
        return True
    print("  资产上传失败:", str(up)[:300])
    return False


BODY_016 = """## 本版重点

**两条安全加固 + 一次入口归位。**

### 安全加固

- **注入进程侧补危险正则扫描。** 原先把关函数只在界面手输校验里调用，
  而注入进程读 `user_rules.json` 是 `parseRule` + `compileRule` 直通 ——
  界面拦得住手输，拦不住直接替换那个文件。现在注入进程侧自己扫一遍，
  命中即跳过该条规则。
- **规则集自带正则也体检。** `dashPattern` / `alnumPattern` 是规则集里的自由字段，
  同样会进注入进程编译。新增 400 字符上限 + 危险构造判据，命中即回落内置默认，
  不会带着一条会回溯爆炸的正则进系统进程。
- **通知开关读写统一到同一个文件。** 原来界面读写的和应用侧读的是两个不同路径，
  靠 Binder 通道兜着才没暴露；Binder 一挂退回读文件，关掉通知抓取就会失效。

### 界面

- **分段切换按钮配色跟着变**：选中段与未选中段的文字色现在随切换互换，
  以前切回去看着像没生效。
- **规则域归并**：「规则库」「AI 补漏识别」「AI 本机学习」三者移到
  「提取与规则 → 规则」段顶部，独立成「规则来源」卡。原来要从规则页跳去设置才能更新规则。
- **「Hook 目标」降级到「排查」组**：它是排查工具不是日常操作，平时不该占视线。
  但**没有删除** —— 这是唯一能看出「某条链路到底跑没跑过」的地方。
- **删除「补全作用域」行**：与「配置清单 → LSPosed 作用域」重复。

### 安装说明

- 需要已安装 LSPosed，作用域勾选「系统框架」
- **本版改动了注入进程侧逻辑，安装后请重启手机**
- 覆盖安装即可，数据不丢

---

校验：`__SHA__`
"""

BODY_015 = """## 本版重点

**修一个「功能看着没生效」的假象。**

### 问题

设置页「Hook 目标」里，负一屏那一项永远显示「还没记录到这条链路的实际命中」，
但负一屏组件其实工作正常。

### 根因（真机实测）

命中记录要在**被注入的别的进程**里写（负一屏、电话、短信存储），
却直接写本 App 的私有目录。那个目录跨应用访问被 Unix 权限与 SELinux 双重拦住，
实测抛 `FileNotFoundException: ENOENT`。写不进去，界面上自然永远是「没触发过」。

### 改法

写入方改走 Binder，把命中事件交给本 App 进程落盘 —— 与短信链路同一套通道，
不碰文件权限、不依赖 root。权限上单独放行负一屏/桌面（不塞进短信白名单，
否则「起个同名包就能伪造短信」的口子会重开），载荷只有时间戳与计数，8KB 上限。

### 顺带

上报真出错时会显示具体原因，不再只显示「未触发过」。

### 安装说明

- 需要已安装 LSPosed，作用域勾选「系统框架」
- **本版改动了注入进程侧逻辑，安装后请重启手机**
- 覆盖安装即可，数据不丢

---

校验：`__SHA__`
"""

if __name__ == "__main__":
    import hashlib
    apk16 = "/workspace/mounts/Eta/HyperPickup_0.16.0_1208-1636_api28.apk"
    apk15 = "/workspace/mounts/Eta/HyperPickup_0.15.0_1208-1501_api28.apk"

    def sha(p):
        h = hashlib.sha256()
        with open(p, "rb") as f:
            for b in iter(lambda: f.read(1 << 20), b""):
                h.update(b)
        return h.hexdigest()

    ok1 = make_release("v0.16.0", "HyperPickup 0.16.0",
                       BODY_016.replace("__SHA__", sha(apk16)), apk16)
    ok2 = make_release("v0.15.0", "HyperPickup 0.15.0",
                       BODY_015.replace("__SHA__", sha(apk15)), apk15)
    print("\n结果: 0.16.0=%s  0.15.0=%s" % (ok1, ok2))
    sys.exit(0 if (ok1 and ok2) else 1)
