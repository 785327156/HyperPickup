#!/usr/bin/env python3
"""通过 GitHub Git Data API 推送当前分支（绕过不可用的 git 传输层）。

为什么不用 git push：
  这台机器上 `git ls-remote` / `git push` 走 HTTPS 会挂死超时，
  但 curl 直连 api.github.com 正常。所以改用 API 手工造 tree + commit + 更新 ref。

关键实现细节（都是实测踩过的）：
  1. 删除文件的条目**不能**写 "sha": null —— API 直接报 BadObjectState。
     也**不能**只写 {path,mode,type} —— 报 "Must supply either tree.sha or tree.content"。
     唯一可靠做法：不用 base_tree，每步提交都用 git ls-tree 生成**完整** tree，
     删除的文件自然就不在里面了。
  2. 未变化的文件复用上游 blob sha，只上传真正变化的文件，避免全量重传
     （仓库 422 个文件 / 17MB，全传 15 次太慢）。
"""
import base64, json, os, subprocess, sys, time

REPO = "785327156/HyperPickup"
BRANCH = "main"
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
DRY = "--dry-run" in sys.argv

TOKEN = open("/root/.git-credentials").read().strip()
TOKEN = TOKEN.split("//")[1].split("@")[0].split(":")[1]


def api(method, path, payload=None, tries=8):
    cmd = ["curl", "-sS", "--max-time", "120", "-X", method,
           "-H", "Authorization: Bearer " + TOKEN,
           "-H", "Accept: application/vnd.github+json"]
    data = None
    if payload is not None:
        data = json.dumps(payload)
        cmd += ["-H", "Content-Type: application/json", "-d", "@-"]
    cmd.append("https://api.github.com" + path)
    last = None
    for i in range(tries):
        r = subprocess.run(cmd, input=data, capture_output=True, text=True)
        try:
            d = json.loads(r.stdout, strict=False)
        except Exception:
            last = (r.stdout or r.stderr)[:200]
            time.sleep(3 + i * 2)
            continue
        if isinstance(d, dict) and "message" in d and "sha" not in d and "object" not in d:
            last = d["message"]
            time.sleep(3 + i * 2)
            continue
        return d
    raise RuntimeError("API 失败 %s: %s" % (path, last))


def git(*a, **kw):
    r = subprocess.run(["git"] + list(a), cwd=ROOT, capture_output=True, text=True)
    if kw.get("binary"):
        return r.stdout
    return r.stdout.strip()


def git_bytes(*a):
    """取原始字节输出（subprocess text=True 会把二进制解成 str，blob 会坏）。"""
    r = subprocess.run(["git"] + list(a), cwd=ROOT, capture_output=True)
    return r.stdout


def ls_tree(commit):
    """返回 {path: (mode, sha)}，即该提交的完整文件清单。

    <b>必须带 -z</b>：中文/特殊字符路径在不带 -z 时会被 git 转义成
    `"docs/COOLAPK-\\345\\217\\221..."` 这种带引号的八进制串，
    直接当路径用会把远端文件名整体写坏（实测把 9 个中文文件名推成了畸形串）。
    -z 输出 NUL 分隔的原始字节，不做任何转义。
    """
    r = subprocess.run(["git", "ls-tree", "-r", "-z", commit], cwd=ROOT,
                       capture_output=True)
    out = {}
    for rec in r.stdout.split(b"\x00"):
        if not rec:
            continue
        meta, path = rec.split(b"\t", 1)
        mode, typ, sha = meta.decode().split()
        if typ == "blob":
            out[path.decode("utf-8")] = (mode, sha)
    return out


head = git("rev-parse", "HEAD")
# 基线优先用 BASE_REF 环境变量：远端可能被旧版（有转义 bug 的）脚本写坏，
# 那种历史不能当基线，否则畸形路径会被"继承"进新提交。
BASE_REF = os.environ.get("BASE_REF", "origin/" + BRANCH)
# 远端真实 SHA：API 推送会重建提交，本地 BASE_REF 指向的 SHA 在远端不存在时
# 直接拿它当父提交会被 GitHub 拒绝（Parent SHA does not exist）。
# 给了 REMOTE_BASE 就用它当父提交，否则退回 base。
REMOTE_BASE = os.environ.get("REMOTE_BASE", "").strip()

