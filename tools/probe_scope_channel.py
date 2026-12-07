#!/usr/bin/env python3
"""预检／验证 0.8.6 的 libxposed service 作用域通道。

无需新建 Activity、不需要框架授权即可判定接口是否真的存在：
  - 检查本应用 Manifest 是否含 <provider .XposedService>（AAR 合并结果）；
  - 通过 `content call` 触发 provider.call，观察返回的是「方法不匹配」还是「权限被拒」。
只做调用，不写任何配置库。
"""
import subprocess
import sys

PKG = "com.github.hyperpickup"
AUTHORITY = "content://" + PKG + ".XposedService"
SCOPE = ["system", "com.android.phone", "com.miui.home",
         "com.miui.personalassistant", "com.android.mms",
         "com.android.providers.telephony"]


def sh(cmd, timeout=60):
    """所有命令都落到设备上执行；Linux 环境壳里没有 dumpsys/content/sqlite3。"""
    r = subprocess.run(["adb", "shell", cmd], capture_output=True, text=True, timeout=timeout)
    return (r.returncode, (r.stdout or "") + (r.stderr or ""))


def manifest_has_provider():
    try:
        _, out = sh("dumpsys package %s" % PKG)
    except Exception as e:
        return None, "dumpsys 失败：%s" % e
    has = ".XposedService" in out or AUTHORITY in out
    snippet = [l.strip() for l in out.splitlines()
               if "Authority" in l or "TodoProvider" in l or "XposedService" in l][:6]
    return has, " | ".join(snippet)


def call(method, extra_key=None, extra_value=None):
    cmd = "content call --uri %s --method %s" % (AUTHORITY, method)
    if extra_key:
        cmd += " --extra %s:s:%s" % (extra_key, extra_value)
    return sh(cmd)


def scope_from_db():
    """只读查询 LSPosed 的模块作用域，用来核对结果。"""
    q = ("su -c \"sqlite3 /data/adb/lspd/config/modules_config.db "
         "\\\"select scope from modules where module_pkg_name='%s'\\\"\"" % PKG)
    return sh(q)


def main():
    print("== 1. provider 合并检查 ==")
    has, snip = manifest_has_provider()
    print("   XposedService provider 存在：%r" % has)
    if snip:
        print("   " + snip)

    print("== 2. content call 通道探测 ==")
    code, out = call("SendBinder", "probe", "1")
    print("   exit=%s 输出：%s" % (code, out.strip()[:400] or "(空)"))

    print("== 3. 读取框架侧作用域（只读） ==")
    code, out = scope_from_db()
    print("   exit=%s 输出：%s" % (code, out.strip()[:400] or "(空)"))

    print("== 4. 期望作用域 ==")
    print("   " + ", ".join(SCOPE))

    verdict = []
    if not has:
        verdict.append("provider 没合并进来：先确认 implementation 依赖生效、APK 重新安装")
    if "Unknown method" in out or "IllegalArgument" in out:
        verdict.append("provider 在，但 SendBinder 方法不存在")
    if "Permission" in out or "denied" in out:
        verdict.append("provider 在，但调用方被鉴权拒绝（预期：adb shell 不是框架）")
    elif "Bundle[" in out or "Result" in out or code == 0:
        verdict.append("provider 可达，通道结构正确")
    print("== 结论 ==")
    for v in verdict or ["证据不足，需要装包后重跑"]:
        print("   - " + v)
    return 0


if __name__ == "__main__":
    sys.exit(main())
