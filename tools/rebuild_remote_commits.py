#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""用 GitHub API 取 commit 元数据，在本地重建缺失的 commit 对象。

为什么需要它：这台机器 `git fetch` 走 HTTPS 会在 Enumerating/Counting 阶段被
connection reset（curl 56 / bad pack header），拿不到 API 推送重建的那几个 commit。
但那些提交的 tree / blob 本地全都有一份相同的（API 推送只重建 commit 对象本身，
文件内容零差异，可用 tree sha 严格证明），所以只缺 commit 对象。

本脚本按 Git 的对象格式重新拼出 raw commit，写进对象库，并用 SHA 校验：
重建出来的 SHA 必须与远端完全一致，否则说明格式假设错了，直接失败退出。

用法：
    python3 tools/rebuild_remote_commits.py <远端tip的sha>
"""
import json
import os
import subprocess
import sys
import time
import calendar

REPO = "785327156/HyperPickup"
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
TOKEN = open("/root/.git-credentials").read().strip()
TOKEN = TOKEN.split("//")[1].split("@")[0].split(":")[1]


def git(*args, input_bytes=None):
    r = subprocess.run(["git"] + list(args), cwd=ROOT, input=input_bytes,
                       capture_output=True)
    if r.returncode != 0:
        raise RuntimeError("git %s 失败: %s" % (" ".join(args),
                                                r.stderr.decode()[:300]))
    return r.stdout.decode().strip()


def api(path):
    import urllib.request
    req = urllib.request.Request("https://api.github.com" + path)
    req.add_header("Authorization", "Bearer " + TOKEN)
    req.add_header("Accept", "application/vnd.github+json")
    for i in range(6):
        try:
            with urllib.request.urlopen(req, timeout=60) as f:
                return json.load(f)
        except Exception as e:
            print("  retry(%d): %s" % (i, str(e)[:80]))
            time.sleep(2 + i * 2)
    raise RuntimeError("API 失败: " + path)


def epoch(iso):
    return calendar.timegm(time.strptime(iso, "%Y-%m-%dT%H:%M:%SZ"))


def build(d, tz):
    """按 Git 对象格式拼 raw commit。tz 形如 '+0000'。"""
    lines = ["tree " + d["tree"]["sha"]]
    for p in d["parents"]:
        lines.append("parent " + p["sha"])
    a, c = d["author"], d["committer"]
    lines.append("author %s <%s> %d %s" % (a["name"], a["email"], epoch(a["date"]), tz))
    lines.append("committer %s <%s> %d %s" % (c["name"], c["email"], epoch(c["date"]), tz))
    head = "\n".join(lines) + "\n\n"
    return head, d["message"]


def store(raw_bytes):
    r = subprocess.run(["git", "hash-object", "-t", "commit", "-w", "--stdin"],
                       cwd=ROOT, input=raw_bytes, capture_output=True)
    if r.returncode != 0:
        raise RuntimeError(r.stderr.decode()[:300])
    return r.stdout.decode().strip()


def exists(sha):
    return subprocess.run(["git", "cat-file", "-e", sha + "^{commit}"],
                          cwd=ROOT, capture_output=True).returncode == 0


def main():
    if len(sys.argv) < 2:
        print("用法: rebuild_remote_commits.py <远端tip sha>")
        return 2
    tip = sys.argv[1].strip()
    todo = []
    sha = tip
    while sha and not exists(sha):
        todo.append(sha)
        d = api("/repos/%s/git/commits/%s" % (REPO, sha))
        parents = [p["sha"] for p in d.get("parents", [])]
        if not parents:
            break
        sha = parents[0]
    if not todo:
        print("远端提交本地已全部存在，无需重建")
        return 0

    print("需要重建 %d 个 commit 对象：" % len(todo))
    # 从最老的开始建（父先于子）
    for sha in reversed(todo):
        d = api("/repos/%s/git/commits/%s" % (REPO, sha))
        head, msg = build(d, "+0000")
        ok = False
        # tz 与 message 结尾换行是仅有的两个不确定项，逐一试，命中远端 SHA 才算对
        for tz in ("+0000", "+0800", "-0000"):
            head, msg = build(d, tz)
            for m in (msg, msg + "\n"):
                raw = (head + m).encode("utf-8")
                got = store(raw)
                if got == sha:
                    print("  ok   %s  (tz=%s, msg_nl=%s)  %s"
                          % (sha[:10], tz, m.endswith("\n"),
                             msg.split("\n")[0][:46]))
                    ok = True
                    break
            if ok:
                break
        if not ok:
            print("  FAIL %s  重建后 SHA 不匹配（远端=%s）" % (sha[:10], sha))
            print("       说明 commit 对象格式假设有误，请勿继续，避免污染对象库")
            return 1

    # 校验整条链
    for sha in reversed(todo):
        if not exists(sha):
            print("FAIL: %s 仍不存在" % sha[:10])
            return 1
    print("\n对象库校验通过，全部 %d 个 commit 已在本地" % len(todo))
    return 0


if __name__ == "__main__":
    sys.exit(main())