# 0.18.3 修：BASE_REF 指向的提交本地不存在时，`git rev-list` 会直接报错返回空，
# 旧版脚本把它当成「无需推送」静默退出 —— 明明有提交待推却什么都不做。
# 现在先校验基线对象存在性，不存在就明确失败。
if subprocess.run(["git", "cat-file", "-e", BASE_REF + "^{commit}"],
                  cwd=ROOT, capture_output=True).returncode != 0:
    print("FAIL: 基线引用 %s 在本地不存在（git fetch 没拿到？）" % BASE_REF)
    print("      请用 BASE_REF=<本地已知提交> REMOTE_BASE=<远端真实sha> 重试")
    sys.exit(2)

base = git("rev-parse", BASE_REF)
r = subprocess.run(["git", "rev-list", "--reverse", base + ".." + head],
                   cwd=ROOT, capture_output=True, text=True)
if r.returncode != 0:
    print("FAIL: 计算待推提交失败：", (r.stderr or "").strip()[:200])
    sys.exit(2)
commits = r.stdout.split()
print("基线引用  :", BASE_REF)
print("本地 HEAD :", head[:10])
print("基线提交  :", base[:10])
print("远端父提交:", (REMOTE_BASE[:10] if REMOTE_BASE else base[:10]))
print("待推提交  :", len(commits))

if not commits:
    print("无需推送")
    sys.exit(0)
if DRY:
    for c in commits:
        print("   ", c[:10], git("log", "-1", "--format=%s", c)[:70])
    print("(dry-run，未写远端)")
    sys.exit(0)

# 远端 base 的完整 tree 作为起点（本地对象齐全，直接本地算，省一次往返）
parent = REMOTE_BASE if REMOTE_BASE else base
prev = ls_tree(base)

for c in commits:
    msg = git("log", "-1", "--format=%B", c)
    cur = ls_tree(c)

    entries = []
    uploaded = 0
    for path, (mode, sha) in cur.items():
        if path in prev and prev[path][1] == sha:
            # 没变：直接复用
            entries.append({"path": path, "mode": mode, "type": "blob", "sha": sha})
            continue
        raw = git_bytes("cat-file", "blob", sha)
        blob = api("POST", "/repos/%s/git/blobs" % REPO, {
            "content": base64.b64encode(raw).decode(),
            "encoding": "base64",
        })
        entries.append({"path": path, "mode": mode, "type": "blob", "sha": blob["sha"]})
        uploaded += 1

    removed = [p for p in prev if p not in cur]
    tree = api("POST", "/repos/%s/git/trees" % REPO, {"tree": entries})
    commit = api("POST", "/repos/%s/git/commits" % REPO, {
        "message": msg, "tree": tree["sha"], "parents": [parent],
    })
    parent = commit["sha"]
    prev = cur
    print("  提交 %s (上传 %d, 删除 %d) %s"
          % (parent[:10], uploaded, len(removed), msg.split("\n")[0][:50]))

if parent != base:
    # force：远端可能被旧的（有 bug 的）推送脚本写坏过，历史无法 fast-forward。
    # 本地历史才是干净的，用 force 覆盖。
    api("PATCH", "/repos/%s/git/refs/heads/%s" % (REPO, BRANCH),
        {"sha": parent, "force": True})
    git("update-ref", "refs/remotes/origin/" + BRANCH, parent)
    print("已推送 ->", parent[:10])
    print("注意：这是 API 重建的提交，SHA 与本地不同，但内容一致。")
    print("本地需要 rebase 到远端：git fetch && git reset --hard origin/main")
else:
    print("没有产生新提交")