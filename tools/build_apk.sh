#!/usr/bin/env bash
# ---------------------------------------------------------------------------
# HyperPickup 构建 + 产物自检
#
# 为什么要有这个脚本：
#   0.9.4 排查时被 Gradle 构建缓存坑了**两次**——`assembleDebug` 报
#   BUILD SUCCESSFUL / UP-TO-DATE / FROM-CACHE，但 APK 里的 dex 还是旧的，
#   装进手机后新代码根本没进去，白重启两轮。
#   根因是构建缓存的 key 没能反映源码变化；靠人看日志分辨不出来。
#
#   这里把三件事固定下来：
#     1. 强制 --no-build-cache --rerun-tasks，绕开缓存
#     2. 构建后**解包 dex 校验关键符号**，缺了就非零退出
#     3. 导出到产物目录并输出 sha256 / 大小，供装机核对
#
# 用法：
#   ./tools/build_apk.sh                    # 构建 + 校验
#   ./tools/build_apk.sh --symbol foo       # 额外校验某符号存在
#   ./tools/build_apk.sh --no-verify        # 跳过符号校验（不建议）
# ---------------------------------------------------------------------------
set -uo pipefail

# 默认必须存在的符号：挑几个能证明「本轮代码真的进包了」的 ASCII 字符串。
# 不用中文字符串——dex 里是 MUTF-8，strings 抓不到（踩过）。
DEFAULT_SYMBOLS=(
    "readEnabledRemote"   # 0.9.4 总开关远端通道
    "readFlagAnywhere"    # 0.9.4 总开关读取入口
    "bindRuntimeAfterReload"  # 0.9.4 热重载重绑
    "replaceAllHooks"     # 0.9.4 Hook 替换
    "HookState"           # 0.9.4 状态单一所有者
    "hookHandles"         # 0.9.4 句柄表访问器
    "replaceOffSources"   # 0.9.4 来源快照整体替换
)

SYMBOLS=("${DEFAULT_SYMBOLS[@]}")
DO_VERIFY=1

while [ $# -gt 0 ]; do
    case "$1" in
        --symbol)     SYMBOLS+=("$2"); shift 2 ;;
        --no-verify)  DO_VERIFY=0; shift ;;
        -h|--help)    sed -n '2,28p' "$0"; exit 0 ;;
        *) echo "未知参数: $1"; exit 2 ;;
    esac
done

cd "$(dirname "$0")/.." || exit 2
ROOT="$(pwd)"

FAILED=0
say()  { printf '%s\n' "$*"; }
ok()   { printf '  ok   %s\n' "$*"; }
bad()  { printf '  FAIL %s\n' "$*"; FAILED=1; }

say "== HyperPickup build =="
say "  root=$ROOT"

# ---- 1. 版本 --------------------------------------------------------------
VER_NAME="$(sed -n 's/^VERSION_NAME=//p' version.properties 2>/dev/null | tr -d '\r')"
VER_CODE="$(sed -n 's/^VERSION_CODE=//p' version.properties 2>/dev/null | tr -d '\r')"
say "  版本=$VER_NAME($VER_CODE)"

# ---- 2. 构建 --------------------------------------------------------------
# aapt2 覆盖：aarch64 chroot 里 AGP 拉的 aapt2 是 x86_64，会 Exec format error。
AAPT2_OVERRIDE=""
if [ -x /tmp/aapt2 ]; then
    AAPT2_OVERRIDE="-Pandroid.aapt2FromMavenOverride=/tmp/aapt2"
fi

say "  构建中（禁用缓存，强制重跑）..."
BUILD_LOG="$(mktemp)"
if ! ./gradlew --no-daemon --no-build-cache --rerun-tasks \
        :app:assembleDebug $AAPT2_OVERRIDE >"$BUILD_LOG" 2>&1; then
    bad "构建失败，末尾日志："
    tail -30 "$BUILD_LOG"
    rm -f "$BUILD_LOG"
    exit 1
fi
rm -f "$BUILD_LOG"
ok "BUILD SUCCESSFUL"

APK="app/build/outputs/apk/debug/app-debug.apk"
[ -f "$APK" ] || { bad "找不到产物 $APK"; exit 1; }

SIZE="$(stat -c %s "$APK" 2>/dev/null || stat -f %z "$APK")"
SHA="$(sha256sum "$APK" | cut -d' ' -f1)"
ok "产物 ${SIZE} 字节"
say "  sha256=$SHA"

# ---- 3. 符号自检 ----------------------------------------------------------
# 这是本脚本的核心价值：证明「新代码真的打进了 dex」。
# 不看 Gradle 说什么，只看包里有什么。
if [ "$DO_VERIFY" = "1" ]; then
    TMPD="$(mktemp -d)"
    if ! unzip -o -q "$APK" "classes*.dex" -d "$TMPD" 2>/dev/null; then
        bad "解包 dex 失败"
    else
        # 落到临时文件再用 grep -F 查，**不要**把 strings 结果塞进 shell 变量。
        # 这份输出近 1MB，$(cat ... | strings) 在 dash/bash 下会被截断/丢字节，
        # 导致符号明明存在却判成缺失（已实测踩到）。
        : > "$TMPD/all.txt"
        for d in "$TMPD"/classes*.dex; do
            strings "$d" >> "$TMPD/all.txt" 2>/dev/null
        done
        for sym in "${SYMBOLS[@]}"; do
            if grep -qF -- "$sym" "$TMPD/all.txt"; then
                ok "dex 含 $sym"
            else
                bad "dex 缺少 $sym —— 装的会是旧代码"
            fi
        done
        say "  dex 文件数=$(ls "$TMPD"/classes*.dex 2>/dev/null | wc -l)  符号行数=$(wc -l < "$TMPD/all.txt")"
    fi
    rm -rf "$TMPD"
fi

# ---- 4. 导出 --------------------------------------------------------------
OUT_DIR="${HP_OUT_DIR:-/sdcard/Download/Eta}"
if [ -d "$OUT_DIR" ]; then
    TS="$(date +%m%d-%H%M)"
    DEST="$OUT_DIR/HyperPickup_${VER_NAME}_${TS}_api28.apk"
    if cp "$APK" "$DEST" 2>/dev/null; then
        ok "已导出 $DEST"
        say "  sha256=$(sha256sum "$DEST" | cut -d' ' -f1)"
    else
        bad "导出失败（$OUT_DIR 不可写）"
    fi
else
    say "  跳过导出：$OUT_DIR 不存在"
fi

say ""
if [ "$FAILED" = "0" ]; then
    say "PASS"
    # 装机提示：pm install 读不了 /sdcard，必须先拷贝到 /data/local/tmp
    say "提示：装机前先 cp 到 /data/local/tmp，pm install 无 fuse 读权限。"
    exit 0
else
    say "FAIL"
    exit 1
fi
