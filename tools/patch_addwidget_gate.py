#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
patch_addwidget_gate.py
目标文件：.analysis/unpacked/smali_classes2/com/miui/personalassistant/picker/business/detail/utils/PickerDetailActionController.smali
目标方法：PickerDetailActionController.addWidgetOrMaMl(Landroid/view/View;Lcom/miui/personalassistant/widget/entity/ItemInfo;Z)Z

作用：把 addWidgetOrMaMl 内的三道「功能可用性」门禁判定常量化为放行值。
  门禁1  f1->b(ItemInfo)          : 主题类 CTA / MaMl 状态不是已购且非内测 → 拦截
  门禁2  ViewModel->isWidgetAddable(I) : 位置级可添加判定（限次/主题/占位）
  门禁3  o9/c->b(Context,View)     : 预览图加载状态判定（未加载成功 → 拦截）

原理：invoke 之后紧跟的 move-result 换成 const/4，返回值被丢弃（DEX 合法），
      分支指令、label、.locals 全部不动，改动面最小。
"""
import os
import re
import shutil
import sys

TARGET = ".analysis/unpacked/smali_classes2/com/miui/personalassistant/picker/business/detail/utils/PickerDetailActionController.smali"
METHOD_SIG = ".method public final addWidgetOrMaMl(Landroid/view/View;Lcom/miui/personalassistant/widget/entity/ItemInfo;Z)Z"

# (锚点 invoke 文本, 期望的 move-result, 替换后的常量)
GATES = [
    (
        "invoke-static {p2}, Lcom/miui/personalassistant/utils/f1;->b(Lcom/miui/personalassistant/widget/entity/ItemInfo;)Z",
        "const/4 v0, 0x0",   # 强制「不是主题拦截态」
    ),
    (
        "invoke-virtual {v0, v3}, Lcom/miui/personalassistant/picker/business/detail/PickerDetailViewModel;->isWidgetAddable(I)Z",
        "const/4 v0, 0x1",   # 强制「位置可添加」
    ),
    (
        "invoke-static {v0, p1}, Lo9/c;->b(Landroid/content/Context;Landroid/view/View;)Z",
        "const/4 v0, 0x1",   # 强制「预览图视为加载成功」
    ),
]


def patch(path: str) -> int:
    with open(path, "r", encoding="utf-8") as f:
        src = f.read()

    if METHOD_SIG not in src:
        print("[FAIL] 未找到目标方法签名，文件可能不是该版本")
        return 1

    out = src
    changed = 0
    for anchor, const in GATES:
        if anchor not in out:
            print("[FAIL] 锚点缺失: %s" % anchor)
            return 1
        # invoke 行之后（可夹 .line 注释）的第一个 move-result v0
        pat = re.compile(
            re.escape(anchor) + r"(?P<mid>(?:\s*\n\s*\.line \d+)*\s*\n\s*)(?P<mid2>\s*)(?P<mr>move-result v0)",
            re.M,
        )

        def _sub(m):
            return anchor + m.group("mid") + m.group("mid2") + const

        new, n = pat.subn(_sub, out, count=1)
        if n == 0:
            # 幂等：已经常量化为同一目标值则跳过
            done = re.compile(
                re.escape(anchor) + r"(?:\s*\n\s*\.line \d+)*\s*\n\s*" + re.escape(const),
                re.M,
            )
            if done.search(out):
                print("[SKIP] 已是目标值: %s" % anchor.split("},")[-1][:40])
                continue
            print("[FAIL] 替换失败（命中 0 次）: %s" % anchor)
            return 1
        out = new
        changed += 1
        print("[OK] %-28s -> %s" % (anchor.split("},")[-1][:40], const))

    if out == src:
        print("[SKIP] 无改动（已经打过补丁）")
        return 0

    backup = path + ".orig"
    if not os.path.exists(backup):
        shutil.copy2(path, backup)
        print("[BACKUP] %s" % backup)

    tmp = path + ".tmp"
    with open(tmp, "w", encoding="utf-8") as f:
        f.write(out)
    os.replace(tmp, path)
    print("[DONE] 已改写 %d 处门禁：%s" % (changed, path))
    return 0


if __name__ == "__main__":
    os.chdir(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
    sys.exit(patch(TARGET))
