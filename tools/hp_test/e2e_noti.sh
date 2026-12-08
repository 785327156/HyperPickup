#!/system/bin/sh
# ---------------------------------------------------------------------------
# HyperPickup 端到端通知链路验证
#
# 为什么要有这个脚本：
#   0.9.4 打通链路时，每轮验证都要「装机 → 重启 → 手点开关 → app_process 发通知
#   → 分别 grep logcat 和 LSPosed modules 日志」。一次 15 分钟，且容易看错时间窗口
#   （踩过：把上一次的通知日志当成这一次的）。
#
#   这里把整条回路压成一条命令，断言失败就非零退出，不再靠人眼比对。
#
# 用法（在手机 root shell 里跑）：
#   sh tools/hp_test/e2e_noti.sh                      # 基本链路：期望提取并写入
#   sh tools/hp_test/e2e_noti.sh --code 3-9-7788      # 指定取件码
#   sh tools/hp_test/e2e_noti.sh --expect skip         # 期望被跳过（用于验证关开关）
#   sh tools/hp_test/e2e_noti.sh --timeout 20          # 等更久
#
# 退出码：0 = 通过；1 = 断言失败；2 = 参数/环境错误
# ---------------------------------------------------------------------------

CODE="8-2-3456"
EXPECT="hit"
TIMEOUT=12
BODY=""
TAG="e2e_$(date +%H%M%S)"
PKG="com.xiaomi.mi_connect_service"

# 日志通道（重要）：
#   PICKUPDEBUG 有**两个来源**，必须都看。
#   · LSPosed modules 日志：noti extract / whitelist / 各类 logModern 输出
#   · logcat：android.util.Log.println 直写的行（含 [RAW] 与 NotiRelay 侧）
#   只 grep 其中一边会得出「什么都没发生」的错误结论（踩过）。
LSPD_LOG_DIR="/data/adb/lspd/log"

while [ $# -gt 0 ]; do
    case "$1" in
        --code)    CODE="$2"; shift 2 ;;
        --expect)  EXPECT="$2"; shift 2 ;;
        --timeout) TIMEOUT="$2"; shift 2 ;;
        # --body 直接指定通知正文，用于「格口号/金额」这类反例文案。
        # 不加它时用取件码模板拼一条正常文案。
        --body)    BODY="$2"; shift 2 ;;
        -h|--help) sed -n '2,30p' "$0"; exit 0 ;;
        *) echo "未知参数: $1"; exit 2 ;;
    esac
done

# 未指定正文时用模板；指定了就以用户给的为准（此时 CODE 只用于断言）
if [ -z "$BODY" ]; then
    BODY="您的包裹已到幸福路驿站，取件码 $CODE，请及时领取"
fi

fail() { echo "FAIL: $*"; exit 1; }
ok()   { echo "  ok   $*"; }

# ---- 0. 前置检查 ----------------------------------------------------------
command -v su >/dev/null 2>&1 || fail "没有 su"

if ! clean="$(su -c 'id -u' 2>/dev/null)" || [ "$clean" != "0" ]; then
    fail "Root 不可用（id -u=$clean）"
fi

[ -f /data/local/tmp/hp_test/post2.dex ] || fail "缺少 post2.dex（先部署 tools/hp_test）"
[ -d "$LSPD_LOG_DIR" ] || fail "缺少 $LSPD_LOG_DIR"

SS_PID="$(pidof system_server)"
[ -n "$SS_PID" ] || fail "system_server 没在跑"

VER="$(dumpsys package com.github.hyperpickup 2>/dev/null | grep lastUpdateTime | head -1 | tr -d ' ')"
echo "== HyperPickup e2e =="
echo "  取件码=$CODE  期望=$EXPECT  超时=${TIMEOUT}s"
echo "  system_server=$SS_PID  $VER"

# ---- 1. 记录基线 ----------------------------------------------------------
# 用「当前日志最后一行号」做基线，而不是用时间戳过滤。
# 时间戳会被时钟精度和多线程写序搞乱，行号是单调的。
LSPD_LOG="$(ls -t "$LSPD_LOG_DIR"/modules_*.log 2>/dev/null | head -1)"
[ -n "$LSPD_LOG" ] || fail "找不到 modules 日志"

BASE_LSPD=$(wc -l < "$LSPD_LOG")
logcat -c 2>/dev/null || true
echo "  基线: lspd=$BASE_LSPD"

