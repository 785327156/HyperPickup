#!/bin/sh
# ============================================================
# 取件码助手（Hyperpickup）一键构建脚本（v4.8.0）
#
# 本机构建环境（ARM64 设备本地 / Debian chroot）：
#   JDK 21 + Android SDK(/workspace/work/android-sdk) + QEMU AAPT2 wrapper
#   —— 把这些全部固化，一条命令出包，不再手敲环境变量。
#
# 用法：
#   sh build.sh              # 只构建
#   sh build.sh --install    # 构建并覆盖安装到本机
#
# 产物命名：PickupCodeGrabber_<版本>_<时间>_api28.apk（落 /sdcard/Download/Eta/）
# 仓库根同时保留 app/build/outputs/apk/debug/app-debug.apk。
# ============================================================
set -e
cd "$(dirname "$0")"

export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-arm64
export ANDROID_HOME=/workspace/work/android-sdk
export ANDROID_SDK_ROOT="$ANDROID_HOME"
export PATH="$JAVA_HOME/bin:$PATH"

# QEMU AAPT2 wrapper（ARM64 设备上运行 x86_64 AAPT2 的必备桥）
AAPT2_WRAPPER=/tmp/aapt2
if [ ! -x "$AAPT2_WRAPPER" ]; then
    cat > "$AAPT2_WRAPPER" <<'WEOF'
#!/system/bin/sh
exec qemu-x86_64 /workspace/work/android-sdk/build-tools/37.0.0/aapt2 "$@"
WEOF
    chmod +x "$AAPT2_WRAPPER"
fi

./gradlew --no-daemon -Pandroid.aapt2FromMavenOverride="$AAPT2_WRAPPER" assembleDebug

VER=$(grep '^VERSION_NAME=' version.properties | cut -d= -f2)
CODE=$(grep '^VERSION_CODE=' version.properties | cut -d= -f2)
TS=$(date +%m%d-%H%M)
OUT="/sdcard/Download/Eta/Hyperpickup_${VER}_${TS}_api28.apk"
mkdir -p /sdcard/Download/Eta
cp app/build/outputs/apk/debug/app-debug.apk "$OUT"

if [ "$1" = "--install" ]; then
    # 安装需要 Android 环境的 pm：chroot/终端里没有 pm 时，
    # 把 APK 落到 /data/local/tmp（两个环境都可见），再在设备侧执行 pm install。
    cp "$OUT" /data/local/tmp/hyperpickup-install.apk
    if command -v pm >/dev/null 2>&1; then
        pm install -r /data/local/tmp/hyperpickup-install.apk
        echo "== 已安装 Hyperpickup $VER (code $CODE) =="
    else
        echo "== 本环境无 pm（chroot）。请在设备侧（Eta/adb shell）执行："
        echo "   pm install -r /data/local/tmp/hyperpickup-install.apk"
    fi
fi
echo "== 产物：$OUT =="
