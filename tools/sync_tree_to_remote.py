#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""把本地某个提交的完整 tree 上传到远端，并在指定父提交之上造一个干净 commit。

用于修复「push_via_api.py 在 BASE_REF 非本地祖先时重复推送导致远端历史变脏」。

与 push_via_api.py 的区别：这里不做 rev-list 增量推导，只上传目标 tree 里
远端缺失的 blob，然后一次性造 tree + commit，历史绝对干净。

用法：
    python3 tools/sync_tree_to_remote.py <父提交sha> <commit message 文件>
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
        raise RuntimeError("git %s: %s" % (" ".join(a), r.stderr.decode()[:300]))
    return r.stdout.decode().strip()


def git_bytes(*a):
    r = subprocess.run(["git"] + list(a), cwd=ROOT, capture_output=True)
    if r.returncode != 0:
        raise RuntimeError(r.stderr.decode()[:300])
    return r.stdout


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
            with urllib.request.urlopen(req, timeout=120) as f:
                return json.load(f)
        except urllib.error.HTTPError as e:
            body = e.read().decode()[:200]
            # 422 多半是真的参数问题，别当网络抖动重试
            if e.code == 422:
                raise RuntimeError("API 422 %s: %s" % (path, body))
            print("  retry(%d): %s %s" % (i, e.code, body[:90]))
            time.sleep(2 + i * 2)
        except Exception as e:
            print("  retry(%d): %s" % (i, str(e)[:90]))
            time.sleep(2 + i * 2)
    raise RuntimeError("API 失败 " + path)


def ls_tree(rev):
    out = {}
    for line in git_bytes("ls-tree", "-r", "-z", rev).split(b"\0"):
        if not line:
            continue
        meta, path = line.split(b"\t", 1)
        mode, typ, sha = meta.decode().split()
        if typ == "blob":
            out[path.decode("utf-8")] = (mode, sha)
    return out


def main():
    if len(sys.argv) < 3:
        print(__doc__)
        return 2
    parent = sys.argv[1].strip()
    msg = open(sys.argv[2], encoding="utf-8").read().rstrip("\n")

    target = git("rev-parse", "HEAD")
    tree_sha = git("rev-parse", "HEAD^{tree}")
    print("目标提交:", target[:10])
    print("目标 tree:", tree_sha[:10])
    print("父提交  :", parent[:10])

    # 对照基准用**远端当前 tip 的 tree**，不能用目标 tree ——
    # 目标 tree 若远端还没有，GET trees 会直接 422。
    base_tip = api("GET", "/repos/%s/commits/main" % REPO)
    base_tree = base_tip["commit"]["tree"]["sha"]
    print("远端当前 tip:", base_tip["sha"][:10], "tree:", base_tree[:10])
    cur = api("GET", "/repos/%s/git/trees/%s?recursive=1" % (REPO, base_tree))
    remote = {e["path"]: e["sha"] for e in cur.get("tree", []) if e["type"] == "blob"}
    print("远端该 tree 已有 blob:", len(remote))

    entries = []
    uploaded = 0
    for path, (mode, sha) in sorted(ls_tree(target).items()):
        if remote.get(path) == sha:
            entries.append({"path": path, "mode": mode, "type": "blob", "sha": sha})
            continue
        raw = git_bytes("cat-file", "blob", sha)
        blob = api("POST", "/repos/%s/git/blobs" % REPO, {
            "content": base64.b64encode(raw).decode(), "encoding": "base64"})
        entries.append({"path": path, "mode": mode, "type": "blob", "sha": blob["sha"]})
        uploaded += 1
    print("本次上传 blob:", uploaded)

    tree = api("POST", "/repos/%s/git/trees" % REPO, {"tree": entries})
    print("新 tree :", tree["sha"][:10], "(期望 %s)" % tree_sha[:10])
    if tree["sha"] != tree_sha:
        print("FAIL: 上传后的 tree 与本地不一致，停止")
        return 1

    c = api("POST", "/repos/%s/git/commits" % REPO,
            {"message": msg, "tree": tree_sha, "parents": [parent]})
    print("新提交  :", c["sha"][:10])

    api("PATCH", "/repos/%s/git/refs/heads/main" % REPO,
        {"sha": c["sha"], "force": True})
    print("远端 main ->", c["sha"])

    got = api("GET", "/repos/%s/commits/main" % REPO)
    print("复核    :", got["sha"])
    print("复核tree:", got["commit"]["tree"]["sha"])
    ok = got["sha"] == c["sha"] and got["commit"]["tree"]["sha"] == tree_sha
    print("结果    :", "OK" if ok else "FAIL")
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())