# ---- 2. 发通知 ------------------------------------------------------------
su 1000 -c "CLASSPATH=/data/local/tmp/hp_test/post2.dex app_process /data/local/tmp/hp_test Post2 '快递通知' '$BODY' '$TAG'" \
    >/dev/null 2>&1 || fail "post2 执行失败"

# 确认通知真的进了 NMS（不是 AppOps 拒掉）
sleep 1
if ! dumpsys notification 2>/dev/null | grep -q "tag=$TAG"; then
    fail "通知没有进入 NotificationManager（tag=$TAG）"
fi
ok "通知已进入 NMS tag=$TAG"

# ---- 3. 轮询等待结果 ------------------------------------------------------
# 只读基线之后的新增行，避免把历史记录当成本次结果。
elapsed=0
HIT=""
SKIP_REASON=""
DONE=0
while [ "$elapsed" -lt "$TIMEOUT" ]; do
    NEW_LSPD="$(tail -n +$((BASE_LSPD + 1)) "$LSPD_LOG" 2>/dev/null | grep "PICKUPDEBUG")"
    NEW_LOGCAT="$(logcat -d -s PICKUPDEBUG 2>/dev/null)"

    # 先无差别找「这次通知到底发生了什么」，再按期望判定。
    # 原来的写法是「只找跳过理由」，一旦实际走了成功路径就会一直等到超时，
    # 报出「没有检测到任何拦截理由」——方向反了：异常情况要先能看见。
    if echo "$NEW_LSPD" | grep -q "codes=\[$CODE\]"; then
        HIT="extract"
    fi
    if echo "$NEW_LOGCAT" | grep -q "已写入待办 \[$CODE\]"; then
        HIT="written"
        DONE=1
        break
    fi
    SKIP_REASON="$(echo "$NEW_LSPD" | grep -oE "noti skip: [^,]*($PKG)?" | head -1)"
    [ -z "$SKIP_REASON" ] && SKIP_REASON="$(echo "$NEW_LOGCAT" | grep -oE "(总开关关闭|无 Notification 参数|正文为空) pkg=$PKG" | head -1)"
    [ -z "$SKIP_REASON" ] && SKIP_REASON="$(echo "$NEW_LSPD" | grep -oE "codes=\[\]" | head -1 | sed 's/.*/提取为空（codes=[]）/')"
    [ -n "$SKIP_REASON" ] && { DONE=1; break; }
    sleep 1
    elapsed=$((elapsed + 1))
done

# ---- 4. 断言 --------------------------------------------------------------
NEW_LSPD="$(tail -n +$((BASE_LSPD + 1)) "$LSPD_LOG" 2>/dev/null | grep "PICKUPDEBUG")"
NEW_LOGCAT="$(logcat -d -s PICKUPDEBUG 2>/dev/null)"

if [ "$EXPECT" = "hit" ]; then
    if [ "$HIT" != "written" ]; then
        echo ""
        echo "--- 本次新增 LSPosed 日志 ---"
        echo "$NEW_LSPD" | tail -15
        echo "--- 本次 logcat ---"
        echo "$NEW_LOGCAT" | tail -15
        [ -n "$SKIP_REASON" ] && fail "被拦截：$SKIP_REASON（期望写入）"
        fail "没有等到写入回执（HIT=$HIT）"
    fi
    ok "提取成功 codes=[$CODE]"
    ok "已写入待办"

    # 顺带报一下去重结果，dedup=1 是正常现象（同名通知重载两次）
    echo "$NEW_LOGCAT" | grep -oE "status=written codes=[0-9]+ written=[0-9]+ dedup=[0-9]+ failed=[0-9]+" | tail -1 | sed 's/^/  stat /'
else
    # 期望跳过：只要没写进待办就算通过，并说明它停在哪一步
    if [ "$HIT" = "written" ]; then
        fail "期望跳过，但实际提取并写入了（开关可能没生效）"
    fi
    if [ -n "$SKIP_REASON" ]; then
        ok "已按预期跳过：$SKIP_REASON"
    elif [ "$HIT" = "extract" ]; then
        ok "提取成功但未写入（转发被拒/去重）"
    else
        echo ""
        echo "--- 本次新增 LSPosed 日志 ---"
        echo "$NEW_LSPD" | tail -15
        fail "期望跳过，但没有任何可识别的处理痕迹（hook 可能没生效）"
    fi
fi

echo "PASS"
exit 0
