#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""把远端 main 重置到「干净链 + 指定 tree」的状态。

背景：push_via_api.py 在 BASE_REF 不是本地 HEAD 祖先时会用 rev-list 列出
整条本地链重复推送，导致远端出现重复提交（内容一致、tree 相同，但历史脏）。
本脚本直接在指定父提交之上造一个 commit（tree 取本地 HEAD 的 tree），
再把 refs/heads/main 强制指过去，得到干净历史。
"""
import base64
import json
import os
import subprocess
import sys
import time
import urllib.request

REPO = "785327156/HyperPickup"
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
TOKEN = open("/root/.git-credentials").read().strip()
TOKEN = TOKEN.split("//")[1].split("@")[0].split(":")[1]


def git(*a):
    r = subprocess.run(["git"] + list(a), cwd=ROOT, capture_output=True)
    if r.returncode != 0:
        raise RuntimeError(r.stderr.decode()[:300])
    return r.stdout.decode().strip()


def api(method, path, payload=None, tries=8):
    data = json.dumps(payload).encode() if payload is not None else None
    for i in range(tries):
        req = urllib.request.Request("https://api.github.com" + path,
                                     data=data, method=method)
        req.add_header("Authorization", "Bearer " + TOKEN)
        req.add_header("Accept", "application/vnd.github+json")
        if data:
            req.add_header("Content-Type", "application/json")
        try:
            with urllib.request.urlopen(req, timeout=90) as f:
                return json.load(f)
        except Exception as e:
            print("  retry(%d): %s" % (i, str(e)[:90]))
            time.sleep(2 + i * 2)
    raise RuntimeError("API 失败 " + path)


def main():
    parent = sys.argv[1] if len(sys.argv) > 1 else "13652f5faead5bca46eb575e6f9d319913b6e141"
    msg = sys.argv[2] if len(sys.argv) > 2 else "tools: 新增 rebuild_remote_commits.py"
    tree = git("rev-parse", "HEAD^{tree}")
    print("父提交 :", parent[:10])
    print("tree   :", tree[:10])

    cur = api("GET", "/repos/%s/commits/main" % REPO)
    print("远端当前:", cur["sha"][:10], "|", cur["commit"]["message"].split("\n")[0][:40])

    c = api("POST", "/repos/%s/git/commits" % REPO,
            {"message": msg, "tree": tree, "parents": [parent]})
    print("新提交 :", c["sha"][:10])

    api("PATCH", "/repos/%s/git/refs/heads/main" % REPO,
        {"sha": c["sha"], "force": True})
    print("远端 main 已强制指向:", c["sha"])

    got = api("GET", "/repos/%s/commits/main" % REPO)
    print("复核   :", got["sha"])
    print("tree   :", got["commit"]["tree"]["sha"], "(本地 %s)" % tree)
    return 0 if got["sha"] == c["sha"] and got["commit"]["tree"]["sha"] == tree else 1


if __name__ == "__main__":
    sys.exit(main())
