#!/usr/bin/env bash
# ---------------------------------------------------------------------------
# 离线回归测试运行器（Linux 版）
#
# 原 tools/run_tests.sh 写死了 Windows 路径（D:/develop/...），在 chroot 里跑不了。
# 这里复刻它的思路但适配本机，并补上 0.9.4 真正缺的那块回归。
#
# 为什么只用 javac + java、不接 Gradle test 任务：
#   这些测试是 main() 风格（自带 pass/fail 计数、直接 println），
#   迁到 JUnit 要改一堆断言风格，收益不值。classpath 用 assembleDebug 已编译好的
#   app 类 + android.jar，跑起来只要几秒。
#
# 用法：
#   ./tools/run_tests_linux.sh              # 跑全部
#   ./tools/run_tests_linux.sh --only Extract   # 只跑名字含 Extract 的
# ---------------------------------------------------------------------------
set -uo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT" || exit 2

# android.jar 位置：不写死机器路径。
# 优先级：环境变量 ANDROID_JAR > local.properties 的 sdk.dir > ANDROID_HOME/ANDROID_SDK_ROOT。
# local.properties 由 Gradle / Android Studio 维护，已在 .gitignore 里，换机自动适配。
resolve_android_jar() {
    if [ -n "${ANDROID_JAR:-}" ] && [ -f "$ANDROID_JAR" ]; then
        printf '%s' "$ANDROID_JAR"; return 0
    fi
    local sdk=""
    if [ -f "$ROOT/local.properties" ]; then
        sdk="$(sed -n 's/^sdk\.dir=//p' "$ROOT/local.properties" | head -1 | tr -d '\r')"
        # Windows 版会写成 C\:\\Users\\...，反转义一下
        sdk="$(printf '%s' "$sdk" | sed 's/\\\\/\\/g; s/\\:/:/g')"
    fi
    [ -z "$sdk" ] && sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
    if [ -n "$sdk" ] && [ -f "$sdk/platforms/android-34/android.jar" ]; then
        printf '%s' "$sdk/platforms/android-34/android.jar"; return 0
    fi
    return 1
}

SDK_JAR="$(resolve_android_jar)"
if [ -z "$SDK_JAR" ]; then
    echo "FAIL: 找不到 android.jar"
    echo "  请在 local.properties 里配置 sdk.dir=/path/to/android-sdk"
    echo "  或设置环境变量 ANDROID_JAR=/path/to/android.jar"
    exit 2
fi
APPCLS="app/build/intermediates/javac/debug/classes"
OUT="test/out-linux"
ONLY=""

while [ $# -gt 0 ]; do
    case "$1" in
        --only) ONLY="$2"; shift 2 ;;
        -h|--help) sed -n '2,20p' "$0"; exit 0 ;;
        *) echo "未知参数: $1"; exit 2 ;;
    esac
done

fail() { echo "FAIL: $*"; exit 1; }

[ -f "$SDK_JAR" ] || fail "找不到 android.jar: $SDK_JAR"
[ -d "$APPCLS" ]  || fail "找不到 app 编译产物，先跑 tools/build_apk.sh"
command -v javac >/dev/null || fail "没有 javac"

rm -rf "$OUT"; mkdir -p "$OUT/classes"

# ---- 编译 ----------------------------------------------------------------
# 注意：不要用 -Xlint 全开，这些文件历史包袱多，噪声会淹没真正的错误。
SRCS=$(ls test/*.java 2>/dev/null)
[ -n "$SRCS" ] || fail "test/ 下没有 .java"

echo "== 编译测试 =="
# shellcheck disable=SC2086
if ! javac -encoding UTF-8 -nowarn -source 17 -target 17 \
        -classpath "$APPCLS:$SDK_JAR" -d "$OUT/classes" $SRCS 2>"$OUT/javac.log"; then
    echo "javac 失败（前 25 行）："
    head -25 "$OUT/javac.log"
    fail "编译错误"
fi
echo "  ok"

CP="$OUT/classes:$APPCLS:$SDK_JAR"

# ---- 需要跑的主类 --------------------------------------------------------
# 直接列出 main() 入口；不在列表里的辅助类（Probe*、GenCorpus 等）不跑。
# 注意包名：FullReg / ChannelParity 是**默认包**（没有 package 声明），
# 其余在 com.github.hyperpickup 下。写错前缀会得到 ClassNotFoundException，
# 看起来像「测试失败」，其实只是运行器配错。
TESTS=(
    "com.github.hyperpickup.ExtractRegressionTest"
    "RulesRegression"
    "FullReg"
    "ChannelParity"
    "com.github.hyperpickup.TierExclusionTest"
    "com.github.hyperpickup.CallerPolicyTest"
    "com.github.hyperpickup.NotiEventWindowTest"
    "com.github.hyperpickup.DumpCountTest"
    "com.github.hyperpickup.VisReady"
)

FAILED=0
RAN=0
for T in "${TESTS[@]}"; do
    if [ -n "$ONLY" ] && ! printf '%s' "$T" | grep -qi "$ONLY"; then
        continue
    fi
    RAN=$((RAN + 1))
    echo ""
    echo "===== $T ====="
    OUTP="$(java -cp "$CP" "$T" 2>&1)"
    RC=$?
    echo "$OUTP" | tail -12
    # 双判据，但必须排除 "FAIL=0" 这种汇总行：
    # 这些测试自己打印 "语义排除: PASS=32 FAIL=0"，直接 grep FAIL 会把通过判成失败。
    BAD=$(printf '%s' "$OUTP" | grep -cE '(^|[^0-9=])FAIL([^=0-9]|$)|^  FAIL|ClassNotFoundException|Exception' || true)
    if [ $RC -ne 0 ] || [ "$BAD" -gt 0 ]; then
        echo "  >>> 判定失败 (rc=$RC, 可疑行=$BAD)"
        FAILED=$((FAILED + 1))
    fi
done

echo ""
if [ "$RAN" -eq 0 ]; then
    fail "没有匹配到任何测试（--only=$ONLY）"
fi
if [ "$FAILED" -eq 0 ]; then
    echo "PASS ($RAN 组全部通过)"
    exit 0
fi
echo "FAIL ($FAILED/$RAN 组失败)"
exit 1
