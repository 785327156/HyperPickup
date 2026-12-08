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

VER="$(dumpsys package com.github.hyperpickup 2>/dev/null | grep lastUpdateTime | head -1 | sed 's/^[[:space:]]*//; s/[[:space:]]*$//')"
echo "== HyperPickup e2e =="
echo "  取件码=$CODE  期望=$EXPECT  超时=${TIMEOUT}s"
echo "  system_server=$SS_PID  $VER"

# 版本一致性自检（踩过：装完 APK 没重启，system_server 里跑的还是旧代码，
# 新行为自然不出现，看起来像「修复没生效」，白查很久）。
#
# 判据用「模块加载日志的时间」vs「APK 的 lastUpdateTime」，都是可读的日期串，
# 不用 epoch 换算（USER_HZ、时区这些容易算错，反而不如直接比字符串。
# 两者格式都是 YYYY-MM-DD HH:MM:SS，字典序即时间序）。
LSPD_LOG="$(ls -t "$LSPD_LOG_DIR"/modules_*.log 2>/dev/null | head -1)"
# 版本一致性自检
UPD_AT="$(echo "$VER" | sed 's/.*lastUpdateTime=//' | awk '{print $1" "$2}' | sed 's/[[:space:]]*$//')"
LOADED_AT="$(grep -m1 'NotiHook installed' "$LSPD_LOG" 2>/dev/null \
             | sed -E 's/^\[ ([0-9-]+)T([0-9:]+).*/\1 \2/')"
if [ -n "$UPD_AT" ] && [ -n "$LOADED_AT" ]; then
    if [ "$UPD_AT" \> "$LOADED_AT" ]; then
        echo ""
        echo "  !! 警告：APK 更新于模块加载之后"
        echo "     APK 安装:  $UPD_AT"
        echo "     模块加载:  $LOADED_AT"
        echo "     → system_server 里跑的是旧代码，新行为不会出现。请先重启手机。"
        echo ""
    fi
fi

# ---- 1. 记录基线 ----------------------------------------------------------
# 用「当前日志最后一行号」做基线，而不是用时间戳过滤。
# 时间戳会被时钟精度和多线程写序搞乱，行号是单调的。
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
DEDUP_REASON=""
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
    # 写入回执的两种口径（0.11.1 起区分「只存本机」与「写系统待办」）：
    #   PROVIDER-CALL: 已写入待办 [code]        —— 真写进了小米笔记
    #   PROVIDER-CALL: 仅记入内部记录 [code]    —— 用户只留本机，属正常成功
    # 旧文案「已写入待办 [code]」不带前缀，一并保留兼容。
    if echo "$NEW_LOGCAT" | grep -qE "PROVIDER-CALL: (已写入待办|仅记入内部记录) \[$CODE\]"; then
        HIT="written"
        DONE=1
        break
    fi

    # 去重跳过不算拦截：同名通知被系统重载时必然出现，
    # 真正判成败的是上面那条写入回执。单独记下来只用于排错展示。
    DEDUP_REASON="$(echo "$NEW_LSPD" | grep -oE "noti skip: 30s 内重复[^]]*codes=\[$CODE\]" | head -1)"
    SKIP_REASON="$(echo "$NEW_LSPD" | grep "noti skip:" | grep -v "30s 内重复" | grep -oE "noti skip: [^,]*($PKG)?" | head -1)"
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
    ok "写入回执已确认"
    [ -n "$DEDUP_REASON" ] && echo "  info 同名通知重载触发去重（正常）：$DEDUP_REASON"

    # 顺带报一下去重结果，dedup=1 是正常现象（同名通知重载两次）
    echo "$NEW_LOGCAT" | grep -oE "PROVIDER-CALL: status=[a-z_]+ codes=[0-9]+ written=[0-9]+ dedup=[0-9]+ failed=[0-9]+" | tail -1 | sed 's/^/  stat /'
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
        # 没有任何痕迹 —— 但先排除「新旧代码版本不一致」这个最常见原因：
        # 装完 APK 没重启时，system_server 里跑的还是上一版代码，
        # 行为与新版本预期不同，看起来就像「hook 没生效」。
        PID="$(pidof system_server)"
        LOADED="$(grep -m1 'NotiHook installed' "$LSPD_LOG" 2>/dev/null | cut -c1-22)"
        echo ""
        echo "--- 本次新增 LSPosed 日志 ---"
        echo "$NEW_LSPD" | tail -10
        echo "--- system_server=$PID  模块加载于 $LOADED ---"
        echo "提示：如果刚装完 APK 没重启，跑的还是旧代码，请先重启。"
        fail "期望跳过，但没有任何可识别的处理痕迹"
    fi
fi

echo "PASS"
exit 0
