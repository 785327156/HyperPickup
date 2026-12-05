#!/bin/sh
# ============================================================
# 重打包 personalassistant（只替换 classes2.dex，不重编资源，绕开 aapt2）
#   1) python3 tools/patch_addwidget_gate.py   # 改 smali（3 处门禁常量化为放行）
#   2) smali assemble smali_classes2 -> classes2.dex
#   3) python zip 替换原 APK 内 classes2.dex
#   4) zipalign + apksigner
# 用法：sh tools/build_patched_pa.sh
# ============================================================
set -e
cd "$(dirname "$0")/.."
ROOT=$(pwd)
AN="$ROOT/.analysis"
UNP="$AN/unpacked"
SRC="$AN/personalassistant-hyperos4.apk"
BT=/workspace/work/android-sdk/build-tools/37.0.0
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-arm64
export PATH="$JAVA_HOME/bin:$PATH"
KS="$AN/patchkey.jks"
KS_PASS=hyperpickup
WORK="$AN/build"
mkdir -p "$WORK"

echo "== 1/5 patch smali =="
python3 tools/patch_addwidget_gate.py

echo "== 2/5 assemble smali_classes2 -> classes2.dex =="
rm -f "$WORK/classes2.dex"
smali a "$UNP/smali_classes2" -o "$WORK/classes2.dex"
ls -l "$WORK/classes2.dex"

echo "== 3/5 repack dex into apk =="
python3 - "$SRC" "$WORK/classes2.dex" "$WORK/pa-patched-unsigned.apk" <<'PY'
import sys, zipfile, shutil
src, newdex, out = sys.argv[1:4]
new = open(newdex, 'rb').read()
zin = zipfile.ZipFile(src, 'r')
zout = zipfile.ZipFile(out, 'w', zipfile.ZIP_DEFLATED)
for item in zin.infolist():
    data = zin.read(item.filename)
    if item.filename == 'classes2.dex':
        data = new
        print('replaced classes2.dex: %d -> %d bytes' % (item.file_size, len(data)))
    zi = zipfile.ZipInfo(item.filename, date_time=item.date_time)
    zi.compress_type = item.compress_type
    zi.external_attr = item.external_attr
    zout.writestr(zi, data)
zout.close(); zin.close()
print('wrote', out)
PY

echo "== 4/5 zipalign =="
rm -f "$WORK/pa-patched-aligned.apk"
qemu-x86_64 "$BT/zipalign" -f -p 4 "$WORK/pa-patched-unsigned.apk" "$WORK/pa-patched-aligned.apk"

echo "== 5/5 sign =="
if [ ! -f "$KS" ]; then
  keytool -genkeypair -keystore "$KS" -storepass "$KS_PASS" -keypass "$KS_PASS" \
    -alias patch -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=pa-patch, OU=lab, O=lab, L=lab, S=lab, C=CN" 2>/dev/null
fi
rm -f "$WORK/personalassistant-patched.apk"
"$BT/apksigner" sign --ks "$KS" --ks-pass "pass:$KS_PASS" --key-pass "pass:$KS_PASS" \
  --min-sdk-version 29 --out "$WORK/personalassistant-patched.apk" "$WORK/pa-patched-aligned.apk"
"$BT/apksigner" verify --print-certs "$WORK/personalassistant-patched.apk" | head -5

echo "== 产物：$WORK/personalassistant-patched.apk =="
echo "== 落地（root）：cp 到 /data/local/tmp 后 pm install -r（系统应用需先关闭签名校验或走 Xposed 方案）=="