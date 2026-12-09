#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""更新 GitHub 仓库介绍（description / topics / homepage），使其符合当前真实情况。"""
import json
import os
import subprocess
import sys
import time
import urllib.request

REPO = "785327156/HyperPickup"
TOKEN = open("/root/.git-credentials").read().strip()
TOKEN = TOKEN.split("//")[1].split("@")[0].split(":")[1]

DESC = ("取件码助手 · LSPosed 模块（小米 / HyperOS 专用）：从取件短信和菜鸟、京东、"
        "顺丰、丰巢等 App 通知里提取取件码，写入小米笔记待办，并提供桌面小组件"
        "（4 种规格）与负一屏组件。需 root。派生自 O-kai/Xiaomi-HyperOs-pickup-code-grabber（MIT）。")

TOPICS = ["lsposed", "xposed", "hyperos", "miui", "xiaomi", "android",
          "pickup-code", "parcel", "appwidget", "root"]

HOMEPAGE = "https://github.com/785327156/HyperPickup/releases"


def api(method, path, payload=None, tries=6):
    data = json.dumps(payload).encode() if payload is not None else None
    for i in range(tries):
        req = urllib.request.Request("https://api.github.com" + path,
                                     data=data, method=method)
        req.add_header("Authorization", "Bearer " + TOKEN)
        req.add_header("Accept", "application/vnd.github+json")
        if data:
            req.add_header("Content-Type", "application/json")
        try:
            with urllib.request.urlopen(req, timeout=60) as f:
                return json.load(f)
        except urllib.error.HTTPError as e:
            body = e.read().decode()[:200]
            print("  HTTP %s: %s" % (e.code, body))
            if e.code in (403, 404, 422):
                raise
            time.sleep(2 + i * 2)
        except Exception as e:
            print("  retry(%d): %s" % (i, str(e)[:80]))
            time.sleep(2 + i * 2)
    raise RuntimeError("API 失败 " + path)


def main():
    print("描述长度:", len(DESC), "(GitHub 上限 350)")
    if len(DESC) > 350:
        print("FAIL: 描述超长")
        return 1

    print("\n=== 更新前 ===")
    cur = api("GET", "/repos/%s" % REPO)
    print("desc    :", cur.get("description"))
    print("topics  :", cur.get("topics"))
    print("homepage:", cur.get("homepage"))

    print("\n=== 写入 ===")
    api("PATCH", "/repos/%s" % REPO,
        {"description": DESC, "homepage": HOMEPAGE})
    print("  description / homepage 已更新")

    t = api("PUT", "/repos/%s/topics" % REPO,
            {"names": TOPICS})
    print("  topics 已更新:", t.get("names"))

    print("\n=== 更新后 ===")
    got = api("GET", "/repos/%s" % REPO)
    print("desc    :", got.get("description"))
    print("topics  :", got.get("topics"))
    print("homepage:", got.get("homepage"))

    ok = (got.get("description") == DESC
          and sorted(got.get("topics") or []) == sorted(TOPICS)
          and got.get("homepage") == HOMEPAGE)
    print("\n结果:", "OK" if ok else "FAIL")
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())
