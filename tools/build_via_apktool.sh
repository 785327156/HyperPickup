#!/bin/sh
# ---------------------------------------------------------------------------
# HyperPickup 构建脚本（arm64 环境，apktool 回编译路线）
#
# 与 tools/build_apk.sh 的区别：
#   那个走 Gradle，本机 aapt2 是 x86_64 会 Exec format error；
#   本脚本走 apktool（自带 arm64 aapt2），适合「只改少量 smali / Manifest」的
#   增量修补，几秒出包。
#
# 前置：
#   /usr/local/bin/apktool-arm64         可回编译的 apktool 3.0.3
#   /usr/local/lib/aapt2-arm64/          arm64 aapt2 + lib64
#   /root/.android/debug.keystore        原包签名密钥（SHA-256 70:11:12:FA...）
#
# 用法：
#   ./tools/build_via_apktool.sh <源APK> <输出APK> [versionCode] [versionName]
# ---------------------------------------------------------------------------
set -eu

SRC="${1:?用法: build_via_apktool.sh <源APK> <输出APK> [code] [name]}"
OUT="${2:?缺少输出路径}"
CODE="${3:-}"
NAME="${4:-}"

WORK="$(mktemp -d /tmp/hpbuild.XXXXXX)"
trap 'rm -rf "$WORK"' EXIT

APKTOOL=/usr/local/bin/apktool-arm64
APKSIGNER_JAR=/workspace/work/android-sdk/build-tools/34.0.0/lib/apksigner.jar
KEYSTORE=/root/.android/debug.keystore

echo "== 反编译 =="
"$APKTOOL" d -f -o "$WORK/dec" "$SRC" >/dev/null

if [ -n "$CODE" ] && [ -n "$NAME" ]; then
    echo "== 写版本号 $CODE / $NAME =="
    python3 "$(dirname "$0")/set_version.py" "$WORK/dec/AndroidManifest.xml" "$CODE" "$NAME"
fi

echo "== 回编译 =="
"$APKTOOL" b -o "$WORK/unsigned.apk" "$WORK/dec" >/dev/null

echo "== 签名 =="
java -jar "$APKSIGNER_JAR" sign \
    --ks "$KEYSTORE" --ks-pass pass:android --key-pass pass:android \
    --ks-key-alias androiddebugkey --out "$OUT" "$WORK/unsigned.apk" 2>/dev/null

echo "== 完成 =="
ls -l "$OUT"
sha256sum "$OUT"
