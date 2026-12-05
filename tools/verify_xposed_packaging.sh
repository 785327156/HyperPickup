#!/bin/sh
# 静态校验：Modern Xposed API 102 打包完整性
# 用法：sh tools/verify_xposed_packaging.sh [app-debug.apk 路径]
set -e
APK="${1:-app/build/outputs/apk/debug/app-debug.apk}"
[ -f "$APK" ] || { echo "MISSING APK: $APK"; exit 1; }
TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT
unzip -o -q "$APK" -d "$TMP"

fail=0
chk() { desc="$1"; shift; if "$@" >/dev/null 2>&1; then echo "OK    $desc"; else echo "FAIL  $desc"; fail=1; fi; }

echo "== APK: $APK"
echo "== sha256: $(sha256sum "$APK" | cut -d' ' -f1)"
chk "META-INF/xposed/java_init.list 存在"       test -f "$TMP/META-INF/xposed/java_init.list"
chk "META-INF/xposed/module.prop 存在"         test -f "$TMP/META-INF/xposed/module.prop"
chk "META-INF/xposed/scope.list 存在"          test -f "$TMP/META-INF/xposed/scope.list"
chk "assets/xposed_init 已移除（legacy 入口）" test ! -f "$TMP/assets/xposed_init"

ENTRY=$(tr -d ' \r\n' < "$TMP/META-INF/xposed/java_init.list")
echo "      entry = $ENTRY"
sed 's/^/      module.prop: /' "$TMP/META-INF/xposed/module.prop"

python3 - "$TMP" "$ENTRY" <<'PY' || fail=1
import sys, glob, struct
root, entry = sys.argv[1], sys.argv[2]
want = "L" + entry.replace(".", "/") + ";"
def class_defs(d):
    str_off = struct.unpack_from("<I", d, 0x3C)[0]
    type_off = struct.unpack_from("<I", d, 0x44)[0]
    class_size, class_off = struct.unpack_from("<II", d, 0x60)
    out = set()
    for i in range(class_size):
        ci = struct.unpack_from("<I", d, class_off + 32 * i)[0]
        si = struct.unpack_from("<I", d, type_off + 4 * ci)[0]
        off = struct.unpack_from("<I", d, str_off + 4 * si)[0]
        p = off
        while d[p] & 0x80: p += 1
        p += 1
        out.add(d[p:d.index(b"\x00", p)].decode("utf-8", "replace"))
    return out
allc = set()
for f in sorted(glob.glob(root + "/classes*.dex")):
    allc |= class_defs(open(f, "rb").read())
rc = 0
def report(name, ok):
    global rc
    print(("OK    " if ok else "FAIL  ") + name)
    if not ok: rc = 1
report("入口类定义存在于 dex: " + want, want in allc)
report("ModernHookRuntime 存在", "Lcom/github/hyperpickup/ModernHookRuntime;" in allc)
report("ModernNegativeScreenHook 存在", "Lcom/github/hyperpickup/ModernNegativeScreenHook;" in allc)
report("libxposed API 未被打包（compileOnly）", not [c for c in allc if "libxposed" in c])
report("legacy de.robv 类定义不存在", not [c for c in allc if "robv" in c])
sys.exit(rc)
PY
[ $fail -ne 0 ] && { echo "== 结论：打包不完整"; exit 1; }
echo "== 结论：Modern API 102 打包面完整"
